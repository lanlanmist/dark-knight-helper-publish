package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.labyrinth.vision.EntryAnchorId
import com.landosol.toolbox.labyrinth.vision.EntryAnchorMatch
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthAnchorScores
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryFrameProcessor
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryFrameResult
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageObservation
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryTemplateLoader
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryTemplateSet
import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes as Node
import com.landosol.toolbox.protocol.labyrinth.LabyrinthMapNode
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Drives the real session (`LabyrinthEntryRecognitionSession`) with tw-sonet captures, so the
 * Taiwan entry flow is exercised through session dispatch, not only the planner: every planner
 * action must be executed by the session and the opening receipt must hand over cleanly to the
 * node selection page. The fixture runs without a guild route or icon matcher, so it covers the
 * identity-less fallback; guild-driven identity selection is covered by the wired planner tests.
 */
class TwEntrySessionFlowTest {
    private val repoRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(8)
        .firstOrNull { File(it, "docs/captures/2026-12-25").isDirectory }
        ?: File(".").canonicalFile
    private val captureDir = File(repoRoot, "docs/captures/2026-12-25")
    private val d6CaptureDir = File(repoRoot, "docs/captures/2026-12-26")
    private val coreDir = File(repoRoot, "desktop/desktop/core")
        .takeIf { File(it, "src/main/resources/assets/resource-packs/tw-sonet").isDirectory }
        ?: File(".").canonicalFile

    @Test
    fun `taiwan entry flow through session executes every action and hands over at node selection`() = runBlocking {
        assumeTrue("taiwan captures are missing", captureDir.isDirectory)
        val templates = loadTemplates()
        val fixture = Batch2SessionFixture(
            actionPlannerFactory = {
                LabyrinthEntryActionPlanner(
                    LabyrinthEntryActionPlannerConfig(
                        stableFrames = 1,
                        pageActionIntervalMillis = 1_200L,
                        titleTapIntervalMillis = 3_000L,
                        dawnRealmActionIntervalMillis = 3_000L,
                        entryRedundancyActionIntervalMillis = 1_200L,
                        openingRosterScrollIntervalMillis = 900L,
                        characterSelectionClickIntervalMillis = 2_000L,
                    ),
                )
            },
        )
        try {
            fixture.start()
            fixture.set("entryPhaseComplete", false)
            var now = 0L
            suspend fun feedAndExpect(name: String, expectedLabel: String) {
                val frame = processFresh(name, templates)
                now += 3_000L
                val before = fixture.calls.get()
                fixture.feed(frame, at = now)
                fixture.awaitActions()
                assertEquals("$name action count", before + 1, fixture.calls.get())
                assertEquals(name, expectedLabel, fixture.session.state.value.lastActionLabel)
            }

            feedAndExpect("00_home.png", "打开冒险")
            feedAndExpect("01_adventure.png", "打开黎明界迷宫")
            feedAndExpect("02_labyrinth_lobby.png", "点击出发")
            // 2026-12-26 起台服测试统一难度 7：公会选择 285 / 出发确认 334 为实机 D7 帧。
            feedAndExpect("285_after_change.png", "选择台服公会「美食殿堂」并进入出发确认")
            feedAndExpect("334_confirm.png", "确认台服难度 7 出发（消耗 1 张迷宫通行证）")
            feedAndExpect("25_after_depart_7s.png", "关闭台服出发奖励界面")
            feedAndExpect("49_role_select.png", "选择初始角色1/3（available_row_1_1）")
            feedAndExpect("50_role_3picked.png", "邀请三个初始角色")
            feedAndExpect("51_after_invite.png", "关闭角色加入结果")

            // No route is configured, so the session finishes at the map after the planner's
            // Complete instead of handing off to route execution.
            val map = processFresh("55_map_area1.png", templates)
            now += 3_000L
            fixture.feed(map, at = now)
            withTimeout(3_000L) {
                while (fixture.session.state.value.running) delay(10L)
            }
            assertFalse(fixture.session.state.value.running)
            assertEquals("关闭角色加入结果", fixture.session.state.value.lastActionLabel)
            assertTrue(
                "message=${fixture.session.state.value.message}",
                fixture.session.state.value.message.orEmpty().contains("已完成随机三角色开局并进入节点选择"),
            )
        } finally {
            fixture.awaitActions()
            fixture.close()
        }
    }

