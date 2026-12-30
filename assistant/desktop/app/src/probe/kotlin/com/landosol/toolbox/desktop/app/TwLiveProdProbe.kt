package com.landosol.toolbox.desktop.app

import com.landosol.toolbox.automation.GameClientResolution
import com.landosol.toolbox.data.local.AccountEntity
import com.landosol.toolbox.desktop.device.*
import com.landosol.toolbox.desktop.ocr.OcrEngineStatus
import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.labyrinth.LabyrinthBossDifficulty
import com.landosol.toolbox.labyrinth.LabyrinthOpeningRelicReceipt
import com.landosol.toolbox.labyrinth.LabyrinthRerollOptions
import com.landosol.toolbox.labyrinth.RoomLabyrinthRerollCheckpointStore
import com.landosol.toolbox.labyrinth.RoomLabyrinthRunStateStore
import com.landosol.toolbox.labyrinth.preset.Difficulty7Guild1Preset
import com.landosol.toolbox.labyrinth.validateLabyrinthExecution
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthCharacterMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import com.landosol.toolbox.protocol.bilibili.GameServer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/**
 * TEMPORARY live production probe (deleted before commit). Never run by test/check.
 *
 * Runs the real DesktopAppGraph (production import, gates, session, planner, executor, capture
 * loop) against a real TW emulator through a wrapper DeviceService that:
 *  - reports the real TW package identity/foreground (tw.sonet.princessconnect),
 *  - selects the TW account server (GameServer.TW_SONET, no game credentials),
 *  - performs real adb screencap / input tap|swipe|keyevent against the actual TW screen.
 * Every line is appended to <outputDir>/log.txt so it can be monitored from outside the JVM.
 * Create <outputDir>/STOP to stop the session gracefully.
 */
private const val REAL_TW_PACKAGE = "tw.sonet.princessconnect"
private const val LIVE_WIDTH = 1920
private const val LIVE_HEIGHT = 1080

