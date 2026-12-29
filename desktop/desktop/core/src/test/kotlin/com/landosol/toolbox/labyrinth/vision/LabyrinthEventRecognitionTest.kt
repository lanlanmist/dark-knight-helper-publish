package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.gamedata.EventChoiceResource
import com.landosol.toolbox.gamedata.EventLayoutTemplateResource
import com.landosol.toolbox.gamedata.EventResource
import com.landosol.toolbox.gamedata.NormalizedOcrRect
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthEventRecognitionTest {
    @Test
    fun `guild reference text resolves attacker breaker event rather than shared-title siblings`() {
        val recognizer = LabyrinthEventTextRecognizer(guildEvents())

        val match = recognizer.recognize(
            "触发事件！这里是公会管理协会！请问要找什么样的伙伴？\n" +
                "想要攻击型 成为伙伴！攻击型职能的随机印记×2＋阿尔法金币×200\n" +
                "想要破防型 成为伙伴！破防型职能的随机印记×2＋阿尔法金币×200 选择",
        )

        assertEquals("1104", match.event?.id)
        assertTrue(match.trusted)
        assertTrue(match.margin >= 0.045)
    }

    @Test
    fun `guild strengthen buff screenshot text resolves event 1102`() {
        val recognizer = LabyrinthEventTextRecognizer(guildEvents())

        val match = recognizer.recognize(
            "触发事件！这里是公会管理协会！请问要找什么样的伙伴？" +
                "想要强化型成为伙伴！强化型职能的随机印记×2＋阿尔法金币×200" +
                "想要增益型成为伙伴！增益型职能的随机印记×2＋阿尔法金币×200",
        )

        assertEquals("1102", match.event?.id)
        assertTrue(match.trusted)
        assertTrue(match.margin >= 0.045)
    }

    @Test
    fun `arena reward numbers separate otherwise identical event variants`() {
        val recognizer = LabyrinthEventTextRecognizer(arenaEvents())

        val match = recognizer.recognize(
            "发现了魔物们聚集的斗技场！一试身手吧！" +
                "向战斗格子普通难度的敌人发起挑战阿尔法金币200" +
                "与强敌战斗真是令人兴奋向战斗格子极难的敌人发起挑战阿尔法金币300",
        )

        assertEquals("1105", match.event?.id)
        assertTrue(match.trusted)
    }

    @Test
    fun `calibrated two-choice layout maps both buttons in left-to-right order`() {
        val mapper = LabyrinthEventLayoutMapper(
            listOf(
                EventLayoutTemplateResource(
                    id = "two",
                    optionCount = 2,
                    titleRoi = NormalizedOcrRect(0.22, 0.10, 0.78, 0.22),
                    optionTextRois = listOf(
                        NormalizedOcrRect(0.17, 0.20, 0.49, 0.74),
                        NormalizedOcrRect(0.51, 0.20, 0.83, 0.74),
                    ),
                    selectButtonRois = listOf(
                        NormalizedOcrRect(0.276, 0.75, 0.443, 0.91),
                        NormalizedOcrRect(0.557, 0.75, 0.724, 0.91),
                    ),
                    calibrationRequired = false,
                ),
            ),
        )

        val rects = mapper.buttonRects(2, 1920, 1080)

        assertEquals(2, rects.size)
        assertEquals(529, rects[0].left)
        assertEquals(1069, rects[1].left)
        assertTrue(rects[0].left + rects[0].width < rects[1].left)
        assertEquals(326, mapper.ocrBounds(2, 1920, 1080)?.left)
        assertEquals(108, mapper.ocrBounds(2, 1920, 1080)?.top)
    }

    @Test
    fun `complete three-choice layout outranks overlapping centered one-choice layout`() {
        val count = labyrinthCompleteEventLayoutCount(
            confidencesByOptionCount = mapOf(
                1 to listOf(0.96),
                2 to listOf(0.03, 0.04),
                3 to listOf(0.88, 0.93, 0.90),
            ),
            minimumButtonConfidence = 0.12,
        )

        assertEquals(3, count)
    }

    @Test
    fun `grey conditional option makes layout incomplete so caller can fall back to generic OCR`() {
        val count = labyrinthCompleteEventLayoutCount(
            confidencesByOptionCount = mapOf(
                2 to listOf(0.91, 0.03),
                3 to listOf(0.05, 0.91, 0.04),
            ),
            minimumButtonConfidence = 0.12,
        )

        assertEquals(null, count)
    }

    @Test
    fun `arena title ignores reward variants but still compares other event titles`() {
        val recognizer = LabyrinthEventTextRecognizer(arenaEvents() + guildEvents())
        for (text in listOf(LabyrinthArenaEvent.NAME, "发现了魔物们聚集的斗枝场！", "发现了魔物们聚集的斗技！")) {
            val match = recognizer.recognizeArenaTitle(text)
            assertEquals(text, LabyrinthArenaEvent.ID, match.event?.id)
            assertTrue(text, match.trusted)
            assertTrue(match.margin >= 0.10)
            assertEquals(0, match.event?.area)
        }
        assertEquals(null, recognizer.recognizeArenaTitle("这里是公会管理协会！请问要找什么样的伙伴？").event)
        assertEquals(null, recognizer.recognizeArenaTitle("斗技场").event)
    }

    @Test
    fun `arena title rejects an ambiguous distinct title and incompatible branch order`() {
        val rival = EventResource(id = "rival", name = "发现了魔物们聚集的斗技场吗")
        assertEquals(null, LabyrinthEventTextRecognizer(arenaEvents() + rival)
            .recognizeArenaTitle(LabyrinthArenaEvent.NAME).event)
        val incompatible = arenaEvents().map { event ->
            if (event.id != "1117") event else event.copy(choices = event.choices.map { it.copy(slot = 3 - it.slot) })
        }
        assertEquals(null, LabyrinthEventTextRecognizer(incompatible).recognizeArenaTitle(LabyrinthArenaEvent.NAME).event)
        assertTrue(LabyrinthArenaEvent.configured(mapOf(LabyrinthArenaEvent.NAME to LabyrinthArenaEvent.NORMAL)))
        assertTrue(!LabyrinthArenaEvent.configured(emptyMap()))
    }

    @Test
    fun `title crop uses existing calibration and is smaller than full text crop`() {
        val mapper = LabyrinthEventLayoutMapper(listOf(EventLayoutTemplateResource(
            id = "two", optionCount = 2,
            titleRoi = NormalizedOcrRect(0.22, 0.10, 0.78, 0.22),
            optionTextRois = listOf(NormalizedOcrRect(0.17, 0.20, 0.49, 0.78),
                NormalizedOcrRect(0.51, 0.20, 0.83, 0.78)),
            calibrationRequired = false,
        )))
        assertEquals(EntryPixelRect(281, 72, 717, 86), mapper.titleBounds(2, 1280, 720))
        assertEquals(EntryPixelRect(217, 72, 845, 489), mapper.ocrBounds(2, 1280, 720))
    }

    @Test
    fun `taiwan event page ocr resolves through the pack ocr aliases`() {
        val recognizer = LabyrinthEventTextRecognizer(twEvents())
        // Raw text produced by docs/tw-ocr-events-1226.txt, including real OCR misreads.
        val samples = mapOf(
            "1103" to "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓減益者\n想讓妨礙者\n成為夥伴！\n成為夥伴！\n減益者職階的\n妨礙者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200",
            "1101" to "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓掩護者\n想讓治療者\n成為夥伴！\n成為夥件！\n掩護者職階的\n治療者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200",
            "1102" to "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓增幅者\n想讓增益者\n成為夥伴！\n成為夥伴！\n增幅者職階的\n增益者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200",
            "1104" to "這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？\n想讓攻擊者\n想讓破防者\n成為夥件！\n成為夥件！\n攻擊者職階的\n破防者職階的\n隨機印記×2\n隨機印記×2\n+始源盧幣×200\n+始源盧幣×200",
            "1107" to "發現不可思議的石板！要怎麼辦？\n摸也\n噗吉\n小心接近吧\n沒關係吧……？\n全力揮～擊☆\n50%隨機職階的\n50%始源盧幣×1500\n50%★2迷宮遺物×1\n自選印記×1\n50%始源盧幣×2000\n50%★3迷宮遺物×1\n50%全自選印記×1",
            "1108" to "在地下城迷路了！要往哪邊前進？\n不是左嗎？\n一定是右吧！\n50%★1迷宮遺物×1\n始源盧幣×1000\n50%隨機職階的\n隨機印記×2",
            "1111" to "能聽見箱子裡有聲音傳來……\n弟弟，\n哥哥，\n這邊這邊♪\n這邊喔\n始源盧幣×2000\n★1～3迷宮遺物×1",
            "1113" to "發現了魔物們聚集的競技場！\n試試身手吧！\n與強敵間的戰鬥令人興奮\n挑戰戰鬥格子（NORMAL）\n挑戰戰鬥格子（EXTREME）\n的敵人\n的敵人\n+始源盧幣×400\n+始源盧幣×600",
            "1117" to "發現了魔物們聚集的競技場！\n試試身手吧！\n與強敵間的戰鬥令人興奮\n挑戰戰鬥格子（NORMAL）\n挑戰戰鬥格子（EXTREME）\n的敵人\n的敵人\n+始源盧幣×500\n+始源盧幣×750",
        )
        for ((expected, text) in samples) {
            val match = recognizer.recognize(text)
            assertEquals(expected, match.event?.id)
            assertTrue(expected, match.trusted)
            assertTrue(expected, match.margin >= 0.045)
        }
    }

    @Test
    fun `taiwan event aliases cover the remaining eleven events`() {
        val recognizer = LabyrinthEventTextRecognizer(twEvents())
        // Master data (tw-sonet master.mdb event title / choice text, newlines kept) for the events
        // that have no Taiwan screenshot OCR evidence yet.
        val samples = mapOf(
            "1110" to "剪刀、石頭……布！\n石頭──！！！\n獲勝始源盧幣×3000\n落敗始源盧幣×1000\n出剪刀吧\n獲勝始源盧幣×3000\n落敗始源盧幣×1000\n出布好了\n獲勝始源盧幣×3000\n落敗始源盧幣×1000",
            "1112" to "活動會場出現魔物了！\n賭上\n御久間流的劍技！\n始源盧幣×2000\n這裡就交給\n我們吧！\n純成為夥伴\n＋全隨機印記×2～4",
            "1314" to "發現釣魚景點！\n來放鬆\n釣個魚吧\n50％★1迷宮遺物×1\n接著前往下一個活動",
            "1315" to "是非常適合野餐的絕佳日子！\n大家\n一起來做菜吧♪\n50％前往下一個活動",
            "1316" to "是拉霸機！要挑戰嗎？\n那我也上吧！\n50％始源盧幣×2000\n接著前往下一個活動",
            "2314" to "Lucky！還可以再釣一次！\n再挑戰一次！\n25％★2迷宮遺物×1\n接著前往下一個活動",
            "2315" to "菜做好了！不過，還有材料喔！\n差不多那樣\n就行了吧？\n隨機職階的\n隨機印記×2\n還遠遠\n沒吃夠☆\n50％前往下一個活動",
            "2316" to "再來一局！\n差不多就到這裡吧……\n挑戰結束\n今天真走運！\n50％始源盧幣×4000\n接著前往下一個活動",
            "3314" to "再最後一次！\n最後再來一場！\n10％★3迷宮遺物×1",
            "3315" to "完美！不過，還有材料喔！\n不可能\n吃得下這麼多吧！\n隨機職階的\n自選印記×2\n嘿嘿～\n再一下就好……\n50％全自選印記×２",
            "3316" to "最後一次！\n差不多住手了比較好……\n挑戰結束\n今天的我\n百戰百勝！\n50％始源盧幣×8000",
        )
        for ((expected, text) in samples) {
            val match = recognizer.recognize(text)
            assertEquals(expected, match.event?.id)
            assertTrue(expected, match.trusted)
            assertTrue(expected, match.margin >= 0.045)
        }
    }

    @Test
    fun `taiwan arena title recognizes through the pack ocr aliases`() {
        val recognizer = LabyrinthEventTextRecognizer(twEvents())
        for (text in listOf("發現了魔物們聚集的競技場！", "發現了魔物們聚集的競技場", "發現魔物們聚集的競技場！")) {
            val match = recognizer.recognizeArenaTitle(text)
            assertEquals(text, LabyrinthArenaEvent.ID, match.event?.id)
            assertTrue(text, match.trusted)
            assertTrue(match.margin >= 0.10)
        }
        assertEquals(null, recognizer.recognizeArenaTitle("這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？").event)
    }

    @Test
    fun `taiwan arena 1124 collapses into the 1113 representative and still recognizes alone`() {
        val tw = twEvents()
        assertTrue(tw.any { it.id == "1124" })
        val text = "發現了魔物們聚集的競技場！\n試試身手吧！\n與強敵間的戰鬥令人興奮\n" +
            "挑戰戰鬥格子（NORMAL）\n挑戰戰鬥格子（EXTREME）\n的敵人\n的敵人\n+始源盧幣×400\n+始源盧幣×600"
        // 1113 and 1124 share one OCR signature: the lower id keeps the identity so they never tie.
        val collapsed = LabyrinthEventTextRecognizer(tw).recognize(text)
        assertEquals("1113", collapsed.event?.id)
        assertTrue(collapsed.trusted)
        assertTrue(collapsed.margin >= 0.045)
        // A pack that only ships 1124 resolves the same text to 1124 instead of an untrusted tie.
        val only1124 = LabyrinthEventTextRecognizer(tw.filterNot { it.id == "1113" }).recognize(text)
        assertEquals("1124", only1124.event?.id)
        assertTrue(only1124.trusted)
        assertTrue(only1124.margin >= 0.045)

        assertTrue(LabyrinthArenaEvent.supports(tw))
        assertTrue(LabyrinthArenaEvent.supports(arenaEvents() + arena("1124", 400, 600)))
        assertFalse(LabyrinthArenaEvent.supports(arenaEvents().drop(1) + arena("1124", 400, 600)))
        assertFalse(LabyrinthArenaEvent.supports(arenaEvents() + arena("9999", 1, 2)))
        assertTrue(LabyrinthArenaEvent.isVariantId(1124))
        assertFalse(LabyrinthArenaEvent.isVariantId(1125))
        assertEquals(400, LabyrinthArenaEvent.normalPrize(1124))
        assertEquals(LabyrinthArenaEvent.normalPrize(1113), LabyrinthArenaEvent.normalPrize(1124))
        assertEquals(null, LabyrinthArenaEvent.normalPrize(1125))
    }

    private fun twEvents(): List<EventResource> {
        val file = File("src/main/resources/assets/resource-packs/tw-sonet/events.placeholder.json")
        val json = Json { ignoreUnknownKeys = true }
        val events = json.parseToJsonElement(file.readText()).jsonObject.getValue("events")
        return json.decodeFromJsonElement(ListSerializer(EventResource.serializer()), events)
    }

    private fun guildEvents(): List<EventResource> = listOf(
        guild("1101", "11011", "坦克", "11012", "治疗"),
        guild("1102", "11021", "强化", "11022", "增益"),
        guild("1103", "11031", "减益", "11032", "干扰"),
        guild("1104", "11041", "攻击", "11042", "破防"),
    )

    private fun guild(
        eventId: String,
        leftId: String,
        leftClass: String,
        rightId: String,
        rightClass: String,
    ) = EventResource(
        id = eventId,
        name = "这里是公会管理协会！请问要找什么样的伙伴？",
        area = 1,
        choices = listOf(
            EventChoiceResource(
                id = leftId,
                slot = 1,
                name = "想要${leftClass}型 成为伙伴！",
                description = "${leftClass}型职能的 随机印记×2 ＋阿尔法金币×200",
            ),
            EventChoiceResource(
                id = rightId,
                slot = 2,
                name = "想要${rightClass}型 成为伙伴！",
                description = "${rightClass}型职能的 随机印记×2 ＋阿尔法金币×200",
            ),
        ),
    )

    private fun arenaEvents(): List<EventResource> = listOf(
        arena("1105", 200, 300),
        arena("1109", 300, 450),
        arena("1113", 400, 600),
        arena("1117", 500, 750),
    )

    private fun arena(eventId: String, normal: Int, extreme: Int) = EventResource(
        id = eventId,
        name = "发现了魔物们聚集的斗技场！",
        area = 1,
        choices = listOf(
            EventChoiceResource(
                id = "${eventId}1",
                slot = 1,
                name = "一试身手吧！",
                description = "向战斗格子（普通难度）的敌人发起挑战＋阿尔法金币×$normal",
            ),
            EventChoiceResource(
                id = "${eventId}2",
                slot = 2,
                name = "与强敌战斗真是令人兴奋！",
                description = "向战斗格子（极难）的敌人发起挑战＋阿尔法金币×$extreme",
            ),
        ),
    )
}
