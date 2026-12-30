package com.landosol.toolbox.labyrinth

import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthMasterCatalogDataTest {
    @Test
    fun `tw-sonet master catalog keeps unit attributes jobs guild pools and boss hp`() {
        val catalog = productionCatalog()

        assertEquals(1, catalog.document.schemaVersion)
        assertEquals("master.mdb（台服）", catalog.document.source.database)
        assertEquals(7, catalog.document.source.tables.size)

        // 371 units (alternate outfits included) covering 364 four-digit characters.
        assertEquals(371, catalog.document.units.size)
        assertEquals(364, catalog.document.units.map(LabyrinthMasterUnit::characterId).distinct().size)
        assertTrue(catalog.document.units.all { it.name.isNotBlank() })
        assertEquals(69, catalog.unitsOfAttribute(LabyrinthCharacterAttribute.FIRE).size)
        assertEquals(75, catalog.unitsOfAttribute(LabyrinthCharacterAttribute.WATER).size)
        assertEquals(74, catalog.unitsOfAttribute(LabyrinthCharacterAttribute.WIND).size)
        assertEquals(77, catalog.unitsOfAttribute(LabyrinthCharacterAttribute.LIGHT).size)
        assertEquals(76, catalog.unitsOfAttribute(LabyrinthCharacterAttribute.DARK).size)

        // Names, attributes and jobs that earlier notes had wrong or could not name.
        assertEquals("日和", catalog.unit("100101")?.name)
        assertEquals(LabyrinthCharacterAttribute.FIRE, catalog.attributeOf("1001"))
        assertEquals("攻击者", catalog.roleClassOf("1001"))
        assertEquals("吉塔", catalog.unit("170101")?.name)
        assertEquals("似似花", catalog.unit("407001")?.name)
        assertEquals("古蕾婭", catalog.unit("409201")?.name)
        assertEquals("秋乃＆咲戀", catalog.unit("180901")?.name)
        assertEquals(LabyrinthCharacterAttribute.DARK, catalog.attributeOf("1339"))
        assertEquals("攻击者", catalog.roleClassOf("1339"))
        assertEquals(LabyrinthCharacterAttribute.LIGHT, catalog.attributeOf("1348"))
        assertEquals("增益者", catalog.roleClassOf("1348"))
        // A character with three alternate outfits reports one attribute/job.
        assertEquals(3, catalog.unitsOfCharacter("4031").size)
        assertEquals(LabyrinthCharacterAttribute.DARK, catalog.attributeOf("4031"))
        assertEquals("破防者", catalog.roleClassOf("4031"))
        assertNull(catalog.attributeOf("1000"))
        assertNull(catalog.roleClassOf("9999"))
        assertNull(catalog.unit("999999"))

        // 盲抓只抓光: 77 distinct four-digit ids and nothing else.
        val lightIds = catalog.characterIdsOfAttribute(LabyrinthCharacterAttribute.LIGHT)
        assertEquals(77, lightIds.size)
        assertEquals(lightIds.sorted(), lightIds)
        listOf("1002", "1058", "1070", "1310", "1348", "1374", "1382", "1701").forEach { id ->
            assertTrue("light id $id", id in lightIds)
        }
        assertFalse("1339" in lightIds)
        assertEquals(
            listOf("1310", "1014", "1701"),
            catalog.filterCharacterIdsByAttribute(
                listOf("1310", "1060", "1014", "1339", "1701", "9999"),
                LabyrinthCharacterAttribute.LIGHT,
            ),
        )

        // 23 pools in master: the 14 labyrinth guilds in selection order plus 9 guilds without a guildId.
        assertEquals(23, catalog.document.guildPools.size)
        val labyrinth = catalog.labyrinthGuildPools
        assertEquals(
            listOf(
                "美食殿堂", "破曉之星", "咲戀育幼院", "王宮騎士團（NIGHTMARE）", "拉比林斯", "慈樂之音",
                "惡魔偽王國軍", "伊麗莎白牧場", "墨丘利財團", "暮光流星群", "小小甜心", "哞哞自衛隊",
                "森林守衛", "月光學院",
            ),
            labyrinth.map(LabyrinthMasterGuildPool::guildName),
        )
        assertEquals((1..14).toList(), labyrinth.mapNotNull(LabyrinthMasterGuildPool::guildId))
        assertEquals(
            listOf(21, 19, 16, 13, 13, 13, 17, 13, 15, 17, 12, 17, 12, 11),
            labyrinth.map { it.characterIds.size },
        )
        assertTrue("1339" in catalog.guildPool(4)!!.characterIds)
        val militia = catalog.guildPool(12)!!
        assertTrue("1310" in militia.characterIds && "1374" in militia.characterIds)
        assertEquals(militia, catalog.guildPoolByName("哞哞自衛隊"))
        val other = catalog.guildPoolByName("純白之翼 蘭德索爾分部")
        assertNotNull(other)
        assertNull(other!!.guildId)
        assertEquals(9, catalog.document.guildPools.count { it.guildId == null })

        // 3F / 5F boss pools with names and per-level HP read from the enemy table.
        assertEquals(10, catalog.document.bosses.size)
        assertEquals(
            setOf("碎裂魔像", "闇黑石像鬼", "冰霜獵犬", "厄勒克特拉夫人", "猛毒火蠑螈"),
            catalog.bossesOnFloor(3).map(LabyrinthMasterBoss::name).toSet(),
        )
        assertEquals(
            setOf("奇美拉", "賈巴沃克", "狂怒綠龍", "哥布林領主", "究極守護獸"),
            catalog.bossesOnFloor(5).map(LabyrinthMasterBoss::name).toSet(),
        )
        assertEquals("319604", catalog.bossByName("冰霜獵犬")?.id)
        assertEquals("奇美拉", catalog.boss("302501")?.name)
        catalog.document.bosses.forEach { boss -> assertEquals(9, boss.levels.size) }

        // HP settles the old "少讀一位" doubt (Lv440 21.0M / 17.5M) and matches the D7 280M clear.
        assertEquals(280_000_000L, catalog.bossHpAt("319604", 440))
        assertEquals(210_000_000L, catalog.bossHpAt("312505", 440))
        assertEquals(175_000_000L, catalog.bossHpAt("306604", 440))
        assertEquals(210_000_000L, catalog.bossHpAt("303306", 440))
        assertEquals(182_000_000L, catalog.bossHpAt("301206", 440))
        assertEquals(650_000_000L, catalog.bossHpAt("302501", 590))
        assertEquals(650_000_000L, catalog.bossHpAt("310103", 590))
        assertEquals(650_000_000L, catalog.bossHpAt("319401", 590))
        assertEquals(650_000_000L, catalog.bossHpAt("301701", 590))
        assertEquals(728_000_000L, catalog.bossHpAt("315004", 590))
        assertEquals(60_000_000L, catalog.bossHpAt("301206", 350))
        assertEquals(242_000_000L, catalog.bossHpAt("301206", 500))
        assertEquals(1_600_000_000L, catalog.bossHpAt("301701", 650))
        assertEquals(1_700_000_000L, catalog.bossHpAt("319401", 650))
        assertNull(catalog.bossHpAt("319604", 590))
        assertNull(catalog.bossHpAt("319604", 441))
    }

    @Test
    fun `master catalog agrees with the rating workbook and derived TW profiles are decision ready`() {
        val catalog = productionCatalog()
        val asset = File("src/main/resources/assets/resource-packs/tw-sonet/labyrinth-role-decision.json")
        val runtime = when (val result = LabyrinthRoleDecisionDataParser.parse(asset.readText())) {
            is LabyrinthRoleDecisionDataResult.Ready -> result.runtime
            is LabyrinthRoleDecisionDataResult.Unavailable -> error(result.reason)
        }

        var shared = 0
        var blank = 0
        runtime.profiles.values.forEach { profile ->
            assertTrue(
                "${profile.characterId} 只有一半屬性資料",
                (profile.attribute == null) == (profile.roleClass == null),
            )
            if (profile.attribute == null) blank++
            val attribute = catalog.attributeOf(profile.characterId) ?: return@forEach
            shared++
            if (profile.attribute != null) {
                assertEquals(profile.characterId, profile.attribute, attribute)
                assertEquals(profile.characterId, profile.roleClass, catalog.roleClassOf(profile.characterId))
            }
        }
        assertEquals(347, shared)
        assertEquals(16, blank)

        val derived = mapOf(
            "1399" to (LabyrinthCharacterAttribute.WATER to "增益者"),
            "1400" to (LabyrinthCharacterAttribute.FIRE to "增益者"),
            "1401" to (LabyrinthCharacterAttribute.DARK to "破防者"),
            "1402" to (LabyrinthCharacterAttribute.WATER to "破防者"),
        )
        derived.forEach { (characterId, expected) ->
            val profile = runtime.profiles.getValue(characterId)
            assertEquals(expected.first, profile.attribute)
            assertEquals(expected.second, profile.roleClass)
            assertEquals(characterId, expected.first, catalog.attributeOf(characterId))
            assertEquals(characterId, expected.second, catalog.roleClassOf(characterId))
            assertEquals(characterId, "database-fact", profile.dataConfidence.attribute)
            assertEquals(characterId, "database-fact", profile.dataConfidence.roleClass)
            assertEquals("skill-text-fallback", profile.dataConfidence.support)
            assertTrue(characterId, profile.isStrictDecisionReady)
            assertNotNull(characterId, profile.userScore)
            assertEquals(1, profile.userRatingCount)
        }

        // TW master's 1701 is 吉塔 (a 1057 outfit), replacing the workbook's mainland-only 环奈 row.
        assertEquals("吉塔", catalog.unit("170101")?.name)
        val jita = runtime.profiles.getValue("1701")
        assertEquals("吉塔", jita.displayName)
        assertEquals(LabyrinthCharacterAttribute.LIGHT, jita.attribute)
        assertEquals("增幅者", jita.roleClass)
        assertEquals(LabyrinthRoleDamageType.PHYSICAL, jita.damageType)
        assertEquals(245, jita.position)
        assertEquals(45.7, jita.userScore!!, 0.0)
        assertEquals(1, jita.userRatingCount)
        assertTrue(jita.isStrictDecisionReady)

        // 1403 媞雅 is a TW profile absent from the rating workbook, added from master facts and skill text.
        val tiya = runtime.profiles.getValue("1403")
        assertEquals("媞雅", tiya.displayName)
        assertEquals(LabyrinthCharacterAttribute.WATER, tiya.attribute)
        assertEquals("减益者", tiya.roleClass)
        assertEquals(LabyrinthRoleDamageType.MAGIC, tiya.damageType)
        assertEquals(744, tiya.position)
        assertEquals(100.0, tiya.userScore!!, 0.0)
        assertEquals(1, tiya.userRatingCount)
        assertEquals("skill-text-fallback", tiya.dataConfidence.support)
        assertTrue(tiya.isStrictDecisionReady)

        // 4031 骷髅 has master facts only: no GameWith row and no identifiable unit skill text.
        val skeleton = runtime.profiles.getValue("4031")
        assertEquals(LabyrinthCharacterAttribute.DARK, skeleton.attribute)
        assertEquals("破防者", skeleton.roleClass)
        assertEquals(LabyrinthRoleDamageType.PHYSICAL, skeleton.damageType)
        assertEquals(300, skeleton.position)
        assertEquals("missing", skeleton.dataConfidence.support)
        assertNull(skeleton.userScore)
        assertNull(skeleton.physicalDamagePotential)
        assertNull(skeleton.magicDamagePotential)
        assertFalse(skeleton.isStrictDecisionReady)

        // 1371 妮诺(夏日) keeps its database-v2 model and only gains the GameWith score tier.
        val ninon = runtime.profiles.getValue("1371")
        assertEquals("database-v2", ninon.modelStatus)
        assertEquals("database-combat-v2", ninon.dataConfidence.support)
        assertEquals(61.4, ninon.userScore!!, 0.0)
        assertEquals(1, ninon.userRatingCount)

        // 1379 璃乃(新年) strikes with magic in TW master; the old unavailable row left damageType blank.
        assertEquals(LabyrinthRoleDamageType.MAGIC, runtime.profiles.getValue("1379").damageType)

        // Every other unavailable profile that gained a GameWith score is decision ready; the rest stay unrated.
        val stillUnrated = listOf(
            "1000", "1072", "1073", "1102", "1234", "1702", "1907", "1909", "1910", "1911",
            "1913", "1914", "1916", "1917", "1919", "4031", "9000",
        )
        runtime.profiles.values
            .filter { it.userScore == null }
            .forEach { profile -> assertTrue(profile.characterId, profile.characterId in stillUnrated) }
        assertEquals(stillUnrated.sorted(), runtime.profiles.values.filter { it.userScore == null }.map { it.characterId }.sorted())
        // Every profile derived from master facts and TW skill text is decision ready.
        val twDerived = listOf(
            "1357", "1358", "1359", "1360", "1361", "1362", "1363", "1364", "1365", "1369",
            "1374", "1376", "1379", "1380", "1381", "1382", "1383", "1387", "1388", "1389",
            "1390", "1391", "1392", "1393", "1394", "1395", "1396", "1397", "1398", "1399",
            "1400", "1401", "1402", "1403", "1701",
        )
        twDerived.forEach { characterId ->
            val profile = runtime.profiles.getValue(characterId)
            assertEquals(characterId, "skill-text-fallback", profile.dataConfidence.support)
            assertTrue(characterId, profile.isStrictDecisionReady)
        }
    }

    @Test
    fun `master catalog parser rejects duplicate ids conflicting outfits and unknown versions`() {
        val unit = LabyrinthMasterUnit("100101", "1001", "日和", LabyrinthCharacterAttribute.FIRE, "攻击者")
        val source = LabyrinthMasterCatalogSource("master.mdb（台服）", "2026-12-26", mapOf("unitRole" to "test"), "test")
        val pool = LabyrinthMasterGuildPool(1, "美食殿堂", listOf("1060"))
        val boss = LabyrinthMasterBoss(
            id = "301206",
            name = "碎裂魔像",
            floor = 3,
            levels = listOf(LabyrinthMasterBossLevel(350, 60_000_000L)),
        )

        fun parse(units: List<LabyrinthMasterUnit>, schemaVersion: Int = 1) =
            LabyrinthMasterCatalogDataParser.parse(
                Json.encodeToString(
                    LabyrinthMasterCatalogDocument(
                        schemaVersion = schemaVersion,
                        source = source,
                        units = units,
                        guildPools = listOf(pool),
                        bosses = listOf(boss),
                    ),
                ),
            )

        assertTrue(parse(listOf(unit)) is LabyrinthMasterCatalogDataResult.Ready)

        val duplicate = parse(listOf(unit, unit.copy(name = "日和二号"))) as LabyrinthMasterCatalogDataResult.Unavailable
        assertTrue(duplicate.reason.contains("重复 unit ID"))

        val conflicting = parse(
            listOf(unit, LabyrinthMasterUnit("100102", "1001", "日和", LabyrinthCharacterAttribute.WATER, "攻击者")),
        ) as LabyrinthMasterCatalogDataResult.Unavailable
        assertTrue(conflicting.reason.contains("不一致"))

        val unsupported = parse(listOf(unit), schemaVersion = 99) as LabyrinthMasterCatalogDataResult.Unavailable
        assertTrue(unsupported.reason.contains("版本"))
    }

    @Test
    fun `every shipped opening pick exists in the taiwan master catalog`() {
        val catalog = productionCatalog()
        LabyrinthOpeningRosterCatalog.guilds.forEach { config ->
            assertEquals("guild ${config.guildId} slots", 3, config.slots.size)
            config.slots.forEachIndexed { index, slot ->
                assertTrue("guild ${config.guildId} slot ${index + 1} is empty", slot.candidates.isNotEmpty())
                slot.candidates.forEach { candidate ->
                    assertNotNull(
                        "guild ${config.guildId} slot ${index + 1} ${candidate.characterId} is not in TW master",
                        catalog.attributeOf(candidate.characterId),
                    )
                    assertNotNull(catalog.roleClassOf(candidate.characterId))
                }
            }
        }
    }

    private fun productionCatalog(): LabyrinthMasterCatalog {
        val asset = File("src/main/resources/assets/resource-packs/tw-sonet/labyrinth-master-catalog.json")
        return when (val result = LabyrinthMasterCatalogDataParser.parse(asset.readText())) {
            is LabyrinthMasterCatalogDataResult.Ready -> result.catalog
            is LabyrinthMasterCatalogDataResult.Unavailable -> error(result.reason)
        }
    }
}
