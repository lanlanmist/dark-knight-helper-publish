package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.automation.AutomationAction
import com.landosol.toolbox.automation.ScreenPoint
import com.landosol.toolbox.gamedata.CharacterResource
import com.landosol.toolbox.gamedata.GameIconPackDocument
import com.landosol.toolbox.labyrinth.LabyrinthCharacterAttribute
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionDecision
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionKind
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionPlanner
import com.landosol.toolbox.labyrinth.LabyrinthEntryActionPlannerConfig
import com.landosol.toolbox.labyrinth.LabyrinthRoleDecisionDataParser
import com.landosol.toolbox.labyrinth.LabyrinthRoleDecisionDataResult
import com.landosol.toolbox.labyrinth.labyrinthIsRoleRewardPage
import com.landosol.toolbox.vision.NativeBitmapCodec
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Pins the tw-sonet visual templates to real Taiwan-server captures (`docs/captures/2026-12-25`
 * for the entry flow, `docs/captures/2026-12-26` for the D6 shop / EX-gear / failure run).
 *
 * The resource pack is loaded straight from `tw-sonet` without touching `ResourcePacks.activeId`,
 * so the default `cn-bilibili` behaviour stays untouched in the same test JVM.
 */
class TwEntryTemplateRegressionTest {
    private val repoRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(8)
        .firstOrNull { File(it, "docs/captures/2026-12-25").isDirectory }
        ?: File(".").canonicalFile
    private val captureDir = File(repoRoot, "docs/captures/2026-12-25")
    private val d6CaptureDir = File(repoRoot, "docs/captures/2026-12-26")
    private val coreDir = File(repoRoot, "desktop/desktop/core")
        .takeIf { File(it, "src/main/resources/assets/resource-packs/tw-sonet").isDirectory }
        ?: File(".").canonicalFile

    private val processor by lazy {
        LabyrinthEntryFrameProcessor(
            templates = loadTemplates(),
            nodeScanRequested = { false },
        )
    }

    @Test
    fun `entry flow pages are recognised from taiwan captures`() {
        val pages = listOf(
            "00_home.png" to (LabyrinthEntryPageState.HOME to 0.60),
            "01_adventure.png" to (LabyrinthEntryPageState.ADVENTURE to 0.95),
            "02_labyrinth_lobby.png" to (LabyrinthEntryPageState.DAWN_REALM_HOME_IDLE to 0.95),
            "49_role_select.png" to (LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION to 0.95),
            "50_role_3picked.png" to (LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION to 0.95),
            "51_after_invite.png" to (LabyrinthEntryPageState.CHARACTER_JOINED to 0.95),
            "55_map_area1.png" to (LabyrinthEntryPageState.NODE_SELECTION to 0.75),
            "57_after_move_ok.png" to (LabyrinthEntryPageState.BATTLE_CHALLENGE to 0.95),
            "59_after_challenge.png" to (LabyrinthEntryPageState.BATTLE_TEAM_SELECTION to 0.80),
            "61_team_built.png" to (LabyrinthEntryPageState.BATTLE_TEAM_SELECTION to 0.60),
            "63_battle_b.png" to (LabyrinthEntryPageState.BATTLE_IN_PROGRESS to 0.95),
            "67_after_win.png" to (LabyrinthEntryPageState.BATTLE_RESULT to 0.95),
            "70_after_step2.png" to (LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION to 0.95),
            "76_mark_1.png" to (LabyrinthEntryPageState.LINK_CHOICE to 0.95),
            "84_node2_preview.png" to (LabyrinthEntryPageState.BATTLE_CHALLENGE to 0.95),
            "93_after_win2_step2.png" to (LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION to 0.95),
            "99_event_a.png" to (LabyrinthEntryPageState.EVENT_CHOICE to 0.95),
            "104_relic_a.png" to (LabyrinthEntryPageState.RELIC_CHOICE to 0.95),
            "105_relic_picked.png" to (LabyrinthEntryPageState.ITEM_REWARD to 0.95),
        )
        assumeTrue("taiwan captures are missing", captureDir.isDirectory)
        for ((name, expectation) in pages) {
            val (state, minimum) = expectation
            val result = process(name)
            assertEquals(name, state, result.observation.state)
            assertTrue(
                "$name conf=${result.observation.confidence} scores=${result.observation.stateScores}",
                result.observation.confidence >= minimum,
            )
        }
    }

    @Test
    fun `role selection counts and invite button separate empty from complete`() {
        val none = process("49_role_select.png").observation.anchorScores
        val complete = process("50_role_3picked.png").observation.anchorScores

        assertTrue("none=$none", none[EntryAnchorId.SELECTION_COUNT_NONE_STANDARD] >= 0.95)
        assertTrue("none=$none", none[EntryAnchorId.INVITE_DISABLED_STANDARD] >= 0.95)
        assertTrue(
            "none=$none",
            none[EntryAnchorId.SELECTION_COUNT_NONE_STANDARD] > none[EntryAnchorId.SELECTION_COUNT_COMPLETE_STANDARD],
        )
        assertTrue(
            "none=$none",
            none[EntryAnchorId.INVITE_DISABLED_STANDARD] > none[EntryAnchorId.INVITE_ENABLED_STANDARD],
        )
        assertTrue("complete=$complete", complete[EntryAnchorId.SELECTION_COUNT_COMPLETE_STANDARD] >= 0.95)
        assertTrue("complete=$complete", complete[EntryAnchorId.INVITE_ENABLED_STANDARD] >= 0.95)
        assertTrue(
            "complete=$complete",
            complete[EntryAnchorId.SELECTION_COUNT_COMPLETE_STANDARD] > complete[EntryAnchorId.SELECTION_COUNT_NONE_STANDARD],
        )
        assertTrue(
            "complete=$complete",
            complete[EntryAnchorId.INVITE_ENABLED_STANDARD] > complete[EntryAnchorId.INVITE_DISABLED_STANDARD],
        )
    }

