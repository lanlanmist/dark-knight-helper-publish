package com.landosol.toolbox.labyrinth

/**
 * 难度 7 商店策略预设（`docs/d7-playbook.md` §4.5 / §4.6 + 人机沟通-7 02 篇《难度 7 遗物完整策略》§一/§六/§七/§八）。
 *
 * - 区域 1–3：不买印记、不刷新；保留 [RESERVE_BEFORE_AREA4] 卢币，可花上限 = 余额 − 4,500；
 * - 区域 4：只买 7,499 档四星系列遗物（按 [area4Priority] 排序：D7 以弱体 15 为第一优先级，
 *   弱体未满 15 先买虛弱+5，满 15 后转向 守備 > 加速 > 會心 > 強化），不买印记、不刷新；
 * - 区域 5：沿用现有整店 DP / 区域 5 规则花完余额，刷新起始区域固定为 [REFRESH_FROM_AREA]。
 *
 * 官方分最大化预设（`ShopPolicyPreset.OFFICIAL`）保持原行为不变，方便国服进度追上后再接入适配。
 */
object D7ShopPreset {
    const val PLANNING_SOURCE = "D7商店预设"

    /** 区域 3 BOSS 前预留的安全余额（NGA 难 10 攻略；可花上限 = 余额 − 4,500）。 */
    const val RESERVE_BEFORE_AREA4 = 4_500

    /** 区域 5 起才允许刷新商店；区域 1–4 不刷新。 */
    const val REFRESH_FROM_AREA = 5

    /** 区域 4 四星遗物原价；默认已拿到局外商店折扣强化（节点 21，-25%）时实付 7,499。 */
    const val AREA4_CAPSTONE_BASE_PRICE = 9_999

    /** 系列层数上限（与 `LabyrinthRelicChoicePolicy` 的 capstoneTarget 一致）；已满 15 的系列不再买对应四星遗物。 */
    const val CAPSTONE_TARGET = 15

    /** 区域 4 四星遗物：虛弱 +5 `霜影虛裝深淵大帝`（32006）。 */
    const val AREA4_DEBUFF_RELIC_ID = 32006

    /**
     * 弱体未满 15 时的区域 4 四星遗物购买顺序（人机沟通-7 02 篇 §一/§七/§八）：
     * 弱体 0–14 一律优先弱体（32006 霜影虛裝深淵大帝）；其余同价遗物按
     * 守備 > 加速 > 會心 > 強化（§六 区域 5「弱体 15 后优先守备 9，其次加速 9，再看会心 9 或强化 9」）。
     * 编号：霜影虛裝深淵大帝 32006、天命授環‧伊邪那 35006、風神的護風恩寵 31006、天堂拳套 33006、
     * 天戴冠的頂點之劍 34006。
     */
    val area4RelicPriority: List<Int> = listOf(32006, 35006, 31006, 33006, 34006)

    val area4RelicIds: Set<Int> = area4RelicPriority.toSet()

    /**
     * 按当前系列层数决定区域 4 四星遗物顺序：
     * 弱体未满 15 时 [area4RelicPriority]（弱体第一）；弱体已满 15 后移除弱体，
     * 只剩 守備 > 加速 > 會心 > 強化。
     */
    fun area4Priority(stacks: Map<LabyrinthRelicMark, Int>): List<Int> =
        if (stacks.getValue(LabyrinthRelicMark.DEBUFF) < CAPSTONE_TARGET) {
            area4RelicPriority
        } else {
            area4RelicPriority - AREA4_DEBUFF_RELIC_ID
        }
}
