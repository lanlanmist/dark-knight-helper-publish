package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.labyrinth.kernel.planning.ShopPlanningPolicy
import com.landosol.toolbox.labyrinth.kernel.planning.ShopPolicyPreset
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthRelicMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthShopCategoryState
import com.landosol.toolbox.labyrinth.vision.LabyrinthShopItemKind
import com.landosol.toolbox.labyrinth.vision.LabyrinthShopItemMatch
import com.landosol.toolbox.labyrinth.vision.LabyrinthShopItemStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D7 商店策略预设：区域 1–3 预留 4,500、区域 4 只买 7,499 四星遗物、区域 5 交回现有规则。 */
class D7ShopPolicyTest {
    private val rect = EntryPixelRect(0, 0, 10, 10)

    private fun policy(preset: ShopPolicyPreset = ShopPolicyPreset.D7) = LabyrinthShopPolicy(
        planningPolicy = ShopPlanningPolicy(
            refreshEnabled = true,
            refreshFromArea = if (preset == ShopPolicyPreset.D7) D7ShopPreset.REFRESH_FROM_AREA else 3,
            buyRelics = true,
            preset = preset,
        ),
    )

    @Test fun `d7 area 3 spends only above the 4500 reserve and ignores imprints and refresh`() {
        // 6,979 → 可花 2,479：2,100（★2，折扣后）可买；1,350×2 会超预算，印记与刷新一律不碰。
        val decision = policy().decide(
            currentArea = 3,
            items = listOf(
                item("2001", "会心", 2, rarity = 2),
                item("1001", "加速", 1, rarity = 1),
                item("1002", "会心", 1, rarity = 1),
                imprint("imp"),
            ),
            acquired = emptyList(),
            refreshAvailable = true,
            refreshesUsedInVisit = 0,
            coinBalance = 6979,
        )
        val buy = decision as LabyrinthShopDecision.BuyRelic
        assertEquals("2001", buy.item.slotId)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, buy.planningSource)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, buy.relicDecision.planningSource)
        assertTrue(buy.relicDecision.reason.contains("D7 区域3"))
    }

    @Test fun `d7 area 1 to 3 never dips into the reserve and never buys imprint`() {
        // 余额 ≤ 预留：直接退出。
        val reserved = policy().decide(
            currentArea = 3,
            items = listOf(item("1001", "加速", 1, rarity = 1), imprint("imp")),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 4500,
        )
        assertTrue(reserved is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, reserved.planningSource)
        assertTrue((reserved as LabyrinthShopDecision.Close).immediate)

        // 可花 1,500：★2 折后 2,100 买不起，不会为了凑消费而买印记或刷新。
        val tooExpensive = policy().decide(
            currentArea = 2,
            items = listOf(item("2001", "会心", 2, rarity = 2), imprint("imp")),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 6000,
        )
        assertTrue(tooExpensive is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, tooExpensive.planningSource)

        // 余额充足但只有印记：仍然直接退出。
        val imprintOnly = policy().decide(
            currentArea = 3,
            items = listOf(imprint("imp")),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 20_000,
        )
        assertTrue(imprintOnly is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, imprintOnly.planningSource)
    }

    @Test fun `d7 area 4 prioritizes debuff fifteen over all other four star relics`() {
        // 弱体未满 15：即使同时有強化/加速/會心/守備+5，也先买 32006 霜影虛裝深淵大帝（人机沟通-7 02 篇 §八）。
        val first = policy().decide(
            currentArea = 4,
            items = listOf(
                imprint("imp"),
                item("34006", "强化", 5, rarity = 4),
                item("31006", "加速", 5, rarity = 4),
                item("33006", "会心", 5, rarity = 4),
                item("32006", "弱体", 5, rarity = 4),
            ),
            acquired = emptyList(),
            refreshAvailable = true,
            refreshesUsedInVisit = 0,
            coinBalance = 8000,
        )
        val buy = first as LabyrinthShopDecision.BuyRelic
        assertEquals("32006", buy.item.slotId)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, buy.planningSource)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, buy.relicDecision.planningSource)
        assertTrue(buy.relicDecision.reason.contains("D7 区域4"))
        assertTrue(buy.relicDecision.reason.contains("弱体15优先"))

        // 弱体 14 仍优先弱体（+5 直接到 15）。
        val almost = policy().decide(
            currentArea = 4,
            items = listOf(item("35006", "守备", 5, rarity = 4), item("32006", "弱体", 5, rarity = 4)),
            acquired = emptyList(),
            calibratedStacks = mapOf(LabyrinthRelicMark.DEBUFF to 14),
            refreshAvailable = true,
            coinBalance = 8000,
        ) as LabyrinthShopDecision.BuyRelic
        assertEquals("32006", almost.item.slotId)

        // 没有弱体+5 时，其余按 守備 > 加速 > 會心 > 強化。
        val defense = policy().decide(
            currentArea = 4,
            items = listOf(
                item("34006", "强化", 5, rarity = 4),
                item("31006", "加速", 5, rarity = 4),
                item("35006", "守备", 5, rarity = 4),
            ),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 8000,
        ) as LabyrinthShopDecision.BuyRelic
        assertEquals("35006", defense.item.slotId)

        val acceleration = policy().decide(
            currentArea = 4,
            items = listOf(
                item("33006", "会心", 5, rarity = 4),
                item("34006", "强化", 5, rarity = 4),
                item("31006", "加速", 5, rarity = 4),
            ),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 8000,
        ) as LabyrinthShopDecision.BuyRelic
        assertEquals("31006", acceleration.item.slotId)
    }

    @Test fun `d7 area 4 turns to defense acceleration critical and enhancement after debuff fifteen`() {
        val debuffFull = mapOf(LabyrinthRelicMark.DEBUFF to 15)
        val after = policy().decide(
            currentArea = 4,
            items = listOf(
                item("32006", "弱体", 5, rarity = 4),
                item("34006", "强化", 5, rarity = 4),
                item("33006", "会心", 5, rarity = 4),
                item("31006", "加速", 5, rarity = 4),
                item("35006", "守备", 5, rarity = 4),
            ),
            acquired = emptyList(),
            calibratedStacks = debuffFull,
            refreshAvailable = true,
            coinBalance = 8000,
        ) as LabyrinthShopDecision.BuyRelic
        assertEquals("35006", after.item.slotId)

        // 弱体已满 15：即使货架只有 32006 也不再买（系列层数已封顶），直接退出。
        val capped = policy().decide(
            currentArea = 4,
            items = listOf(item("32006", "弱体", 5, rarity = 4), imprint("imp")),
            acquired = emptyList(),
            calibratedStacks = debuffFull,
            refreshAvailable = true,
            coinBalance = 8000,
        )
        assertTrue(capped is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, capped.planningSource)
    }

    @Test fun `d7 area 4 closes when no four star relic is affordable`() {
        val noFourStar = policy().decide(
            currentArea = 4,
            items = listOf(item("3001", "加速", 3, rarity = 3), imprint("imp")),
            acquired = emptyList(),
            refreshAvailable = true,
            refreshesUsedInVisit = 0,
            coinBalance = 9000,
        )
        assertTrue(noFourStar is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, noFourStar.planningSource)

        // 7,000 买不起 7,499（节点 21 折扣后价），不买印记、不刷新、不提前退出预算。
        val short = policy().decide(
            currentArea = 4,
            items = listOf(item("34006", "强化", 5, rarity = 4), imprint("imp")),
            acquired = emptyList(),
            refreshAvailable = true,
            coinBalance = 7000,
        )
        assertTrue(short is LabyrinthShopDecision.Close)
        assertEquals(D7ShopPreset.PLANNING_SOURCE, short.planningSource)
    }

    @Test fun `d7 area 5 returns to existing rules and may refresh`() {
        val buy = policy().decide(
            currentArea = 5,
            items = listOf(item("1001", "加速", 1, rarity = 1)),
            acquired = emptyList(),
            refreshAvailable = false,
            coinBalance = 2500,
        )
        assertTrue(buy is LabyrinthShopDecision.BuyRelic)
        assertEquals("1001", (buy as LabyrinthShopDecision.BuyRelic).item.slotId)
        assertEquals("规则", buy.planningSource)

        val refresh = policy().decide(
            currentArea = 5,
            items = emptyList(),
            acquired = emptyList(),
            refreshAvailable = true,
            refreshesUsedInVisit = 0,
            coinBalance = 3000,
        )
        assertTrue(refresh is LabyrinthShopDecision.Refresh)
    }

    @Test fun `official preset keeps existing shop behavior unchanged`() {
        val decision = policy(ShopPolicyPreset.OFFICIAL).decide(
            currentArea = 3,
            items = listOf(imprint("imp"), item("2001", "会心", 2, rarity = 2)),
            acquired = emptyList(),
            refreshAvailable = true,
            refreshesUsedInVisit = 0,
            coinBalance = 10_000,
        )
        assertTrue(decision is LabyrinthShopDecision.BuyRoleImprint)
        assertEquals("规则", decision.planningSource)
    }

    private fun item(
        id: String,
        mark: String?,
        bonus: Int?,
        rarity: Int = 1,
        recognized: Boolean = true,
        kind: LabyrinthShopItemKind = if (recognized) LabyrinthShopItemKind.RELIC else LabyrinthShopItemKind.UNKNOWN,
        roleImprintLabel: String? = null,
    ): LabyrinthShopItemMatch {
        val relic = LabyrinthRelicMatch(
            slotId = id,
            relicId = if (recognized) id else null,
            displayName = if (recognized) "$id 遗物" else null,
            attribute = if (recognized) mark else null,
            attributeBonus = if (recognized) bonus?.toString() else null,
            effect = null,
            rarity = rarity,
            confidence = if (recognized) 0.9 else 0.2,
            screenRect = rect,
            iconRect = rect,
            suspectedRelicId = id,
            suspectedDisplayName = id,
            suspectedAttribute = mark,
            rivalMargin = if (recognized) 0.2 else 0.01,
        )
        return LabyrinthShopItemMatch(
            slotId = id,
            screenRect = rect,
            buyButtonRect = rect,
            buyButtonScore = 0.9,
            buyButtonEnabledEvidence = 1.0,
            status = LabyrinthShopItemStatus.AVAILABLE,
            relicMatch = relic,
            kind = kind,
            roleImprintLabel = roleImprintLabel,
            categoryState = LabyrinthShopCategoryState.READY,
        )
    }

    private fun imprint(id: String) = item(
        id,
        mark = null,
        bonus = null,
        rarity = 0,
        recognized = false,
        kind = LabyrinthShopItemKind.ROLE_IMPRINT,
        roleImprintLabel = "掩護者職階的隨機印記",
    )
}
