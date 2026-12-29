package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.automation.ScreenPoint
import com.landosol.toolbox.automation.session.SessionExpiryFrameTracker
import com.landosol.toolbox.gamedata.EventResource
import com.landosol.toolbox.gamedata.GameIconPackDocument
import com.landosol.toolbox.gamedata.LabyrinthEventOcrDocument
import com.landosol.toolbox.gamedata.RelicResource
import com.landosol.toolbox.labyrinth.Batch2SessionFixture
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionPlanner
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionPlannerConfig
import com.landosol.toolbox.labyrinth.LabyrinthShopDecision
import com.landosol.toolbox.labyrinth.LabyrinthShopPolicy
import com.landosol.toolbox.labyrinth.labyrinthIsRoleRewardPage
import com.landosol.toolbox.vision.NativeBitmap
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Offline run of the 2026-12-26 difficulty-6 Taiwan captures (`docs/captures/2026-12-26`):
 * key frames drive the real frame processor, the shop item resolver, the session expiry
 * tracker and `LabyrinthEntryRecognitionSession` so the whole recognition-to-action chain is
 * pinned against recorded pixels instead of synthetic fixtures.
 *
 * Named `TwD6RunOfflineTest` rather than `*Replay*Test*` so the default `:core:test` task keeps
 * running it whenever the local captures exist.
 *
 * The tw-sonet pack is read straight from disk; `ResourcePacks.activeId` stays untouched so the
 * default cn-bilibili behaviour is unaffected in the same test JVM.
 */
class TwD6RunOfflineTest {
    private val repoRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(8)
        .firstOrNull { File(it, "docs/captures/2026-12-26").isDirectory }
        ?: File(".").canonicalFile
    private val d6CaptureDir = File(repoRoot, "docs/captures/2026-12-26")
    private val coreDir = File(repoRoot, "desktop/desktop/core")
        .takeIf { File(it, "src/main/resources/assets/resource-packs/tw-sonet").isDirectory }
        ?: File(".").canonicalFile
    private val assetsDir = File(coreDir, "src/main/resources/assets/resource-packs/tw-sonet")
    private val json = Json { ignoreUnknownKeys = true }

    private val templates by lazy { loadTemplates() }
    private val relicTemplates by lazy { loadRelicTemplates() }

    @Test
    fun `d6 entry map and confirmation frames keep their states`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()
        val pages = listOf(
            Triple("00_adventure.png", LabyrinthEntryPageState.ADVENTURE, 0.95),
            Triple("01_lobby.png", LabyrinthEntryPageState.DAWN_REALM_HOME_IDLE, 0.95),
            Triple("02_guild_select.png", LabyrinthEntryPageState.TW_GUILD_SELECTION, 0.95),
            Triple("03_depart_confirm.png", LabyrinthEntryPageState.TW_DEPART_CONFIRMATION, 0.95),
            Triple("05_role_select.png", LabyrinthEntryPageState.TW_DEPART_REWARD, 0.95),
            Triple("09_map_start.png", LabyrinthEntryPageState.NODE_SELECTION, 0.70),
            Triple("26_map_after_node1_closed.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("55_event2_reward.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("100_area3_battle_preview.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("124_event4_role_reward.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("194_area4_event_reward.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("209_area4_after_skip.png", LabyrinthEntryPageState.NODE_SELECTION, 0.75),
            Triple("274_area5_map_after_shop.png", LabyrinthEntryPageState.NODE_SELECTION, 0.70),
            Triple("279_lobby_after_retreat.png", LabyrinthEntryPageState.DAWN_REALM_HOME_IDLE, 0.95),
        )
        for ((name, state, minimum) in pages) {
            val result = processor.process(decode(name))
            assertEquals(name, state, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
        }

        val mapViews = listOf(
            "44_event_result.png" to 0.55,
            "54_event2_result.png" to 0.55,
            "90_event3_result.png" to 0.50,
            "117_event4_result.png" to 0.55,
            "193_area4_event_result.png" to 0.55,
            "97_area3_map.png" to 0.90,
            "277_area5_back_to_map.png" to 0.90,
            "278_retreat_dialog.png" to 0.75,
        )
        for ((name, minimum) in mapViews) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.NODE_MAP_VIEW, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
        }
    }

    @Test
    fun `d6 battle reward and choice pages keep their evidence`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()

        // Every map-node confirmation on the run yields the same two-button NODE_MOVE dialog.
        val nodeMoveFrames = listOf(
            "27_node2_confirm.png", "33_node3_confirm.png", "42_event_node_confirm.png", "47_cube_confirm.png",
            "52_area2_node_confirm.png", "56_area2_battle_confirm.png", "66_shop_confirm.png",
            "77_area2_node4_confirm.png", "88_area2_event_node_confirm.png", "93_area2_relic_node_confirm.png",
            "99_area3_node1_confirm.png", "115_area3_event_confirm.png", "129_area3_mark_confirm.png",
            "134_area3_extreme_confirm.png", "145_area3_shop_confirm.png", "151_area3_boss_confirm.png",
            "157_area3_boss_confirm2.png", "176_area4_node_confirm.png", "182_area4_normal_confirm.png",
            "191_area4_event_confirm2.png", "195_area4_node2_confirm.png", "203_area4_extreme_confirm.png",
            "211_area4_mark2_confirm.png", "216_area4_shop_confirm2.png", "224_area5_node_confirm.png",
            "234_area5_nodeA_confirm.png", "238_area5_normal2_confirm.png", "250_area5_relic2_confirm.png",
            "254_area5_normal3_confirm.png", "264_area5_shop_confirm.png", "275_area5_boss_confirm.png",
        )
        for (name in nodeMoveFrames) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.NODE_SELECTION, result.observation.state)
            val dialog = requireNotNull(result.nodeMoveConfirmation) { "$name must expose the node move dialog" }
            assertEquals(name, LabyrinthNodeMoveConfirmationVariant.NODE_MOVE, dialog.variant)
            assertTrue("$name conf=${dialog.confidence}", dialog.confidence >= 0.85)
            assertEquals(name, EntryPixelRect(975, 690, 415, 105), dialog.confirmButtonRect)
            assertEquals(name, EntryPixelRect(545, 690, 415, 105), dialog.cancelButtonRect)
        }

