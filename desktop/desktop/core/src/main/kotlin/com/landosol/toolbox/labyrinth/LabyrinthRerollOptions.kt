package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.protocol.labyrinth.ClearedDifficulty
import kotlinx.serialization.Serializable

@Serializable
data class LabyrinthGuildOption(
    val guildId: Int,
    val name: String,
)

@Serializable
enum class LabyrinthThirdBlockChoice(val label: String) {
    RELIC("必须遗物"),
    EVENT("必须事件"),
    EITHER("两者都行"),
}

/**
 * 局内分叉改线偏好（仅影响 OFFICIAL_SCORE_DP 动态重规划）。
 * 默认 PRIORITIZE_EXTREME：有 EX 必走 EX（不启用 NORMAL 保护，DP 按官方结算分自动改走收益更高的分支）；
 * PRIORITIZE_NORMAL：沿用既定路线已安排的 EX，不把纯 NORMAL 路线重规划回 EX。
 */
@Serializable
enum class LabyrinthRoutePreference(val label: String, val summary: String) {
    PRIORITIZE_EXTREME(
        label = "优先 EXTREME",
        summary = "默认，有 EX 必走 EX。局内遇到分叉时按官方结算分自动改走期望收益更高的分支（EX 期望显著高于 NORMAL）。",
    ),
    PRIORITIZE_NORMAL(
        label = "优先 NORMAL",
        summary = "仅当既定路线已安排 EX 时才走 EX；分叉重规划不会把纯 NORMAL 路线改回 EX，会沿既定路线继续。",
    ),
}

@Serializable
enum class LabyrinthRouteEvaluationMode(val label: String, val summary: String) {
    VALUE_ROUTE(
        label = "高价值路线",
        summary = "不绑定列号，优先拿满 EX、角色、遗物、商店等高价值格，可设置每区允许少拿格数",
    ),
    OFFICIAL_SCORE_DP(
        label = "官方高分路线",
        summary = "按官方结算分规则规划总分最高的连通路线，难度 5 至少经过 6 个地图 EX，卡 Boss 名单与 3/5 区第 3 格偏好；开启 Path B 且局内更优路径差 ≥ 200 分时自动重规划（默认推荐）",
    ),
    LEGACY_TEMPLATE(
        label = "经典模板路线",
        summary = "按固定列位模板严格匹配开局；取消列位限制时仅筛选 Boss 名单",
    ),
    CUSTOM_NODES(
        label = "节点模板路线",
        summary = "按标准或自定义列位模板逐列严格匹配；可在配置中调整 1–4 区关键列位",
    ),
}

@Serializable
enum class LabyrinthBossDifficulty(val label: String) {
    EASY("简单"),
    NORMAL("普通"),
    HARD("困难"),
}

@Serializable
data class LabyrinthBossOption(
    val unitId: Int,
    val name: String,
    val difficulty: LabyrinthBossDifficulty,
)

object LabyrinthRerollOptions {
    val guilds = listOf(
        LabyrinthGuildOption(1, "美食殿堂"),
        LabyrinthGuildOption(2, "破晓之星"),
        LabyrinthGuildOption(3, "咲恋救济院"),
        LabyrinthGuildOption(4, "王宫骑士团（NIGHTMARE）"),
        LabyrinthGuildOption(5, "拉比林斯"),
        LabyrinthGuildOption(6, "慈乐之音"),
        LabyrinthGuildOption(7, "恶魔伪王国军"),
        LabyrinthGuildOption(8, "伊丽莎白牧场"),
        LabyrinthGuildOption(9, "墨丘利财团"),
        LabyrinthGuildOption(10, "暮光流星群"),
        LabyrinthGuildOption(11, "小小甜心"),
        LabyrinthGuildOption(12, "哞哞自卫队"),
        LabyrinthGuildOption(13, "森林守卫"),
        LabyrinthGuildOption(14, "月光学院"),
    )

    /**
     * 台服名（与台服 BOSS 详细資訊一致）。分级按 D10 综合攻略：简单 = 推荐/默认接受，
     * 普通 = 可接受但不默认勾选，困难 = 拒收（依据见 docs/lab-boss-pool.md §2–§3）。
     */
    val area3Bosses = listOf(
        LabyrinthBossOption(312505, "厄勒克特拉夫人", LabyrinthBossDifficulty.NORMAL),
        LabyrinthBossOption(319604, "冰霜獵犬", LabyrinthBossDifficulty.NORMAL),
        LabyrinthBossOption(303306, "闇黑石像鬼", LabyrinthBossDifficulty.HARD),
        LabyrinthBossOption(301206, "碎裂魔像", LabyrinthBossDifficulty.EASY),
        LabyrinthBossOption(306604, "猛毒火蠑螈", LabyrinthBossDifficulty.EASY),
    )

