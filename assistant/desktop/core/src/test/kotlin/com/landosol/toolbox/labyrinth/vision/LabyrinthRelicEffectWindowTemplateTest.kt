package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.gamedata.GameIconPackDocument
import com.landosol.toolbox.gamedata.RelicResource
import com.landosol.toolbox.vision.NativeBitmap
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** Only the two supplied 720p panels and ownership/content safety for this exact window. */
class LabyrinthRelicEffectWindowTemplateTest {
    @Test fun bothProvidedPanelsUseOneTemplatePathAndKeepContentSeparate() {
        val assets = File("src/main/resources/assets/resource-packs/cn-bilibili")
        val templates = mapOf(
            EntryAnchorId.RELIC_EFFECT_TITLE to image(File(assets, "vision/item_reward/relic_effect_title.png")),
            EntryAnchorId.RELIC_EFFECT_INSTRUCTION to image(File(assets, "vision/item_reward/relic_effect_instruction.png")),
            EntryAnchorId.ITEM_REWARD_CLOSE to image(File(assets, "vision/item_reward/item_reward_close.png")),
        )
        val recognizer = LabyrinthRelicRewardRecognizer(listOf(
            LabyrinthRelicTemplate("12001", "紫晶琉璃", "弱体", "1", "", image(File(assets, "icons/relics/12001.png")))
        ))
        for (name in listOf("mercury", "labyrista")) {
            val frame = image(File("src/test/resources/relic-effect-window/" + name + "-720.png"))
            assertEquals(1280, frame.width); assertEquals(720, frame.height)
            val matcher = GradientTemplateMatcher()
            val scores = templates.mapValues { (id, template) ->
                val definition = LabyrinthEntryFrameProcessor.DEFINITIONS_BY_ID.getValue(id).single()
                val rect = requireNotNull(ReferenceFitMapper.map(frame.width, frame.height,
                    definition.referenceSize, definition.referenceRect))
                matcher.score(frame, rect, template, minimumChannelScore = 0.0)
            }
            println(name + " window template scores=" + scores)
            scores.forEach { (id, score) -> assertTrue(name + " " + id + "=" + score, score >= 0.80) }
            val page = LabyrinthEntryPageClassifier().classify(LabyrinthAnchorScores(scores))
            assertEquals(LabyrinthEntryPageState.ITEM_REWARD, page.state)
            val result = LabyrinthEntryFrameResult(page, emptyList(), 0)
            assertTrue(recognizer.templateConfirmed(result))
            assertTrue(recognizer.candidate(frame, result))
            val layout = recognizer.recognize(frame)
            assertTrue(layout.complete)
            assertEquals(1, layout.rows.size)
            if (name == "labyrista") {
                assertTrue(layout.rows.single().hasDetailButton)
                assertEquals("12001", layout.rows.single().match.relicId)
            } else {
                assertFalse(layout.rows.single().hasDetailButton)
                // This remains the existing name-based exclusion, not a new currency grant/ledger.
                assertTrue(LabyrinthRelicRewardText.nonRelic("阿尔法金币×3000"))
                assertFalse(LabyrinthRelicRewardText.nonRelic("紫晶琉璃×1"))
            }
            val weak = result.copy(observation = page.copy(anchorScores = LabyrinthAnchorScores(
                scores + (EntryAnchorId.RELIC_EFFECT_INSTRUCTION to 0.79))))
            assertFalse(recognizer.templateConfirmed(weak))
            assertFalse(recognizer.candidate(frame, weak))
            val ordinary = result.copy(observation = page.copy(anchorScores = LabyrinthAnchorScores(mapOf(
                EntryAnchorId.ITEM_REWARD_TITLE to 0.95, EntryAnchorId.ITEM_REWARD_INSTRUCTION to 0.95,
                EntryAnchorId.ITEM_REWARD_CLOSE to 0.95))))
            assertFalse(recognizer.templateConfirmed(ordinary))
            assertFalse(recognizer.candidate(frame, ordinary))
        }
    }

