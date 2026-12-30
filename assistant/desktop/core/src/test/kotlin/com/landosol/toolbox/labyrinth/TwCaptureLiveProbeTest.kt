package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.gamedata.ResourcePacks
import org.junit.Test
import java.nio.file.Path

class TwCaptureLiveProbeTest {
    @Test
    fun `evaluate live tw capture with production importer`() {
        val previous = ResourcePacks.activeId
        val out = StringBuilder()
        try {
            ResourcePacks.activeId = ResourcePacks.TW_SONET
            val dir = Path.of("D:/Code/dark-knight-helper/.cache/tw_mitm_capture")
            val capture = TwLabyrinthCaptureParser.parse(dir)
            out.appendLine("sources=${capture.sources}")
            out.appendLine("enterId=${capture.enterId} map=${capture.map.size} topGuild=${capture.topGuildId} topDiff=${capture.topDifficulty}")
            out.appendLine("enhance=${capture.enhanceNodeIds?.size} currentBlock=${capture.currentBlockId}")
            out.appendLine("cleared=${capture.clearedDifficulties}")
            val bosses = capture.map.filter { it.blockType == LabyrinthRoutePolicy.BOSS_BLOCK_TYPE }
            out.appendLine("bossNodes=" + bosses.joinToString { "block=${it.blockId} area=${it.area} quest=${it.questId} unit=${LabyrinthBossCatalog.unitIdForQuest(it.area, it.questId)}" })
            out.appendLine("areaLast=" + capture.map.filter { it.isAreaLastPoint }.map { "${it.blockId}(area=${it.area},type=${it.blockType},quest=${it.questId})" })
            out.appendLine("defaultArea3=${LabyrinthRerollOptions.defaultArea3BossIds} defaultArea5=${LabyrinthRerollOptions.defaultArea5BossIds}")

            val importer = TwLabyrinthCaptureImporter()
            val defaultPolicy = LabyrinthRoutePolicy(
                perfectStart = LabyrinthRerollOptions.DEFAULT_PERFECT_START,
                evaluationMode = LabyrinthRerollOptions.DEFAULT_ROUTE_EVALUATION_MODE,
                valueAllowance = LabyrinthRerollOptions.DEFAULT_VALUE_ALLOWANCE,
                thirdBlockChoice = LabyrinthRerollOptions.defaultThirdBlockChoice,
                area3BossIds = LabyrinthRerollOptions.defaultArea3BossIds,
                area5BossIds = LabyrinthRerollOptions.defaultArea5BossIds,
                targetScore = LabyrinthRerollOptions.DEFAULT_TARGET_SCORE,
            )
            fun describe(name: String, evaluation: TwLabyrinthCaptureEvaluation) {
                out.appendLine("[$name] ${evaluation.javaClass.simpleName} :: " + when (evaluation) {
                    is TwLabyrinthCaptureEvaluation.Target ->
                        "msg=${evaluation.message} guild=${evaluation.guildId} diff=${evaluation.difficulty} routeBlocks=${evaluation.route.blockIds} nodes=${evaluation.route.nodes.size}"
                    is TwLabyrinthCaptureEvaluation.NotTarget ->
                        "msg=${evaluation.message} guild=${evaluation.guildId} diff=${evaluation.difficulty}"
                    is TwLabyrinthCaptureEvaluation.Invalid -> "msg=${evaluation.message}"
                })
            }
            describe("default-ui-policy", importer.evaluate(capture, defaultPolicy, guildId = 2, difficulty = 7))
            val hardPolicy = defaultPolicy.copy(area3BossIds = setOf(303306), area5BossIds = setOf(319401))
            describe("hard-target-policy", importer.evaluate(capture, hardPolicy, guildId = 2, difficulty = 7))
            val broadPolicy = defaultPolicy.copy(area3BossIds = emptySet(), area5BossIds = emptySet())
            describe("broad-no-boss-filter", importer.evaluate(capture, broadPolicy, guildId = 2, difficulty = 7))
            val normalPlusEasy = defaultPolicy.copy(area3BossIds = setOf(301206, 306604, 319604, 312505), area5BossIds = setOf(310103, 315004))
            describe("easy-plus-normal-policy", importer.evaluate(capture, normalPlusEasy, guildId = 2, difficulty = 7))
        } finally {
            ResourcePacks.activeId = previous
            Path.of("D:/Code/dark-knight-helper/.cache/tw_probe_eval.txt").toFile().writeText(out.toString())
        }
    }
}