    @Test
    fun `taiwan fresh departure stops instead of handing off a stale route`() = runBlocking {
        val startNode = LabyrinthMapNode(1, 1, 1, 10101L, Node.START, null, listOf(10201L), false)
        val battleNode = LabyrinthMapNode(1, 2, 1, 10201L, Node.NORMAL_BATTLE, null, emptyList(), true)
        val route = LabyrinthRouteJson(
            enterId = 110, guildId = 2, difficulty = 7, attempt = 1, rerollUntilFound = false,
            perfectStart = false, thirdBlockChoice = "", area3BossIds = emptyList(), area5BossIds = emptyList(),
            nodes = listOf(startNode, battleNode).map { it.toLabyrinthNodeJson() },
            allNodes = listOf(startNode, battleNode).map { it.toLabyrinthNodeJson() },
        )
        val fixture = Batch2SessionFixture(
            route = route,
            actionPlannerFactory = {
                LabyrinthEntryActionPlanner(
                    LabyrinthEntryActionPlannerConfig(
                        stableFrames = 1,
                        pageActionIntervalMillis = 1L,
                        titleTapIntervalMillis = 1L,
                        dawnRealmActionIntervalMillis = 1L,
                        midRunNodeSelectionStableFrames = 2,
                    ),
                )
            },
        )
        fun frame(
            state: LabyrinthEntryPageState,
            anchors: Map<String, EntryAnchorMatch> = emptyMap(),
            extraScores: Map<String, Double> = emptyMap(),
        ) = LabyrinthEntryFrameResult(
            observation = LabyrinthEntryPageObservation(
                state = state,
                confidence = 0.95,
                stateScores = mapOf(state to 0.95),
                anchorScores = LabyrinthAnchorScores(anchors.mapValues { it.value.score } + extraScores),
            ),
            matchedFeatures = emptyList(),
            elapsedMillis = 1,
            anchorMatches = anchors,
            frameWidth = 1920,
            frameHeight = 1080,
        )
        try {
            fixture.start()
            fixture.set("entryPhaseComplete", false)
            var now = 0L
            suspend fun feedAndExpect(result: LabyrinthEntryFrameResult, expectedLabel: String) {
                val before = fixture.calls.get()
                now += 3_000L
                fixture.feed(result, at = now)
                fixture.awaitActions()
                assertEquals("$expectedLabel action count", before + 1, fixture.calls.get())
                assertEquals(expectedLabel, fixture.session.state.value.lastActionLabel)
            }

            // Route guild 2 must drive the dawnstar dock instead of the gourmet default.
            val dawnstarSelect = EntryAnchorMatch(0.98, EntryPixelRect(690, 772, 274, 142))
            feedAndExpect(
                frame(
                    LabyrinthEntryPageState.TW_GUILD_SELECTION,
                    anchors = mapOf(EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR to dawnstarSelect),
                    extraScores = mapOf(
                        EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN to 1.0,
                        EntryAnchorId.TW_GUILD_DIFFICULTY_SIX to 0.099,
                        EntryAnchorId.TW_GUILD_DIFFICULTY_NINE to 0.163,
                        EntryAnchorId.TW_GUILD_DAWNSTAR_NAME to 0.97,
                        EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR to 0.98,
                    ),
                ),
                "选择台服公会「破曉之星」并进入出发确认",
            )
            val departGo = EntryAnchorMatch(0.99, EntryPixelRect(1199, 902, 422, 98))
            feedAndExpect(
                frame(
                    LabyrinthEntryPageState.TW_DEPART_CONFIRMATION,
                    anchors = mapOf(EntryAnchorId.TW_DEPART_GO to departGo),
                    extraScores = mapOf(
                        EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN to 1.0,
                        EntryAnchorId.TW_DEPART_DIFFICULTY_SIX to 0.2,
                        EntryAnchorId.TW_DEPART_DIFFICULTY_NINE to 0.2,
                        EntryAnchorId.TW_DEPART_GO to 1.0,
                    ),
                ),
                "确认台服难度 7 出发（消耗 1 张迷宫通行证）",
            )

            // A fresh departure creates a new enter_id/map server-side, so the saved route (enter
            // 110) belongs to a previous run: the session must stop instead of handing it off.
            val mapFrame = frame(LabyrinthEntryPageState.NODE_SELECTION)
            repeat(4) {
                if (fixture.session.state.value.sessionId == null) return@repeat
                now += 3_000L
                fixture.feed(mapFrame, at = now)
                fixture.awaitActions()
                delay(20L)
            }
            withTimeout(5_000L) {
                while (fixture.session.state.value.running) delay(10L)
            }
            assertFalse(fixture.session.state.value.running)
            assertFalse(fixture.get("entryPhaseComplete") as Boolean)
            val message = fixture.session.state.value.message.orEmpty()
            assertTrue("message=$message", message.contains("进入台服出发") || message.contains("台服出发"))
            assertTrue("message=$message", message.contains("Enter ID 尾号 110"))
            assertTrue("message=$message", message.contains("导入新局"))
        } finally {
            fixture.awaitActions()
            fixture.close()
        }
    }

    private fun processFresh(name: String, templates: LabyrinthEntryTemplateSet): LabyrinthEntryFrameResult {
        val file = File(captureDir, name).takeIf(File::isFile) ?: File(d6CaptureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return LabyrinthEntryFrameProcessor(
            templates = templates,
            nodeScanRequested = { false },
        ).process(readImage(file))
    }

    private fun loadTemplates(): LabyrinthEntryTemplateSet {
        val assets = File(coreDir, "src/main/resources/assets/resource-packs/tw-sonet")
        val all = LabyrinthEntryTemplateLoader.TEMPLATE_PATHS + LabyrinthEntryTemplateLoader.OPTIONAL_TEMPLATE_PATHS
        val values = all.mapNotNull { (id, path) ->
            val relative = path.removePrefix("resource-packs/").substringAfter('/')
            val file = File(assets, relative)
            if (file.isFile) id to readImage(file) else null
        }.toMap()
        return LabyrinthEntryTemplateSet(values)
    }

    private fun readImage(file: File): PixelImage {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val image = requireNotNull(imageIo.getMethod("read", File::class.java).invoke(null, file)) {
            "Cannot decode ${file.name}"
        }
        val width = image.javaClass.getMethod("getWidth").invoke(image) as Int
        val height = image.javaClass.getMethod("getHeight").invoke(image) as Int
        val pixels = IntArray(width * height)
        image.javaClass.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).invoke(image, 0, 0, width, height, pixels, 0, width)
        return PixelImage(width, height, pixels)
    }
}