    @Test
    fun `map controls and result buttons are recognised on taiwan captures`() {
        val mapAnchors = process("55_map_area1.png").observation.anchorScores
        for (id in listOf(
            EntryAnchorId.NODE_CHARACTERS_STANDARD,
            EntryAnchorId.NODE_RELICS_STANDARD,
            EntryAnchorId.NODE_RETREAT_STANDARD,
            EntryAnchorId.NODE_RETURN_STANDARD,
        )) {
            assertTrue("$id=${mapAnchors[id]}", mapAnchors[id] >= 0.95)
        }
        val resultAnchors = process("67_after_win.png").observation.anchorScores
        assertTrue("result=$resultAnchors", resultAnchors[EntryAnchorId.BATTLE_RESULT_NEXT_BUTTON] >= 0.95)
        assertTrue("result=$resultAnchors", resultAnchors[EntryAnchorId.BATTLE_RESULT_REWARD_BANNER] >= 0.95)
        val relicAnchors = process("104_relic_a.png").observation.anchorScores
        assertTrue("relic=$relicAnchors", relicAnchors[EntryAnchorId.RELIC_CHOICE_INSTRUCTION] >= 0.95)
        assertTrue("relic=$relicAnchors", relicAnchors[EntryAnchorId.LINK_CHOICE_REMAINING] >= 0.95)
        val rewardAnchors = process("105_relic_picked.png").observation.anchorScores
        assertTrue("reward=$rewardAnchors", rewardAnchors[EntryAnchorId.ITEM_REWARD_TITLE] >= 0.95)
        assertTrue("reward=$rewardAnchors", rewardAnchors[EntryAnchorId.ITEM_REWARD_INSTRUCTION] >= 0.95)
        assertTrue("reward=$rewardAnchors", rewardAnchors[EntryAnchorId.ITEM_REWARD_CLOSE] >= 0.95)
    }

    @Test
    fun `end of run dialogs keep their refund variants on taiwan captures`() {
        val expected = linkedMapOf(
            "56_node_tap.png" to LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            "75_pink_node_confirm.png" to LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            "83_node2_confirm.png" to LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            "98_event_confirm.png" to LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            "103_cube_confirm2.png" to LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            "110_retreat_dialog.png" to LabyrinthNodeMoveConfirmationVariant.RETREAT_REFUND,
        )
        for ((name, variant) in expected) {
            val observation = process(name).nodeMoveConfirmation
            assertNotNull("$name must expose the two button dialog", observation)
            assertEquals(name, variant, observation?.variant)
            assertTrue("$name conf=${observation?.confidence}", (observation?.confidence ?: 0.0) >= 0.85)
        }
        val rewardDialog = process("108_return_reward_dialog.png").nodeMoveConfirmation
        assertNotNull("108 must still be classified as a two button dialog", rewardDialog)
        assertEquals(LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END, rewardDialog?.variant)
        // The guild selection / departure pages are not node confirmations at all.
        for (name in listOf("03_guild_select.png", "45_guild_d6.png", "46_depart_confirm_d6.png")) {
            assertNull(name, process(name).nodeMoveConfirmation)
        }
    }

    @Test
    fun `character join reward and link mark pages stay distinct from opening selection and relic choice`() {
        assertTrue("49 must not be a role reward page", !labyrinthIsRoleRewardPage(process("49_role_select.png")))
        for (name in listOf("70_after_step2.png", "93_after_win2_step2.png")) {
            val result = process(name)
            assertTrue("$name must be classified as a role reward page", labyrinthIsRoleRewardPage(result))
            val anchors = result.observation.anchorScores
            assertTrue("$name title=${anchors[EntryAnchorId.ROLE_REWARD_TITLE]}",
                anchors[EntryAnchorId.ROLE_REWARD_TITLE] >= 0.95)
            assertTrue("$name instruction=${anchors[EntryAnchorId.ROLE_REWARD_INSTRUCTION]}",
                anchors[EntryAnchorId.ROLE_REWARD_INSTRUCTION] >= 0.95)
            assertTrue("$name select=${anchors[EntryAnchorId.ROLE_REWARD_SELECT_BUTTON]}",
                anchors[EntryAnchorId.ROLE_REWARD_SELECT_BUTTON] >= 0.95)
        }
        for (name in listOf("76_mark_1.png", "77_mark_2.png")) {
            val result = process(name)
            assertEquals(name, LabyrinthEntryPageState.LINK_CHOICE, result.observation.state)
            val anchors = result.observation.anchorScores
            assertTrue("$name instruction=${anchors[EntryAnchorId.LINK_CHOICE_INSTRUCTION]}",
                anchors[EntryAnchorId.LINK_CHOICE_INSTRUCTION] >= 0.95)
            assertTrue("$name signature=${anchors[EntryAnchorId.LINK_CHOICE_CARD_SIGNATURE]}",
                anchors[EntryAnchorId.LINK_CHOICE_CARD_SIGNATURE] >= 0.85)
        }
        val relic = process("104_relic_a.png")
        assertEquals(LabyrinthEntryPageState.RELIC_CHOICE, relic.observation.state)
        assertTrue(
            "104 link=${relic.observation.anchorScores[EntryAnchorId.LINK_CHOICE_INSTRUCTION]}",
            relic.observation.anchorScores[EntryAnchorId.LINK_CHOICE_INSTRUCTION] <
                relic.observation.anchorScores[EntryAnchorId.RELIC_CHOICE_INSTRUCTION],
        )
        for (name in listOf("57_after_move_ok.png", "84_node2_preview.png")) {
            val anchors = process(name).observation.anchorScores
            assertTrue("$name button=${anchors[EntryAnchorId.BATTLE_CHALLENGE_BUTTON]}",
                anchors[EntryAnchorId.BATTLE_CHALLENGE_BUTTON] >= 0.95)
        }
    }

