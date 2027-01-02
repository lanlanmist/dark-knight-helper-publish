package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.core.AppContext
import com.landosol.toolbox.data.local.AccountEntity
import com.landosol.toolbox.data.local.AppDatabase
import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.protocol.bilibili.GameServer
import com.landosol.toolbox.protocol.labyrinth.ClearedDifficulty
import com.landosol.toolbox.protocol.labyrinth.LabyrinthMapNode
import com.landosol.toolbox.protocol.labyrinth.LabyrinthOpeningRelicState
import com.landosol.toolbox.protocol.labyrinth.LabyrinthRoute
import com.landosol.toolbox.protocol.labyrinth.LabyrinthTop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class TwLabyrinthCaptureImportTest {
    private val targetPolicy = LabyrinthRoutePolicy(
        evaluationMode = LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP,
        perfectStart = true,
        thirdBlockChoice = LabyrinthThirdBlockChoice.EITHER,
        area3BossIds = setOf(303306),
        area5BossIds = setOf(319401),
    )

    private val easyOnlyPolicy = LabyrinthRoutePolicy(
        evaluationMode = LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP,
        perfectStart = true,
        thirdBlockChoice = LabyrinthThirdBlockChoice.EITHER,
    )

    @Test
    fun `tw capture fixtures parse enter map and top metadata`() {
        val enter = TwLabyrinthCaptureParser.parse(fixtureFile("tw_labyrinth_enter_103.json"))
        assertEquals(103L, enter.enterId)
        assertEquals(76, enter.map.size)
        assertEquals(listOf("tw_labyrinth_enter_103.json"), enter.sources)
        assertNull(enter.topGuildId)
        assertNull(enter.topDifficulty)
        assertNull(enter.enhanceNodeIds)
        assertNull(enter.currentBlockId)
        assertTrue(enter.clearedDifficulties.isEmpty())
        assertEquals(
            setOf(10601L, 20701L, 30701L, 40801L, 50801L),
            enter.map.filter { it.isAreaLastPoint }.mapTo(mutableSetOf()) { it.blockId },
        )
        assertEquals(
            mapOf(30701L to 770332701, 50801L to 770533001),
            enter.map.mapNotNull { node -> node.questId?.let { node.blockId to it } }.toMap(),
        )
        val area3Boss = enter.map.single { it.blockId == 30701L }
        assertEquals(3, area3Boss.area)
        assertEquals(LabyrinthRoutePolicy.BOSS_BLOCK_TYPE, area3Boss.blockType)
        assertEquals(listOf(40101L), area3Boss.nextBlockIds)
        assertEquals(emptyList<Long>(), enter.map.single { it.blockId == 50801L }.nextBlockIds)
        assertEquals(
            mapOf(1 to 13, 2 to 16, 3 to 15, 4 to 16, 5 to 16),
            enter.map.groupingBy { it.area }.eachCount(),
        )

        val top = fixtureFile("tw_labyrinth_top_7.json")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(top) }, "缺少 enter_id")

        val merged = TwLabyrinthCaptureParser.parse(fixtureDir())
        assertEquals(103L, merged.enterId)
        assertEquals(76, merged.map.size)
        assertEquals(1, merged.topGuildId)
        assertEquals(7, merged.topDifficulty)
        assertEquals((1..64).toSet(), merged.enhanceNodeIds)
        assertEquals(
            listOf(
                ClearedDifficulty(1, 8), ClearedDifficulty(2, 7), ClearedDifficulty(3, 7),
                ClearedDifficulty(4, 7), ClearedDifficulty(5, 7), ClearedDifficulty(6, 5),
                ClearedDifficulty(7, 5), ClearedDifficulty(8, 7), ClearedDifficulty(9, 5),
                ClearedDifficulty(10, 7), ClearedDifficulty(14, 6),
            ),
            merged.clearedDifficulties,
        )
        assertEquals(
            setOf("tw_labyrinth_enter_103.json", "tw_labyrinth_top_7.json"),
            merged.sources.toSet(),
        )
    }

    @Test
    fun `parser reads nested snapshots infers area last points and honours explicit flags`() {
        val dir = Files.createTempDirectory("tw-capture-nested-")
        val file = writeJson(
            dir,
            "combined.json",
            """
            {
              "wrapper": {
                "enter": {
                  "enter_id": 42,
                  "block_id": 202,
                  "map_list": [
                    {"block_id": 101, "area": 1, "column": 1, "row": 1, "block_type": 1, "next_block_id_list": [102]},
                    {"block_id": 102, "area": 1, "column": 2, "row": 1, "block_type": 2, "is_area_last_point": false},
                    {"block_id": 201, "area": 2, "column": 1, "row": 1, "block_type": 1, "next_block_id_list": []}
                  ]
                },
                "top": {
                  "guild_id": 3,
                  "difficulty": 4,
                  "labyrinth_enhance_node_list": [1, 2],
                  "guild_cleared_difficulty_list": [{"guild_id": 3, "difficulty": 4}]
                }
              }
            }
            """.trimIndent(),
        )

        val capture = TwLabyrinthCaptureParser.parse(file)
        assertEquals(42L, capture.enterId)
        assertEquals(202L, capture.currentBlockId)
        assertEquals(3, capture.topGuildId)
        assertEquals(4, capture.topDifficulty)
        assertEquals(setOf(1, 2), capture.enhanceNodeIds)
        assertEquals(listOf(ClearedDifficulty(3, 4)), capture.clearedDifficulties)
        assertEquals(listOf(101L, 102L, 201L), capture.map.map { it.blockId })
        assertEquals(listOf(false, false, true), capture.map.map { it.isAreaLastPoint })
    }

    @Test
    fun `parser directory prefers newer files and reports actionable errors`() {
        val dir = Files.createTempDirectory("tw-capture-order-")
        writeJson(dir, "a.json", """{"enter_id": 100, "map_list": [${nodeJson(101, 1)}]}""", mtime = 1_000L)
        writeJson(dir, "z.json", """{"enter_id": 150, "map_list": [${nodeJson(151, 1)}]}""", mtime = 1_500L)
        writeJson(dir, "b.json", """{"enter_id": 200, "map_list": [${nodeJson(201, 1)}]}""", mtime = 2_000L)
        writeJson(dir, "broken.json", "{ not json")
        assertEquals(200L, TwLabyrinthCaptureParser.parse(dir).enterId)
        assertEquals(listOf(201L), TwLabyrinthCaptureParser.parse(dir).map.map { it.blockId })

        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(dir.resolve("missing.json")) }, "抓包路径不存在")
        val emptyDir = Files.createTempDirectory("tw-capture-empty-")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(emptyDir) }, "目录中没有 JSON 抓包文件")
        val invalidOnly = Files.createTempDirectory("tw-capture-invalid-")
        writeJson(invalidOnly, "other.json", """{"data_headers": {"result_code": 1}}""")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(invalidOnly) }, "未在所选路径中找到黎明界抓包数据")
        val noEnterId = Files.createTempDirectory("tw-capture-no-enter-")
        writeJson(noEnterId, "enter.json", """{"map_list": [${nodeJson(101, 1)}]}""")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(noEnterId) }, "缺少 enter_id")
        val noMap = Files.createTempDirectory("tw-capture-no-map-")
        writeJson(noMap, "enter.json", """{"enter_id": 9}""")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(noMap) }, "缺少 map_list")
        val emptyMap = Files.createTempDirectory("tw-capture-empty-map-")
        writeJson(emptyMap, "enter.json", """{"enter_id": 9, "map_list": []}""")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(emptyMap) }, "map_list 为空")
        val duplicate = Files.createTempDirectory("tw-capture-dup-")
        writeJson(duplicate, "enter.json", """{"enter_id": 9, "map_list": [${nodeJson(101, 1)}, ${nodeJson(101, 2)}]}""")
        assertFailsWithMessage({ TwLabyrinthCaptureParser.parse(duplicate) }, "重复的 block_id")
    }

    @Test
    fun `boss catalog maps tw quest ids across difficulty 1 to 10`() {
        assertEquals(303306, LabyrinthBossCatalog.unitIdForQuest(3, 770332701))
        assertEquals(319401, LabyrinthBossCatalog.unitIdForQuest(5, 770533001))
        assertEquals(301206, LabyrinthBossCatalog.unitIdForQuest(3, 770330101))
        assertEquals(306604, LabyrinthBossCatalog.unitIdForQuest(3, 770304501))
        assertEquals(319401, LabyrinthBossCatalog.unitIdForQuest(5, 770504501))
        assertEquals(319401, LabyrinthBossCatalog.unitIdForQuest(5, 770534501))

        assertNull(LabyrinthBossCatalog.unitIdForQuest(3, 770300001))
        assertNull(LabyrinthBossCatalog.unitIdForQuest(3, 770304601))
        assertNull(LabyrinthBossCatalog.unitIdForQuest(5, 770504601))
        assertNull(LabyrinthBossCatalog.unitIdForQuest(4, 770332701))
        assertNull(LabyrinthBossCatalog.unitIdForQuest(3, null))
    }

    @Test
    fun `difficulty cap follows active resource pack`() {
        val previous = ResourcePacks.activeId
        try {
            ResourcePacks.activeId = ResourcePacks.TW_SONET
            assertEquals(10, LabyrinthRerollOptions.maxDifficulty)
            assertEquals(9, LabyrinthRerollOptions.maxUnlockedDifficulty(listOf(ClearedDifficulty(1, 8))))
            assertEquals(10, LabyrinthRerollOptions.maxUnlockedDifficulty(listOf(ClearedDifficulty(1, 9))))
            assertEquals(10, LabyrinthRerollOptions.maxUnlockedDifficulty(listOf(ClearedDifficulty(1, 10))))
            assertEquals(1, LabyrinthRerollOptions.maxUnlockedDifficulty(emptyList()))

            ResourcePacks.activeId = ResourcePacks.CN_BILIBILI
            assertEquals(5, LabyrinthRerollOptions.maxDifficulty)
            assertEquals(5, LabyrinthRerollOptions.maxUnlockedDifficulty(listOf(ClearedDifficulty(2, 5))))
            assertEquals(4, LabyrinthRerollOptions.maxUnlockedDifficulty(listOf(ClearedDifficulty(2, 3))))
        } finally {
            ResourcePacks.activeId = previous
        }
    }

    @Test
    fun `importer evaluates real tw capture against target and easy only policies`() {
        val dir = fixtureDir()
        val importer = TwLabyrinthCaptureImporter()

        val target = importer.evaluate(dir, targetPolicy, guildId = 2, difficulty = 7)
        assertTrue("expected Target but was $target", target is TwLabyrinthCaptureEvaluation.Target)
        val found = target as TwLabyrinthCaptureEvaluation.Target
        assertEquals(103L, found.route.enterId)
        assertEquals(2, found.guildId)
        assertEquals(7, found.difficulty)
        assertEquals(setOf(1, 2, 3, 4, 5), found.route.nodes.mapTo(mutableSetOf()) { it.area })
        assertEquals(LabyrinthOpeningRelicState(2, (1..64).toSet()), found.route.openingRelics)
        val mapIds = found.capture.map.mapTo(mutableSetOf()) { it.blockId }
        assertTrue(found.route.blockIds.all(mapIds::contains))
        assertTrue(found.message.contains("103"))

        val fallback = importer.evaluate(dir, targetPolicy, guildId = 0, difficulty = 0)
        assertTrue("expected Target with top fallback but was $fallback", fallback is TwLabyrinthCaptureEvaluation.Target)
        fallback as TwLabyrinthCaptureEvaluation.Target
        assertEquals(1, fallback.guildId)
        assertEquals(7, fallback.difficulty)
        assertEquals(1, fallback.route.openingRelics?.guildId)

        val easyOnly = importer.evaluate(dir, easyOnlyPolicy, guildId = 2, difficulty = 7)
        assertTrue("expected NotTarget but was $easyOnly", easyOnly is TwLabyrinthCaptureEvaluation.NotTarget)

        val badGuild = importer.evaluate(dir, targetPolicy, guildId = 99, difficulty = 7)
        assertTrue(badGuild is TwLabyrinthCaptureEvaluation.Invalid)
        assertTrue((badGuild as TwLabyrinthCaptureEvaluation.Invalid).message.contains("公会 99"))

        val badDifficulty = importer.evaluate(dir, targetPolicy, guildId = 2, difficulty = 11)
        assertTrue(badDifficulty is TwLabyrinthCaptureEvaluation.Invalid)
        assertTrue((badDifficulty as TwLabyrinthCaptureEvaluation.Invalid).message.contains("超出范围"))

        val bare = TwLabyrinthCaptureParser.parse(fixtureFile("tw_labyrinth_enter_103.json"))
        val missingConfig = importer.evaluate(bare, targetPolicy, guildId = 0, difficulty = 0)
        assertTrue(missingConfig is TwLabyrinthCaptureEvaluation.Invalid)
        assertTrue((missingConfig as TwLabyrinthCaptureEvaluation.Invalid).message.contains("缺少公会信息"))

        val missingPath = importer.evaluate(dir.resolve("nope.json"), targetPolicy, guildId = 2, difficulty = 7)
        assertTrue(missingPath is TwLabyrinthCaptureEvaluation.Invalid)
    }

    @Test
    fun `import prefers the capture guild over the page default and falls back when absent`() {
        val importer = TwLabyrinthCaptureImporter()
        val preferred = importer.evaluate(fixtureDir(), targetPolicy, guildId = 2, difficulty = 7, preferCaptureGuild = true)
        assertTrue("expected Target but was $preferred", preferred is TwLabyrinthCaptureEvaluation.Target)
        preferred as TwLabyrinthCaptureEvaluation.Target
        assertEquals(1, preferred.guildId)
        assertEquals(1, preferred.route.openingRelics?.guildId)

        val bare = TwLabyrinthCaptureParser.parse(fixtureFile("tw_labyrinth_enter_103.json"))
        val fallback = importer.evaluate(bare, targetPolicy, guildId = 2, difficulty = 7, preferCaptureGuild = true)
        assertTrue("expected Target but was $fallback", fallback is TwLabyrinthCaptureEvaluation.Target)
        assertEquals(2, (fallback as TwLabyrinthCaptureEvaluation.Target).guildId)

        val pageFirst = importer.evaluate(fixtureDir(), targetPolicy, guildId = 2, difficulty = 7)
        assertTrue("expected Target but was $pageFirst", pageFirst is TwLabyrinthCaptureEvaluation.Target)
        assertEquals(2, (pageFirst as TwLabyrinthCaptureEvaluation.Target).guildId)
    }

    @Test
    fun `target import persists route and checkpoint that pass the execution gate`() = runBlocking {
        val dir = Files.createTempDirectory("tw-import-db-").toFile()
        val db = AppDatabase.create(AppContext(dir))
        try {
            val accountId = seedAccount(db, "tw-import-target")
            val routeStore = RoomLabyrinthRouteStore(db)
            val checkpointStore = RoomLabyrinthRerollCheckpointStore(db)
            val importer = TwLabyrinthCaptureImporter()
            val evaluation = importer.evaluate(fixtureDir(), targetPolicy, guildId = 2, difficulty = 7)
            assertTrue(evaluation is TwLabyrinthCaptureEvaluation.Target)

            val receipt = persistTwLabyrinthCaptureEvaluation(
                accountId = accountId,
                evaluation = evaluation,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                now = 1_234L,
            )
            assertNotNull(receipt)
            receipt!!
            assertEquals(LabyrinthRouteVerdict.TARGET, receipt.verdict)
            assertEquals(103L, receipt.enterId)
            assertEquals(2, receipt.guildId)
            assertEquals(7, receipt.difficulty)
            assertEquals((evaluation as TwLabyrinthCaptureEvaluation.Target).route.blockIds, receipt.routeBlockIds)
            assertEquals(11, receipt.clearedDifficulties.size)
            assertTrue(receipt.message.contains("103"))

            val route = routeStore.loadLatest(accountId)
            assertNotNull(route)
            route!!
            assertEquals(103L, route.enterId)
            assertEquals(2, route.guildId)
            assertEquals(7, route.difficulty)
            assertEquals(0, route.attempt)
            assertEquals(76, route.allNodes.size)
            assertEquals(receipt.routeBlockIds, route.nodes.map { it.blockId })
            assertEquals(LabyrinthOpeningRelicState(2, (1..64).toSet()), route.openingRelics)
            assertEquals(LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP.name, route.routeEvaluationMode)
            assertEquals(listOf(303306), route.area3BossIds)
            assertEquals(listOf(319401), route.area5BossIds)
            assertNull(route.currentBlockId)

            val checkpoint = checkpointStore.load(accountId)
            assertNotNull(checkpoint)
            checkpoint!!
            assertEquals(LabyrinthRouteVerdict.TARGET, checkpoint.verdict)
            assertEquals(103L, checkpoint.enterId)
            assertEquals(2, checkpoint.guildId)
            assertEquals(7, checkpoint.difficulty)
            assertEquals(0, checkpoint.attempt)
            assertEquals(1_234L, checkpoint.updatedAt)
            assertEquals(receipt.message, checkpoint.message)

            assertTrue(validateLabyrinthExecution(route, checkpoint, top = null) is LabyrinthExecutionGateResult.Allowed)
            val matchingTop = LabyrinthTop(
                enterId = 103L,
                guildId = 2,
                difficulty = 7,
                clearedDifficulties = emptyList(),
            )
            assertTrue(validateLabyrinthExecution(route, checkpoint, matchingTop) is LabyrinthExecutionGateResult.Allowed)
            val mismatchedTop = matchingTop.copy(guildId = 1)
            assertTrue(validateLabyrinthExecution(route, checkpoint, mismatchedTop) is LabyrinthExecutionGateResult.Blocked)
            val invalidated = checkpoint.copy(
                verdict = LabyrinthRouteVerdict.PENDING_VERIFICATION,
                message = "已保存路线（Enter ID 尾号 3103）属于旧开局并作废",
            )
            val blocked = validateLabyrinthExecution(route, invalidated, top = null)
            assertTrue(blocked is LabyrinthExecutionGateResult.Blocked)
            val blockedMessage = (blocked as LabyrinthExecutionGateResult.Blocked).message
            assertTrue(blockedMessage.contains("路线检查点仍待联网验证"))
            assertTrue(blockedMessage.contains("属于旧开局并作废"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `non target and invalid imports update checkpoint without replacing routes`() = runBlocking {
        val dir = Files.createTempDirectory("tw-import-gate-").toFile()
        val db = AppDatabase.create(AppContext(dir))
        try {
            val notTargetAccount = seedAccount(db, "tw-import-not-target")
            val invalidAccount = seedAccount(db, "tw-import-invalid")
            val sameEnterAccount = seedAccount(db, "tw-import-same-enter")
            val otherEnterAccount = seedAccount(db, "tw-import-other-enter")
            val routeStore = RoomLabyrinthRouteStore(db)
            val checkpointStore = RoomLabyrinthRerollCheckpointStore(db)
            val importer = TwLabyrinthCaptureImporter()
            val captureDir = fixtureDir()

            val notTarget = importer.evaluate(captureDir, easyOnlyPolicy, guildId = 2, difficulty = 7)
            assertTrue(notTarget is TwLabyrinthCaptureEvaluation.NotTarget)
            val receipt = persistTwLabyrinthCaptureEvaluation(
                accountId = notTargetAccount,
                evaluation = notTarget,
                policy = easyOnlyPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                now = 2_000L,
            )
            assertNotNull(receipt)
            receipt!!
            assertEquals(LabyrinthRouteVerdict.NOT_TARGET, receipt.verdict)
            assertTrue(receipt.routeBlockIds.isEmpty())
            assertNull(routeStore.loadLatest(notTargetAccount))
            val checkpoint = checkpointStore.load(notTargetAccount)
            assertNotNull(checkpoint)
            assertEquals(LabyrinthRouteVerdict.NOT_TARGET, checkpoint!!.verdict)
            assertEquals(103L, checkpoint.enterId)
            assertTrue(
                validateLabyrinthExecution(routeStore.loadLatest(notTargetAccount), checkpoint, top = null)
                    is LabyrinthExecutionGateResult.Blocked,
            )

            val invalid = TwLabyrinthCaptureEvaluation.Invalid("坏抓包")
            assertNull(
                persistTwLabyrinthCaptureEvaluation(
                    accountId = invalidAccount,
                    evaluation = invalid,
                    policy = easyOnlyPolicy,
                    routeStore = routeStore,
                    checkpointStore = checkpointStore,
                ),
            )
            assertNull(routeStore.loadLatest(invalidAccount))
            assertNull(checkpointStore.load(invalidAccount))

            val target = importer.evaluate(captureDir, targetPolicy, guildId = 2, difficulty = 7)
            val previousSame = LabyrinthRerollCheckpoint(
                accountId = sameEnterAccount,
                attempt = 4,
                enterId = 103L,
                guildId = 2,
                difficulty = 7,
                policy = targetPolicy,
                verdict = LabyrinthRouteVerdict.NOT_TARGET,
                message = null,
                updatedAt = 1L,
            )
            persistTwLabyrinthCaptureEvaluation(
                accountId = sameEnterAccount,
                evaluation = target,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                previousCheckpoint = previousSame,
                now = 3_000L,
            )
            assertEquals(4, checkpointStore.load(sameEnterAccount)?.attempt)
            assertEquals(4, routeStore.loadLatest(sameEnterAccount)?.attempt)

            val previousOtherEnter = previousSame.copy(accountId = otherEnterAccount, enterId = 999L)
            persistTwLabyrinthCaptureEvaluation(
                accountId = otherEnterAccount,
                evaluation = target,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                previousCheckpoint = previousOtherEnter,
                now = 3_100L,
            )
            assertEquals(0, checkpointStore.load(otherEnterAccount)?.attempt)
            assertEquals(0, routeStore.loadLatest(otherEnterAccount)?.attempt)
            assertEquals(LabyrinthRouteVerdict.TARGET, checkpointStore.load(otherEnterAccount)?.verdict)
        } finally {
            db.close()
        }
    }

    @Test
    fun `resolve resume plan preserves same enter progress and validates cursors on the route`() {
        val nodes = (1..4).map { storedNode(100L + it, it) }
        val opening = LabyrinthOpeningRelicState(2, setOf(1, 2))
        val freshRoute = LabyrinthRoute(
            enterId = 77L,
            nodes = nodes.map(LabyrinthNodeJson::toLabyrinthMapNode),
            openingRelics = opening,
        )
        val previousRoute = storedRoute(77L, nodes, currentBlockId = 103L).copy(
            openingRelics = LabyrinthOpeningRelicState(1, setOf(9)),
        )

        val kept = resolveTwLabyrinthCaptureResumePlan(null, previousRoute, 77L, freshRoute, freshRoute.nodes)
        assertEquals(103L, kept.currentBlockId)
        assertEquals(nodes.map { it.blockId }, kept.route.blockIds)
        assertEquals(opening, kept.route.openingRelics)

        // A fresh capture that reports a later block on the same route moves the cursor forward.
        val advanced = resolveTwLabyrinthCaptureResumePlan(104L, previousRoute, 77L, freshRoute, freshRoute.nodes)
        assertEquals(104L, advanced.currentBlockId)

        // Stale capture cursors never regress the persisted cursor.
        val stale = resolveTwLabyrinthCaptureResumePlan(101L, previousRoute, 77L, freshRoute, freshRoute.nodes)
        assertEquals(103L, stale.currentBlockId)

        // Cursors outside the route nodes are rejected (node session requires the start node on route).
        val outside = resolveTwLabyrinthCaptureResumePlan(999L, null, 77L, freshRoute, freshRoute.nodes)
        assertEquals(freshRoute.blockIds, outside.route.blockIds)
        assertNull(outside.currentBlockId)

        // A previous route whose nodes no longer fit the capture map falls back to the fresh route.
        val trimmedNodes = freshRoute.nodes.filter { it.blockId != 102L }
        val trimmedFresh = LabyrinthRoute(enterId = 77L, nodes = trimmedNodes)
        val fallback = resolveTwLabyrinthCaptureResumePlan(null, previousRoute, 77L, trimmedFresh, trimmedFresh.nodes)
        assertEquals(trimmedFresh.blockIds, fallback.route.blockIds)
        assertEquals(103L, fallback.currentBlockId)
        val fallbackLost = resolveTwLabyrinthCaptureResumePlan(
            null,
            storedRoute(77L, nodes, currentBlockId = 102L),
            77L,
            trimmedFresh,
            trimmedFresh.nodes,
        )
        assertNull(fallbackLost.currentBlockId)

        // A different enterId never inherits progress.
        val otherEnter = resolveTwLabyrinthCaptureResumePlan(
            null,
            storedRoute(88L, nodes, currentBlockId = 103L),
            77L,
            freshRoute,
            freshRoute.nodes,
        )
        assertEquals(freshRoute.blockIds, otherEnter.route.blockIds)
        assertNull(otherEnter.currentBlockId)
    }

    @Test
    fun `reimporting same enter keeps replanned route and cursor instead of resetting progress`() = runBlocking {
        val dir = Files.createTempDirectory("tw-import-resume-").toFile()
        val db = AppDatabase.create(AppContext(dir))
        try {
            val accountId = seedAccount(db, "tw-import-resume")
            val routeStore = RoomLabyrinthRouteStore(db)
            val checkpointStore = RoomLabyrinthRerollCheckpointStore(db)
            val evaluation = TwLabyrinthCaptureImporter().evaluate(fixtureDir(), targetPolicy, guildId = 2, difficulty = 7)
            assertTrue(evaluation is TwLabyrinthCaptureEvaluation.Target)
            val blocks = (evaluation as TwLabyrinthCaptureEvaluation.Target).route.blockIds
            persistTwLabyrinthCaptureEvaluation(
                accountId = accountId,
                evaluation = evaluation,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                now = 10L,
            )

            val startedCursor = blocks[3]
            assertTrue(routeStore.updateCurrentBlock(accountId, 103L, startedCursor))
            // Simulate a dynamically replanned continuation persisted mid-run.
            val prefixNodes = routeStore.loadLatest(accountId)!!.nodes.take(4)
            assertTrue(routeStore.updatePlannedRoute(accountId, 103L, prefixNodes, startedCursor))

            val receipt = persistTwLabyrinthCaptureEvaluation(
                accountId = accountId,
                evaluation = evaluation,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                previousRoute = routeStore.loadLatest(accountId),
                now = 20L,
            )
            assertNotNull(receipt)
            receipt!!
            assertEquals(LabyrinthRouteVerdict.TARGET, receipt.verdict)
            assertEquals(prefixNodes.map { it.blockId }, receipt.routeBlockIds)
            assertEquals(startedCursor, receipt.currentBlockId)
            val resumed = routeStore.loadLatest(accountId)!!
            assertEquals(startedCursor, resumed.currentBlockId)
            assertEquals(prefixNodes.map { it.blockId }, resumed.nodes.map { it.blockId })
            assertEquals(LabyrinthRouteVerdict.TARGET, checkpointStore.load(accountId)?.verdict)
        } finally {
            db.close()
        }
    }

    @Test
    fun `reimporting same enter advances cursor when capture reports a later block`() = runBlocking {
        val dir = Files.createTempDirectory("tw-import-resume-advance-").toFile()
        val db = AppDatabase.create(AppContext(dir))
        try {
            val accountId = seedAccount(db, "tw-import-resume-advance")
            val routeStore = RoomLabyrinthRouteStore(db)
            val checkpointStore = RoomLabyrinthRerollCheckpointStore(db)
            val evaluation = TwLabyrinthCaptureImporter().evaluate(fixtureDir(), targetPolicy, guildId = 2, difficulty = 7)
            val target = evaluation as TwLabyrinthCaptureEvaluation.Target
            val blocks = target.route.blockIds
            persistTwLabyrinthCaptureEvaluation(
                accountId = accountId,
                evaluation = target,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                now = 10L,
            )
            val earlier = blocks[2]
            val later = blocks[5]
            assertTrue(routeStore.updateCurrentBlock(accountId, 103L, earlier))

            val advancedCapture = target.copy(capture = target.capture.copy(currentBlockId = later))
            val receipt = persistTwLabyrinthCaptureEvaluation(
                accountId = accountId,
                evaluation = advancedCapture,
                policy = targetPolicy,
                routeStore = routeStore,
                checkpointStore = checkpointStore,
                previousRoute = routeStore.loadLatest(accountId),
                now = 20L,
            )!!
            assertEquals(later, receipt.currentBlockId)
            val resumed = routeStore.loadLatest(accountId)!!
            assertEquals(later, resumed.currentBlockId)
            assertEquals(blocks, resumed.nodes.map { it.blockId })
        } finally {
            db.close()
        }
    }

    private suspend fun seedAccount(db: AppDatabase, alias: String): Long = db.accountDao().insert(
        AccountEntity(
            alias = alias,
            serverId = GameServer.CN_BILIBILI.storageId,
            gameUid = null,
            credentialKey = "cred-$alias",
            isSelected = true,
            createdAt = 1L,
            updatedAt = 1L,
        ),
    )

    private fun nodeJson(blockId: Long, column: Int) =
        """{"block_id": $blockId, "area": 1, "column": $column, "row": 1, "block_type": 1, "next_block_id_list": []}"""

    private fun storedNode(blockId: Long, column: Int, area: Int = 1) = LabyrinthNodeJson(
        area = area,
        column = column,
        row = 1,
        blockId = blockId,
        blockType = 1,
        questId = null,
        nextBlockIds = emptyList(),
        isAreaLastPoint = false,
    )

    private fun storedRoute(
        enterId: Long,
        nodes: List<LabyrinthNodeJson>,
        currentBlockId: Long?,
    ) = LabyrinthRouteJson(
        enterId = enterId,
        guildId = 2,
        difficulty = 7,
        attempt = 0,
        rerollUntilFound = false,
        perfectStart = true,
        thirdBlockChoice = LabyrinthThirdBlockChoice.EITHER.name,
        area3BossIds = emptyList(),
        area5BossIds = emptyList(),
        nodes = nodes,
        allNodes = nodes.map { node ->
            val mapNode: LabyrinthMapNode = node.toLabyrinthMapNode()
            mapNode.toLabyrinthNodeJson()
        },
        currentBlockId = currentBlockId,
    )

    private fun fixtureFile(name: String): Path {
        val stream = javaClass.classLoader!!.getResourceAsStream("labyrinth/$name")
            ?: error("Missing fixture: $name")
        val dir = Files.createTempDirectory("tw-capture-")
        val target = dir.resolve(name)
        stream.use { Files.copy(it, target) }
        return target
    }

    private fun fixtureDir(): Path {
        val dir = Files.createTempDirectory("tw-capture-dir-")
        for (name in listOf("tw_labyrinth_enter_103.json", "tw_labyrinth_top_7.json")) {
            val stream = javaClass.classLoader!!.getResourceAsStream("labyrinth/$name")
                ?: error("Missing fixture: $name")
            stream.use { Files.copy(it, dir.resolve(name)) }
        }
        return dir
    }

    private fun writeJson(dir: Path, name: String, content: String, mtime: Long? = null): Path {
        val file = dir.resolve(name)
        Files.writeString(file, content)
        if (mtime != null) Files.setLastModifiedTime(file, FileTime.fromMillis(mtime))
        return file
    }

    private fun assertFailsWithMessage(block: () -> Unit, fragment: String) {
        val failure = runCatching(block).exceptionOrNull()
        assertTrue(
            "expected IllegalArgumentException containing '$fragment' but was $failure",
            failure is IllegalArgumentException && failure.message.orEmpty().contains(fragment),
        )
    }
}