        // Battle previews: 204 / 207 are the multi-monster EX previews that follow the failure.
        val previews = listOf(
            "12_battle_preview.png" to false,
            "118_event4_after_skip.png" to false,
            "140_area3_normal2_confirm.png" to false,
            "183_area4_normal_preview.png" to false,
            "204_area4_extreme_preview.png" to true,
            "207_area4_extreme_retry.png" to true,
            "276_area5_boss_preview.png" to false,
        )
        for ((name, multi) in previews) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.BATTLE_CHALLENGE, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
            val ex = requireNotNull(result.exChallenge) { "$name must expose the EX challenge evidence" }
            assertEquals(name, multi, ex.multiMonsterLikely)
            if (name != "140_area3_normal2_confirm.png" && name != "276_area5_boss_preview.png") {
                assertEquals(name, EntryPixelRect(995, 599, 70, 70), ex.slot3InfoButtonRect)
            }
        }
        assertEquals(EntryPixelRect(995, 599, 70, 70),
            processor.process(decode("12_battle_preview.png")).exChallenge?.slot3InfoButtonRect)

        // Team building always exposes the special-equipment entry; EX dialogs keep their two states.
        val teamNames = listOf(
            "13_team_build.png" to 0.80,
            "14_team_picked.png" to 0.60,
            "18_team_after_ex.png" to 0.60,
            "58_team_area2.png" to 0.60,
            "102_area3_team.png" to 0.60,
            "108_area3_team_ready.png" to 0.60,
            "162_area3_boss_team2_filled.png" to 0.58,
        )
        for ((name, minimum) in teamNames) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.BATTLE_TEAM_SELECTION, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
            assertEquals(name, EntryPixelRect(1180, 858, 97, 97), result.specialEquipment?.entryButtonRect)
        }
        val specialDialogs = listOf(
            Triple("15_ex_equip.png", LabyrinthSpecialEquipmentStage.MAIN_DIALOG, false),
            Triple("105_area3_ex_equip.png", LabyrinthSpecialEquipmentStage.MAIN_DIALOG, false),
            Triple("17_ex_auto_done.png", LabyrinthSpecialEquipmentStage.MAIN_DIALOG, true),
            Triple("107_area3_ex_auto_done.png", LabyrinthSpecialEquipmentStage.MAIN_DIALOG, true),
            Triple("60_ex_auto2.png", LabyrinthSpecialEquipmentStage.MAIN_DIALOG, true),
            Triple("16_ex_auto.png", LabyrinthSpecialEquipmentStage.AUTO_DIALOG, null),
            Triple("106_area3_ex_auto_dialog.png", LabyrinthSpecialEquipmentStage.AUTO_DIALOG, null),
        )
        for ((name, stage, enabled) in specialDialogs) {
            val observation = requireNotNull(processor.process(decode(name)).specialEquipment) { name }
            assertEquals(name, stage, observation.stage)
            assertTrue("$name conf=${observation.confidence}", observation.confidence >= 0.95)
            if (enabled != null) assertEquals(name, enabled, observation.equipConfirmEnabled)
        }

        // Battle in progress, result pages and item rewards.
        for (name in listOf("19_battle.png", "165_area3_boss_battle_start.png")) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.BATTLE_IN_PROGRESS, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
        }
        val battleResults = listOf(
            "21_win_next.png" to 0.50,
            "36_battle2_result.png" to 0.95,
            "62_area2_battle_result.png" to 0.95,
            "63_reward_area2.png" to 0.85,
            "81_battle4_end.png" to 0.95,
            "109_area3_battle_end.png" to 0.95,
            "167_area3_boss_reward.png" to 0.90,
            "185_area4_battle_end.png" to 0.95,
            "186_area4_battle_reward.png" to 0.95,
            "198_area4_node2_end.png" to 0.95,
            "199_area4_node2_reward.png" to 0.95,
            "227_area5_node_end.png" to 0.95,
            "228_area5_reward.png" to 0.95,
            "242_area5_normal2_end.png" to 0.95,
            "257_area5_normal3_end.png" to 0.95,
            "258_area5_normal3_reward.png" to 0.95,
        )
        for ((name, minimum) in battleResults) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.BATTLE_RESULT, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
        }
        for (name in listOf(
            "30_mark_picked.png", "45_event_after_skip.png", "49_relic_picked.png", "95_relic_picked3.png",
            "131_area3_mark_picked.png", "170_relic_boss_picked.png", "178_area4_mark_got.png",
            "236_area5_relic_got.png", "252_area5_relic2_got.png",
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.ITEM_REWARD, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
        }

        // Role reward pickers stay distinct from the opening roster; character joined popups follow.
        for (name in listOf(
            "23_after_reward.png", "39_role_reward2.png", "64_role_reward_area2.png",
            "112_area3_role_reward2.png", "125_area3_event2_confirm.png", "172_boss_role_joined1.png",
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION, result.observation.state)
            assertTrue("$name must be a role reward page", labyrinthIsRoleRewardPage(result))
            assertEquals(name, listOf("role_reward_left", "role_reward_center", "role_reward_right"),
                result.characterMatches.map { it.slotId })
            assertTrue("$name characters=${result.characterMatches}",
                result.characterMatches.all { it.characterId == null && !it.trusted && it.confidence == 0.0 })
        }
        for (name in listOf(
            "08_joined.png", "25_map_after_node1.png", "40_role_reward2_picked.png",
            "113_area3_role_joined.png", "126_event4_role_joined.png", "271_area5_healer_joined.png",
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.CHARACTER_JOINED, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
            assertEquals(name, listOf("joined_first", "joined_second", "joined_third"),
                result.characterMatches.map { it.slotId })
            assertTrue("$name characters=${result.characterMatches}",
                result.characterMatches.all { it.characterId == null && !it.trusted })
        }

        // Event pages are recognised by templates; event ids come from the OCR resolver below.
        for ((name, minimum) in listOf(
            "43_event_page.png" to 0.95,
            "53_area2_event.png" to 0.50,
            "89_event3.png" to 0.95,
            "116_area3_event_page.png" to 0.95,
            "192_area4_event_page.png" to 0.90,
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.EVENT_CHOICE, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
            assertNull("$name must not fabricate an event without OCR", result.eventChoiceSelection)
        }

        // Relic choice: the three relic icons and their attributes.
        val r48 = processor.process(decode("48_relic_choice.png"))
        assertEquals(LabyrinthEntryPageState.RELIC_CHOICE, r48.observation.state)
        assertTrue("48 conf=${r48.observation.confidence}", r48.observation.confidence >= 0.95)
        val c48 = requireNotNull(r48.relicChoiceSelection).choices
        assertEquals(listOf("25002", "25004", "12001"), c48.map { it.relicId })
        assertEquals(listOf("守备", "守备", "弱体"), c48.map { it.attribute })
        assertEquals(listOf(2, 2, 1), c48.map { it.rarity })
        val r94 = processor.process(decode("94_relic_choice3.png"))
        assertEquals(LabyrinthEntryPageState.RELIC_CHOICE, r94.observation.state)
        val c94 = requireNotNull(r94.relicChoiceSelection).choices
        assertEquals(listOf("11005", "12001", "14005"), c94.map { it.relicId })
        assertEquals(listOf("加速", "弱体", "强化"), c94.map { it.attribute })
        assertEquals(listOf(1, 1, 1), c94.map { it.rarity })
        val r235 = processor.process(decode("235_area5_relic_page.png"))
        assertEquals(LabyrinthEntryPageState.RELIC_CHOICE, r235.observation.state)
        val c235 = requireNotNull(r235.relicChoiceSelection).choices
        assertEquals(listOf("12003", "24004", "12002"), c235.map { it.relicId })
        assertEquals(listOf("弱体", "强化", "弱体"), c235.map { it.attribute })
        assertEquals(listOf(1, 2, 1), c235.map { it.rarity })
        val r251 = processor.process(decode("251_area5_relic2_page.png"))
        assertEquals(LabyrinthEntryPageState.RELIC_CHOICE, r251.observation.state)
        val c251 = requireNotNull(r251.relicChoiceSelection).choices
        assertEquals(listOf("15002", null, null), c251.map { it.relicId })
        assertTrue("251 ${c251[0]}", c251[0].confidence >= 0.80 && c251[0].rarity == 1)

        // Link choice: element, priority rank, preferred card and card rectangles.
        val l130 = requireNotNull(processor.process(decode("130_area3_mark_choice.png")).linkChoiceSelection)
        assertEquals("link_choice_1", l130.preferredChoice?.slotId)
        assertEquals(LabyrinthLinkElement.FIRE, l130.preferredChoice?.element)
        assertEquals(listOf(LabyrinthLinkElement.FIRE, LabyrinthLinkElement.DARK, LabyrinthLinkElement.WATER),
            l130.choices.map { it.element })
        assertEquals(listOf(1, 2, 5), l130.choices.map { it.priorityRank })
        assertEquals(listOf(
            EntryPixelRect(158, 297, 495, 695),
            EntryPixelRect(713, 297, 495, 695),
            EntryPixelRect(1268, 297, 495, 695),
        ), l130.choices.map { it.screenRect })
        val l177 = requireNotNull(processor.process(decode("177_area4_mark_page.png")).linkChoiceSelection)
        assertEquals("link_choice_3", l177.preferredChoice?.slotId)
        assertEquals(LabyrinthLinkElement.FIRE, l177.preferredChoice?.element)
        assertEquals(listOf(LabyrinthLinkElement.LIGHT, LabyrinthLinkElement.WATER, LabyrinthLinkElement.FIRE),
            l177.choices.map { it.element })
        assertEquals(listOf(3, 5, 1), l177.choices.map { it.priorityRank })
        val l212 = requireNotNull(processor.process(decode("212_area4_mark2_page.png")).linkChoiceSelection)
        assertEquals("link_choice_1", l212.preferredChoice?.slotId)
        assertEquals(LabyrinthLinkElement.FIRE, l212.preferredChoice?.element)
        assertEquals(listOf(LabyrinthLinkElement.FIRE, LabyrinthLinkElement.WATER, LabyrinthLinkElement.LIGHT),
            l212.choices.map { it.element })
        assertEquals(listOf(1, 5, 3), l212.choices.map { it.priorityRank })
    }

    @Test
    fun `d6 shop frames expose shelf viewport items and dialog candidates`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()
        fun shop(name: String): LabyrinthShopObservation {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.SHOP, result.observation.state)
            return requireNotNull(result.shopObservation) { name }
        }
        fun LabyrinthShopObservation.item(slotId: String): LabyrinthShopItemMatch =
            items.first { it.slotId == slotId }

        // Top viewport: three relic goods on the first row, lower slots unresolved off-screen.
        for ((name, ids, statuses) in listOf(
            Triple("67_shop_page.png", listOf("33002", "22001", "14005"),
                listOf(LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE)),
            Triple("74_shop_refreshed.png", listOf("34003", "12005", "23002"),
                listOf(LabyrinthShopItemStatus.DISABLED, LabyrinthShopItemStatus.DISABLED, LabyrinthShopItemStatus.DISABLED)),
            Triple("146_area3_shop_page.png", listOf("23004", "23005", "15001"),
                listOf(LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE)),
            Triple("217_area4_shop_page.png", listOf("30001", "32006", "31006"),
                listOf(LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.DISABLED, LabyrinthShopItemStatus.DISABLED)),
            Triple("265_area5_shop_page.png", listOf("12004", "15001", "24001"),
                listOf(LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE)),
        )) {
            val shelf = shop(name)
            assertEquals(name, LabyrinthShopDialogState.NONE, shelf.dialogState)
            assertTrue("$name layoutReady", shelf.layoutReady)
            val viewport = requireNotNull(shelf.viewport) { name }
            assertTrue("$name viewport=$viewport", viewport.atTop && !viewport.atBottom && viewport.position == 0)
            assertEquals(name, 381, shelf.rowPitchPixels)
            if (name == "74_shop_refreshed.png") {
                assertTrue("$name refresh=${shelf.refreshButtonEnabledEvidence}", shelf.refreshButtonEnabledEvidence < 0.05)
            } else {
                assertTrue("$name refresh=${shelf.refreshButtonEnabledEvidence}", shelf.refreshButtonEnabledEvidence >= 0.95)
            }
            val top = listOf("shop_item_1", "shop_item_2", "shop_item_3").map { shelf.item(it) }
            assertEquals(name, ids, top.map { it.relicMatch?.relicId })
            assertEquals(name, statuses, top.map { it.status })
            assertTrue("$name $top", top.all {
                it.visibility == LabyrinthShopItemVisibility.FULL && it.kind == LabyrinthShopItemKind.RELIC &&
                    it.relicMatch?.recognized == true && it.titleRect != null
            })
            assertEquals(name, statuses.map { it == LabyrinthShopItemStatus.AVAILABLE }, top.map { it.purchasable })
            for (slot in listOf("shop_item_4", "shop_item_5", "shop_item_6")) {
                val item = shelf.item(slot)
                assertEquals("$name $slot", LabyrinthShopItemVisibility.UNRESOLVED, item.visibility)
                assertFalse("$name $slot", item.purchasable)
                assertNull("$name $slot", item.relicMatch)
                assertNull("$name $slot", item.titleRect)
            }
        }

        // Bottom viewport: the first row is partially away; the second row holds Taiwan role
        // imprints that the relic matcher only suspects as 40005 (ラビリンスオーソリティ).
        for (row in listOf(
            BottomRow("68_shop_scrolled.png", listOf(
                LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE),
                listOf("40005", "40005", "40005"), 506),
            BottomRow("69_shop_bottom.png", listOf(
                LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE),
                listOf("40005", "40005", "40005"), 504),
            BottomRow("72_shop_after_ok.png", listOf(
                LabyrinthShopItemStatus.DISABLED, LabyrinthShopItemStatus.DISABLED, LabyrinthShopItemStatus.DISABLED),
                listOf("40005", "40005", "33002"), 506),
            BottomRow("266_area5_shop_scrolled.png", listOf(
                LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE),
                listOf("40005", "40005", "40005"), 506),
            BottomRow("272_area5_shop_back.png", listOf(
                LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.AVAILABLE, LabyrinthShopItemStatus.DISABLED),
                listOf("40005", "40005", "32004"), 506),
        )) {
            val shelf = shop(row.name)
            assertEquals(row.name, LabyrinthShopDialogState.NONE, shelf.dialogState)
            assertTrue("${row.name} layoutReady", shelf.layoutReady)
            val viewport = requireNotNull(shelf.viewport) { row.name }
            assertTrue("${row.name} viewport=$viewport",
                !viewport.atTop && viewport.atBottom && viewport.position == 1000)
            for (slot in listOf("shop_item_1", "shop_item_2", "shop_item_3")) {
                val item = shelf.item(slot)
                assertEquals("${row.name} $slot", LabyrinthShopItemVisibility.PARTIAL, item.visibility)
                assertFalse("${row.name} $slot", item.purchasable)
                assertNull("${row.name} $slot", item.relicMatch)
            }
            val bottom = listOf("shop_item_4", "shop_item_5", "shop_item_6").map { shelf.item(it) }
            assertEquals(row.name, row.statuses, bottom.map { it.status })
            assertEquals(row.name, row.statuses.map { it == LabyrinthShopItemStatus.AVAILABLE },
                bottom.map { it.purchasable })
            assertEquals(row.name, row.suspected, bottom.map { it.relicMatch?.suspectedRelicId })
            assertEquals(row.name, listOf(125, 703, 1278), bottom.map { it.titleRect?.left })
            assertTrue("${row.name} $bottom", bottom.all { item ->
                val rect = item.titleRect
                val match = item.relicMatch
                item.visibility == LabyrinthShopItemVisibility.FULL && item.kind == LabyrinthShopItemKind.UNKNOWN &&
                    rect != null && rect.top == row.titleTop && rect.width == 390 && rect.height == 55 &&
                    match != null && !match.recognized && match.relicId == null &&
                    !match.suspectedDisplayName.isNullOrBlank() && !match.suspectedAttribute.isNullOrBlank() &&
                    match.confidence in 0.70..0.85 && match.rivalMargin < 0.05
            })
        }

        // Purchase confirmation dialogs keep their relic candidate (267 is the imprinted shelf).
        for ((name, candidate) in listOf(
            "70_shop_buy_confirm.png" to "33002",
            "147_area3_shop_buy_confirm.png" to "23004",
            "218_area4_shop_buy_confirm.png" to "30001",
            "267_area5_shop_buy_confirm.png" to null,
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.SHOP_PURCHASE_CONFIRMATION, result.observation.state)
            val shelf = requireNotNull(result.shopObservation) { name }
            assertEquals(name, LabyrinthShopDialogState.PURCHASE_CONFIRMATION, shelf.dialogState)
            assertEquals(name, candidate, shelf.purchaseCandidate?.relicId)
        }
        for (name in listOf(
            "71_shop_bought.png", "148_area3_shop_bought.png",
            "219_area4_shop_bought.png", "268_area5_shop_bought.png",
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.SHOP_PURCHASE_COMPLETE, result.observation.state)
            assertEquals(name, LabyrinthShopDialogState.PURCHASE_COMPLETE, result.shopObservation?.dialogState)
        }

        // Shop exit dialogs: 73 is the non-refund end variant, the later exits are retreat refunds.
        val exitWithoutRefund = processor.process(decode("73_shop_refresh.png"))
        assertEquals(LabyrinthEntryPageState.SHOP_EXIT_CONFIRMATION, exitWithoutRefund.observation.state)
        assertTrue("73 conf=${exitWithoutRefund.observation.confidence}", exitWithoutRefund.observation.confidence >= 0.80)
        assertEquals(LabyrinthShopDialogState.EXIT_CONFIRMATION, exitWithoutRefund.shopObservation?.dialogState)
        val nonRefund = requireNotNull(exitWithoutRefund.nodeMoveConfirmation) { "73 must expose the exit dialog" }
        assertEquals(LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END, nonRefund.variant)
        assertTrue("73 conf=${nonRefund.confidence}", nonRefund.confidence >= 0.85)
        assertEquals(EntryPixelRect(975, 690, 415, 105), nonRefund.confirmButtonRect)
        assertEquals(EntryPixelRect(545, 690, 415, 105), nonRefund.cancelButtonRect)
        for ((name, minimum) in listOf(
            "149_shop_exit_confirm_area3.png" to 0.90,
            "221_area4_shop_exit.png" to 0.90,
            "273_area5_shop_exit.png" to 0.95,
        )) {
            val result = processor.process(decode(name))
            assertEquals(name, LabyrinthEntryPageState.SHOP_EXIT_CONFIRMATION, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= minimum)
            assertEquals(name, LabyrinthShopDialogState.EXIT_CONFIRMATION, result.shopObservation?.dialogState)
            val refund = requireNotNull(result.nodeMoveConfirmation) { name }
            assertEquals(name, LabyrinthNodeMoveConfirmationVariant.RETREAT_REFUND, refund.variant)
            assertTrue("$name conf=${refund.confidence}", refund.confidence >= 0.90)
            assertEquals(name, 1182.5f, refund.confirmButtonRect.left + refund.confirmButtonRect.width / 2f, 0.01f)
            assertEquals(name, 742.5f, refund.confirmButtonRect.top + refund.confirmButtonRect.height / 2f, 0.01f)
        }
    }

    @Test
    fun `d6 failed page expiry anchor lands on the end button not skip`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()
        val tracker = SessionExpiryFrameTracker()

        val failed = processor.process(decode("206_area4_extreme_end.png"))
        assertEquals(LabyrinthEntryPageState.BATTLE_FAILED, failed.observation.state)
        assertEquals(EntryPixelRect(760, 937, 302, 90), failed.battleFailure?.endButtonRect)
        tracker.record(failed)
        assertEquals(ScreenPoint(911f, 982f), tracker.sessionInvalidationTrigger)
        assertFalse("failed frame must not look like an error popup", tracker.popupVisible)

        // 確認跳過 is the NON_REFUND_END variant: the tracker never yields its confirm point.
        val skip = processor.process(decode("208_area4_skip_confirm.png"))
        assertEquals(LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END, skip.nodeMoveConfirmation?.variant)
        tracker.record(skip)
        assertFalse("skip dialog must not look like an error popup", tracker.popupVisible)
        assertTrue("trigger=${tracker.sessionInvalidationTrigger}",
            tracker.sessionInvalidationTrigger != ScreenPoint(1182.5f, 742.5f))

        // Shop exit confirmation is not a session-expiry trigger page at all.
        val shopExit = processor.process(decode("73_shop_refresh.png"))
        assertEquals(LabyrinthShopDialogState.EXIT_CONFIRMATION, shopExit.shopObservation?.dialogState)
        tracker.record(shopExit)
        assertNull(tracker.sessionInvalidationTrigger)

        // The recorded retreat dialog confirms the refund (退票) button at the dialog centre.
        val retreat = processor.process(decode("278_retreat_dialog.png"))
        assertEquals(LabyrinthNodeMoveConfirmationVariant.RETREAT_REFUND, retreat.nodeMoveConfirmation?.variant)
        tracker.record(retreat)
        assertEquals(ScreenPoint(1182.5f, 742.5f), tracker.sessionInvalidationTrigger)
        assertFalse("retreat dialog must not look like an error popup", tracker.popupVisible)

        val lobby = processor.process(decode("279_lobby_after_retreat.png"))
        assertEquals(LabyrinthEntryPageState.DAWN_REALM_HOME_IDLE, lobby.observation.state)
        tracker.record(lobby)
        assertNotNull("lobby trigger must use the 我的主页 tab anchor", tracker.sessionInvalidationTrigger)
    }

    @Test
    fun `d6 event ocr aliases resolve the recorded event ids`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()
        val events = json.parseToJsonElement(File(assetsDir, "events.placeholder.json").readText())
            .jsonObject.getValue("events")
            .let { json.decodeFromJsonElement(ListSerializer(EventResource.serializer()), it) }
        val ocr = json.decodeFromString<LabyrinthEventOcrDocument>(
            File(assetsDir, "labyrinth-event-ocr.json").readText(),
        )
        // Raw text produced by docs/tw-ocr-events-1226.txt for the matching screenshots.
        val samples = listOf(
            Triple("43_event_page.png", "1103",
                "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓減益者\n想讓妨礙者\n成為夥伴！\n成為夥伴！\n" +
                    "減益者職階的\n妨礙者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200"),
            Triple("53_area2_event.png", "1107",
                "發現不可思議的石板！要怎麼辦？\n摸也\n噗吉\n小心接近吧\n沒關係吧……？\n全力揮～擊☆\n" +
                    "50%隨機職階的\n50%始源盧幣×1500\n50%★2迷宮遺物×1\n自選印記×1\n" +
                    "50%始源盧幣×2000\n50%★3迷宮遺物×1\n50%全自選印記×1"),
            Triple("89_event3.png", "1104",
                "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓攻擊者\n想讓破防者\n成為夥件！\n成為夥件！\n" +
                    "攻擊者職階的\n破防者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200"),
            Triple("116_area3_event_page.png", "1113",
                "發現了魔物們聚集的競技場！\n試試身手吧！\n與強敵間的戰鬥令人興奮\n" +
                    "挑戰戰鬥格子（NORMAL）\n挑戰戰鬥格子（EXTREME）\n的敵人\n的敵人\n+始源盧幣×400\n+始源盧幣×600"),
            Triple("192_area4_event_page.png", "1111",
                "能聽見箱子裡有聲音傳來……\n弟弟，\n哥哥，\n這邊這邊♪\n這邊喔\n始源盧幣×2000\n★1～3迷宮遺物×1"),
        )
        for ((name, expectedId, text) in samples) {
            val pixels = decode(name)
            val frame = processor.process(pixels)
            assertEquals(name, LabyrinthEntryPageState.EVENT_CHOICE, frame.observation.state)
            val bitmap = NativeBitmap.create(pixels.pixels, pixels.width, pixels.height)
            try {
                var now = 0L
                val resolver = LabyrinthEventChoiceResolver(
                    data = LabyrinthEventRecognitionData(events, ocr),
                    submitTextRead = { _, done -> done(text) },
                    elapsedMillis = { now },
                )
                var observation: LabyrinthEventChoiceObservation? = null
                for (step in 1..12) {
                    now += 2_000L
                    val result = resolver.resolve(bitmap, frame, sceneEpoch = 1L, submittedAt = 0L, capturedAt = now)
                    observation = result.eventChoiceSelection
                    if (observation?.event?.id == expectedId && observation?.trusted == true) break
                }
                assertEquals(name, expectedId, observation?.event?.id)
                assertTrue("$name trusted=${observation?.trusted}", observation?.trusted == true)
                assertEquals(name, true, observation?.catalogMatched)
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun `d6 shop titles resolve relics and taiwan role imprints for purchase`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val processor = fullProcessor()

        // 區域 3 商店：三枚顶行遗物经台服标题确认后均为 READY，三号位 ★1 回生杖可购买。
        val area3 = resolveShop(processor, "146_area3_shop_page.png", listOf("天擊之弓", "吸收戰斧", "回生杖"))
        assertEquals(confirmedReads("天擊之弓", "吸收戰斧", "回生杖"), area3.calls)
        val a3Top = listOf("shop_item_1", "shop_item_2", "shop_item_3").map { area3.shop.item(it) }
        assertEquals(listOf("23004", "23005", "15001"), a3Top.map { it.relicMatch?.relicId })
        assertEquals(listOf("天擊之弓", "吸收戰斧", "回生杖"), a3Top.map { it.titleText })
        assertTrue("$a3Top", a3Top.all {
            it.kind == LabyrinthShopItemKind.RELIC && it.categoryState == LabyrinthShopCategoryState.READY &&
                it.purchasable && !it.imprintLabelPending && it.roleImprintLabel == null &&
                it.relicMatch?.displayName?.isNotBlank() == true &&
                !it.relicMatch?.attribute.isNullOrBlank() && (it.relicMatch?.rarity ?: 0) > 0
        })
        for (slot in listOf("shop_item_4", "shop_item_5", "shop_item_6")) {
            assertNull("146 $slot must stay unresolved without OCR", area3.shop.item(slot).titleText)
        }
        val a3Decision = LabyrinthShopPolicy().decide(
            currentArea = 3, items = area3.shop.items, acquired = emptyList(),
            refreshAvailable = true, relicPurchasesInCycle = 0, coinBalance = 3_000,
        )
        val a3Buy = a3Decision as? LabyrinthShopDecision.BuyRelic
        assertNotNull("146 decision=$a3Decision", a3Buy)
        assertEquals("shop_item_3", a3Buy?.item?.slotId)
        assertEquals("15001", a3Buy?.relicDecision?.choice?.relicId)

        // 區域 4 商店：只有一号位可购买，售罄位不进入标题 OCR。
        val area4 = resolveShop(processor, "217_area4_shop_page.png", listOf("元素激流寶珠"))
        assertEquals(confirmedReads("元素激流寶珠"), area4.calls)
        val a4Stock = area4.shop.item("shop_item_1")
        assertEquals("30001", a4Stock.relicMatch?.relicId)
        assertEquals(LabyrinthShopItemKind.RELIC, a4Stock.kind)
        assertEquals(LabyrinthShopCategoryState.READY, a4Stock.categoryState)
        assertEquals("元素激流寶珠", a4Stock.titleText)
        for (slot in listOf("shop_item_2", "shop_item_3")) {
            val item = area4.shop.item(slot)
            assertEquals("217 $slot", LabyrinthShopItemStatus.DISABLED, item.status)
            assertNull("217 $slot must not be read by OCR", item.titleText)
        }

        // 區域 5 商店顶行：三枚遗物标题均确认。
        val area5 = resolveShop(processor, "265_area5_shop_page.png", listOf("破防帽消解", "回生杖", "進化耳環"))
        assertEquals(confirmedReads("破防帽消解", "回生杖", "進化耳環"), area5.calls)
        val a5Top = listOf("shop_item_1", "shop_item_2", "shop_item_3").map { area5.shop.item(it) }
        assertEquals(listOf("12004", "15001", "24001"), a5Top.map { it.relicMatch?.relicId })
        assertTrue("$a5Top", a5Top.all {
            it.kind == LabyrinthShopItemKind.RELIC && it.categoryState == LabyrinthShopCategoryState.READY && it.purchasable
        })

        // 區域 5 商店底行（266）：三格都是台服职能印记，选择印记会打开角色选择，随机印记直接给予。
        val scrolled = resolveShop(
            processor, "266_area5_shop_scrolled.png",
            listOf("治療者職階的自選印記", "攻擊者職階的隨機印記", "破防者職階的隨機印記"),
        )
        assertEquals(confirmedReads("治療者職階的自選印記", "攻擊者職階的隨機印記", "破防者職階的隨機印記"), scrolled.calls)
        val imprints = listOf("shop_item_4", "shop_item_5", "shop_item_6").map { scrolled.shop.item(it) }
        assertEquals(listOf("治疗型职能印记", "攻击型职能印记", "破防型职能印记"), imprints.map { it.roleImprintLabel })
        assertEquals(listOf(true, false, false), imprints.map { it.choiceRoleImprint })
        assertTrue("$imprints", imprints.all {
            it.kind == LabyrinthShopItemKind.ROLE_IMPRINT && it.categoryState == LabyrinthShopCategoryState.READY &&
                it.purchasable && it.relicMatch == null && !it.imprintLabelPending
        })
        val imprintDecision = LabyrinthShopPolicy().decide(
            currentArea = 5, items = scrolled.shop.items, acquired = emptyList(),
            refreshAvailable = false, relicPurchasesInCycle = 0, coinBalance = 3_000,
        )
        val buyImprint = imprintDecision as? LabyrinthShopDecision.BuyRoleImprint
        assertNotNull("266 decision=$imprintDecision", buyImprint)
        assertEquals("shop_item_5", buyImprint?.item?.slotId)
        assertEquals("攻击型职能印记", buyImprint?.label)
        assertFalse("a random imprint grants the role without a picker", buyImprint?.opensRolePicker ?: true)

        // 区域 5 商店回看（272）：末位已售罄，只读前两格印记并同样选中随机印记。
        val back = resolveShop(processor, "272_area5_shop_back.png", listOf("治療者職階的自選印記", "攻擊者職階的隨機印記"))
        assertEquals(confirmedReads("治療者職階的自選印記", "攻擊者職階的隨機印記"), back.calls)
        assertEquals(LabyrinthShopItemKind.ROLE_IMPRINT, back.shop.item("shop_item_4").kind)
        assertTrue(back.shop.item("shop_item_4").choiceRoleImprint)
        val randomImprint = back.shop.item("shop_item_5")
        assertEquals("攻击型职能印记", randomImprint.roleImprintLabel)
        assertFalse(randomImprint.choiceRoleImprint)
        val soldOut = back.shop.item("shop_item_6")
        assertEquals(LabyrinthShopItemStatus.DISABLED, soldOut.status)
        assertNull(soldOut.titleText)
        val backDecision = LabyrinthShopPolicy().decide(
            currentArea = 5, items = back.shop.items, acquired = emptyList(),
            refreshAvailable = false, relicPurchasesInCycle = 0, coinBalance = 3_000,
        )
        val backBuy = backDecision as? LabyrinthShopDecision.BuyRoleImprint
        assertNotNull("272 decision=$backDecision", backBuy)
        assertEquals("shop_item_5", backBuy?.item?.slotId)
        assertFalse(backBuy?.opensRolePicker ?: true)
    }

    @Test
    fun `d6 healer picker selects the eighth slot without character icons`() {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
        val empty = fullProcessor().process(decode("269_area5_shop_after_buy.png"))
        assertEquals(LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION, empty.observation.state)
        assertTrue("269 conf=${empty.observation.confidence}", empty.observation.confidence >= 0.95)
        val emptyRoster = requireNotNull(empty.openingCharacterSelection) { "269 must expose the opening roster" }
        assertEquals(LabyrinthBattleTeamRecognitionState.STABLE, emptyRoster.recognitionState)
        assertEquals(19, emptyRoster.visibleCharacters.size)
        assertEquals("available_row_1_1", emptyRoster.visibleCharacters.first().slotId)
        assertEquals("available_row_3_3", emptyRoster.visibleCharacters.last().slotId)
        assertTrue("269 selected=${emptyRoster.visibleCharacters.filter { it.selected }}",
            emptyRoster.visibleCharacters.none { it.selected })
        assertTrue("269 matches=${empty.characterMatches}", empty.characterMatches.all { it.characterId == null && !it.trusted })

        val picked = fullProcessor().process(decode("270_area5_healer_picked.png"))
        assertEquals(LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION, picked.observation.state)
        val pickedRoster = requireNotNull(picked.openingCharacterSelection) { "270 must expose the opening roster" }
        assertEquals(LabyrinthBattleTeamRecognitionState.STABLE, pickedRoster.recognitionState)
        assertEquals(19, pickedRoster.visibleCharacters.size)
        assertEquals(listOf("available_row_1_8"), pickedRoster.visibleCharacters.filter { it.selected }.map { it.slotId })
        assertTrue("270 selected=${pickedRoster.selectedCharacters}", pickedRoster.selectedCharacters.isEmpty())
        assertTrue("270 matches=${picked.characterMatches}", picked.characterMatches.isEmpty())

        // The shared processor debounces a second roster frame; a fresh frame is required for picks.
        val shared = fullProcessor()
        val first = shared.process(decode("269_area5_shop_after_buy.png"))
        assertEquals(LabyrinthBattleTeamRecognitionState.STABLE, first.openingCharacterSelection?.recognitionState)
        val second = shared.process(decode("270_area5_healer_picked.png"))
        assertEquals(LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION, second.observation.state)
        assertEquals(LabyrinthBattleTeamRecognitionState.WAITING_FOR_STABILITY, second.openingCharacterSelection?.recognitionState)
        assertTrue(second.openingCharacterSelection?.visibleCharacters.orEmpty().isEmpty())
    }

    @Test
    fun `d6 entry flow through session executes every action and hands over at node selection`() = runBlocking {
        assumeTrue("taiwan D6 captures are missing", d6CaptureDir.isDirectory)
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
                val frame = processEntryFrame(name)
                now += 3_000L
                val before = fixture.calls.get()
                fixture.feed(frame, at = now)
                fixture.awaitActions()
                assertEquals("$name action count", before + 1, fixture.calls.get())
                assertEquals(name, expectedLabel, fixture.session.state.value.lastActionLabel)
            }

            feedAndExpect("00_adventure.png", "打开黎明界迷宫")
            feedAndExpect("01_lobby.png", "点击出发")
            feedAndExpect("02_guild_select.png", "选择台服公会「美食殿堂」并进入出发确认")
            feedAndExpect("03_depart_confirm.png", "确认台服难度 6 出发（消耗 1 张迷宫通行证）")
            feedAndExpect("05_role_select.png", "关闭台服出发奖励界面")
            feedAndExpect("06_role_select.png", "选择初始角色1/3（available_row_1_1）")
            feedAndExpect("07_role_3picked.png", "邀请三个初始角色")
            feedAndExpect("08_joined.png", "关闭角色加入结果")

            val map = processEntryFrame("09_map_start.png")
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

    private data class BottomRow(
        val name: String,
        val statuses: List<LabyrinthShopItemStatus>,
        val suspected: List<String?>,
        val titleTop: Int,
    )

    private data class ResolvedShop(
        val shop: LabyrinthShopObservation,
        val calls: List<String?>,
    )

    private fun LabyrinthShopObservation.item(slotId: String): LabyrinthShopItemMatch =
        items.first { it.slotId == slotId }

    /** The serial OCR scheduler reads every slot twice before its title is confirmed. */
    private fun confirmedReads(vararg titles: String): List<String> = titles.toList() + titles.toList()

    private fun resolveShop(
        processor: LabyrinthEntryFrameProcessor,
        name: String,
        titles: List<String>,
    ): ResolvedShop {
        val pixels = decode(name)
        val frame = processor.process(pixels)
        assertEquals(name, LabyrinthEntryPageState.SHOP, frame.observation.state)
        val bitmap = NativeBitmap.create(pixels.pixels, pixels.width, pixels.height)
        val queue = ArrayDeque(titles + titles)
        val calls = mutableListOf<String?>()
        var tick = 5_000L
        val resolver = LabyrinthShopItemResolver(
            submitTextRead = { _, done ->
                val title = queue.removeFirstOrNull()
                if (title != null) calls += title
                tick += 400L
                done(title)
            },
            clock = { tick },
        )
        try {
            // A slot only becomes READY on the frame after its crop has been read; the second
            // pass confirms the cached text while the fourth-to-sixth slots stay unread.
            var resolved = frame
            repeat(2) { resolved = resolver.resolve(bitmap, resolved, capturedAt = tick) }
            return ResolvedShop(requireNotNull(resolved.shopObservation) { name }, calls.toList())
        } finally {
            bitmap.recycle()
        }
    }

    private fun fullProcessor(): LabyrinthEntryFrameProcessor = LabyrinthEntryFrameProcessor(
        templates = templates,
        linkChoiceRecognizer = LabyrinthLinkChoiceRecognizer(loadLinkChoiceTemplates()),
        relicChoiceRecognizer = LabyrinthRelicRecognizer(relicTemplates),
        shopRecognizer = LabyrinthShopRecognizer(
            buyButtonTemplate = readImage(File(assetsDir, "vision/shop/shop_buy_button.png")),
            relicTemplates = relicTemplates,
        ),
        nodeScanRequested = { false },
    )

    private fun processEntryFrame(name: String): LabyrinthEntryFrameResult {
        val file = File(d6CaptureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return LabyrinthEntryFrameProcessor(
            templates = templates,
            nodeScanRequested = { false },
        ).process(readImage(file))
    }

    private fun decode(name: String): PixelImage {
        val file = File(d6CaptureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return readImage(file)
    }

    private fun loadRelicTemplates(): List<LabyrinthRelicTemplate> {
        val relics = json.parseToJsonElement(File(assetsDir, "relics.laby-workbook.json").readText())
            .jsonObject["relics"]!!.jsonArray
            .map { json.decodeFromJsonElement<RelicResource>(it) }
            .associateBy(RelicResource::id)
        val icons = json.decodeFromString<GameIconPackDocument>(File(assetsDir, "icons.json").readText())
        return icons.relicIcons.mapNotNull { icon ->
            val relic = relics[icon.ownerId] ?: return@mapNotNull null
            LabyrinthRelicTemplate(
                relicId = relic.id,
                displayName = relic.name.ifBlank { relic.id },
                attribute = relic.mark.ifBlank { relic.tags.firstOrNull().orEmpty() }.ifBlank { "特殊" },
                attributeBonus = relic.markBonus,
                effect = relic.effect,
                rarity = relic.rarity.toIntOrNull() ?: 0,
                image = readImage(File(assetsDir, icon.file)),
            )
        }
    }

    private fun loadLinkChoiceTemplates(): List<LabyrinthLinkChoiceElementTemplate> =
        listOf(
            LabyrinthLinkElement.FIRE to "fire",
            LabyrinthLinkElement.DARK to "dark",
            LabyrinthLinkElement.LIGHT to "light",
            LabyrinthLinkElement.WIND to "wind",
            LabyrinthLinkElement.WATER to "water",
        ).map { (element, name) ->
            LabyrinthLinkChoiceElementTemplate(
                element,
                readImage(File(assetsDir, "vision/link_choice/element_$name.png")),
            )
        }

    private fun loadTemplates(): LabyrinthEntryTemplateSet {
        val all = LabyrinthEntryTemplateLoader.TEMPLATE_PATHS + LabyrinthEntryTemplateLoader.OPTIONAL_TEMPLATE_PATHS
        val values = all.mapNotNull { (id, path) ->
            val relative = path.removePrefix("resource-packs/").substringAfter('/')
            val file = File(assetsDir, relative)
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
