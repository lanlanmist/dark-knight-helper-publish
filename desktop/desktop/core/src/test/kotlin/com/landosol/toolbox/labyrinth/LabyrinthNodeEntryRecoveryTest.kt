package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.labyrinth.node.LabyrinthNodeTypes
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import org.junit.Assert.*
import org.junit.Test

class LabyrinthNodeEntryRecoveryTest {
    @Test fun `confirmed relic move survives title loading and entry until destination appears`() {
        val pages = listOf(LabyrinthEntryPageState.NODE_SELECTION, LabyrinthEntryPageState.UNKNOWN,
            LabyrinthEntryPageState.TITLE_WAITING_TAP, LabyrinthEntryPageState.GAME_LOADING_PROGRESS,
            LabyrinthEntryPageState.HOME, LabyrinthEntryPageState.ADVENTURE,
            LabyrinthEntryPageState.DAWN_REALM_HOME_ACTIVE, LabyrinthEntryPageState.NODE_SELECTION)
        pages.forEachIndexed { index, page ->
            assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page,
                30201, 30201, true, 1000, 2000L + index * 10_000))
        }
        assertTrue(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC,
            LabyrinthEntryPageState.RELIC_CHOICE, 30201, 30201, true, 1000, 100_000))
    }

    @Test fun `receipt does not skip progress from map reward count or mismatched page`() {
        for (page in listOf(LabyrinthEntryPageState.NODE_SELECTION, LabyrinthEntryPageState.LINK_CHOICE,
            LabyrinthEntryPageState.ITEM_REWARD)) {
            assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page,
                30201, 30201, true, 1000, 100_000))
        }
    }

    @Test fun `consumed stale unconfirmed and different route receipts cannot advance`() {
        val page = LabyrinthEntryPageState.RELIC_CHOICE
        assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page, 30201, 30302, true, 1000, 2000))
        assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page, 30201, 30201, false, 1000, 2000))
        assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page, 30201, 30201, true, null, 2000))
        assertFalse(labyrinthCanRecoverConfirmedNodeEntry(LabyrinthNodeTypes.RELIC, page, 30201, 30201, true, 1000, 700_000))
    }

    private fun area3Node(id: Long, type: Int, vararg next: Long) = LabyrinthNodeJson(
        area = 3, column = (id / 100 % 100).toInt(), row = (id % 100).toInt(), blockId = id,
        blockType = type, questId = null, nextBlockIds = next.toList(), isAreaLastPoint = false,
    )

    /** Live run31 area3 fork: event#30302 offers event#30401, link#30402 (planned) and event#30403. */
    private fun area3RouteJson(firstSiblingNext: List<Long> = listOf(30501L, 30502L)): LabyrinthRouteJson {
        val nodes = listOf(
            area3Node(30101, LabyrinthNodeTypes.START, 30202),
            area3Node(30202, LabyrinthNodeTypes.NORMAL_BATTLE, 30302),
            area3Node(30302, LabyrinthNodeTypes.EVENT, 30401, 30402, 30403),
            area3Node(30402, LabyrinthNodeTypes.LINK, 30502, 30503),
            area3Node(30503, LabyrinthNodeTypes.EX_BATTLE, 30601),
            area3Node(30601, LabyrinthNodeTypes.SHOP, 30701),
            area3Node(30701, LabyrinthNodeTypes.BOSS),
        )
        val allNodes = nodes + listOf(
            area3Node(30401, LabyrinthNodeTypes.EVENT, *firstSiblingNext.toLongArray()),
            area3Node(30403, LabyrinthNodeTypes.EVENT, 30503),
            area3Node(30501, LabyrinthNodeTypes.NORMAL_BATTLE, 30601),
            area3Node(30502, LabyrinthNodeTypes.NORMAL_BATTLE, 30601),
        )
        return LabyrinthRouteJson(
            enterId = 123L, guildId = 1, difficulty = 7, attempt = 0,
            rerollUntilFound = false, perfectStart = true, thirdBlockChoice = "EITHER",
            area3BossIds = emptyList(), area5BossIds = emptyList(),
            nodes = nodes, allNodes = allNodes, currentBlockId = 30302L,
            routeEvaluationMode = LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP.name,
        )
    }

    @Test fun `live area3 event fork replans through the only sibling that rejoins the route`() {
        val route = area3RouteJson()
        val source = route.nodes.first { it.blockId == 30302L }.toLabyrinthMapNode()
        val continuation = route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT)
        assertEquals(listOf(30302L, 30403L, 30503L, 30601L, 30701L), continuation?.map { it.blockId })
    }

    @Test fun `same-type siblings need the tapped crop when several can rejoin`() {
        val route = area3RouteJson(firstSiblingNext = listOf(30503L))
        val source = route.nodes.first { it.blockId == 30302L }.toLabyrinthMapNode()
        // The planner only ever mapped the tapped crop to the planned target, so there is no
        // screen evidence for either event sibling and the landing stays genuinely ambiguous.
        assertNull(route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT))
        assertNull(route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT, setOf(30402L)))
        assertNull(route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT, setOf(30401L, 30403L)))

        val viaTop = route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT, setOf(30403L))
        assertEquals(listOf(30302L, 30403L, 30503L, 30601L, 30701L), viaTop?.map { it.blockId })
        val viaBottom = route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.EVENT, setOf(30401L))
        assertEquals(listOf(30302L, 30401L, 30503L, 30601L, 30701L), viaBottom?.map { it.blockId })
    }

    @Test fun `observed page type without a matching fork child is never adopted`() {
        val route = area3RouteJson()
        val source = route.nodes.first { it.blockId == 30302L }.toLabyrinthMapNode()
        assertNull(route.continuationThroughObservedSibling(source, 30402L, LabyrinthNodeTypes.SHOP))
    }
}