fun main(args: Array<String>): Unit = runBlocking {
    require(args.size == 3 && args.all(String::isNotBlank)) { "Provide adb path, serial, and probe output directory" }
    val adbPath = args[0]
    val serial = args[1]
    val outDir = Path.of(args[2]).toAbsolutePath().also(Files::createDirectories)
    val resumeDir = System.getenv("TW_PROBE_RESUME_DIR")?.trim()?.takeIf(String::isNotEmpty)
        ?.let { Path.of(it).toAbsolutePath() }
    val resumeDataDir = resumeDir?.let { source ->
        check(Files.isDirectory(source)) { "TW_PROBE_RESUME_DIR is not a directory: $source" }
        source.resolve("graph-data").takeIf(Files::isDirectory) ?: source
    }
    // Resume reuses the previous run's graph-data in place: no manual copy, and the model packs
    // stay next to the DB. Only a non-resume run owns (and may wipe) <outDir>/graph-data.
    val dataDir = resumeDataDir ?: outDir.resolve("graph-data")
    val keepData = (resumeDataDir != null || System.getenv("TW_PROBE_KEEP_DATA") == "1") && Files.exists(dataDir)
    if (resumeDataDir == null && Files.exists(dataDir) && !keepData) dataDir.toFile().deleteRecursively()
    val resumeCursor = System.getenv("TW_PROBE_RESUME_CURSOR")?.trim()?.toLongOrNull()
    // Resuming keeps the route the previous run persisted (including dynamic replans), so capture
    // import is skipped unless TW_PROBE_REIMPORT=1 explicitly asks for it.
    val skipImport = System.getenv("TW_PROBE_SKIP_IMPORT") == "1" ||
        (resumeDataDir != null && System.getenv("TW_PROBE_REIMPORT") != "1")
    val capturePath = System.getenv("TW_PROBE_CAPTURE_DIR")?.trim()?.takeIf(String::isNotEmpty)?.let { Path.of(it) }
        ?: generateSequence(outDir) { it.parent }
            .map { it.resolve(".cache/tw_mitm_capture") }
            .firstOrNull { Files.isDirectory(it) }
    if (!skipImport) checkNotNull(capturePath) { "cannot locate .cache/tw_mitm_capture from $outDir (or set TW_PROBE_CAPTURE_DIR)" }
    val shotsDir = outDir.resolve("shots").also(Files::createDirectories)
    val logFile = outDir.resolve("log.txt")
    val logLock = Any()
    val startedAt = System.currentTimeMillis()
    val timeoutMinutes = System.getenv("TW_PROBE_TIMEOUT_MINUTES")?.toLongOrNull() ?: 45L
    fun log(line: String) {
        val entry = "[%8.1fs] %s".format((System.currentTimeMillis() - startedAt) / 1000.0, line)
        println(entry)
        System.out.flush()
        synchronized(logLock) {
            runCatching {
                Files.writeString(logFile, entry + "\n", Charsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
            }
        }
    }

    log("probe start adb=$adbPath serial=$serial capture=$capturePath timeout=${timeoutMinutes}min keepData=$keepData skipImport=$skipImport resumeDataDir=$resumeDataDir resumeCursor=$resumeCursor")
    val device = TwAdbDevice(adbPath, serial, ::log)
    val previousPack = ResourcePacks.activeId
    ResourcePacks.activeId = ResourcePacks.TW_SONET
    log("ResourcePacks.activeId=$previousPack -> ${ResourcePacks.activeId}")
    val graph = DesktopAppGraph(dataDir, suppliedDevice = device, startupUpdates = false)
    val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // Stream graph log lines from graph creation so early lines (config, connect, import) are not
    // replayed later as one delayed history batch when recognition starts.
    monitorScope.launch { streamGraphLog(graph, ::log) }
    var outcome = "normal"
    try {
        device.logRealDevice("pre-connect")
        graph.connectDevice(serial)
        val ready = (device.state.value as? DeviceConnectionState.Ready)?.device
            ?: error("device not ready after connect: ${device.state.value}")
        log("connected: state=Ready ${ready.width}x${ready.height} label=${ready.label} packages=${ready.identity.packages.keys}")
        withTimeout(10_000) { device.state.first { it is DeviceConnectionState.Ready } }

        val ocr = withTimeout(90_000) { graph.ocr.status.first { it is OcrEngineStatus.Ready || it is OcrEngineStatus.Failed } }
        log("ocr=$ocr")
        check(ocr is OcrEngineStatus.Ready) { "OCR not ready: $ocr" }

        val twServerId = GameServer.TW_SONET.storageId
        val existingProbeAccount = graph.database.accountDao().getSelected()?.takeIf { it.alias == "tw-live-probe" }
        val accountId = existingProbeAccount?.let { existing ->
            if (existing.serverId != twServerId) {
                graph.database.accountDao().update(existing.copy(serverId = twServerId, updatedAt = 2))
            }
            existing.id
        } ?: graph.database.accountDao().insert(
            AccountEntity(alias = "tw-live-probe", serverId = twServerId, gameUid = null,
                credentialKey = "synthetic-unused", isSelected = true, createdAt = 1, updatedAt = 1),
        )
        log("account id=$accountId alias=tw-live-probe serverId=$twServerId")
        withTimeout(20_000) { graph.labyrinthController.uiState.first { it.selectedAccount?.id == accountId && it.settingsReady } }
        withTimeout(15_000) { while (graph.selectedGameServer != GameServer.TW_SONET) delay(50) }
        val resolution = graph.gameClientResolution
        log("selectedGameServer=${graph.selectedGameServer} gameClientResolution=$resolution")
        check(resolution is GameClientResolution.Available) { "gameClientResolution not Available: $resolution" }

        // The scored guild must match the live run's guild (opening-relic rules and opening roster plan).
        // importTwCapture follows the capture's top guild_id; only an explicit TW_PROBE_GUILD overrides it.
        val configuredGuildId = System.getenv("TW_PROBE_GUILD")?.trim()?.toIntOrNull()
        if (configuredGuildId != null) {
            graph.labyrinthController.selectGuild(configuredGuildId)
            log("guild override from TW_PROBE_GUILD=$configuredGuildId")
        } else {
            log("guild follows capture top guild_id (TW_PROBE_GUILD unset)")
        }
        graph.labyrinthController.selectDifficulty(7)
        if (System.getenv("TW_PROBE_INCLUDE_NORMAL_BOSSES") == "1") {
            LabyrinthRerollOptions.area3Bosses
                .filter { it.difficulty == LabyrinthBossDifficulty.NORMAL }
                .forEach { graph.labyrinthController.toggleArea3Boss(it.unitId) }
            LabyrinthRerollOptions.area5Bosses
                .filter { it.difficulty == LabyrinthBossDifficulty.NORMAL }
                .forEach { graph.labyrinthController.toggleArea5Boss(it.unitId) }
            log("boss pool relaxed: include NORMAL bosses (TW_PROBE_INCLUDE_NORMAL_BOSSES=1)")
        }
        // The live run must follow the D7 strategy preset (weakness-15 line, D7 shop preset).
        // A fresh graph-data account keeps the default LabyrinthStrategySettings (empty markPriority,
        // baselineLastArea=3, debuffPivotMinimum=12), where area 1-3 baseline bonuses outscore early
        // weakness cards. TW_PROBE_STRATEGY=off|account|default keeps the account's own strategy.
        val probeStrategy = System.getenv("TW_PROBE_STRATEGY")?.trim()?.lowercase().orEmpty()
        if (probeStrategy !in setOf("off", "account", "default")) {
            val existingPreset = graph.labyrinthStrategySettings.library.value.profiles
                .firstOrNull { it.name == Difficulty7Guild1Preset.NAME }
            val strategyId = existingPreset?.id ?: graph.labyrinthStrategySettings.add(
                Difficulty7Guild1Preset.NAME,
                Difficulty7Guild1Preset.NOTE,
                Difficulty7Guild1Preset.strategy,
            )
            graph.labyrinthStrategySettings.activate(strategyId)
            val applied = graph.labyrinthStrategySettings.state.value
            log("strategy preset applied: ${Difficulty7Guild1Preset.NAME} relicMarkPriority=${applied.relicMarkPriority} debuffPivotMinimum=${applied.debuffPivotMinimum} baselineLastArea=${applied.baselineLastArea} baselineTarget=${applied.baselineTarget} shopPolicyPreset=${applied.shopPolicyPreset}")
        } else {
            log("strategy preset skipped (TW_PROBE_STRATEGY=$probeStrategy); using the account's active strategy")
        }
        delay(400)
        val configured = graph.labyrinthController.uiState.value
        log("config: selectedGuild=${configured.selectedGuildId} selectedDifficulty=${configured.selectedDifficulty} currentGuild=${configured.currentGuildId} currentDifficulty=${configured.currentDifficulty} settingsReady=${configured.settingsReady} area3Boss=${configured.selectedArea3BossIds} area5Boss=${configured.selectedArea5BossIds}")

        val importMessage = if (skipImport) {
            "SKIPPED (reusing persisted graph data)"
        } else {
            graph.labyrinthController.importTwCapture((capturePath ?: error("capture path missing")).toString())
        }
        if (skipImport) log("importTwCapture skipped -> $importMessage")
        else log("importTwCapture($capturePath) -> $importMessage")
        val afterImport = graph.labyrinthController.uiState.value
        log("after import: verdict=${afterImport.routeVerdict} verdictMessage=${afterImport.verdictMessage} checkpointEnterId=${afterImport.checkpointEnterId} selectedGuild=${afterImport.selectedGuildId} currentGuild=${afterImport.currentGuildId} currentDifficulty=${afterImport.currentDifficulty} opening=${afterImport.currentOpeningReadStatus} openingMessage=${afterImport.currentOpeningReadMessage} message=${afterImport.message} routeBlockIds=${afterImport.routeBlockIds.size}")
        val routeStore = graph.labyrinthRouteStore
        if (resumeCursor != null) {
            val persisted = routeStore.loadLatest(accountId)
                ?: error("TW_PROBE_RESUME_CURSOR requires a persisted route for account $accountId")
            check(resumeCursor in persisted.blockIds) {
                "TW_PROBE_RESUME_CURSOR=$resumeCursor is not on persisted route enterId=${persisted.enterId} nodes=${persisted.blockIds}"
            }
            val previousCursor = persisted.currentBlockId
            val synced = routeStore.syncAuthoritativeCurrentBlock(accountId, persisted.enterId, resumeCursor)
            check(synced) { "syncAuthoritativeCurrentBlock failed enterId=${persisted.enterId} cursor=$resumeCursor" }
            log("resume cursor synced enterId=${persisted.enterId} $previousCursor -> $resumeCursor")
        }
        val route = routeStore.loadLatest(accountId)
        val checkpoint = RoomLabyrinthRerollCheckpointStore(graph.database).load(accountId)
        log("route enterId=${route?.enterId} guild=${route?.guildId} difficulty=${route?.difficulty} nodes=${route?.nodes?.size} allNodes=${route?.allNodes?.size} currentBlockId=${route?.currentBlockId} nodeTypes=${route?.nodes?.map { it.blockType }} area3Boss=${route?.area3BossIds} area5Boss=${route?.area5BossIds} targetScore=${route?.targetScore}")
        log("checkpoint enterId=${checkpoint?.enterId} verdict=${checkpoint?.verdict} guild=${checkpoint?.guildId} difficulty=${checkpoint?.difficulty} attempt=${checkpoint?.attempt}")
        val gate = validateLabyrinthExecution(route, checkpoint, null)
        log("executionGate=$gate")
        route?.allNodes?.forEach { n ->
            log("  node area=${n.area} col=${n.column} row=${n.row} blockId=${n.blockId} type=${n.blockType} quest=${n.questId} last=${n.isAreaLastPoint} next=${n.nextBlockIds}")
        }

        // Optional probe-only roster seed: a fresh graph-data dir has no joinedCharacters, so the
        // battle team planner stops with "没有已获得的可用角色". TW_PROBE_SEED_ROSTER="1156:name,1001:name,..."
        // writes the live run's real joined characters (same enterId as the imported route) so the
        // session resumes the same run and the battle team planner sees the acquired roster.
        val seedRosterSpec = System.getenv("TW_PROBE_SEED_ROSTER")?.trim().orEmpty()
        if (seedRosterSpec.isNotEmpty()) {
            val seedEnterId = route?.enterId ?: 0L
            check(seedEnterId > 0) { "TW_PROBE_SEED_ROSTER requires an imported route with enterId>0 (route=$route)" }
            val seedCharacters = seedRosterSpec.split(',').mapNotNull { entry ->
                val separator = entry.indexOf(':')
                if (separator <= 0) return@mapNotNull null
                val id = entry.substring(0, separator).trim()
                val name = entry.substring(separator + 1).trim()
                if (id.isEmpty() || name.isEmpty()) null else id to name
            }
            check(seedCharacters.isNotEmpty()) { "TW_PROBE_SEED_ROSTER is malformed: $seedRosterSpec (expected id:name,id:name,...)" }
            val runStateStore = RoomLabyrinthRunStateStore(graph.database)
            val seedNow = System.currentTimeMillis()
            val fresh = runStateStore.startNew(accountId, seedNow)
            val seeded = runStateStore.recordPage(
                accountId = accountId,
                page = LabyrinthEntryPageState.NODE_SELECTION.name,
                characters = seedCharacters.mapIndexed { index, (id, name) ->
                    LabyrinthCharacterMatch(
                        slotId = "probe_seed_$index",
                        characterId = id,
                        displayName = name,
                        confidence = 1.0,
                        screenRect = EntryPixelRect(0, 0, LIVE_WIDTH, LIVE_HEIGHT),
                        trusted = true,
                    )
                },
                nowMillis = seedNow,
                replaceCharacters = true,
                expectedStartedAt = fresh.startedAt,
                openingRelicReceipt = LabyrinthOpeningRelicReceipt(seedEnterId, complete = true),
            )
            log("seeded probe roster enterId=$seedEnterId characters=${seeded.joinedCharacters.map { "${it.orderIndex}:${it.characterId}:${it.displayName}" }} openingReceipt=${seeded.openingRelicReceipt} page=${seeded.currentPage}")
        }

        // Evidence screenshot before any action.
        runCatching { val frame = device.capture(); writePng(frame.width, frame.height, frame.pixels, shotsDir.resolve("000_start_device.png")); log("saved 000_start_device.png") }
            .onFailure { log("start screenshot failed: ${it.message}") }

        log("starting recognition dryRun=false")
        withTimeout(30_000) { graph.startRecognition(dryRun = false).join() }
        val session = graph.labyrinthEntryRecognitionSession
        val started = session.state.value
        log("startRecognition done: running=${started.running} status=${started.status} dryRun=${started.dryRun} message=${started.message}")
        if (!started.running) {
            outcome = "start-failed"
            log("SESSION DID NOT START; graph log follows:\n" + graph.log.text().lines().takeLast(40).joinToString("\n"))
        } else {
            val deadline = System.currentTimeMillis() + timeoutMinutes * 60_000
            // Choice/reward pages are the evidence that matters and often appear after the first
            // 200 screenshots; they go to shots/key/ without the 200-shot cap.
            val keyShotPageNames = setOf(
                "RELIC_CHOICE", "EVENT_CHOICE", "EVENT_ANIMATION", "LINK_CHOICE", "ITEM_REWARD",
                "CHARACTER_JOINED", "SHOP", "SHOP_PURCHASE_CONFIRMATION", "SHOP_PURCHASE_COMPLETE",
                "BATTLE_RESULT", "TW_DEPART_REWARD",
            )
            val keyShotsDir = shotsDir.resolve("key").also(Files::createDirectories)
            var shotIndex = 0
            var keyShotIndex = 0
            fun savePreviewShot(tag: String, key: Boolean = false) {
                if (!key && shotIndex >= 200) return
                val frame = graph.preview.value ?: return
                val safeTag = tag.replace(Regex("[^A-Za-z0-9_]+"), "_").take(60)
                val file = if (key) keyShotsDir.resolve("%03d_%s.png".format(++keyShotIndex, safeTag))
                    else shotsDir.resolve("%03d_%s.png".format(++shotIndex, safeTag))
                runCatching {
                    writePng(frame.width, frame.height, frame.pixels, file)
                    log("shot saved: ${shotsDir.relativize(file).toString().replace('\\', '/')}")
                }.onFailure { log("shot failed: ${it.message}") }
            }
            monitorScope.launch {
                var lastKey: String? = null
                var lastDecile = -1L
                session.state.collect { s ->
                    val obs = s.lastResult?.observation
                    val page = obs?.state?.name
                    val rp = s.routeProgress
                    val key = "${s.status}|${s.running}|${s.paused}|$page|${s.actionCount}|${s.message}|${s.lastActionLabel}|${s.runSummary != null}|${rp?.complete}"
                    if (key != lastKey) {
                        lastKey = key
                        val conf = obs?.confidence?.let { "%.2f".format(it) }
                        log("[session] status=${s.status} running=${s.running} paused=${s.paused} page=$page conf=$conf reason=${obs?.reason} frames=${s.frameCount} actions=${s.actionCount} last=${s.lastActionLabel} msg=${s.message} route=${rp?.let { "area=${it.currentArea} visited=${it.visitedCount}/${it.routeNodeCount} next=${it.nextNodeLabel} complete=${it.complete}" }} summary=${s.runSummary?.toString()?.take(300)}")
                        if (page != null) savePreviewShot("${page}_a${s.actionCount}", key = page in keyShotPageNames)
                    } else if (s.frameCount / 10 != lastDecile) {
                        lastDecile = s.frameCount / 10
                        log("[frame] #${s.frameCount} page=$page conf=${obs?.confidence?.let { "%.2f".format(it) }} actions=${s.actionCount} msg=${s.message}")
                    }
                }
            }
            monitorScope.launch {
                while (isActive) {
                    delay(5_000)
                    val s = session.state.value
                    log("[heartbeat] running=${s.running} status=${s.status} page=${s.lastResult?.observation?.state?.name} frames=${s.frameCount} actions=${s.actionCount} last=${s.lastActionLabel} msg=${s.message} captures=${device.captures()} avgCapMs=${device.averageCaptureMillis()} previewTs=${graph.preview.value?.timestampMillis}")
                    if (!s.running) break
                    if (Files.exists(outDir.resolve("STOP"))) {
                        log("STOP control file found -> stopping session")
                        withTimeoutOrNull(20_000) { graph.stopAll("probe STOP file").join() }
                        break
                    }
                    if (System.currentTimeMillis() > deadline) {
                        log("timeout ${timeoutMinutes}min reached -> stopping session")
                        withTimeoutOrNull(20_000) { graph.stopAll("probe timeout").join() }
                        break
                    }
                }
            }
            val finished = withTimeoutOrNull((timeoutMinutes + 2) * 60_000) { session.state.first { !it.running } }
            if (finished == null) {
                log("wait for session end timed out -> forcing stopAll")
                withTimeoutOrNull(20_000) { graph.stopAll("probe hard timeout").join() }
            }
            monitorScope.cancel()
            val ended = session.state.value
            outcome = "ended:${ended.status}:${ended.message}"
            log("SESSION ENDED status=${ended.status} actions=${ended.actionCount} frames=${ended.frameCount} message=${ended.message}")
            log("runSummary=${ended.runSummary}")
            log("routeProgress=${ended.routeProgress}")
            log("graph log tail:\n" + graph.log.text().lines().takeLast(40).joinToString("\n"))
            savePreviewShot("final_preview")
            runCatching {
                val frame = device.capture()
                writePng(frame.width, frame.height, frame.pixels, shotsDir.resolve("final_device.png"))
                log("saved final_device.png")
            }.onFailure { log("final device capture failed: ${it.message}") }
        }
        device.logRealDevice("post-run")
    } catch (failure: Throwable) {
        outcome = "error:${failure::class.simpleName}:${failure.message}"
        log("PROBE ERROR: ${failure::class.simpleName}: ${failure.message}")
        failure.stackTrace.take(10).forEach { log("  at $it") }
        runCatching { log("graph log tail:\n" + graph.log.text().lines().takeLast(40).joinToString("\n")) }
    } finally {
        monitorScope.cancel()
        val shutdownStarted = System.nanoTime()
        val shutdownResult = runCatching { withTimeoutOrNull(20_000) { graph.shutdown() } }
        log("graph.shutdown=${shutdownResult.getOrNull() ?: "timeout-or-failed"} tookMs=${(System.nanoTime() - shutdownStarted) / 1_000_000} error=${shutdownResult.exceptionOrNull()?.message}")
        runCatching { device.close() }
        ResourcePacks.activeId = previousPack
        log("probe finished: $outcome")
    }
}

private fun writePng(width: Int, height: Int, pixels: IntArray, file: Path) {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    image.setRGB(0, 0, width, height, pixels, 0, width)
    ImageIO.write(image, "png", file.toFile())
}

private suspend fun streamGraphLog(graph: DesktopAppGraph, log: (String) -> Unit) {
    // Anchor on the last emitted line's content without repeats: a repeated line mutates repeats on
    // the tail entry, which used to break equality matching and replay the trailing history lines.
    var anchor: Triple<String, String, UserLogKind>? = null
    graph.log.lines.collect { lines ->
        val previous = anchor
        val anchorIndex = if (previous == null) -1 else lines.indexOfLast { line ->
            line.time == previous.first && line.text == previous.second && line.kind == previous.third
        }
        val startIndex = when {
            previous == null -> 0
            anchorIndex >= 0 -> anchorIndex + 1
            else -> maxOf(0, lines.size - 30)
        }
        for (i in startIndex until lines.size) {
            val line = lines[i]
            log("[graph:${line.kind.label}] ${line.text}${if (line.repeats > 1) " x${line.repeats}" else ""}")
            anchor = Triple(line.time, line.text, line.kind)
        }
        if (startIndex >= lines.size) anchor = lines.lastOrNull()?.let { Triple(it.time, it.text, it.kind) } ?: previous
    }
}

/**
 * Production-shaped DeviceService over real adb, reporting the real TW package.
 * All touches go to the real TW screen.
 */
private class TwAdbDevice(
    private val adbPath: String,
    private val serial: String,
    private val log: (String) -> Unit,
) : DeviceService {
    private data class AdbOutput(val exit: Int, val stdout: ByteArray, val stderr: String)

    private val mutableState = MutableStateFlow<DeviceConnectionState>(DeviceConnectionState.Disconnected)
    override val state: StateFlow<DeviceConnectionState> = mutableState
    @Volatile private var connected = false
    override val foregroundPackage: String? get() = if (connected) REAL_TW_PACKAGE else null
    private val captureMutex = Mutex()
    private val captureCount = AtomicLong()
    private val captureTotalMs = AtomicLong()
    private val captureMaxMs = AtomicLong()
    private var actionSeq = 0

    fun captures(): Long = captureCount.get()
    fun averageCaptureMillis(): Long = captureCount.get().let { if (it == 0L) 0L else captureTotalMs.get() / it }

    private suspend fun adb(vararg args: String, timeoutMs: Long = 15_000): AdbOutput = withContext(Dispatchers.IO) {
        val process = try {
            ProcessBuilder(listOf(adbPath, "-s", serial) + args).start()
        } catch (failure: Exception) {
            return@withContext AdbOutput(-2, ByteArray(0), "spawn failed: ${failure.message}")
        }
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val outThread = Thread({ runCatching { process.inputStream.use { it.copyTo(stdout) } } }, "tw-adb-out").apply { isDaemon = true; start() }
        val errThread = Thread({ runCatching { process.errorStream.use { it.copyTo(stderr) } } }, "tw-adb-err").apply { isDaemon = true; start() }
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            outThread.join(500)
            errThread.join(500)
            AdbOutput(-1, stdout.toByteArray(), "timeout after ${timeoutMs}ms: adb ${args.joinToString(" ")}")
        } else {
            outThread.join(2_000)
            errThread.join(2_000)
            AdbOutput(process.exitValue(), stdout.toByteArray(), stderr.toString(Charsets.UTF_8.name()).trim())
        }
    }

    private suspend fun adbText(vararg args: String, timeoutMs: Long = 15_000): String {
        val result = adb(*args, timeoutMs = timeoutMs)
        val out = result.stdout.toString(Charsets.UTF_8).trim().replace('\n', '|')
        return if (result.stderr.isNotBlank()) "exit=${result.exit} $out stderr=${result.stderr.replace('\n', '|')}" else "exit=${result.exit} $out"
    }

    /** Independent read-only look at the real screen state, for the external log. */
    suspend fun logRealDevice(tag: String) {
        val size = adbText("shell", "wm", "size")
        val window = adbText("shell", "dumpsys", "window")
        val focus = window.lineSequence().firstOrNull { "mCurrentFocus" in it }?.trim()
        val resumed = adbText("shell", "dumpsys", "activity", "activities")
            .lineSequence().firstOrNull { "mResumedActivity" in it || "topResumedActivity" in it }?.trim()
        val pid = adbText("shell", "pidof", REAL_TW_PACKAGE)
        log("[$tag real-device] wm=$size focus=$focus resumed=$resumed pid=$pid")
    }

    override suspend fun discover(): List<DeviceDescriptor> =
        listOf(DeviceDescriptor(serial, "TW live adb probe", "device", aliases = setOf(serial), bootId = "tw-live-probe-boot"))

    override suspend fun resolveDevice(serial: String): DeviceDescriptor =
        DeviceDescriptor(serial, "TW live adb probe", "device", aliases = setOf(serial), bootId = "tw-live-probe-boot")

    override suspend fun connect(serial: String, touchMode: TouchMode) {
        logRealDevice("connect")
        connected = true
        val identity = DeviceIdentity(
            deviceKey = "tw-live-adb-$serial", brand = "synthetic", model = "TW adb wrapper", release = "12", sdkInt = 31,
            supportedAbis = listOf("x86_64"), androidId = "", displayWidth = LIVE_WIDTH, displayHeight = LIVE_HEIGHT,
            packages = mapOf(REAL_TW_PACKAGE to InstalledPackage(REAL_TW_PACKAGE, "synthetic", 1L, "0".repeat(32), "synthetic")),
            capturedAtMillis = System.currentTimeMillis(),
        )
        val ready = DeviceReady(
            serial = serial, label = "TW live adb probe", width = LIVE_WIDTH, height = LIVE_HEIGHT,
            timing = listOf(CaptureTiming(CaptureMode.Raw, 400, 900)), selectedMode = CaptureMode.Raw,
            touchReady = true, awake = true, identity = identity,
        )
        mutableState.value = DeviceConnectionState.Ready(ready)
        log("TwAdbDevice connected serial=$serial package=$REAL_TW_PACKAGE")
    }

    override suspend fun disconnect() {
        connected = false
        mutableState.value = DeviceConnectionState.Disconnected
        log("TwAdbDevice disconnected")
    }

    override suspend fun capture(): DeviceFrame = captureMutex.withLock {
        check(connected) { "TwAdbDevice not connected" }
        val started = System.nanoTime()
        val result = adb("exec-out", "screencap", "-p", timeoutMs = 8_000)
        if (result.exit != 0) {
            val detail = "screencap failed exit=${result.exit} stderr=${result.stderr.take(200)}"
            log("capture ERROR: $detail")
            error(detail)
        }
        val png = result.stdout
        if (png.size < 8 || (png[0].toInt() and 0xFF) != 0x89) {
            val detail = "screencap output is not PNG (${png.size} bytes, head=${png.take(16).joinToString(" ") { "%02x".format(it) }})"
            log("capture ERROR: $detail")
            error(detail)
        }
        val image = ImageIO.read(ByteArrayInputStream(png))
        if (image == null) {
            log("capture ERROR: PNG decode failed (${png.size} bytes)")
            error("PNG decode failed (${png.size} bytes)")
        }
        if (image.width != LIVE_WIDTH || image.height != LIVE_HEIGHT) {
            val detail = "unexpected screen size ${image.width}x${image.height}; probe expects ${LIVE_WIDTH}x${LIVE_HEIGHT}"
            log("capture ERROR: $detail")
            error(detail)
        }
        val pixels = image.getRGB(0, 0, LIVE_WIDTH, LIVE_HEIGHT, null, 0, LIVE_WIDTH)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val count = captureCount.incrementAndGet()
        captureTotalMs.addAndGet(elapsedMs)
        captureMaxMs.updateAndGet { maxOf(it, elapsedMs) }
        if (count == 1L || count % 20L == 0L) {
            log("capture #$count ${image.width}x${image.height} pngBytes=${png.size} took=${elapsedMs}ms avg=${captureTotalMs.get() / count}ms max=${captureMaxMs.get()}ms")
        }
        DeviceFrame(LIVE_WIDTH, LIVE_HEIGHT, pixels, System.currentTimeMillis())
    }

    override suspend fun queryForeground(): String? = if (connected) REAL_TW_PACKAGE else null

    private fun rejection(expectedPackage: String): String? = when {
        !connected -> "设备未连接"
        expectedPackage != REAL_TW_PACKAGE -> "游戏不在前台（探针期望=$expectedPackage 实际=$REAL_TW_PACKAGE）"
        else -> null
    }

    override suspend fun tap(x: Float, y: Float, expectedPackage: String): TouchResult {
        rejection(expectedPackage)?.let { log("tap REJECTED x=$x y=$y reason=$it"); return TouchResult.Rejected(it) }
        val rx = x.roundToInt().toString()
        val ry = y.roundToInt().toString()
        val started = System.nanoTime()
        val out = adbText("shell", "input", "tap", rx, ry)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        log("ACTION#${++actionSeq} tap ($rx, $ry) expected=$expectedPackage -> $out (${elapsedMs}ms)")
        return TouchResult.Completed
    }

    override suspend fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMillis: Long, holdMillis: Long, expectedPackage: String): TouchResult {
        rejection(expectedPackage)?.let { log("swipe REJECTED ($fromX,$fromY)->($toX,$toY) reason=$it"); return TouchResult.Rejected(it) }
        val fx = fromX.roundToInt().toString()
        val fy = fromY.roundToInt().toString()
        val tx = toX.roundToInt().toString()
        val ty = toY.roundToInt().toString()
        val duration = durationMillis.coerceAtLeast(50L)
        val started = System.nanoTime()
        val first = adbText("shell", "input", "swipe", fx, fy, tx, ty, duration.toString())
        val hold = if (holdMillis > 0L) {
            adbText("shell", "input", "swipe", tx, ty, tx, ty, holdMillis.coerceAtLeast(50L).toString())
        } else ""
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        log("ACTION#${++actionSeq} swipe ($fx,$fy)->($tx,$ty) dur=${duration}ms hold=${holdMillis}ms expected=$expectedPackage -> $first${if (hold.isNotEmpty()) " | hold: $hold" else ""} (${elapsedMs}ms)")
        return TouchResult.Completed
    }

    override suspend fun back(expectedPackage: String): TouchResult {
        rejection(expectedPackage)?.let { log("back REJECTED reason=$it"); return TouchResult.Rejected(it) }
        val started = System.nanoTime()
        val out = adbText("shell", "input", "keyevent", "4")
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        log("ACTION#${++actionSeq} back -> $out (${elapsedMs}ms)")
        return TouchResult.Completed
    }

    override suspend fun home(): Boolean {
        log("home() called -> ignored (probe does not leave the game)")
        return true
    }

    override suspend fun launch(packageName: String): Boolean {
        log("launch($packageName) called -> ignored (game assumed on real screen)")
        return true
    }

    override suspend fun isPackageRunning(packageName: String): Boolean {
        log("isPackageRunning($packageName) called -> true (reported)")
        return true
    }

    override suspend fun forceStop(packageName: String): Boolean {
        log("forceStop($packageName) called -> refused, probe never force-stops the real game")
        return false
    }

    override suspend fun uiTree(): List<UiNode> = emptyList()

    override fun close() {
        connected = false
        mutableState.value = DeviceConnectionState.Disconnected
        log("TwAdbDevice closed")
    }
}
