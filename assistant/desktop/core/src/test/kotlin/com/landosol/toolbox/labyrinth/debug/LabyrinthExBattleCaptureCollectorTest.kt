package com.landosol.toolbox.labyrinth.debug

import com.landosol.toolbox.automation.AutomationAction
import com.landosol.toolbox.automation.AutomationSessionId
import com.landosol.toolbox.automation.ScreenPoint
import com.landosol.toolbox.automation.capture.CapturedFrame
import com.landosol.toolbox.labyrinth.LabyrinthCombatContext
import com.landosol.toolbox.labyrinth.LabyrinthCombatKind
import com.landosol.toolbox.labyrinth.LabyrinthEntryRecognitionSessionState
import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes
import com.landosol.toolbox.labyrinth.vision.LabyrinthAnchorScores
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryFrameResult
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageObservation
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import com.landosol.toolbox.protocol.labyrinth.LabyrinthMapNode
import com.landosol.toolbox.vision.NativeBitmap
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthExBattleCaptureCollectorTest {
    private val capturedAt = 1_700_000_000_000L

    @Test fun disabledCollectorNeverWrites() {
        val root = tempDirectory()
        try {
            val collector = LabyrinthExBattleCaptureCollector(
                rootDirectory = root,
                enabled = { false },
                clock = { capturedAt },
            )
            val result = frameResult()
            val frame = capturedFrame()
            collector.observeFrame(frame, result)
            val pending = collector.beginCapture(captureContext(result))
            assertNull(pending)
            collector.completeCapture(pending, executed = true)
            collector.close()
            assertTrue(filesUnder(root).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executedExActionWritesScreenshotAndRedactedMetadata() {
        val root = tempDirectory()
        try {
            val collector = LabyrinthExBattleCaptureCollector(
                rootDirectory = root,
                enabled = { true },
                clock = { capturedAt },
                appVersionName = { "test-version" },
                appVersionCode = { 42 },
            )
            val result = frameResult()
            val frame = capturedFrame()
            collector.observeFrame(frame, result)
            // The snapshot must survive the capture pipeline recycling its bitmap.
            frame.bitmap.recycle()
            val pending = collector.beginCapture(
                captureContext(result, label = "token=secretvalue"),
            )
            assertNotNull(pending)
            collector.completeCapture(pending, executed = true)
            collector.close()

            val files = filesUnder(root)
            assertEquals(2, files.size)
            val png = files.single { it.name.endsWith(".png") }
            val jsonFile = files.single { it.name.endsWith(".json") }
            assertEquals("run-abc", png.parentFile.name)
            assertEquals("000001_node_click_1700000000000.png", png.name)
            assertEquals("000001_node_click_1700000000000.json", jsonFile.name)
            val image = ImageIO.read(png)
            assertNotNull(image)
            assertEquals(4, image.width)
            assertEquals(3, image.height)

            val text = jsonFile.readText()
            assertFalse(text.contains("secretvalue"))
            val json = Json.parseToJsonElement(text).jsonObject
            assertEquals(1, json["schemaVersion"]!!.jsonPrimitive.int)
            assertEquals("test-version", json["appVersion"]!!.jsonPrimitive.content)
            assertEquals(42, json["appVersionCode"]!!.jsonPrimitive.int)
            assertEquals(png.name, json["imageFile"]!!.jsonPrimitive.content)
            val action = json["action"]!!.jsonObject
            assertEquals("NODE_CLICK", action["kind"]!!.jsonPrimitive.content)
            assertEquals("TAP", action["type"]!!.jsonPrimitive.content)
            assertEquals("token=<redacted>", action["label"]!!.jsonPrimitive.content)
            assertEquals(LabyrinthNodeTypes.EX_BATTLE, action["targetBlockType"]!!.jsonPrimitive.int)
            assertEquals("EX战斗", action["targetBlockTypeLabel"]!!.jsonPrimitive.content)
            val runContext = json["runContext"]!!.jsonObject
            assertEquals("run-abc", runContext["runId"]!!.jsonPrimitive.content)
            assertEquals(LabyrinthNodeTypes.EX_BATTLE, runContext["activeNodeType"]!!.jsonPrimitive.int)
            assertEquals("EX战斗", runContext["activeNodeTypeLabel"]!!.jsonPrimitive.content)
            val frameJson = json["frame"]!!.jsonObject
            assertEquals("NODE_SELECTION", frameJson["page"]!!.jsonPrimitive.content)
            assertEquals(4, frameJson["imageWidth"]!!.jsonPrimitive.int)
            assertEquals(3, frameJson["imageHeight"]!!.jsonPrimitive.int)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun notExecutedActionDoesNotWrite() {
        val root = tempDirectory()
        try {
            val collector = LabyrinthExBattleCaptureCollector(
                rootDirectory = root,
                enabled = { true },
                clock = { capturedAt },
            )
            val result = frameResult()
            collector.observeFrame(capturedFrame(), result)
            val pending = collector.beginCapture(captureContext(result))
            assertNotNull(pending)
            collector.completeCapture(pending, executed = false)
            collector.close()
            assertTrue(filesUnder(root).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun missingFrameStillWritesMetadataWithoutImageFile() {
        val root = tempDirectory()
        try {
            val collector = LabyrinthExBattleCaptureCollector(
                rootDirectory = root,
                enabled = { true },
                clock = { capturedAt },
            )
            val pending = collector.beginCapture(captureContext(frameResult()))
            assertNotNull(pending)
            collector.completeCapture(pending, executed = true)
            collector.close()
            val files = filesUnder(root)
            assertEquals(1, files.size)
            val json = Json.parseToJsonElement(files.single().readText()).jsonObject
            assertFalse(json.containsKey("imageFile"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun tempDirectory(): File = Files.createTempDirectory("labyrinth-ex-capture-test").toFile()

    private fun filesUnder(root: File): List<File> =
        if (!root.exists()) emptyList()
        else root.walkTopDown().filter(File::isFile).toList()

    private fun capturedFrame(): CapturedFrame = CapturedFrame(
        bitmap = NativeBitmap.create(
            IntArray(4 * 3) { index -> 0xFF000000.toInt() or (index * 17) },
            4,
            3,
        ),
        timestampMillis = 1_234L,
        frameSequence = 9L,
    )

    private fun frameResult(): LabyrinthEntryFrameResult = LabyrinthEntryFrameResult(
        observation = LabyrinthEntryPageObservation(
            state = LabyrinthEntryPageState.NODE_SELECTION,
            confidence = 0.92,
            stateScores = mapOf(LabyrinthEntryPageState.NODE_SELECTION to 0.92),
            anchorScores = LabyrinthAnchorScores(emptyMap()),
            reason = "test-frame",
        ),
        matchedFeatures = listOf("node_ex"),
        elapsedMillis = 12L,
        frameWidth = 4,
        frameHeight = 3,
    )

    private fun captureContext(
        result: LabyrinthEntryFrameResult,
        label: String = "点击节点 EX战斗#10101",
    ): LabyrinthExBattleCaptureContext = LabyrinthExBattleCaptureContext(
        sessionId = 7L,
        runId = "run-abc",
        accountId = 123L,
        runStartedAt = 900L,
        activeNodeType = LabyrinthNodeTypes.EX_BATTLE,
        activeNodeArea = 2,
        currentNode = LabyrinthMapNode(
            area = 2,
            column = 1,
            row = 1,
            blockId = 10101L,
            blockType = LabyrinthNodeTypes.EX_BATTLE,
            questId = null,
            nextBlockIds = emptyList(),
            isAreaLastPoint = false,
        ),
        pendingTransition = null,
        combatContext = LabyrinthCombatContext(LabyrinthCombatKind.EX),
        exStrategy = null,
        exStrategyBlockId = null,
        exFallbackApproved = false,
        route = null,
        state = LabyrinthEntryRecognitionSessionState(
            dryRun = false,
            sessionId = AutomationSessionId(7L),
            runId = "run-abc",
        ),
        result = result,
        action = AutomationAction.Tap(ScreenPoint(100f, 200f)),
        actionKind = "NODE_CLICK",
        actionLabel = label,
        targetBlockType = LabyrinthNodeTypes.EX_BATTLE,
    )
}
