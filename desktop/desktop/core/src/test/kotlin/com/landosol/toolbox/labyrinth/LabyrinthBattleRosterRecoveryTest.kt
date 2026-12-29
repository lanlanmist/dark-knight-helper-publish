package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes
import com.landosol.toolbox.labyrinth.vision.LabyrinthCharacterMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthRelicMatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fresh data directory + mid-run resume used to stop on the battle editor with
 * "没有已获得的可用角色" unless the probe-only TW_PROBE_SEED_ROSTER seed pre-wrote the roster.
 * The session now recovers owned roles from safely identified editor cards while no roster is
 * recorded, and never lets an editor observation replace an existing roster.
 */
class LabyrinthBattleRosterRecoveryTest {
    @Test
    fun `stable battle team frame recovers an empty roster`() = runBlocking {
        val fixture = Batch2SessionFixture(route = midRunRoute())
        try {
            fixture.start()
            assertTrue(fixture.session.state.value.joinedCharacters.isEmpty())

            fixture.feed(fixture.team(null, stable = false), 1_000)
            fixture.awaitActions()
            assertTrue(
                "an unstable viewport must not seed the roster",
                fixture.session.state.value.joinedCharacters.isEmpty(),
            )

            fixture.feed(fixture.team(null), 2_000)
            fixture.awaitActions()
            assertEquals(fixture.ids, fixture.session.state.value.joinedCharacters.map { it.characterId })
            val lastKnown = (fixture.get("lastKnownJoinedCharacters") as List<*>)
                .map { (it as LabyrinthJoinedCharacter).characterId }
            assertEquals(fixture.ids, lastKnown)
        } finally {
            fixture.awaitActions()
            fixture.close()
        }
    }

    @Test
    fun `recorded roster is never replaced by battle team observations`() = runBlocking {
        val fixture = Batch2SessionFixture(route = midRunRoute())
        try {
            fixture.start()
            val existing = LabyrinthJoinedCharacter("1001", "角色1", 0, 0.95, 0L, 0L)
            fixture.state { it.copy(joinedCharacters = listOf(existing)) }

            fixture.feed(fixture.team(null), 1_000)
            fixture.awaitActions()

            assertEquals(listOf("1001"), fixture.session.state.value.joinedCharacters.map { it.characterId })
        } finally {
            fixture.awaitActions()
            fixture.close()
        }
    }

    @Test
    fun `mid-run recovery persists replaced roster with opening receipt and guild grant`() = runBlocking {
        val store = FreshRunStore()
        val route = midRunRoute(guildId = 5)
        val fixture = Batch2SessionFixture(route = route, runStateStore = store)
        try {
            fixture.start()
            assertTrue(fixture.session.state.value.joinedCharacters.isEmpty())

            fixture.feed(fixture.team(null), 1_000)
            fixture.awaitActions()

            val expected = fixture.ids + "1068"
            assertEquals(expected, fixture.session.state.value.joinedCharacters.map { it.characterId })
            assertEquals(expected, store.state?.joinedCharacters?.map { it.characterId })
            assertEquals(LabyrinthOpeningRelicReceipt(route.enterId, false), store.state?.openingRelicReceipt)
            assertTrue("the recovered roster is this run's first ownership evidence", store.lastReplaceCharacters)
        } finally {
            fixture.awaitActions()
            fixture.close()
        }
    }

    private fun midRunRoute(guildId: Int = 8): LabyrinthRouteJson {
        val node = LabyrinthNodeJson(
            area = 3, column = 1, row = 1, blockId = 30402L,
            blockType = LabyrinthNodeTypes.NORMAL_BATTLE, questId = null,
            nextBlockIds = emptyList(), isAreaLastPoint = false,
        )
        return LabyrinthRouteJson(
            enterId = 123, guildId = guildId, difficulty = 7, attempt = 1, rerollUntilFound = false,
            perfectStart = false, thirdBlockChoice = "ANY", area3BossIds = emptyList(),
            area5BossIds = emptyList(), nodes = listOf(node), currentBlockId = node.blockId,
        )
    }

    private class FreshRunStore : LabyrinthRunStateStore {
        var state: LabyrinthRunSnapshot? = null
        var lastReplaceCharacters = false

        override suspend fun begin(accountId: Long?, nowMillis: Long): LabyrinthRunSnapshot {
            state = state ?: fresh(accountId, nowMillis)
            return requireNotNull(state)
        }

        override suspend fun startNew(accountId: Long?, nowMillis: Long): LabyrinthRunSnapshot {
            state = fresh(accountId, maxOf(nowMillis, (state?.startedAt ?: 0L) + 1L))
            return requireNotNull(state)
        }

        override suspend fun load(accountId: Long?): LabyrinthRunSnapshot? = state

        override suspend fun recordPage(
            accountId: Long?,
            page: String,
            characters: List<LabyrinthCharacterMatch>,
            nowMillis: Long,
            relics: List<LabyrinthRelicMatch>,
            replaceCharacters: Boolean,
            expectedStartedAt: Long?,
            relicStacks: Map<LabyrinthRelicMark, LabyrinthRelicStackRecord>?,
            openingRelicReceipt: LabyrinthOpeningRelicReceipt?,
        ): LabyrinthRunSnapshot {
            val saved = requireNotNull(state)
            check(expectedStartedAt == null || saved.startedAt == expectedStartedAt)
            openingRelicReceipt?.let { receipt ->
                require(receipt.enterId > 0)
                check(saved.openingRelicReceipt == null || saved.openingRelicReceipt?.enterId == receipt.enterId)
            }
            lastReplaceCharacters = replaceCharacters
            state = saved.copy(
                currentPage = page,
                joinedCharacters = LabyrinthRosterMerger.merge(saved.joinedCharacters, characters, nowMillis, replaceCharacters),
                updatedAt = nowMillis,
                openingRelicReceipt = openingRelicReceipt?.let { receipt ->
                    receipt.copy(complete = receipt.complete || saved.openingRelicReceipt?.complete == true)
                } ?: saved.openingRelicReceipt,
            )
            return requireNotNull(state)
        }

        private fun fresh(accountId: Long?, startedAt: Long) = LabyrinthRunSnapshot(
            runKey = "account:${accountId ?: "unbound"}",
            accountId = accountId,
            status = "ACTIVE",
            currentPage = null,
            unrecognizedCharacterCount = 0,
            joinedCharacters = emptyList(),
            updatedAt = startedAt,
            startedAt = startedAt,
        )
    }
}
