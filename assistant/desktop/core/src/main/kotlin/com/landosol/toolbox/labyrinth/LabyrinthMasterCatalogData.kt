package com.landosol.toolbox.labyrinth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LabyrinthMasterCatalogSource(
    val database: String,
    val capturedAt: String,
    val tables: Map<String, String>,
    val notes: String,
) {
    init {
        require(database.isNotBlank())
        require(capturedAt.isNotBlank())
        require(tables.isNotEmpty() && tables.values.all { it.isNotBlank() })
        require(notes.isNotBlank())
    }
}

/** One playable unit (including alternate outfits) with the attribute and job the game assigns it. */
@Serializable
data class LabyrinthMasterUnit(
    val id: String,
    val characterId: String,
    val name: String,
    val attribute: LabyrinthCharacterAttribute,
    val roleClass: String,
)

/** The 4-digit character pool behind 「從公會角色中選擇 3 位」; [guildId] is null outside the 14 labyrinth guilds. */
@Serializable
data class LabyrinthMasterGuildPool(
    val guildId: Int? = null,
    val guildName: String,
    val characterIds: List<String>,
)

@Serializable
data class LabyrinthMasterBossLevel(
    val level: Int,
    val hp: Long,
)

@Serializable
data class LabyrinthMasterBoss(
    val id: String,
    val name: String,
    val floor: Int,
    val levels: List<LabyrinthMasterBossLevel>,
)

/** Facts copied straight from the TW master.mdb: unit attribute/job, guild role pools, boss names and HP. */
@Serializable
data class LabyrinthMasterCatalogDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val source: LabyrinthMasterCatalogSource,
    val units: List<LabyrinthMasterUnit>,
    val guildPools: List<LabyrinthMasterGuildPool>,
    val bosses: List<LabyrinthMasterBoss>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        val SUPPORTED_SCHEMA_VERSIONS = setOf(CURRENT_SCHEMA_VERSION)
    }
}

/**
 * Pure lookups over the master catalog; no file or Android access. Character ids use the same
 * 4-digit form as [LabyrinthRoleProfile.characterId] so the catalog can fill what the rating
 * workbook leaves blank (attribute / roleClass) and answer 「抓光」, 公会角色池 and BOSS HP questions.
 */
class LabyrinthMasterCatalog(
    val document: LabyrinthMasterCatalogDocument,
) {
    private val unitsById: Map<String, LabyrinthMasterUnit> =
        document.units.associateBy(LabyrinthMasterUnit::id)
    private val unitsByCharacterId: Map<String, List<LabyrinthMasterUnit>> =
        document.units.groupBy(LabyrinthMasterUnit::characterId)
    private val guildPoolsByGuildId: Map<Int, LabyrinthMasterGuildPool> =
        document.guildPools.mapNotNull { pool -> pool.guildId?.let { it to pool } }.toMap()
    private val guildPoolsByName: Map<String, LabyrinthMasterGuildPool> =
        document.guildPools.associateBy(LabyrinthMasterGuildPool::guildName)
    private val bossesById: Map<String, LabyrinthMasterBoss> =
        document.bosses.associateBy(LabyrinthMasterBoss::id)

    fun unit(unitId: String): LabyrinthMasterUnit? = unitsById[unitId]

    fun unitsOfCharacter(characterId: String): List<LabyrinthMasterUnit> =
        unitsByCharacterId[characterId].orEmpty()

    /** Every outfit of one character shares the attribute (the parser rejects disagreements). */
    fun attributeOf(characterId: String): LabyrinthCharacterAttribute? =
        unitsByCharacterId[characterId]?.firstOrNull()?.attribute

    fun roleClassOf(characterId: String): String? =
        unitsByCharacterId[characterId]?.firstOrNull()?.roleClass

    fun unitsOfAttribute(attribute: LabyrinthCharacterAttribute): List<LabyrinthMasterUnit> =
        document.units.filter { it.attribute == attribute }

    /** Distinct 4-digit character ids of one attribute, ascending (LIGHT = the 77 ids behind 「抓光」). */
    fun characterIdsOfAttribute(attribute: LabyrinthCharacterAttribute): List<String> =
        unitsOfAttribute(attribute).map(LabyrinthMasterUnit::characterId).distinct().sorted()

    /** Keeps the candidates that have the requested attribute; ids unknown to master are dropped. */
    fun filterCharacterIdsByAttribute(
        candidates: Collection<String>,
        attribute: LabyrinthCharacterAttribute,
    ): List<String> = candidates.filter { attributeOf(it) == attribute }

    /** The 14 labyrinth guilds in selection order (guildId 1..14). */
    val labyrinthGuildPools: List<LabyrinthMasterGuildPool>
        get() = guildPoolsByGuildId.toSortedMap().values.toList()

    fun guildPool(guildId: Int): LabyrinthMasterGuildPool? = guildPoolsByGuildId[guildId]

    fun guildPoolByName(guildName: String): LabyrinthMasterGuildPool? = guildPoolsByName[guildName]

    fun bossesOnFloor(floor: Int): List<LabyrinthMasterBoss> =
        document.bosses.filter { it.floor == floor }

    fun boss(bossId: String): LabyrinthMasterBoss? = bossesById[bossId]

    fun bossByName(name: String): LabyrinthMasterBoss? =
        document.bosses.firstOrNull { it.name == name }

    fun bossHpAt(bossId: String, level: Int): Long? =
        bossesById[bossId]?.levels?.firstOrNull { it.level == level }?.hp
}

