package com.landosol.toolbox.labyrinth.debug

import com.landosol.toolbox.AppVersion
import com.landosol.toolbox.automation.AutomationAction
import com.landosol.toolbox.automation.capture.CapturedFrame
import com.landosol.toolbox.core.logging.AppLogger
import com.landosol.toolbox.core.logging.LogRedactor
import com.landosol.toolbox.labyrinth.LabyrinthCombatContext
import com.landosol.toolbox.labyrinth.LabyrinthEntryRecognitionSessionState
import com.landosol.toolbox.labyrinth.LabyrinthExEncounterStrategy
import com.landosol.toolbox.labyrinth.LabyrinthRouteJson
import com.landosol.toolbox.labyrinth.PendingNodeTransition
import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryFrameResult
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageObservation
import com.landosol.toolbox.protocol.labyrinth.LabyrinthMapNode
import com.landosol.toolbox.vision.NativeBitmap
import com.landosol.toolbox.vision.PixelImage
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * In-run snapshot frozen when an action is dispatched from an EX battle node.
 *
 * All properties are immutable references or copies of the state at click time; the collector
 * encodes them on its writer thread after the action actually executed.
 */
internal data class LabyrinthExBattleCaptureContext(
    val sessionId: Long?,
    val runId: String?,
    val accountId: Long?,
    val runStartedAt: Long?,
    val activeNodeType: Int?,
    val activeNodeArea: Int?,
    val currentNode: LabyrinthMapNode?,
    val pendingTransition: PendingNodeTransition?,
    val combatContext: LabyrinthCombatContext?,
    val exStrategy: LabyrinthExEncounterStrategy?,
    val exStrategyBlockId: Long?,
    val exFallbackApproved: Boolean,
    val route: LabyrinthRouteJson?,
    val state: LabyrinthEntryRecognitionSessionState,
    val result: LabyrinthEntryFrameResult?,
    val action: AutomationAction,
    val actionKind: String?,
    val actionLabel: String?,
    val targetBlockType: Int?,
)

/**
 * Collects EX-node screenshots and in-run metadata for later matching against CN EX nodes.
 *
 * Disabled by default through [enabled]. While enabled, the latest processed frame is snapshotted
 * (deep pixel copy) so an executed action can persist the exact screen that produced it without
 * blocking the frame pipeline. Disk writes run on a single bounded background thread; every
 * failure is logged and never interrupts the recognition session.
 */
