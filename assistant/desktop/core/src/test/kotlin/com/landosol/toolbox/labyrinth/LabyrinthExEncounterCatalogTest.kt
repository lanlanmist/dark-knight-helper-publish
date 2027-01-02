package com.landosol.toolbox.labyrinth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthExEncounterCatalogTest {
    @Test
    fun `queen bee formal name and guide alias resolve to same special encounter`() {
        val formal = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("黄蜂女王"))
        val alias = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("蜂后"))

        assertEquals("queen_bee", formal.id)
        assertEquals(formal.id, alias.id)
        assertEquals("黄蜂女王", formal.identityName)
        assertEquals(2, formal.targetCount)
    }

    @Test
    fun `misora is modeled as special two target encounter`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("美空"))
        assertEquals("misora", strategy.id)
        assertEquals(2, strategy.targetCount)
    }

    @Test
    fun `destruction relic resolves sixth multi monster encounter`() {
        val formal = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("破坏・遗物"))
        val ocrVariant = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("破坏·遗物"))

        assertEquals("multi_destruction_relic", formal.id)
        assertEquals(formal.id, ocrVariant.id)
        assertEquals("破坏・遗物", formal.identityName)
        assertEquals(5, formal.targetCount)
    }

    @Test
    fun `explosion relic tolerates one decorative leading ascii OCR glyph only`() {
        val formal = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("爆炸・遗物"))
        val liveOcr = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("C爆炸·遗物"))

        assertEquals("multi_explosion_relic", formal.id)
        assertEquals(formal.id, liveOcr.id)
        assertEquals("爆炸・遗物", liveOcr.identityName)
        assertEquals(5, liveOcr.targetCount)
    }

    @Test
    fun `arbitrary surrounding detail text is not a perfect encounter name match`() {
        assertEquals(
            null,
            LabyrinthExEncounterCatalog.matchObservedName("Lv370说明爆炸・遗物测试"),
        )
    }

    @Test
    fun `name row is matched independently from unrelated OCR rows`() {
        val strategy = requireNotNull(
            LabyrinthExEncounterCatalog.matchObservedName("Lv.370\n凯露（新）的暗影\n弱点 魔法"),
        )

        assertEquals("multi_ny_karyl_shadow", strategy.id)
    }

    @Test
    fun `new year karyl remains unique when OCR omits shadow suffix and one variant glyph`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("凯露（新）"))

        assertEquals("multi_ny_karyl_shadow", strategy.id)
    }

    @Test
    fun `traditional whale glyph from OCR resolves island whale`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("岛鯨"))

        assertEquals("island_whale", strategy.id)
        assertEquals("岛鲸", strategy.identityName)
    }

    @Test
    fun `one similar character error in a longer name remains recoverable`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("反物貭兽"))

        assertEquals("antimatter_beast", strategy.id)
    }

    @Test
    fun `single target boss name resolves directly from challenge page OCR`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("幽灵领主"))

        assertEquals("ghost_lord", strategy.id)
        assertEquals("幽灵领主", strategy.identityName)
        assertEquals(1, strategy.targetCount)
    }

    @Test
    fun `antimatter beast resolves as a known single target EX`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("反物质兽"))

        assertEquals("antimatter_beast", strategy.id)
        assertEquals("反物质兽", strategy.identityName)
        assertEquals(1, strategy.targetCount)
    }

    @Test
    fun `tw antimatter beast alias resolves as the same single target EX`() {
        val traditional = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("反逆獸"))
        val simplified = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("反逆兽"))

        assertEquals("antimatter_beast", traditional.id)
        assertEquals(traditional.id, simplified.id)
        assertEquals("反物质兽", traditional.identityName)
        assertEquals(1, traditional.targetCount)
        assertEquals(770_220_401, LabyrinthExEncounterCatalog.questIdFor(2, traditional))
    }

    @Test
    fun `new year karyl shadow models full heal robot and broad aoe answer`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("凯露（新年）的暗影"))

        assertEquals("multi_ny_karyl_shadow", strategy.id)
        assertEquals(5, strategy.targetCount)
        assertTrue(LabyrinthEncounterCapability.WIDE_AOE in strategy.preferredCapabilities)
        assertTrue(LabyrinthEncounterCapability.BACKLINE_AOE in strategy.preferredCapabilities)
        assertEquals(2, strategy.preferredCapabilityMemberTargets[LabyrinthEncounterCapability.WIDE_AOE])
        assertEquals(1, strategy.preferredCapabilityMemberTargets[LabyrinthEncounterCapability.BACKLINE_AOE])
        val fallback = strategy.fallbackPreferences.single()
        assertEquals(LabyrinthEncounterCapability.WIDE_AOE, fallback.primaryCapability)
        assertEquals(3, fallback.primaryTargetCount)
        assertTrue(LabyrinthEncounterCapability.PUSH in fallback.anyOf)
        assertTrue(LabyrinthEncounterCapability.PULL in fallback.anyOf)
        assertTrue(strategy.notes.any { it.contains("100%生命值") })
        assertTrue(strategy.notes.any { it.contains("第5位") })
        assertTrue(strategy.notes.any { it.contains("压缩") })
    }

    @Test
    fun `frost wolf boss uses multi target model and prefers aoe plus dot`() {
        val strategy = requireNotNull(LabyrinthBossEncounterCatalog.forUnitId(319604))

        assertEquals("boss_frost_wolf", strategy.id)
        assertEquals("冰霜獵犬", strategy.identityName)
        assertEquals(3, strategy.targetCount)
        assertTrue(LabyrinthEncounterCapability.AOE in strategy.preferredCapabilities)
        assertTrue(LabyrinthEncounterCapability.DOT in strategy.preferredCapabilities)
    }

    @Test
    fun `tw traditional shadow glyphs resolve kurumi and new year karyl`() {
        assertEquals("multi_kurumi_shadow", LabyrinthExEncounterCatalog.matchObservedName("胡桃的闇影")?.id)
        assertEquals("multi_ny_karyl_shadow", LabyrinthExEncounterCatalog.matchObservedName("凱留（新年)的闇影")?.id)
    }

    @Test
    fun `tw wraith lord alias resolves as the same ghost lord EX`() {
        val strategy = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("亡魂支配者"))

        assertEquals("ghost_lord", strategy.id)
        assertEquals("幽灵领主", strategy.identityName)
        assertEquals(1, strategy.targetCount)
        assertEquals(770_320_101, LabyrinthExEncounterCatalog.questIdFor(3, strategy))
    }

    @Test
    fun `tw blazing beast alias resolves as the same single target lava dragon EX`() {
        val traditional = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("熾焰巨獸龍"))
        val simplified = requireNotNull(LabyrinthExEncounterCatalog.matchObservedName("炽焰巨兽龙"))

        assertEquals("lava_dragon", traditional.id)
        assertEquals(traditional.id, simplified.id)
        assertEquals("熔岩龙", traditional.identityName)
        assertEquals(1, traditional.targetCount)
        assertEquals(770_520_601, LabyrinthExEncounterCatalog.questIdFor(5, traditional))
    }
}
