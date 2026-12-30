package com.landosol.toolbox.labyrinth.preset

import com.landosol.toolbox.labyrinth.LabyrinthRelicMark
import com.landosol.toolbox.labyrinth.LabyrinthRerollSettings
import com.landosol.toolbox.labyrinth.LabyrinthRouteEvaluationMode
import com.landosol.toolbox.labyrinth.LabyrinthRoutePreference
import com.landosol.toolbox.labyrinth.LabyrinthStrategySettings
import com.landosol.toolbox.labyrinth.kernel.planning.ShopPolicyPreset

/**
 * 难度 7 · 美食殿堂（guildId = 1）专用预设，阶段 1 只包含纯配置，不新增任何决策逻辑。
 *
 * 依据：人机沟通-7《黎明界迷宫难度7攻略整理_分篇》：
 * - 02 篇：弱体 15 为主线，同时保证加速 4 / 守备 4（以 02 篇为准，忽略 03 篇“十条原则”第 7 条的旧说法）；
 * - 04 篇：排除 3 层闇黑石像鬼（303306）与 5 层奇美拉（302501）；其余 BOSS 均接受；
 * - 01 篇：美食殿堂默认开局三槽（可可萝 / 新年佩可莉姆 / 新年可可萝）与现有默认目录一致，无需覆盖；
 * - 商店：`docs/d7-playbook.md` §4.5 / §4.6 + 人机沟通-7 02 篇 §七/§八 → 联动独立的 D7 商店策略预设
 *   （区域 1–3 预留 4,500 卢币不买印记不刷新、区域 4 只买 7,499 四星遗物且弱体 15 优先、区域 5 花完余额），
 *   官方分最大化预设保留。
 *
 * 价格说明：默认已拿到局外累计奖励的商店折扣强化（节点 21，-25%）；
 * 区域 4 四星遗物 9,999 → 7,499（9,999 × 75 / 100 向下取整）。运行期仍以协议下发的强化节点动态计价。
 */
object Difficulty7Guild1Preset {
    const val GUILD_ID = 1
    const val DIFFICULTY = 7

    const val NAME = "难度7 · 美食殿堂"
    const val NOTE = "难度7攻略预设：弱体15主线 + 加速/守备4；排除3层闇黑石像鬼与5层奇美拉；" +
        "商店联动 D7 商店预设（区域1-3预留4,500不买印记不刷新、区域4只买7,499四星、区域5花完）。" +
        "默认已拿到局外商店折扣强化（区域4四星遗物 7,499，原价 9,999）。"

    /** 3 层排除项：闇黑石像鬼。 */
    val excludedArea3BossIds: Set<Int> = setOf(303306)

    /** 5 层排除项：奇美拉。 */
    val excludedArea5BossIds: Set<Int> = setOf(302501)

    /** 3 层白名单：厄勒克特拉夫人、冰霜獵犬、碎裂魔像、猛毒火蠑螈。 */
    val area3BossIds: Set<Int> = setOf(312505, 319604, 301206, 306604)

    /** 5 层白名单：狂怒綠龍、賈巴沃克、究極守護獸、哥布林領主。 */
    val area5BossIds: Set<Int> = setOf(310103, 301701, 319401, 315004)

    /** 预设的完整开局与路线设置；其余字段沿用默认。 */
    val reroll: LabyrinthRerollSettings = LabyrinthRerollSettings(
        guildId = GUILD_ID,
        difficulty = DIFFICULTY,
        routeEvaluationMode = LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP,
        routePreference = LabyrinthRoutePreference.PRIORITIZE_EXTREME,
        area3BossIds = area3BossIds,
        area5BossIds = area5BossIds,
    )

    /**
     * 以当前账号设置为底，只覆盖本预设负责的字段（公会、难度、路线模式/偏好、第三格偏好与 Boss 白名单），
     * 保留用户的尝试次数、刷分目标等个人设置。
     */
    fun rerollFor(current: LabyrinthRerollSettings): LabyrinthRerollSettings = current.copy(
        guildId = GUILD_ID,
        difficulty = DIFFICULTY,
        routeEvaluationMode = reroll.routeEvaluationMode,
        routePreference = reroll.routePreference,
        thirdBlockChoice = reroll.thirdBlockChoice,
        area3BossIds = area3BossIds,
        area5BossIds = area5BossIds,
    )

    /**
     * 普通规则预设：弱体 15 为主线，加速/守备靠前。
     *
     * - [LabyrinthStrategySettings.relicMarkPriority] 把弱体放到偏好首位，让未满 15 时的 focus 持续指向弱体；
     * - [LabyrinthStrategySettings.debuffPivotMinimum] 从默认 12 降到校验允许的最低值 5，避免弱体 4→9 阶段不被识别；
     * - [LabyrinthStrategySettings.baselineTarget] 保留 4（加速/会心/守备基础门槛）；
     * - [LabyrinthStrategySettings.baselineLastArea] 设为 0（关闭前期基础加分），防止区域 1–3 的加速/守备 +2 压过弱体 +2；
     * - [LabyrinthStrategySettings.shopPolicyPreset] 设为 [ShopPolicyPreset.D7]，自动联动 D7 商店策略预设；
     * - 仅设置普通规则字段，全局规则保持默认，不覆盖其他设置。
     */
    val strategy: LabyrinthStrategySettings = LabyrinthStrategySettings(
        relicMarkPriority = listOf(
            LabyrinthRelicMark.DEBUFF,
            LabyrinthRelicMark.ACCELERATION,
            LabyrinthRelicMark.DEFENSE,
            LabyrinthRelicMark.CRITICAL,
            LabyrinthRelicMark.ENHANCEMENT,
        ),
        debuffPivotMinimum = 5,
        baselineTarget = 4,
        baselineLastArea = 0,
        shopPolicyPreset = ShopPolicyPreset.D7,
    )
}
