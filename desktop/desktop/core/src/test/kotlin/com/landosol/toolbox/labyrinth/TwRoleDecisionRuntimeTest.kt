package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.gamedata.EventChoiceResource
import com.landosol.toolbox.gamedata.EventResource
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthBattleCharacterMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthCharacterMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthEventChoiceObservation
import com.landosol.toolbox.labyrinth.vision.LabyrinthEventChoiceVisual
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the role-scored decisions on the TW pack's derived profiles (P3). */
class TwRoleDecisionRuntimeTest {
    private val runtime by lazy {
        val asset = File("src/main/resources/assets/resource-packs/tw-sonet/labyrinth-role-decision.json")
        when (val result = LabyrinthRoleDecisionDataParser.parse(asset.readText())) {
            is LabyrinthRoleDecisionDataResult.Ready -> result.runtime
            is LabyrinthRoleDecisionDataResult.Unavailable -> error(result.reason)
        }
    }

    private val acquired = setOf("1357", "1358", "1359", "1360")

    @Test
    fun `three card role reward picks the GameWith top tier Tiya over derived rivals`() {
        fun match(slot: String, id: String, name: String) = LabyrinthCharacterMatch(
            slotId = slot,
            characterId = id,
            displayName = name,
            confidence = 0.92,
            screenRect = EntryPixelRect(0, 0, 100, 100),
            trusted = true,
            rivalMargin = 0.2,
        )
        val decision = runtime.rewardChoicePlanner.decide(
            candidates = listOf(
                match("role_reward_left", "1701", "吉塔"),
                match("role_reward_center", "1403", "媞雅"),
                match("role_reward_right", "1365", "静流(新年)"),
            ),
            acquiredCharacterIds = acquired,
            context = legacyFrontlineContext(defenseMarkStacks = 4),
            frameWidth = 1920,
            frameHeight = 1080,
        ) as LabyrinthRoleRewardChoiceDecision.Select
        assertEquals("1403", decision.characterId)
        assertEquals("媞雅", decision.displayName)
        assertTrue(decision.actionSafe)
        assertFalse(decision.safetyNote.orEmpty().contains("部分角色资料不完整"))
    }

    @Test
    fun `free visible role selection ranks TW derived profiles by GameWith score`() {
        fun card(id: String, name: String, left: Int) = LabyrinthBattleCharacterMatch(
            slotId = "card-$id",
            characterId = id,
            displayName = name,
            iconVariant = "test",
            confidence = 0.9,
            screenRect = EntryPixelRect(left, 100, 120, 150),
            selected = false,
            trusted = true,
        )
        val decision = runtime.rewardChoicePlanner.decideFreeVisibleRole(
            candidates = listOf(
                card("1701", "吉塔", 100),
                card("1365", "静流(新年)", 300),
                card("1403", "媞雅", 500),
            ),
            acquiredCharacterIds = acquired,
            context = legacyFrontlineContext(0),
        ) as LabyrinthRoleRewardChoiceDecision.Select
        assertEquals("1403", decision.characterId)
        assertEquals("媞雅", decision.displayName)
        assertTrue(decision.actionSafe)
        assertTrue(decision.buttonRect.left >= 500 && decision.buttonRect.left < 620)
    }

    @Test
    fun `event planner keeps its fixed slate branch on the TW runtime`() {
        val event = EventResource(
            id = "1107",
            name = "发现了不可思议的石板！要怎么办？",
            choices = listOf(
                EventChoiceResource(id = "11073", slot = 1, name = "摸一下 应该没关系吧？", description = "阿尔法金币"),
                EventChoiceResource(
                    id = "11072",
                    slot = 2,
                    name = "全力挥击",
                    description = "选择印记",
                    conditionType = 1,
                    conditionValue = 2000,
                ),
                EventChoiceResource(
                    id = "11071",
                    slot = 3,
                    name = "小心点",
                    description = "迷宫遗物",
                    conditionType = 1,
                    conditionValue = 2000,
                ),
            ),
        )
        val observation = LabyrinthEventChoiceObservation(
            event = event,
            choices = event.choices.mapIndexed { index, choice ->
                LabyrinthEventChoiceVisual(choice, EntryPixelRect(100 + index * 500, 880, 260, 80), 0.9)
            },
            rawText = event.name,
            confidence = 0.95,
            rivalMargin = 0.2,
            stableFrames = 3,
            trusted = true,
        )
        val decision = runtime.eventChoicePlanner.decide(
            observation = observation,
            acquiredCharacterIds = acquired,
            context = legacyFrontlineContext(0),
            relicStacks = emptyMap(),
        ) as LabyrinthEventChoiceDecision.Select
        assertEquals("11073", decision.choiceId)
        assertTrue(decision.actionSafe)
    }

    @Test
    fun `battle team recommendation fields a five member team from TW derived profiles`() {
        val roster = listOf("1357", "1358", "1360", "1365", "1379", "1380", "1382", "1383", "1403", "1701")
        val result = runtime.battleTeamRecommendationPlanner.initialRecommendation(
            acquiredCharacterIds = roster,
            context = legacyFrontlineContext(defenseMarkStacks = 4, targetCount = 3),
        ) as LabyrinthBattleTeamRecommendationResult.Ready
        val members = result.recommendation.members.map { it.characterId }
        assertEquals(5, members.size)
        assertEquals(members.size, members.distinct().size)
        assertTrue(members.all { it in roster })
        assertTrue(result.recommendation.vanguard.characterId in roster)
    }
}