    val area5Bosses = listOf(
        LabyrinthBossOption(310103, "狂怒綠龍", LabyrinthBossDifficulty.EASY),
        LabyrinthBossOption(301701, "賈巴沃克", LabyrinthBossDifficulty.HARD),
        LabyrinthBossOption(319401, "究極守護獸", LabyrinthBossDifficulty.HARD),
        LabyrinthBossOption(315004, "哥布林領主", LabyrinthBossDifficulty.EASY),
        LabyrinthBossOption(302501, "奇美拉", LabyrinthBossDifficulty.NORMAL),
    )

    val defaultArea3BossIds: Set<Int> = area3Bosses
        .filter { it.difficulty == LabyrinthBossDifficulty.EASY }
        .mapTo(linkedSetOf(), LabyrinthBossOption::unitId)

    val defaultArea5BossIds: Set<Int> = area5Bosses
        .filter { it.difficulty == LabyrinthBossDifficulty.EASY }
        .mapTo(linkedSetOf(), LabyrinthBossOption::unitId)

    fun maxUnlockedDifficulty(cleared: List<ClearedDifficulty>): Int =
        (cleared.maxOfOrNull(ClearedDifficulty::difficulty)?.plus(1) ?: 1).coerceAtMost(maxDifficulty)

    /**
     * 台服（tw-sonet）难度开放到 10；国服（cn-bilibili）与既有配置保持 5。
     * 主数据的官方结算倍率（ScoreSettings.scoreRates）本身就覆盖 1..10，无需另建表。
     */
    const val TW_MAX_DIFFICULTY = 10
    val maxDifficulty: Int get() = if (ResourcePacks.activeId == ResourcePacks.TW_SONET) TW_MAX_DIFFICULTY else MAX_DIFFICULTY

    const val DEFAULT_GUILD_ID = 1
    const val DEFAULT_DIFFICULTY = 5
    const val DEFAULT_PERFECT_START = true
    val DEFAULT_ROUTE_EVALUATION_MODE = LabyrinthRouteEvaluationMode.OFFICIAL_SCORE_DP
    val DEFAULT_ROUTE_PREFERENCE = LabyrinthRoutePreference.PRIORITIZE_EXTREME
    const val DEFAULT_VALUE_ALLOWANCE = 0
    const val MAX_VALUE_ALLOWANCE = 3
    val defaultThirdBlockChoice = LabyrinthThirdBlockChoice.EITHER
    const val MAX_DIFFICULTY = 5
    const val MAX_ATTEMPTS = 800
    const val DEFAULT_TARGET_SCORE = 0L
    const val MAX_TARGET_SCORE = 200_000L
}

/**
 * Boss 关卡在主数据中以五个 Boss 为一组循环。这里只编码稳定的关卡编号规则，
 * 不把 AutoPCR 的数据库或运行时代码带入应用。
 *
 * 组数上限：台服 master 的 enemy 表（v1_06962a9c…，c10=battle quest id、c24=enemy_id）
 * 对 10 个台服 BOSS（c24）在 quest id `7703xxxxx`/`7705xxxxx` 的 ordinal 1..45（难度 1..10 × 5 档）
 * 全部符合 `(ordinal - 1) % 5` → 本表顺序；国服只用到 1..20。
 */
object LabyrinthBossCatalog {
    const val MAX_ORDINAL = 45
    private val area3BySlot = listOf(301206, 303306, 319604, 312505, 306604)
    private val area5BySlot = listOf(302501, 301701, 310103, 315004, 319401)

    fun unitIdForQuest(area: Int, questId: Int?): Int? {
        if (questId == null) return null
        val expectedPrefix = when (area) {
            3 -> 7703
            5 -> 7705
            else -> return null
        }
        if (questId / 100_000 != expectedPrefix) return null
        val ordinal = questId / 100 % 100
        if (ordinal !in 1..MAX_ORDINAL) return null
        val bosses = if (area == 3) area3BySlot else area5BySlot
        return bosses[(ordinal - 1) % bosses.size]
    }
}