sealed interface LabyrinthMasterCatalogDataResult {
    data class Ready(val catalog: LabyrinthMasterCatalog) : LabyrinthMasterCatalogDataResult
    data class Unavailable(val reason: String) : LabyrinthMasterCatalogDataResult
}

object LabyrinthMasterCatalogDataParser {
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
    }

    private val SIX_DIGITS = Regex("\\d{6}")
    private val FOUR_DIGITS = Regex("\\d{4}")

    /** The project's roleClass vocabulary; the catalog generator already mapped the master job codes onto it. */
    private val ROLE_CLASSES = setOf(
        "攻击者", "破防者", "增益者", "减益者", "增幅者", "治疗者", "掩护者", "妨碍者",
    )

    fun parse(raw: String): LabyrinthMasterCatalogDataResult = runCatching {
        val document = json.decodeFromString<LabyrinthMasterCatalogDocument>(raw)
        require(document.schemaVersion in LabyrinthMasterCatalogDocument.SUPPORTED_SCHEMA_VERSIONS) {
            "不支持的 master 目录资料版本：${document.schemaVersion}"
        }
        validate(document)
        LabyrinthMasterCatalog(document)
    }.fold(
        onSuccess = { LabyrinthMasterCatalogDataResult.Ready(it) },
        onFailure = { failure ->
            LabyrinthMasterCatalogDataResult.Unavailable(
                "master 目录资料不可用：${failure.message ?: failure::class.simpleName.orEmpty()}",
            )
        },
    )

    private fun validate(document: LabyrinthMasterCatalogDocument) {
        require(document.units.isNotEmpty()) { "master 目录资料没有角色" }
        val unitIds = document.units.map(LabyrinthMasterUnit::id)
        require(unitIds.size == unitIds.distinct().size) {
            "master 目录资料存在重复 unit ID：${duplicates(unitIds).joinToString()}"
        }
        document.units.forEach { unit ->
            require(SIX_DIGITS.matches(unit.id)) { "unit ID 应为 6 位数字：${unit.id}" }
            require(unit.characterId == unit.id.take(4)) {
                "unit ${unit.id} 的 characterId 应为 ${unit.id.take(4)}"
            }
            require(unit.name.isNotBlank()) { "unit ${unit.id} 缺少角色名" }
            require(unit.attribute != LabyrinthCharacterAttribute.UNKNOWN) { "unit ${unit.id} 属性未知" }
            require(unit.roleClass in ROLE_CLASSES) { "unit ${unit.id} 職階不在詞表：${unit.roleClass}" }
        }
        val conflictingCharacterIds = document.units.groupBy(LabyrinthMasterUnit::characterId)
            .filterValues { units ->
                val first = units.first()
                units.any { it.attribute != first.attribute || it.roleClass != first.roleClass }
            }
            .keys
            .toList()
        require(conflictingCharacterIds.isEmpty()) {
            "同一角色 id 的屬性/職階不一致：${conflictingCharacterIds.sorted().joinToString()}"
        }

        val poolNames = document.guildPools.map(LabyrinthMasterGuildPool::guildName)
        require(poolNames.size == poolNames.distinct().size) {
            "公會角色池存在重複公會名：${duplicates(poolNames).joinToString()}"
        }
        val guildIds = document.guildPools.mapNotNull(LabyrinthMasterGuildPool::guildId)
        require(guildIds.size == guildIds.distinct().size) {
            "公會角色池存在重複 guildId：${duplicates(guildIds).joinToString()}"
        }
        document.guildPools.forEach { pool ->
            require(pool.guildName.isNotBlank()) { "公會角色池缺少公會名" }
            require(pool.guildId == null || pool.guildId > 0) {
                "公會 ${pool.guildName} 的 guildId 應為正數：${pool.guildId}"
            }
            require(pool.characterIds.isNotEmpty()) { "公會 ${pool.guildName} 角色池為空" }
            pool.characterIds.forEach { id ->
                require(FOUR_DIGITS.matches(id)) { "公會 ${pool.guildName} 的 $id 不是 4 位數字" }
            }
            require(pool.characterIds.size == pool.characterIds.distinct().size) {
                "公會 ${pool.guildName} 角色池存在重複 id"
            }
        }

        require(document.bosses.isNotEmpty()) { "master 目录资料没有 BOSS" }
        val bossIds = document.bosses.map(LabyrinthMasterBoss::id)
        require(bossIds.size == bossIds.distinct().size) {
            "master 目录资料存在重复 BOSS ID：${duplicates(bossIds).joinToString()}"
        }
        val bossNames = document.bosses.map(LabyrinthMasterBoss::name)
        require(bossNames.size == bossNames.distinct().size) {
            "master 目录资料存在重复 BOSS 名：${duplicates(bossNames).joinToString()}"
        }
        document.bosses.forEach { boss ->
            require(SIX_DIGITS.matches(boss.id)) { "BOSS ID 应为 6 位数字：${boss.id}" }
            require(boss.name.isNotBlank()) { "BOSS ${boss.id} 缺少名称" }
            require(boss.floor > 0) { "BOSS ${boss.name} 層數不合法：${boss.floor}" }
            require(boss.levels.isNotEmpty()) { "BOSS ${boss.name} 沒有等級資料" }
            val levels = boss.levels.map(LabyrinthMasterBossLevel::level)
            require(levels.size == levels.distinct().size && levels == levels.sorted()) {
                "BOSS ${boss.name} 等級資料需嚴格遞增：$levels"
            }
            require(boss.levels.all { it.hp > 0 }) { "BOSS ${boss.name} HP 需為正數" }
        }
    }

    private fun <T> duplicates(values: List<T>): List<T> =
        values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.toList()
}
