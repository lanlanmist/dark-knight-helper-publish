package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.automation.AutomationSessionId
import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthAnchorScores
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryFrameResult
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageObservation
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import com.landosol.toolbox.labyrinth.vision.LabyrinthExEncounterObservation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthSessionExEncounterTest {
    @Test fun `only executed probes spend attempts and pending input blocks retries`() {
        val sessionId = AutomationSessionId(1)
        val receipts = mutableListOf<(Long?) -> Unit>()
        var stopReason: String? = null
        val ex = object : LabyrinthSessionExEncounter(MutableStateFlow(LabyrinthEntryRecognitionSessionState()), 2, 900L) {
            override val activeSessionId = sessionId
            override var combatContext: LabyrinthCombatContext? = null
            override var activeNodeType: Int? = null
            override var activeNodeArea: Int? = null
            override val validatedRoute: LabyrinthRouteJson? = null
            override val lastPostEntryActionAt = Long.MIN_VALUE
            override val postEntryStableFrames = 2
            override fun invalidateRecommendation() = Unit
            override fun clearEffectiveCharacters() = Unit
            override fun finish(sessionId: AutomationSessionId, reason: String) { stopReason = reason }
            override fun logFallback(displayName: String) = Unit
            override fun dispatch(
                sessionId: AutomationSessionId,
                kind: LabyrinthPostEntryActionKind,
                label: String,
                rect: EntryPixelRect,
                timestampMillis: Long,
                onProbeFinished: ((Long?) -> Unit)?,
            ) {
                assertEquals(LabyrinthPostEntryActionKind.EX_PROBE_DETAIL, kind)
                receipts += requireNotNull(onProbeFinished)
            }
        }
        val page = LabyrinthEntryPageState.BATTLE_CHALLENGE
        val challenge = LabyrinthEntryFrameResult(
            observation = LabyrinthEntryPageObservation(page, 0.95, mapOf(page to 0.95), LabyrinthAnchorScores(emptyMap()), null),
            matchedFeatures = emptyList(), elapsedMillis = 0, frameWidth = 1920, frameHeight = 1080,
            exEncounter = LabyrinthExEncounterObservation(
                extremeChallenge = true, challengeDifficultyResolved = true, multiMonsterLikely = true,
                slot3InfoButtonRect = EntryPixelRect(900, 500, 80, 80),
            ),
        )
        fun observe(at: Long) = assertTrue(ex.handleFrame(sessionId, challenge, at))

        observe(0)
        observe(100)
        observe(5_100)
        assertEquals(1, receipts.size)
        assertNull(stopReason)

        receipts[0](null)
        observe(5_200)
        assertEquals(2, receipts.size)
        receipts[0](5_250) // Ignore a late receipt from the abandoned input.
        receipts[1](5_300)
        receipts[1](5_300)
        observe(10_200)
        assertEquals(2, receipts.size)
        observe(10_300) // The first executed tap timed out waiting for the detail page.
        observe(10_400)
        assertEquals(3, receipts.size)
        assertNull(stopReason)

        receipts[2](10_500)
        observe(15_400)
        assertNull(stopReason)
        observe(15_500)
        assertTrue(stopReason.orEmpty().contains("2次"))
        assertEquals(3, receipts.size)
    }

    @Test fun `EX route target that opens a NORMAL challenge page stops before fighting`() {
        val result = runChallengeGuard(
            expectedNodeType = LabyrinthNodeTypes.EX_BATTLE,
            routeBlockId = 20502L,
            routeBlockType = LabyrinthNodeTypes.EX_BATTLE,
            pageExtreme = false,
        )
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("落点不一致"))
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("EX战斗#20502"))
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("普通战斗"))
        assertEquals(0, result.dispatched)
    }

    @Test fun `restored route NORMAL target that opens an EXTREME challenge page stops`() {
        val result = runChallengeGuard(
            expectedNodeType = null,
            routeBlockId = 20503L,
            routeBlockType = LabyrinthNodeTypes.NORMAL_BATTLE,
            pageExtreme = true,
        )
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("落点不一致"))
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("普通战斗#20503"))
        assertTrue(result.stopReason.orEmpty(), result.stopReason.orEmpty().contains("EX战斗"))
        assertEquals(0, result.dispatched)
    }

    @Test fun `EX route target on an EXTREME challenge page keeps the encounter flow`() {
        val result = runChallengeGuard(
            expectedNodeType = LabyrinthNodeTypes.EX_BATTLE,
            routeBlockId = 20502L,
            routeBlockType = LabyrinthNodeTypes.EX_BATTLE,
            pageExtreme = true,
        )
        assertNull(result.stopReason)
    }

    private data class GuardResult(val stopReason: String?, val dispatched: Int)

    private fun runChallengeGuard(
        expectedNodeType: Int?,
        routeBlockId: Long,
        routeBlockType: Int,
        pageExtreme: Boolean,
    ): GuardResult {
        val sessionId = AutomationSessionId(7)
        var stopReason: String? = null
        var dispatched = 0
        val node = LabyrinthNodeJson(
            area = 2, column = 5, row = 2, blockId = routeBlockId, blockType = routeBlockType,
            questId = null, nextBlockIds = emptyList(), isAreaLastPoint = false,
        )
        val route = LabyrinthRouteJson(
            enterId = 1L, guildId = 0, difficulty = 7, attempt = 1,
            rerollUntilFound = false, perfectStart = false, thirdBlockChoice = "",
            area3BossIds = emptyList(), area5BossIds = emptyList(),
            nodes = listOf(node), currentBlockId = routeBlockId,
        )
        val ex = object : LabyrinthSessionExEncounter(MutableStateFlow(LabyrinthEntryRecognitionSessionState()), 2, 900L) {
            override val activeSessionId = sessionId
            override var combatContext: LabyrinthCombatContext? = null
            override var activeNodeType: Int? = expectedNodeType
            override var activeNodeArea: Int? = 2
            override val validatedRoute: LabyrinthRouteJson? = route
            override val lastPostEntryActionAt = Long.MIN_VALUE
            override val postEntryStableFrames = 2
            override fun invalidateRecommendation() = Unit
            override fun clearEffectiveCharacters() = Unit
            override fun finish(sessionId: AutomationSessionId, reason: String) { stopReason = reason }
            override fun logFallback(displayName: String) = Unit
            override fun dispatch(
                sessionId: AutomationSessionId,
                kind: LabyrinthPostEntryActionKind,
                label: String,
                rect: EntryPixelRect,
                timestampMillis: Long,
                onProbeFinished: ((Long?) -> Unit)?,
            ) {
                dispatched++
            }
        }
        val page = LabyrinthEntryPageState.BATTLE_CHALLENGE
        val frame = LabyrinthEntryFrameResult(
            observation = LabyrinthEntryPageObservation(page, 0.95, mapOf(page to 0.95), LabyrinthAnchorScores(emptyMap()), null),
            matchedFeatures = emptyList(), elapsedMillis = 0, frameWidth = 1920, frameHeight = 1080,
            exEncounter = LabyrinthExEncounterObservation(
                extremeChallenge = pageExtreme, challengeDifficultyResolved = true,
            ),
        )
        assertTrue(ex.handleFrame(sessionId, frame, 0))
        return GuardResult(stopReason, dispatched)
    }
}