    @Test fun labyristaDetailRowRequiresTwoMatchingNameReadsToBreakAnIconTie() {
        val icon = image(File("src/main/resources/assets/resource-packs/cn-bilibili/icons/relics/12001.png"))
        val relic = LabyrinthRelicTemplate("12001", "紫晶琉璃", "弱体", "1", "", icon)
        val recognizer = LabyrinthRelicRewardRecognizer(listOf(relic.copy(relicId = "rival", displayName = "竞争遗物"), relic))
        val frame = image(File("src/test/resources/relic-effect-window/labyrista-720.png"))
        val row = recognizer.recognize(frame).rows.single()
        assertTrue(row.hasDetailButton)
        assertTrue(row.match.rivalMargin < 0.06)
        assertFalse(row.match.recognized)
        assertTrue(row.iconCandidates.any { it.template.relicId == "12001" })
        val result = LabyrinthEntryFrameResult(LabyrinthEntryPageObservation(
            LabyrinthEntryPageState.ITEM_REWARD, 0.9, emptyMap(), LabyrinthAnchorScores(mapOf(
                EntryAnchorId.RELIC_EFFECT_TITLE to 0.9, EntryAnchorId.RELIC_EFFECT_INSTRUCTION to 0.9,
                EntryAnchorId.ITEM_REWARD_CLOSE to 0.9,
            ))), emptyList(), 0)
        val bitmap = NativeBitmap.create(frame.pixels, frame.width, frame.height)
        try {
            for ((reads, expected) in listOf(
                listOf("紫晶琉璃 × 1", "紫晶 琉璃＊１") to "12001",
                listOf("其他遗物 × 1", "其他遗物×1") to null,
            )) {
                var time = 0L
                var readCount = 0
                val resolver = LabyrinthRelicRewardResolver(recognizer,
                    { _, complete -> complete(reads.getOrElse(readCount++) { reads.last() }) }, { time })
                fun next(): LabyrinthRelicRewardObservation {
                    time += 1_000
                    return requireNotNull(resolver.resolve(bitmap, frame, result, time).relicRewardObservation)
                }
                assertFalse(next().layoutComplete)
                val single = next()
                assertFalse(single.layoutComplete)
                assertFalse(single.relics.single().recognized)
                val receipt = next()
                assertEquals(expected != null, receipt.layoutComplete)
                assertEquals(expected, receipt.relics.single().relicId)
                assertEquals(expected != null, receipt.relics.single().recognized)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun taiwanMercuryGuildOpeningRelicEffectPopupMatchesTwTemplatesAndExcludesSourceCoin() {
        val assets = File("src/main/resources/assets/resource-packs/tw-sonet")
        val all = LabyrinthEntryTemplateLoader.TEMPLATE_PATHS + LabyrinthEntryTemplateLoader.OPTIONAL_TEMPLATE_PATHS
        val templates = all.mapNotNull { (id, path) ->
            val relative = path.removePrefix("resource-packs/").substringAfter('/')
            val file = File(assets, relative)
            if (file.isFile) id to image(file) else null
        }.toMap()
        val frame = image(File("src/test/resources/relic-effect-window/tw-mercury-1080.png"))
        assertEquals(1920, frame.width)
        assertEquals(1080, frame.height)
        val result = LabyrinthEntryFrameProcessor(
            templates = LabyrinthEntryTemplateSet(templates),
            nodeScanRequested = { false },
        ).process(frame)
        assertEquals(LabyrinthEntryPageState.ITEM_REWARD, result.observation.state)
        val anchors = result.observation.anchorScores
        for (id in listOf(EntryAnchorId.RELIC_EFFECT_TITLE, EntryAnchorId.RELIC_EFFECT_INSTRUCTION,
            EntryAnchorId.ITEM_REWARD_CLOSE)) {
            assertTrue("$id=${anchors[id]}", anchors[id] >= 0.95)
        }
        assertTrue("item_reward.title=${anchors[EntryAnchorId.ITEM_REWARD_TITLE]}",
            anchors[EntryAnchorId.ITEM_REWARD_TITLE] < 0.80)

        val json = Json { ignoreUnknownKeys = true }
        val relicDocument = json.parseToJsonElement(File(assets, "relics.laby-workbook.json").readText()).jsonObject
        val relicResources = relicDocument.getValue("relics").jsonArray
            .map { json.decodeFromJsonElement<RelicResource>(it) }.associateBy(RelicResource::id)
        val relicIcons = json.decodeFromString<GameIconPackDocument>(File(assets, "icons.json").readText())
        val relicTemplates = relicIcons.relicIcons.mapNotNull { icon ->
            val relic = relicResources[icon.ownerId] ?: return@mapNotNull null
            LabyrinthRelicTemplate(relic.id, relic.name.ifBlank { relic.id }, relic.mark, relic.markBonus,
                relic.effect, image(File(assets, icon.file)), relic.rarity.toIntOrNull() ?: 0)
        }
        assertEquals(109, relicTemplates.size)
        val recognizer = LabyrinthRelicRewardRecognizer(relicTemplates)
        assertTrue(recognizer.templateConfirmed(result))
        assertTrue(recognizer.candidate(frame, result))
        assertFalse(recognizer.ordinaryCandidate(frame, result))
        val layout = recognizer.recognize(frame)
        assertTrue(layout.complete)
        val row = layout.rows.single()
        assertFalse(row.hasDetailButton)
        assertTrue(row.hasGoldRowStructure)
        assertNull("currency icon must not match a relic template", row.match.relicId)
        assertFalse(row.match.recognized)

        val bitmap = NativeBitmap.create(frame.pixels, frame.width, frame.height)
        try {
            for (name in listOf("始源盧幣×3000", "始源虛幣×3000")) {
                var time = 0L
                val resolver = LabyrinthRelicRewardResolver(recognizer, { _, complete -> complete(name) }, { time })
                fun next(): LabyrinthRelicRewardObservation {
                    time += 1_000
                    return requireNotNull(resolver.resolve(bitmap, frame, result, time).relicRewardObservation)
                }
                assertFalse(next().layoutComplete)
                assertFalse(next().layoutComplete)
                val receipt = next()
                assertEquals(name, LabyrinthRelicRewardKind.RELIC_EFFECT, receipt.kind)
                assertTrue(name, receipt.layoutComplete)
                assertTrue(receipt.relics.isEmpty())
                assertEquals(setOf(row.match.slotId), receipt.rowSlots)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun image(file: File): PixelImage {
        val decoded = requireNotNull(Class.forName("javax.imageio.ImageIO")
            .getMethod("read", File::class.java).invoke(null, file)) { "Cannot decode " + file }
        val width = decoded.javaClass.getMethod("getWidth").invoke(decoded) as Int
        val height = decoded.javaClass.getMethod("getHeight").invoke(decoded) as Int
        val pixels = IntArray(width * height)
        decoded.javaClass.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, IntArray::class.java,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(decoded, 0, 0, width, height, pixels, 0, width)
        return PixelImage(width, height, pixels)
    }
}
