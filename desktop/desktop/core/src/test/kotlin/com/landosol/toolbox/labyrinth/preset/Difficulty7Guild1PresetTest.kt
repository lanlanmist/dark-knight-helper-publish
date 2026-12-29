package com.landosol.toolbox.labyrinth.preset

import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.labyrinth.D7ShopPreset
import com.landosol.toolbox.labyrinth.LabyrinthGlobalRules
import com.landosol.toolbox.labyrinth.LabyrinthRelicMark
import com.landosol.toolbox.labyrinth.LabyrinthRerollSettings
import com.landosol.toolbox.labyrinth.LabyrinthRouteEvaluationMode
import com.landosol.toolbox.labyrinth.LabyrinthRoutePreference
import com.landosol.toolbox.labyrinth.LabyrinthStrategySettings
import com.landosol.toolbox.labyrinth.kernel.planning.ShopDiscountModel
import com.landosol.toolbox.labyrinth.kernel.planning.ShopPolicyPreset
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthRelicMatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class Difficulty7Guild1PresetTest {
    private var previousPack = ResourcePacks.activeId

    @Before fun useTwPack() {
        previousPack = ResourcePacks.activeId
        ResourcePacks.activeId = ResourcePacks.TW_SONET
    }

    @After fun restorePack() {
        ResourcePacks.activeId = previousPack
    }

    @Test fun `reroll preset targets difficulty 7 food guild and excludes hard bosses`() {
        val reroll = Difficulty7Guild1Preset.reroll
        assertNull(reroll.validationError())
        assertEquals(1, reroll.guildId)
        assertEquals(7, reroll.difficulty)
        assertEquals(LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP, reroll.routeEvaluationMode)
        assertEquals(LabyrinthRoutePreference.PRIORITIZE_EXTREME, reroll.routePreference)
        assertEquals(setOf(312505, 319604, 301206, 306604), reroll.area3BossIds)
        assertFalse(303306 in reroll.area3BossIds)
        assertEquals(setOf(310103, 301701, 319401, 315004), reroll.area5BossIds)
        assertFalse(302501 in reroll.area5BossIds)
    }

    @Test fun `rerollFor keeps personal run controls and applies preset fields`() {
        val current = LabyrinthRerollSettings(
            guildId = 5,
            difficulty = 10,
            routeEvaluationMode = LabyrinthRouteEvaluationMode.VALUE_ROUTE,
            routePreference = LabyrinthRoutePreference.PRIORITIZE_NORMAL,
            maxAttempts = "25",
            targetScore = 30000L,
            rerollUntilFound = false,
            retireExisting = false,
            area3BossIds = setOf(301206),
            area5BossIds = setOf(310103),
        )
        val next = Difficulty7Guild1Preset.rerollFor(current)
        assertNull(next.validationError())
        assertEquals(1, next.guildId)
        assertEquals(7, next.difficulty)
        assertEquals(LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP, next.routeEvaluationMode)
        assertEquals(LabyrinthRoutePreference.PRIORITIZE_EXTREME, next.routePreference)
        assertEquals(Difficulty7Guild1Preset.area3BossIds, next.area3BossIds)
        assertEquals(Difficulty7Guild1Preset.area5BossIds, next.area5BossIds)
        assertEquals("25", next.maxAttempts)
        assertEquals(30000L, next.targetScore)
        assertFalse(next.rerollUntilFound)
        assertFalse(next.retireExisting)
    }

    @Test fun `strategy preset declares debuff fifteen main line`() {
        val strategy = Difficulty7Guild1Preset.strategy
        assertNull(strategy.validationError())
        assertEquals(
            listOf(
                LabyrinthRelicMark.DEBUFF,
                LabyrinthRelicMark.ACCELERATION,
                LabyrinthRelicMark.DEFENSE,
                LabyrinthRelicMark.CRITICAL,
                LabyrinthRelicMark.ENHANCEMENT,
            ),
            strategy.relicMarkPriority,
        )
        assertEquals(5, strategy.debuffPivotMinimum)
        assertEquals(4, strategy.baselineTarget)
        assertEquals(0, strategy.baselineLastArea)
    }

    /**
     * 预设文案按「已拿到局外商店折扣强化（节点 21，-25%）」标注区域 4 四星遗物价 7,499；
     * 实际计价仍由运行期协议下发的强化节点决定，这里锁住 9,999 → 7,499 的换算基准。
     */
    @Test fun `shop discount assumption turns four star relic 9999 into 7499`() {
        assertEquals(9999, ShopDiscountModel().price(9999))
        assertEquals(7499, ShopDiscountModel(enhanceNode21 = true).price(9999))
    }

    @Test fun `strategy preset links d7 shop preset while official stays default`() {
        val strategy = Difficulty7Guild1Preset.strategy
        assertEquals(ShopPolicyPreset.D7, strategy.shopPolicyPreset)
        val policy = strategy.shopPlanningPolicy()
        assertEquals(ShopPolicyPreset.D7, policy.preset)
        assertEquals(D7ShopPreset.REFRESH_FROM_AREA, policy.refreshFromArea)

        // 官方商店预设保持默认，保留给其他用途与后续国服接入。
        assertEquals(ShopPolicyPreset.OFFICIAL, LabyrinthStrategySettings().shopPolicyPreset)
        assertEquals(ShopPolicyPreset.OFFICIAL, LabyrinthStrategySettings().shopPlanningPolicy().preset)

        // 普通规则字段：全局规则覆盖其他字段后仍保留 D7 商店预设，刷新起始区域固定回退到 5。
        val merged = LabyrinthStrategySettings(refreshFromArea = 1, shopPolicyPreset = ShopPolicyPreset.D7)
            .withGlobalRules(LabyrinthGlobalRules(refreshFromArea = 3))
        assertEquals(ShopPolicyPreset.D7, merged.shopPolicyPreset)
        assertEquals(3, merged.refreshFromArea)
        assertEquals(D7ShopPreset.REFRESH_FROM_AREA, merged.shopPlanningPolicy().refreshFromArea)
        assertEquals(ShopPolicyPreset.D7, merged.shopPlanningPolicy().preset)
    }

    @Test fun `strategy preset picks debuff when all marks share the same bonus`() {
        val policy = Difficulty7Guild1Preset.strategy.relicPolicy()
        val candidates = listOf(
            candidate("弱体", 2),
            candidate("加速", 2),
            candidate("守备", 2),
            candidate("会心", 2),
        )
        val decision = policy.choose(emptyList(), candidates, currentArea = 1)
        assertEquals("弱体", decision?.choice?.attribute)
    }

    private fun candidate(attribute: String, bonus: Int) = LabyrinthRelicMatch(
        slotId = "$attribute$bonus",
        relicId = "$attribute$bonus",
        displayName = "$attribute+$bonus",
        attribute = attribute,
        attributeBonus = bonus.toString(),
        effect = null,
        confidence = 1.0,
        screenRect = EntryPixelRect(0, 0, 10, 10),
        iconRect = EntryPixelRect(0, 0, 10, 10),
    )
}
