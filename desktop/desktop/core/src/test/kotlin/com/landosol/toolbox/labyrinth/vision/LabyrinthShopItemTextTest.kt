package com.landosol.toolbox.labyrinth.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthShopItemTextTest {
    @Test fun `complete known imprint title tolerates one OCR substitution`() {
        assertEquals("增益型职能印记", LabyrinthShopItemText.roleImprintLabel("增益型识能的随机印记"))
        assertEquals("治疗型职能印记", LabyrinthShopItemText.roleImprintLabel("治疗型职熊的选择印记"))
        assertFalse(LabyrinthShopItemText.looksLikeRoleImprint("增益型识熊的随机印记"))
        assertFalse(LabyrinthShopItemText.looksLikeRoleImprint("未知型识能的随机印记"))
        assertFalse(LabyrinthShopItemText.looksLikeRoleImprint("增益型识能的随机"))
    }
    @Test
    fun `shop role imprint titles are separated from relics`() {
        assertEquals(
            "坦克型职能印记",
            LabyrinthShopItemText.roleImprintLabel("坦克型职能的选择印记"),
        )
        assertEquals(
            "破防型职能印记",
            LabyrinthShopItemText.roleImprintLabel("破防型职能的随机印记"),
        )
        assertEquals(
            "增益型职能印记",
            LabyrinthShopItemText.roleImprintLabel("增益型 职能的 随机印记"),
        )
        assertEquals(
            "治疗型职能印记",
            LabyrinthShopItemText.roleImprintLabel("治疗型职能的随机印记"),
        )
        assertEquals(
            "治疗型职能印记",
            LabyrinthShopItemText.roleImprintLabel("治疗型职能的随机印紀"),
        )
        assertEquals(
            "治疗型职能印记",
            LabyrinthShopItemText.roleImprintLabel("治疗型职能的随机"),
        )
    }

    @Test
    fun `ordinary relic names are not role imprints`() {
        assertNull(LabyrinthShopItemText.roleImprintLabel("防守铠甲"))
        assertNull(LabyrinthShopItemText.roleImprintLabel("流烈耳饰"))
        assertNull(LabyrinthShopItemText.roleImprintLabel("终焉邪眼杖"))
        assertFalse(LabyrinthShopItemText.looksLikeRoleImprint("终焉邪眼杖"))
    }

    @Test
    fun `coarse imprint gate can reject relic hypothesis without guessing exact role`() {
        assertTrue(LabyrinthShopItemText.looksLikeRoleImprint("干扰型职能的随机印记"))
        assertTrue(LabyrinthShopItemText.looksLikeRoleImprint("职能的随机印記"))
        assertTrue(LabyrinthShopItemText.looksLikeRoleImprint("治疗型职能的随机"))
        assertNull(LabyrinthShopItemText.roleImprintLabel("职能的随机印記"))
    }

    @Test fun `selection imprints are told apart from random ones`() {
        // 2026-09-20 bundle 155513: both kinds were on sale in one stock cycle. Only the 选择
        // variant opens a roster picker after purchase, so the run has to know which it bought.
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("攻击型职能的选择印记"))
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("强化型职能的选择印记"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("攻击型职能的随机印记"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("干扰型职能的随机印记"))
        // Live OCR of these titles, exactly as the bundle recorded them.
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("强化型职能的选择记"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("增益型识能的随机印记"))
        // Relic titles are never imprints of either kind.
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("苍珠手镯"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint(null))
    }

    @Test
    fun `taiwan role class titles resolve to the same imprint labels`() {
        // TW names the role class (「治療者職階的自選印記」) where CN says 「治疗型职能」；the
        // canonical label must stay in the CN vocabulary the rest of the shop chain compares.
        val titles = mapOf(
            "掩護者職階的隨機印記" to "坦克型职能印记",
            "治療者職階的自選印記" to "治疗型职能印记",
            "增幅者職階的隨機印記" to "强化型职能印记",
            "增益者職階的隨機印記" to "增益型职能印记",
            "減益者職階的隨機印記" to "减益型职能印记",
            "妨礙者職階的隨機印記" to "干扰型职能印记",
            "攻擊者職階的隨機印記" to "攻击型职能印记",
            "破防者職階的隨機印記" to "破防型职能印记",
        )
        for ((title, label) in titles) {
            assertTrue(title, LabyrinthShopItemText.looksLikeRoleImprint(title))
            assertEquals(title, label, LabyrinthShopItemText.roleImprintLabel(title))
        }
        // D6 shop titles (区域 5，2026-12-26), including a banner-read space.
        assertEquals("治疗型职能印记", LabyrinthShopItemText.roleImprintLabel("治療者職階的 自選印記"))
        assertEquals("攻击型职能印记", LabyrinthShopItemText.roleImprintLabel("攻擊者職階的隨機印記"))
        assertEquals("破防型职能印记", LabyrinthShopItemText.roleImprintLabel("破防者職階的隨機印記"))
    }

    @Test
    fun `taiwan choice and random imprint forms are separated`() {
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("治療者職階的自選印記"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("攻擊者職階的隨機印記"))
        assertTrue(LabyrinthShopItemText.hasRandomImprintForm("攻擊者職階的隨機印記"))
        assertFalse(LabyrinthShopItemText.hasRandomImprintForm("治療者職階的自選印記"))
        // Wording from the TW event rewards table uses the same 「隨機職階」/「全體自選」 forms.
        assertEquals("随机职能印记", LabyrinthShopItemText.roleImprintLabel("隨機職階的隨機印記"))
        assertTrue(LabyrinthShopItemText.hasRandomImprintForm("隨機職階的隨機印記"))
        assertFalse(LabyrinthShopItemText.isChoiceRoleImprint("隨機職階的隨機印記"))
        assertEquals("随机职能印记", LabyrinthShopItemText.roleImprintLabel("隨機職階的 自選印記"))
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("隨機職階的 自選印記"))
        assertEquals("全体选择印记", LabyrinthShopItemText.roleImprintLabel("全體選擇印記"))
        assertEquals("全体选择印记", LabyrinthShopItemText.roleImprintLabel("全體自選印記"))
        assertTrue(LabyrinthShopItemText.isChoiceRoleImprint("全體自選印記"))
    }

    @Test
    fun `taiwan imprint OCR substitutions keep the role and reject relic names`() {
        assertEquals("治疗型职能印记", LabyrinthShopItemText.roleImprintLabel("治療者職熊的自選印記"))
        // Unknown role class still passes the coarse gate so the shop retries its crops.
        val unknown = "未知者職階的隨機印記"
        assertTrue(LabyrinthShopItemText.looksLikeRoleImprint(unknown))
        assertNull(LabyrinthShopItemText.roleImprintLabel(unknown))
        // Relic names from the D6 shop must never take the imprint branch.
        for (name in listOf("破防帽消解", "回生杖", "進化耳環", "霜影虛裝深淵大帝", "風神的護風恩寵", "元素激流寶珠", "天命授環·伊邪那")) {
            assertFalse(name, LabyrinthShopItemText.looksLikeRoleImprint(name))
            assertNull(name, LabyrinthShopItemText.roleImprintLabel(name))
            assertFalse(name, LabyrinthShopItemText.isChoiceRoleImprint(name))
        }
    }
}