    @Test
    fun `taiwan entry guild difficulty depart and reward pages keep their states and digit contract`() {
        // Difficulty 6 guild selection pages, including every carousel stop after swiping away.
        for (name in listOf(
            "45_guild_d6.png", "120_guild_select_again.png", "121_state_check.png",
            "122_stop2.png", "123_stop3.png", "124_stop4.png", "125_stop5.png",
            "126_back_left.png", "127_after_gcaps.png",
        )) {
            val result = process(name)
            assertEquals(name, LabyrinthEntryPageState.TW_GUILD_SELECTION, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
            val anchors = result.observation.anchorScores
            val six = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SIX]
            val seven = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN]
            val nine = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_NINE]
            assertTrue("$name six=$six seven=$seven nine=$nine", six >= 0.95 && six - maxOf(seven, nine) >= 0.08)
            assertTrue("$name six=$six seven=$seven nine=$nine", nine <= 0.90 && seven <= 0.90)
        }
        // Difficulty 9 guild selection pages: the 6 template must stay clearly behind the 9.
        for (name in listOf(
            "03_guild_select.png", "04_guild_scroll1.png", "05_guild_scroll2.png",
            "06_guild_scroll3.png", "07_guild_scroll4.png", "08_guild_scroll5.png",
            "09_guild_scroll6.png",
        )) {
            val result = process(name)
            assertEquals(name, LabyrinthEntryPageState.TW_GUILD_SELECTION, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
            val anchors = result.observation.anchorScores
            val six = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SIX]
            val seven = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN]
            val nine = anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_NINE]
            assertTrue("$name six=$six seven=$seven nine=$nine", nine >= 0.95 && nine - maxOf(six, seven) >= 0.08)
            assertTrue("$name six=$six seven=$seven nine=$nine", six <= 0.90 && seven <= 0.90)
        }
        // 难度 7 公会选择页（2026-12-26 切换后）：7 模板 1.0，6/9 都低于 0.20。
        val guildD7 = processD6("285_after_change.png")
        assertEquals(LabyrinthEntryPageState.TW_GUILD_SELECTION, guildD7.observation.state)
        assertTrue("285 conf=${guildD7.observation.confidence}", guildD7.observation.confidence >= 0.95)
        val guildD7Anchors = guildD7.observation.anchorScores
        assertTrue(
            "285 six=${guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SIX]} " +
                "seven=${guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN]} " +
                "nine=${guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_NINE]}",
            guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN] >= 0.95 &&
                guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN] -
                maxOf(
                    guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_SIX],
                    guildD7Anchors[EntryAnchorId.TW_GUILD_DIFFICULTY_NINE],
                ) >= 0.08,
        )
        assertTrue("285 gourmet=${guildD7Anchors[EntryAnchorId.TW_GUILD_GOURMET_NAME]}",
            guildD7Anchors[EntryAnchorId.TW_GUILD_GOURMET_NAME] >= 0.90)
        assertTrue("285 select=${guildD7Anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON]}",
            guildD7Anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON] >= 0.90)
        // 停靠位 2（破曉之星）名牌与「進行選擇」按钮：与停靠位 1 同时可见。
        assertTrue("285 dawnstar=${guildD7Anchors[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME]}",
            guildD7Anchors[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME] >= 0.90)
        assertTrue("285 dawnstar_select=${guildD7Anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR]}",
            guildD7Anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR] >= 0.90)
        // Only the first carousel stop exposes both the 美食殿堂 name plate and the select button.
        val gourmet = process("45_guild_d6.png").observation.anchorScores
        assertTrue("45=$gourmet", gourmet[EntryAnchorId.TW_GUILD_GOURMET_NAME] >= 0.90)
        assertTrue("45=$gourmet", gourmet[EntryAnchorId.TW_GUILD_SELECT_BUTTON] >= 0.90)
        for (name in listOf("122_stop2.png", "123_stop3.png", "124_stop4.png", "125_stop5.png")) {
            val anchors = process(name).observation.anchorScores
            assertTrue("$name gourmet=${anchors[EntryAnchorId.TW_GUILD_GOURMET_NAME]}",
                anchors[EntryAnchorId.TW_GUILD_GOURMET_NAME] < 0.45)
            assertTrue("$name select=${anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON]}",
                anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON] < 0.45)
        }
        val backLeft = process("126_back_left.png").observation.anchorScores
        assertTrue("126=$backLeft", backLeft[EntryAnchorId.TW_GUILD_GOURMET_NAME] >= 0.70)
        assertTrue("126=$backLeft", backLeft[EntryAnchorId.TW_GUILD_SELECT_BUTTON] >= 0.70)
        // 首站同时露出停靠位 1（美食殿堂）与停靠位 2（破曉之星），因此 guild 2 路线可直接点 dock2；
        // 后段停靠帧上 dock2 已移出固定 ROI，两套锚点都必须失效，planner 才会滑回开头。
        assertTrue("45 dawnstar=$gourmet", gourmet[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME] >= 0.90)
        assertTrue("45 dawnstar_select=$gourmet", gourmet[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR] >= 0.90)
        assertTrue("126=$backLeft", backLeft[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME] >= 0.70)
        assertTrue("126=$backLeft", backLeft[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR] >= 0.70)
        for (name in listOf("122_stop2.png", "123_stop3.png", "124_stop4.png", "125_stop5.png")) {
            val anchors = process(name).observation.anchorScores
            assertTrue("$name dawnstar=${anchors[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME]}",
                anchors[EntryAnchorId.TW_GUILD_DAWNSTAR_NAME] < 0.45)
            assertTrue("$name dawnstar_select=${anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR]}",
                anchors[EntryAnchorId.TW_GUILD_SELECT_BUTTON_DAWNSTAR] < 0.45)
        }

        for (name in listOf(
            "10_difficulty_list.png", "41_diff_top.png", "42_diff_d6_view.png",
            "43_diff_d6_view2.png", "44_diff_d6_selected.png",
        )) {
            val result = process(name)
            assertEquals(name, LabyrinthEntryPageState.TW_DIFFICULTY_SELECTION, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
        }

        val departD6 = process("46_depart_confirm_d6.png")
        assertEquals(LabyrinthEntryPageState.TW_DEPART_CONFIRMATION, departD6.observation.state)
        assertTrue("46 conf=${departD6.observation.confidence}", departD6.observation.confidence >= 0.95)
        val departD6Anchors = departD6.observation.anchorScores
        assertTrue(
            "46 six=${departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX]} " +
                "seven=${departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN]} " +
                "nine=${departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE]}",
            departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX] >= 0.95 &&
                departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX] -
                maxOf(
                    departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN],
                    departD6Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE],
                ) >= 0.08,
        )
        val departD9 = process("23_depart_confirm.png")
        assertEquals(LabyrinthEntryPageState.TW_DEPART_CONFIRMATION, departD9.observation.state)
        val departD9Anchors = departD9.observation.anchorScores
        assertTrue(
            "23 six=${departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX]} " +
                "seven=${departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN]} " +
                "nine=${departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE]}",
            departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE] >= 0.95 &&
                departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE] -
                maxOf(
                    departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX],
                    departD9Anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN],
                ) >= 0.08,
        )
        // 难度 7 出发确认框（334 / 321，慈樂之音）：7 模板 1.0，6/9 都低于 0.30。
        for (name in listOf("334_confirm.png", "321_d7_confirm_chorus.png")) {
            val departD7 = processD6(name)
            assertEquals(name, LabyrinthEntryPageState.TW_DEPART_CONFIRMATION, departD7.observation.state)
            assertTrue("$name conf=${departD7.observation.confidence}", departD7.observation.confidence >= 0.95)
            val anchors = departD7.observation.anchorScores
            assertTrue(
                "$name six=${anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX]} " +
                    "seven=${anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN]} " +
                    "nine=${anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE]}",
                anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN] >= 0.95 &&
                    anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SEVEN] -
                    maxOf(
                        anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_SIX],
                        anchors[EntryAnchorId.TW_DEPART_DIFFICULTY_NINE],
                    ) >= 0.08,
            )
        }

        // 「出發獎勵」 shares the item-reward close button but not its title; the relic reward
        // popup (105) must stay ITEM_REWARD and never look like the departure reward.
        val departReward = process("25_after_depart_7s.png")
        assertEquals("25 must be the departure reward page", LabyrinthEntryPageState.TW_DEPART_REWARD,
            departReward.observation.state)
        assertTrue("25 conf=${departReward.observation.confidence}", departReward.observation.confidence >= 0.95)
        val rewardAnchors = departReward.observation.anchorScores
        assertTrue("25 title=${rewardAnchors[EntryAnchorId.TW_DEPART_REWARD_TITLE]}",
            rewardAnchors[EntryAnchorId.TW_DEPART_REWARD_TITLE] >= 0.95)
        assertTrue("25 close=${rewardAnchors[EntryAnchorId.ITEM_REWARD_CLOSE]}",
            rewardAnchors[EntryAnchorId.ITEM_REWARD_CLOSE] >= 0.95)
        val relicReward = process("105_relic_picked.png")
        assertEquals(LabyrinthEntryPageState.ITEM_REWARD, relicReward.observation.state)
        assertTrue("105 title=${relicReward.observation.anchorScores[EntryAnchorId.TW_DEPART_REWARD_TITLE]}",
            relicReward.observation.anchorScores[EntryAnchorId.TW_DEPART_REWARD_TITLE] < 0.70)
    }

    @Test
    fun `shop and special equipment templates match the d6 captures`() {
        // 商店列表页：标题、说明、关闭、购买、刷新五枚模板同时成立。
        for (name in listOf("217_area4_shop_page.png", "265_area5_shop_page.png")) {
            val result = processD6(name)
            assertEquals(name, LabyrinthEntryPageState.SHOP, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.95)
            val anchors = result.observation.anchorScores
            for (id in listOf(
                EntryAnchorId.SHOP_TITLE,
                EntryAnchorId.SHOP_INSTRUCTION,
                EntryAnchorId.SHOP_CLOSE,
                EntryAnchorId.SHOP_BUY_BUTTON,
                EntryAnchorId.SHOP_REFRESH_BUTTON,
            )) {
                assertTrue("$name $id=${anchors[id]}", anchors[id] >= 0.95)
            }
        }
        // 下滑/售罄后购买按钮离屏，商店页仍凭其余三枚模板成立。
        for (name in listOf("266_area5_shop_scrolled.png", "272_area5_shop_back.png")) {
            val result = processD6(name)
            assertEquals(name, LabyrinthEntryPageState.SHOP, result.observation.state)
            assertTrue("$name conf=${result.observation.confidence}", result.observation.confidence >= 0.60)
        }
        // 購買確認：标题在 y=133 候选位；同一枚 OK 模板也在 y=832 候选位命中。
        val purchaseConfirm = processD6("267_area5_shop_buy_confirm.png")
        assertEquals(
            LabyrinthEntryPageState.SHOP_PURCHASE_CONFIRMATION,
            purchaseConfirm.observation.state,
        )
        assertTrue(
            "267 conf=${purchaseConfirm.observation.confidence}",
            purchaseConfirm.observation.confidence >= 0.95,
        )
        val confirmAnchors = purchaseConfirm.observation.anchorScores
        assertTrue(
            "267 ${confirmAnchors[EntryAnchorId.SHOP_PURCHASE_CONFIRMATION_TITLE]}",
            confirmAnchors[EntryAnchorId.SHOP_PURCHASE_CONFIRMATION_TITLE] >= 0.95,
        )
        assertTrue(
            "267 ${confirmAnchors[EntryAnchorId.SHOP_EXIT_CONFIRM_BUTTON]}",
            confirmAnchors[EntryAnchorId.SHOP_EXIT_CONFIRM_BUTTON] >= 0.90,
        )

        val purchaseComplete = processD6("268_area5_shop_bought.png")
        assertEquals(
            LabyrinthEntryPageState.SHOP_PURCHASE_COMPLETE,
            purchaseComplete.observation.state,
        )
        assertTrue(
            "268 conf=${purchaseComplete.observation.confidence}",
            purchaseComplete.observation.confidence >= 0.95,
        )
        assertTrue(
            "268 ${purchaseComplete.observation.anchorScores[EntryAnchorId.SHOP_PURCHASE_COMPLETE_TITLE]}",
            purchaseComplete.observation.anchorScores[EntryAnchorId.SHOP_PURCHASE_COMPLETE_TITLE] >= 0.95,
        )

        // 商店確認（區域 4 / 區域 5）：标题与 OK 按钮双锚点；两键样式不得被当作可确认的节点移动。
        for (name in listOf("221_area4_shop_exit.png", "273_area5_shop_exit.png")) {
            val exit = processD6(name)
            assertEquals(name, LabyrinthEntryPageState.SHOP_EXIT_CONFIRMATION, exit.observation.state)
            assertTrue("$name conf=${exit.observation.confidence}", exit.observation.confidence >= 0.90)
            val anchors = exit.observation.anchorScores
            assertTrue(
                "$name ${anchors[EntryAnchorId.SHOP_EXIT_CONFIRMATION_TITLE]}",
                anchors[EntryAnchorId.SHOP_EXIT_CONFIRMATION_TITLE] >= 0.90,
            )
            assertTrue(
                "$name ${anchors[EntryAnchorId.SHOP_EXIT_CONFIRM_BUTTON]}",
                anchors[EntryAnchorId.SHOP_EXIT_CONFIRM_BUTTON] >= 0.95,
            )
            val dialog = exit.nodeMoveConfirmation
            assertNotNull("$name must expose the two button dialog", dialog)
            assertTrue(
                "$name variant=${dialog?.variant}",
                dialog?.variant != LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
            )
        }

        // EX 裝備：彈窗 1 两态（15 剛開/105 區域 3 為壓暗不可用，17/107 自動裝備後可用）與彈窗 2。
        for (name in listOf("15_ex_equip.png", "105_area3_ex_equip.png")) {
            val observation = processD6(name).specialEquipment
            assertEquals(name, LabyrinthSpecialEquipmentStage.MAIN_DIALOG, observation?.stage)
            assertTrue("$name conf=${observation?.confidence}", (observation?.confidence ?: 0.0) >= 0.95)
            assertEquals(name, false, observation?.equipConfirmEnabled)
        }
        for (name in listOf("17_ex_auto_done.png", "107_area3_ex_auto_done.png")) {
            val observation = processD6(name).specialEquipment
            assertEquals(name, LabyrinthSpecialEquipmentStage.MAIN_DIALOG, observation?.stage)
            assertTrue("$name conf=${observation?.confidence}", (observation?.confidence ?: 0.0) >= 0.95)
            assertEquals(name, true, observation?.equipConfirmEnabled)
        }
        for (name in listOf("16_ex_auto.png", "106_area3_ex_auto_dialog.png")) {
            val observation = processD6(name).specialEquipment
            assertEquals(name, LabyrinthSpecialEquipmentStage.AUTO_DIALOG, observation?.stage)
            assertTrue("$name conf=${observation?.confidence}", (observation?.confidence ?: 0.0) >= 0.95)
        }
        val team = processD6("18_team_after_ex.png")
        assertEquals(LabyrinthEntryPageState.BATTLE_TEAM_SELECTION, team.observation.state)
        assertTrue(
            "18 ${team.observation.anchorScores[EntryAnchorId.BATTLE_TEAM_SPECIAL_EQUIPMENT_BUTTON]}",
            team.observation.anchorScores[EntryAnchorId.BATTLE_TEAM_SPECIAL_EQUIPMENT_BUTTON] >= 0.95,
        )
        assertNotNull("18 must expose the special equipment entry", team.specialEquipment?.entryButtonRect)
    }

    @Test
    fun `failure page and skip confirm are measured without templates on d6 captures`() {
        // FAILED 画面不走模板：蓝标题 / 傷害報告 / 三个底部按钮由像素结构判定。
        val failed = processD6("206_area4_extreme_end.png")
        assertEquals(LabyrinthEntryPageState.BATTLE_FAILED, failed.observation.state)
        val failure = failed.battleFailure
        assertNotNull("206 must expose the failure observation", failure)
        assertEquals(LabyrinthBattleFailureLayout.THREE_BUTTON, failure?.layout)
        val retry = failure!!.retryButtonRect
        val retryX = retry.left + retry.width / 2f
        val retryY = retry.top + retry.height / 2f
        // 台服 再次挑戰 位于 (1450..1771, 937..1026)，重试点击必须落在其上。
        assertTrue("206 retry=$retry", retryX in 1450f..1771f && retryY in 937f..1026f)
        // 台服 結束 位于 (760..1061, 937..1026)；国服 END_BUTTON_RECT 的中心 (1160,990)
        // 在台服落在「跳過」上，所以台服行必须给出 結束 按钮自己的矩形。
        val end = requireNotNull(failure.endButtonRect)
        assertEquals(EntryPixelRect(760, 937, 302, 90), end)
        val endX = end.left + end.width / 2f
        val endY = end.top + end.height / 2f
        assertTrue("206 end=$end", endX in 760f..1061f && endY in 937f..1026f)

        // 確認跳過：两键弹窗由像素结构识别为不退款结束变体，取消/OK 矩形与台服 740,738 / 1185,738 对应。
        val skip = processD6("208_area4_skip_confirm.png")
        val dialog = skip.nodeMoveConfirmation
        assertNotNull("208 must expose the two button dialog", dialog)
        assertEquals(LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END, dialog?.variant)
        assertTrue("208 conf=${dialog?.confidence}", (dialog?.confidence ?: 0.0) >= 0.85)
        val confirm = dialog!!.confirmButtonRect
        val cancel = dialog.cancelButtonRect
        assertEquals(1182.5f, confirm.left + confirm.width / 2f, 0.01f)
        assertEquals(742.5f, confirm.top + confirm.height / 2f, 0.01f)
        assertEquals(752.5f, cancel.left + cancel.width / 2f, 0.01f)
        assertEquals(742.5f, cancel.top + cancel.height / 2f, 0.01f)
    }

    @Test
    fun `opening roster layout drives three card picks and invite without character icons`() {
        val empty = processFresh("49_role_select.png")
        val picked = processFresh("50_role_3picked.png")
        val emptySlots = empty.openingCharacterMatches
        // A processor built without an icon matcher (the constructor default) models a pack or
        // fixture with no usable icon templates: identity is absent, but the layout, selection
        // flags and count/invite anchors are real. The wired counterpart below covers identities.
        assertEquals(18, emptySlots.size)
        assertTrue("slots=$emptySlots", emptySlots.all { it.characterId == null && !it.trusted })
        assertEquals(0, emptySlots.count { it.selected })
        val grid = emptySlots.associate { it.slotId to it.screenRect }
        assertEquals(EntryPixelRect(123, 283, 195, 195), grid.getValue("available_row_1_1"))
        assertEquals(EntryPixelRect(1604, 283, 195, 195), grid.getValue("available_row_1_8"))
        assertEquals(EntryPixelRect(123, 494, 195, 195), grid.getValue("available_row_2_1"))
        assertEquals(listOf("available_row_1_1", "available_row_1_2", "available_row_1_3"),
            picked.openingCharacterMatches.filter { it.selected }.map { it.slotId })
        assertEquals(3, picked.openingCharacterMatches.count { it.selected })

        val planner = LabyrinthEntryActionPlanner(
            LabyrinthEntryActionPlannerConfig(stableFrames = 1, characterSelectionClickIntervalMillis = 1L),
        )
        val tap = planner.decide(
            empty.observation.state, 1920, 1080, 0L, empty.observation.anchorScores,
            openingCharacterMatches = emptySlots,
            openingCharacterSelection = empty.openingCharacterSelection,
        ) as LabyrinthEntryActionDecision.Execute
        assertEquals(LabyrinthEntryActionKind.SELECT_INITIAL_CHARACTER, tap.kind)
        val point = (tap.action as AutomationAction.Tap).point
        // Card centre in the portrait body, away from the role badges on the lower edge.
        assertEquals(220.5f, point.x, 0.01f)
        assertEquals(370.75f, point.y, 0.01f)
        // Until the picked frame arrives the same unselected card stays pending: no blind re-tap.
        val waiting = planner.decide(
            empty.observation.state, 1920, 1080, 500L, empty.observation.anchorScores,
            openingCharacterMatches = emptySlots,
            openingCharacterSelection = empty.openingCharacterSelection,
        )
        assertTrue("waiting=$waiting", waiting is LabyrinthEntryActionDecision.Wait)

        val invite = planner.decide(
            picked.observation.state, 1920, 1080, 2_000L, picked.observation.anchorScores,
            openingCharacterMatches = picked.openingCharacterMatches,
            openingCharacterSelection = picked.openingCharacterSelection,
        ) as LabyrinthEntryActionDecision.Execute
        assertEquals(LabyrinthEntryActionKind.INVITE_INITIAL_CHARACTERS, invite.kind)
        assertEquals(AutomationAction.Tap(ScreenPoint(1630f, 950f)), invite.action)
        planner.confirmInviteExecuted()
        assertEquals(3, planner.openingReceipt(LabyrinthEntryPageState.CHARACTER_JOINED).size)

        val joined = processFresh("51_after_invite.png")
        val close = planner.decide(
            joined.observation.state, 1920, 1080, 4_000L, joined.observation.anchorScores,
        ) as LabyrinthEntryActionDecision.Execute
        assertEquals(LabyrinthEntryActionKind.CLOSE_CHARACTER_JOINED, close.kind)
        assertEquals(AutomationAction.Tap(ScreenPoint(960f, 870f)), close.action)
    }

    @Test
    fun `opening roster cards keep trusted identities with the taiwan icon templates`() {
        val empty = processWired("49_role_select.png")
        val slots = empty.openingCharacterMatches
        assertEquals(18, slots.size)
        assertEquals(
            listOf(
                "1060", "1078", "1272", "1120", "1211", "1059", "1076", "1119",
                "1155", "1253", "1058", "1075", "1118", "1279", "1210", "1064",
                "1351", "1207",
            ),
            slots.map { it.characterId },
        )
        assertTrue("slots=$slots", slots.all { it.trusted })
        assertTrue("slots=$slots", slots.all { it.confidence >= LABYRINTH_CHARACTER_ICON_SAFE_CONFIDENCE })
        assertEquals(0, slots.count { it.selected })

        // Guild 1's GameWith picks are all on screen: the planner taps them in slot order.
        val planner = LabyrinthEntryActionPlanner(
            LabyrinthEntryActionPlannerConfig(
                stableFrames = 1,
                characterSelectionClickIntervalMillis = 1L,
                requireConfiguredOpeningRoster = true,
            ),
        )
        planner.configureOpeningRoster(1)
        val selected = mutableSetOf<String>()
        val labels = mutableListOf<String>()
        listOf("1059", "1118", "1119").forEachIndexed { index, expected ->
            val frameSlots = slots.map { slot -> if (slot.characterId in selected) slot.copy(selected = true) else slot }
            val decision = planner.decide(
                LabyrinthEntryPageState.INITIAL_CHARACTER_SELECTION, 1920, 1080, index.toLong(),
                empty.observation.anchorScores,
                openingCharacterMatches = frameSlots,
                openingCharacterSelection = empty.openingCharacterSelection,
            ) as LabyrinthEntryActionDecision.Execute
            assertEquals(LabyrinthEntryActionKind.SELECT_INITIAL_CHARACTER, decision.kind)
            val match = slots.first { it.characterId == expected }
            val point = (decision.action as AutomationAction.Tap).point
            assertTrue(
                "$expected tap=$point rect=${match.screenRect}",
                point.x >= match.screenRect.left && point.x <= match.screenRect.left + match.screenRect.width &&
                    point.y >= match.screenRect.top && point.y <= match.screenRect.top + match.screenRect.height,
            )
            labels += decision.label
            selected += expected
        }
        assertTrue("labels=$labels", labels[0].contains("可可萝"))
        assertTrue("labels=$labels", labels[1].contains("贪吃佩可(新年)"))
        assertTrue("labels=$labels", labels[2].contains("可可萝(新年)"))

        // The picked capture still identifies the three selected (dimmed) cards.
        val picked = processWired("50_role_3picked.png")
        val pickedSlots = picked.openingCharacterMatches
        assertEquals(18, pickedSlots.size)
        assertEquals(
            listOf("available_row_1_1", "available_row_1_2", "available_row_1_3"),
            pickedSlots.filter { it.selected }.map { it.slotId },
        )
        assertEquals(listOf("1060", "1078", "1272"), pickedSlots.filter { it.selected }.map { it.characterId })
        assertTrue("picked=$pickedSlots", pickedSlots.filter { it.selected }.all { it.trusted })
    }

    @Test
    fun `taiwan entry flow replay walks adventure lobby guild depart reward roster and map`() {
        val planner = LabyrinthEntryActionPlanner(
            LabyrinthEntryActionPlannerConfig(
                stableFrames = 1,
                pageActionIntervalMillis = 1L,
                titleTapIntervalMillis = 1L,
                dawnRealmActionIntervalMillis = 1L,
                preAnnouncementClickIntervalMillis = 1L,
                entryRedundancyActionIntervalMillis = 1L,
                openingRosterScrollIntervalMillis = 1L,
                characterSelectionClickIntervalMillis = 1L,
            ),
        )
        var now = 0L
        fun step(name: String, frame: LabyrinthEntryFrameResult): LabyrinthEntryActionDecision {
            var decision: LabyrinthEntryActionDecision? = null
            repeat(6) {
                now += 1_000L
                decision = planner.decide(
                    frame.observation.state, 1920, 1080, now, frame.observation.anchorScores,
                    anchorMatches = frame.anchorMatches,
                    openingCharacterMatches = frame.openingCharacterMatches,
                    openingCharacterSelection = frame.openingCharacterSelection,
                )
                if (decision !is LabyrinthEntryActionDecision.Wait) return decision!!
            }
            error("$name stayed in ${decision}")
        }
        fun checked(name: String, frame: LabyrinthEntryFrameResult, kind: LabyrinthEntryActionKind) {
            val decision = step(name, frame)
            assertTrue("$name -> $decision", decision is LabyrinthEntryActionDecision.Execute)
            assertEquals(name, kind, (decision as LabyrinthEntryActionDecision.Execute).kind)
        }

        val home = processFresh("00_home.png")
        assertEquals(LabyrinthEntryPageState.HOME, home.observation.state)
        checked("00_home", home, LabyrinthEntryActionKind.OPEN_ADVENTURE)

        val adventure = processFresh("01_adventure.png")
        assertEquals(LabyrinthEntryPageState.ADVENTURE, adventure.observation.state)
        checked("01_adventure", adventure, LabyrinthEntryActionKind.OPEN_DAWN_REALM)

        val lobby = processFresh("02_labyrinth_lobby.png")
        assertEquals(LabyrinthEntryPageState.DAWN_REALM_HOME_IDLE, lobby.observation.state)
        checked("02_labyrinth_lobby", lobby, LabyrinthEntryActionKind.START_DAWN_REALM)

        val guild = processFresh("45_guild_d6.png")
        assertEquals(LabyrinthEntryPageState.TW_GUILD_SELECTION, guild.observation.state)
        checked("45_guild_d6", guild, LabyrinthEntryActionKind.SELECT_TW_GUILD)

        val depart = processFresh("46_depart_confirm_d6.png")
        assertEquals(LabyrinthEntryPageState.TW_DEPART_CONFIRMATION, depart.observation.state)
        checked("46_depart_confirm_d6", depart, LabyrinthEntryActionKind.CONFIRM_TW_DEPART)

        val reward = processFresh("25_after_depart_7s.png")
        assertEquals(LabyrinthEntryPageState.TW_DEPART_REWARD, reward.observation.state)
        checked("25_after_depart_7s", reward, LabyrinthEntryActionKind.CLOSE_TW_DEPART_REWARD)

        val empty = processFresh("49_role_select.png")
        val tap = step("49_role_select", empty) as LabyrinthEntryActionDecision.Execute
        assertEquals(LabyrinthEntryActionKind.SELECT_INITIAL_CHARACTER, tap.kind)

        val picked = processFresh("50_role_3picked.png")
        val invite = step("50_role_3picked", picked) as LabyrinthEntryActionDecision.Execute
        assertEquals(LabyrinthEntryActionKind.INVITE_INITIAL_CHARACTERS, invite.kind)
        planner.confirmInviteExecuted()
        assertEquals(3, planner.openingReceipt(LabyrinthEntryPageState.CHARACTER_JOINED).size)
        planner.consumeOpeningReceipt()

        val joined = processFresh("51_after_invite.png")
        checked("51_after_invite", joined, LabyrinthEntryActionKind.CLOSE_CHARACTER_JOINED)

        val map = processFresh("55_map_area1.png")
        assertEquals(LabyrinthEntryPageState.NODE_SELECTION, map.observation.state)
        val complete = step("55_map_area1", map)
        assertTrue("55_map_area1 -> $complete", complete is LabyrinthEntryActionDecision.Complete)
    }

    /**
     * Roster frames need a fresh processor: the shared one debounces a second roster frame to
     * WAITING_FOR_STABILITY (no cards) because it compares against the previous processed frame.
     */
    private fun processFresh(name: String): LabyrinthEntryFrameResult {
        val file = File(captureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return LabyrinthEntryFrameProcessor(
            templates = loadTemplates(),
            nodeScanRequested = { false },
        ).process(readImage(file))
    }

    /** Same wiring as DesktopLabyrinthEntryFrameProcessor.create: TW icon templates injected. */
    private fun processWired(name: String): LabyrinthEntryFrameResult {
        val file = File(captureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return LabyrinthEntryFrameProcessor(
            templates = loadTemplates(),
            battleTeamRecognizer = LabyrinthBattleTeamRecognizer(
                templates = loadOpeningTemplates(),
                requiredStableFrames = 1,
            ),
            nodeScanRequested = { false },
        ).process(readImage(file))
    }

    private val openingTemplates by lazy {
        val assets = File(coreDir, "src/main/resources/assets/resource-packs/tw-sonet")
        val json = Json { ignoreUnknownKeys = true }
        val icons = json.decodeFromString<GameIconPackDocument>(File(assets, "icons.json").readText())
        val roster = json.decodeFromString<CharacterRosterDocument>(
            File(assets, "characters.landosolroster.json").readText(),
        ).characters.associateBy(CharacterResource::id)
        val attributes: Map<String, LabyrinthCharacterAttribute?> = when (
            val result = LabyrinthRoleDecisionDataParser.parse(File(assets, "labyrinth-role-decision.json").readText())
        ) {
            is LabyrinthRoleDecisionDataResult.Ready -> result.runtime.profiles.mapValues { it.value.attribute }
            is LabyrinthRoleDecisionDataResult.Unavailable -> emptyMap()
        }
        icons.characterIcons.mapNotNull { icon ->
            val character = roster[icon.ownerId] ?: return@mapNotNull null
            LabyrinthBattleCharacterTemplate(
                characterId = icon.ownerId,
                displayName = character.displayName,
                iconVariant = icon.variant,
                image = readIcon(File(assets, icon.file)),
                attribute = attributes[icon.ownerId],
            )
        }
    }

    private fun loadOpeningTemplates(): List<LabyrinthBattleCharacterTemplate> = openingTemplates

    private fun readIcon(file: File): PixelImage {
        val bitmap = requireNotNull(NativeBitmapCodec.decodeStream(file.inputStream())) {
            "Cannot decode ${file.name}"
        }
        return bitmap.copyToPixelImage().also { bitmap.recycle() }
    }

    @Serializable
    private data class CharacterRosterDocument(
        val schemaVersion: Int = 1,
        val characters: List<CharacterResource> = emptyList(),
    )

    private fun process(name: String): LabyrinthEntryFrameResult {
        val file = File(captureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return processor.process(readImage(file))
    }

    private fun processD6(name: String): LabyrinthEntryFrameResult {
        val file = File(d6CaptureDir, name)
        assumeTrue("missing capture $name", file.isFile)
        return processor.process(readImage(file))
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