class LabyrinthExBattleCaptureCollector(
    private val rootDirectory: File,
    private val enabled: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    private val appVersionName: () -> String = { AppVersion.name },
    private val appVersionCode: () -> Int = { AppVersion.code },
    maxQueuedWrites: Int = DEFAULT_MAX_QUEUED_WRITES,
) : Closeable {
    internal data class FrameSnapshot(
        val image: PixelImage,
        val timestampMillis: Long,
        val frameSequence: Long,
        val result: LabyrinthEntryFrameResult,
    )

    internal class PendingExBattleCapture(
        val context: LabyrinthExBattleCaptureContext,
        val frame: FrameSnapshot?,
        val capturedAtMillis: Long,
    )

    @Volatile
    private var latestFrame: FrameSnapshot? = null
    private val closed = AtomicBoolean(false)
    private val sequence = AtomicLong(0L)
    private val writer = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(maxQueuedWrites.coerceAtLeast(1)),
        ThreadFactory { runnable -> Thread(runnable, "ex-battle-capture").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )

    fun isEnabled(): Boolean = !closed.get() && enabled()

    /**
     * Snapshots the latest accepted frame while enabled. The deep copy keeps the screenshot valid
     * after the capture pipeline recycles the original bitmap.
     */
    fun observeFrame(frame: CapturedFrame, result: LabyrinthEntryFrameResult) {
        if (!isEnabled()) {
            latestFrame = null
            return
        }
        val bitmap = frame.bitmap
        if (bitmap.isRecycled) return
        latestFrame = FrameSnapshot(
            image = bitmap.copyToPixelImage(),
            timestampMillis = frame.timestampMillis,
            frameSequence = frame.frameSequence,
            result = result,
        )
    }

    /** Drops the retained frame when leaving EX context or when the feature is disabled. */
    fun clearFrame() {
        latestFrame = null
    }

    /** Drops any retained frame at a session boundary. */
    fun clear() {
        latestFrame = null
    }

    /**
     * Freezes the newest frame snapshot together with the pre-click run context. Performs no file
     * IO; returns null when the feature is disabled or the caller supplied no EX context.
     */
    internal fun beginCapture(context: LabyrinthExBattleCaptureContext?): PendingExBattleCapture? {
        if (context == null || !isEnabled()) return null
        return PendingExBattleCapture(context, latestFrame, clock())
    }

    /** Persists the screenshot and metadata only when the action actually executed. */
    internal fun completeCapture(pending: PendingExBattleCapture?, executed: Boolean) {
        if (pending == null || !executed || !isEnabled()) return
        try {
            writer.execute { writeCapture(pending) }
        } catch (rejected: RejectedExecutionException) {
            AppLogger.w(LOG_TAG, "ex-battle-capture dropped: writer queue full or closed")
        } catch (failure: Exception) {
            AppLogger.w(LOG_TAG, "ex-battle-capture submit failed", failure)
        }
    }

    private fun writeCapture(pending: PendingExBattleCapture) {
        val context = pending.context
        val capturedAt = pending.capturedAtMillis
        val baseName = String.format(
            Locale.US,
            "%06d_%s_%013d",
            sequence.incrementAndGet(),
            slugOf(context.actionKind ?: actionKindOf(context.action), "action"),
            capturedAt,
        )
        var pngFile: File? = null
        var jsonFile: File? = null
        try {
            val folder = groupDirectory(context)
            if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
                error("无法创建目录 ${folder.absolutePath}")
            }
            val pngBytes = pending.frame?.let { frame ->
                runCatching { encodePng(frame.image) }
                    .onFailure { AppLogger.w(LOG_TAG, "ex-battle-capture PNG encode failed file=$baseName", it) }
                    .getOrNull()
            }
            val imageName = if (pngBytes != null) "$baseName.png" else null
            val metadata = LogRedactor.redactJson(buildMetadata(pending, imageName))
            val jsonBytes = metadata.toString().encodeToByteArray()
            if (pngBytes != null) {
                pngFile = File(folder, imageName!!)
                pngFile.writeBytes(pngBytes)
            }
            jsonFile = File(folder, "$baseName.json")
            jsonFile.writeBytes(jsonBytes)
            AppLogger.i(
                LOG_TAG,
                "ex-battle-capture saved file=$baseName kind=${context.actionKind ?: actionKindOf(context.action)} " +
                    "page=${pending.frame?.result?.observation?.state?.name ?: "none"} " +
                    "pngBytes=${pngBytes?.size ?: 0} jsonBytes=${jsonBytes.size}",
            )
        } catch (failure: Throwable) {
            runCatching { pngFile?.delete() }
            runCatching { jsonFile?.delete() }
            AppLogger.w(LOG_TAG, "ex-battle-capture write failed file=$baseName", failure)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        latestFrame = null
        writer.shutdown()
        try {
            if (!writer.awaitTermination(2, TimeUnit.SECONDS)) writer.shutdownNow()
        } catch (interrupted: InterruptedException) {
            writer.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    private fun groupDirectory(context: LabyrinthExBattleCaptureContext): File {
        val raw = context.runId?.takeIf { it.isNotBlank() }
            ?: context.sessionId?.let { "session-$it" }
            ?: "unscoped"
        return File(rootDirectory, slugOf(raw, "run").take(80))
    }

    private fun buildMetadata(pending: PendingExBattleCapture, imageName: String?): JsonObject {
        val context = pending.context
        val result = pending.frame?.result ?: context.result
        return buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put("capturedAtMillis", pending.capturedAtMillis)
            put("appVersion", appVersionName())
            put("appVersionCode", appVersionCode())
            imageName?.let { put("imageFile", it) }
            put("action", buildActionJson(context))
            put("runContext", buildRunContextJson(context))
            buildFrameJson(pending.frame, result)?.let { put("frame", it) }
            put("sessionState", buildSessionStateJson(context.state))
        }
    }

    private fun buildActionJson(context: LabyrinthExBattleCaptureContext): JsonObject = buildJsonObject {
        put("kind", context.actionKind ?: actionKindOf(context.action))
        context.actionLabel?.let { put("label", it) }
        context.targetBlockType?.let { blockType ->
            put("targetBlockType", blockType)
            put("targetBlockTypeLabel", LabyrinthNodeTypes.labelOf(blockType))
        }
        when (val action = context.action) {
            is AutomationAction.Tap -> {
                put("type", "TAP")
                put("x", action.point.x)
                put("y", action.point.y)
            }
            is AutomationAction.Swipe -> {
                put("type", "SWIPE")
                put("startX", action.start.x)
                put("startY", action.start.y)
                put("endX", action.end.x)
                put("endY", action.end.y)
                put("durationMillis", action.durationMillis)
                put("holdMillis", action.holdMillis)
            }
            AutomationAction.Back -> put("type", "BACK")
        }
    }

    private fun buildRunContextJson(context: LabyrinthExBattleCaptureContext): JsonObject = buildJsonObject {
        context.sessionId?.let { put("sessionId", it) }
        context.runId?.let { put("runId", it) }
        put("accountId", context.accountId)
        put("runStartedAt", context.runStartedAt)
        put("dryRun", context.state.dryRun)
        context.activeNodeType?.let { blockType ->
            put("activeNodeType", blockType)
            put("activeNodeTypeLabel", LabyrinthNodeTypes.labelOf(blockType))
        }
        put("activeNodeArea", context.activeNodeArea)
        putEncoded("currentNode", context.currentNode)
        context.pendingTransition?.let { put("pendingTransition", buildPendingTransitionJson(it)) }
        putEncoded("combatContext", context.combatContext)
        put("exEncounter", buildExEncounterJson(context))
        context.route?.let { put("route", buildRouteJson(it)) }
    }

    private fun buildExEncounterJson(context: LabyrinthExBattleCaptureContext): JsonObject = buildJsonObject {
        val strategy = context.exStrategy
        put("strategyId", strategy?.id)
        put("strategyIdentityName", strategy?.identityName)
        put("strategyTargetCount", strategy?.targetCount)
        put("strategyBlockId", context.exStrategyBlockId)
        put("fallbackApproved", context.exFallbackApproved)
        val observation = context.result?.exEncounter ?: context.state.lastResult?.exEncounter
        put("extremeChallenge", observation?.extremeChallenge)
        put("trusted", observation?.trusted)
        put("encounterId", observation?.encounterId)
        put("encounterName", observation?.encounterName)
        put("challengeText", observation?.challengeText)
        put("challengeTitleText", observation?.challengeTitleText)
    }

    private fun buildPendingTransitionJson(pending: PendingNodeTransition): JsonObject = buildJsonObject {
        put("blockId", pending.blockId)
        put("blockType", pending.blockType)
        put("blockTypeLabel", LabyrinthNodeTypes.labelOf(pending.blockType))
        put("label", pending.label)
        put("dispatchedAtMillis", pending.dispatchedAtMillis)
        put("confirmationDispatchedAtMillis", pending.confirmationDispatchedAtMillis)
        put("confirmationAttempts", pending.confirmationAttempts)
        put("nodeSelectionFramesSinceAction", pending.nodeSelectionFramesSinceAction)
        put("confirmedSourceBlockType", pending.confirmedSourceBlockType)
        putEncoded("tappedScreenRect", pending.tappedScreenRect)
    }

    private fun buildRouteJson(route: LabyrinthRouteJson): JsonObject = buildJsonObject {
        put("enterId", route.enterId)
        put("guildId", route.guildId)
        put("difficulty", route.difficulty)
        put("attempt", route.attempt)
        put("currentBlockId", route.currentBlockId)
        put("targetScore", route.targetScore)
        put("routeEvaluationMode", route.routeEvaluationMode)
        put("nodeCount", route.nodes.size)
        put("totalNodeCount", route.allNodes.size)
        put("exNodeCount", (route.allNodes.ifEmpty { route.nodes }).count { it.blockType == LabyrinthNodeTypes.EX_BATTLE })
        putEncoded("nodes", route.nodes)
    }

    private fun buildFrameJson(frame: FrameSnapshot?, result: LabyrinthEntryFrameResult?): JsonObject? {
        if (result == null) return null
        return buildJsonObject {
            frame?.let {
                put("timestampMillis", it.timestampMillis)
                put("frameSequence", it.frameSequence)
                put("imageWidth", it.image.width)
                put("imageHeight", it.image.height)
            }
            put("frameWidth", result.frameWidth)
            put("frameHeight", result.frameHeight)
            put("page", result.observation.state.name)
            put("pageConfidence", result.observation.confidence)
            put("pageReason", result.observation.reason)
            put("pageObservation", buildObservationJson(result.observation))
            putEncoded("matchedFeatures", result.matchedFeatures)
            put("elapsedMillis", result.elapsedMillis)
            put("stageMillis", buildJsonObject { result.stageMillis.forEach { (stage, millis) -> put(stage, millis) } })
            put("nodeSearchMode", result.nodeSearchMode)
            put("nodeSearchWindowCount", result.nodeSearchWindowCount)
            put("nodeEvidenceSource", result.nodeEvidenceSource.name)
            put("nodeViewportSignature", result.nodeViewportSignature)
            put("runResultScore", result.runResultScore)
            put("battleHudDigest", result.battleHudDigest)
            putEncoded("nodeClassifications", result.nodeClassifications)
            putEncoded("characterMatches", result.characterMatches)
            putEncoded("battleTeamSelection", result.battleTeamSelection)
            putEncoded("openingCharacterSelection", result.openingCharacterSelection)
            putEncoded("relicChoiceSelection", result.relicChoiceSelection)
            putEncoded("eventChoiceSelection", result.eventChoiceSelection)
            putEncoded("shopObservation", result.shopObservation)
            putEncoded("nodeMoveConfirmation", result.nodeMoveConfirmation)
            putEncoded("battleFailure", result.battleFailure)
            putEncoded("battleEndConfirmation", result.battleEndConfirmation)
            putEncoded("exChallenge", result.exChallenge)
            putEncoded("exEncounter", result.exEncounter)
            putEncoded("specialEquipment", result.specialEquipment)
            putEncoded("singleButtonDialogRect", result.singleButtonDialogRect)
        }
    }

    private fun buildObservationJson(observation: LabyrinthEntryPageObservation): JsonObject = buildJsonObject {
        put("state", observation.state.name)
        put("confidence", observation.confidence)
        put("reason", observation.reason)
        put("stateScores", buildJsonObject { observation.stateScores.forEach { (state, score) -> put(state.name, score) } })
        putEncoded("anchorScores", observation.anchorScores)
    }

    private fun buildSessionStateJson(state: LabyrinthEntryRecognitionSessionState): JsonObject = buildJsonObject {
        put("dryRun", state.dryRun)
        put("paused", state.paused)
        put("frameCount", state.frameCount)
        put("actionCount", state.actionCount)
        put("lastActionLabel", state.lastActionLabel)
        put("message", state.message)
        put("runId", state.runId)
        put("sessionId", state.sessionId?.value)
        put("alphaRupeeBalance", state.alphaRupeeBalance)
        putEncoded("joinedCharacters", state.joinedCharacters)
        putEncoded("observedRelics", state.observedRelics)
        putEncoded("routeProgress", state.routeProgress)
        putEncoded("combatContext", state.combatContext)
        putEncoded("battleTeamRecommendation", state.battleTeamRecommendation)
        putEncoded("battleTeamSelectionPlan", state.battleTeamSelectionPlan)
        putEncoded("roleRewardChoiceDecision", state.roleRewardChoiceDecision)
        putEncoded("eventChoiceDecision", state.eventChoiceDecision)
        putEncoded("runSummary", state.runSummary)
        putEncoded("nodeBindings", state.nodeBindings)
        putEncoded("scoreTargetStatus", state.scoreTargetStatus)
        putEncoded("pathBDecisionSummary", state.pathBDecisionSummary)
    }

    private inline fun <reified T> JsonObjectBuilder.putEncoded(key: String, value: T?) {
        if (value == null) return
        put(key, Json.encodeToJsonElement(value))
    }

    private fun encodePng(image: PixelImage): ByteArray {
        // The snapshot owns its pixel array; fromOwnedPixels encodes it without another copy.
        val bitmap = NativeBitmap.fromOwnedPixels(image.pixels, image.width, image.height)
        return ByteArrayOutputStream().use { output ->
            check(bitmap.compress(NativeBitmap.CompressFormat.PNG, 100, output)) { "PNG encoder unavailable" }
            output.toByteArray()
        }
    }

    private fun actionKindOf(action: AutomationAction): String = when (action) {
        is AutomationAction.Tap -> "TAP"
        is AutomationAction.Swipe -> "SWIPE"
        AutomationAction.Back -> "BACK"
    }

    private fun slugOf(raw: String, fallback: String): String {
        val cleaned = raw.trim().lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_')
        return cleaned.ifEmpty { fallback }
    }

    companion object {
        const val LOG_TAG = "LabyrinthExCapture"
        const val SCHEMA_VERSION = 1
        const val DEFAULT_MAX_QUEUED_WRITES = 8
    }
}
