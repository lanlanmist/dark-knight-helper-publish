package com.landosol.toolbox.labyrinth.node

import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Pins the Taiwan battle difficulty labels (NORMAL / EXTREME) to two live D7 captures.
 *
 * `tw-map-battle-labels-20261228.png` shows an unlocked EX card and an unlocked NORMAL card on
 * the same screen. `tw-map-ex-covered-20261228.png` shows the player avatar standing on the EX
 * card it just moved to: the structural templates see nothing there (raw classification is null)
 * even though the EXTREME label and purple activation frame are fully visible, which used to
 * stall the live run on "target-geometry-visible-but-classification-missing".
 */
class TwNodeBattleLabelTest {
    // Gradle runs tests with the core module as the working directory, so resolve from there
    // instead of the legacy `desktop/desktop/core` root layout that silently skipped every test.
    private val coreDir = generateSequence(File(".").canonicalFile, File::getParentFile).take(8)
        .firstOrNull {
            File(it, "src/main/resources/assets/resource-packs/tw-sonet").isDirectory
        }
        ?: File(".").canonicalFile
    private val visionDir = File(
        coreDir,
        "src/main/resources/assets/resource-packs/tw-sonet/vision",
    )
    private val fixtureDir = File(coreDir, "src/test/resources/labyrinth")
    private val templates by lazy { loadTemplates(withLabels = true) }

    @Test
    fun `battle labels decide EX and NORMAL on a live map frame`() {
        val frame = readFixture("tw-map-battle-labels-20261228.png")
        val classifier = LabyrinthNodeClassifier()
        val detections = classifier.classifyMapNodes(frame, templates)
        val clickable = detections.filter { it.isClickable }
        // Labels, not structural art, decide the battle types: the EX card's gradient template is
        // the link statue yet the EXTREME capsule overrides it.
        assertEquals("clickable=$clickable", setOf(
            LabyrinthNodeTypes.EX_BATTLE,
            LabyrinthNodeTypes.NORMAL_BATTLE,
        ), clickable.map { it.blockType }.toSet())
        assertEquals(2, clickable.size)

        val ex = clickable.single { it.blockType == LabyrinthNodeTypes.EX_BATTLE }
        val normal = clickable.single { it.blockType == LabyrinthNodeTypes.NORMAL_BATTLE }
        val exRect = requireNotNull(ex.screenRect)
        val normalRect = requireNotNull(normal.screenRect)
        assertTrue("exRect=$exRect", exRect.left in 380..460 && exRect.top in 20..100)
        assertTrue("normalRect=$normalRect", normalRect.left in 330..410 && normalRect.top in 350..430)
        // A glowing battle card is only trusted through its label evidence.
        assertTrue("ex=${ex.typeConfidence}", ex.typeConfidence >= 0.70)
        assertTrue("normal=${normal.typeConfidence}", normal.typeConfidence >= 0.70)
        val exEvidence = classifier.detectBattleLabel(frame, exRect, templates.battleLabelTemplates)
        val normalEvidence = classifier.detectBattleLabel(frame, normalRect, templates.battleLabelTemplates)
        assertNotNull(exEvidence)
        assertNotNull(normalEvidence)
        assertEquals(LabyrinthNodeTypes.EX_BATTLE, exEvidence?.blockType)
        assertEquals(LabyrinthNodeTypes.NORMAL_BATTLE, normalEvidence?.blockType)
        assertTrue("exScore=${exEvidence?.score}", (exEvidence?.score ?: 0.0) >= 0.70)
        assertTrue("normalScore=${normalEvidence?.score}", (normalEvidence?.score ?: 0.0) >= 0.70)

        // Non-battle cards never carry a NORMAL/EXTREME capsule.
        for (node in detections.filter { it.blockType !in BATTLE_TYPES }) {
            val rect = requireNotNull(node.screenRect)
            assertNull(
                "node=${node.blockType} rect=$rect",
                classifier.detectBattleLabel(frame, rect, templates.battleLabelTemplates),
            )
        }
        // The cleared/dark nodes below keep their inactive state.
        assertTrue(detections.none { it.blockType == LabyrinthNodeTypes.EVENT && it.isClickable })
    }

    @Test
    fun `a card covered by the player avatar is recovered from its EXTREME label`() {
        val frame = readFixture("tw-map-ex-covered-20261228.png")
        val classifier = LabyrinthNodeClassifier()
        // The avatar hides the card body from the structural templates.
        assertNull(classifier.classifyNode(frame, OCCLUDED_CARD, templates))

        val detections = classifier.classifyMapNodes(frame, templates)
        val clickable = detections.filter { it.isClickable }
        val recovered = clickable.single()
        assertEquals(LabyrinthNodeTypes.EX_BATTLE, recovered.blockType)
        // No structural template matched; the node only exists through its label and glow.
        assertNull(recovered.templateId)
        assertEquals(2, recovered.column)
        assertEquals(1, recovered.row)
        val rect = requireNotNull(recovered.screenRect)
        // The crop the glow prefilter found starts about 80 px above the visible card; the
        // reported rect is re-anchored to the EXTREME capsule (top y ~347), which sits about half
        // a card height below the card top (~150..410 on this fixture).
        assertTrue("rect=$rect", rect.left in 800..900 && rect.top in 150..200)
        val click = LabyrinthNodeActionPlanner().getBaseClickPosition(rect)
        assertTrue("click=${click.second} rect=$rect", click.second in 210..380)
        assertTrue(
            "conf=${recovered.confidence} typeConf=${recovered.typeConfidence}",
            recovered.confidence >= 0.70 && recovered.typeConfidence >= 0.70,
        )
        assertTrue("purple=${recovered.purpleGlowScore}", recovered.purpleGlowScore > 0.0)
        // The dark NORMAL card and the two EVENT cards stay unclickable and are not mislabelled.
        assertEquals(1, detections.count { it.blockType == LabyrinthNodeTypes.NORMAL_BATTLE && !it.isClickable })
        assertEquals(2, detections.count { it.blockType == LabyrinthNodeTypes.EVENT })
        assertEquals(4, detections.size)

        // Stable frames stay on the cheap tracked path and keep the recovered node.
        val second = classifier.classifyMapNodes(frame, templates)
        assertEquals("tracked", classifier.lastSearchMode)
        val tracked = second.single { it.isClickable && it.blockType == LabyrinthNodeTypes.EX_BATTLE }
        assertEquals(rect, tracked.screenRect)
        assertEquals(click, LabyrinthNodeActionPlanner().getBaseClickPosition(requireNotNull(tracked.screenRect)))
    }

    @Test
    fun `dimmed battle cards still print a readable label`() {
        val frame = readFixture("tw-map-ex-covered-20261228.png")
        val classifier = LabyrinthNodeClassifier()
        for (rect in listOf(
            EntryPixelRect(820, 350, 280, 350),
            EntryPixelRect(820, 650, 280, 350),
        )) {
            val evidence = classifier.detectBattleLabel(frame, rect, templates.battleLabelTemplates)
            assertNotNull("rect=$rect", evidence)
            assertEquals("rect=$rect", LabyrinthNodeTypes.NORMAL_BATTLE, evidence?.blockType)
            assertTrue("rect=$rect score=${evidence?.score}", (evidence?.score ?: 0.0) >= 0.70)
        }
    }

    @Test
    fun `an active middle EVENT between stacked nodes survives a neighbour pink leak`() {
        // 2026-12-25 live: a three-node column whose active EVENT in the middle overlaps the lit
        // LINK crown below by ~80px. The pink statue used to trip every purple EX gate, so
        // admitBattleLabel dropped the middle node on every frame, the route target could never be
        // located and the search fell into ping-pong scrolling.
        val frame = readFixture("tw-map-middle-event-20261225.png")
        val classifier = LabyrinthNodeClassifier()
        val detections = classifier.classifyMapNodes(frame, templates)
        val column = detections.filter { it.column == 2 && it.isClickable }
            .sortedBy { it.screenRect?.top ?: Int.MAX_VALUE }
        assertEquals(
            detections.joinToString { "${it.column}/${it.row}:${it.blockType}@${it.screenRect}:click=${it.isClickable}" },
            3,
            column.size,
        )
        assertEquals(
            listOf(LabyrinthNodeTypes.EVENT, LabyrinthNodeTypes.EVENT, LabyrinthNodeTypes.LINK),
            column.map { it.blockType },
        )
        val middle = column[1]
        val rect = requireNotNull(middle.screenRect)
        assertTrue("rect=$rect", rect.left in 760..840 && rect.top in 360..420)
        assertTrue(
            "cyan=${middle.cyanGlowScore} rows=${middle.cyanGlowRowCoverage}",
            middle.cyanGlowScore >= 0.12 && middle.cyanGlowRowCoverage >= 0.08,
        )
        // The purple gate still read positive from the neighbour leak; only the cyan proof waives it.
        assertTrue("purple=${middle.purpleGlowScore}", middle.purpleGlowScore > 0.0)
        assertEquals(2, middle.row)
    }

    @Test
    fun `a glowing card without a NORMAL or EXTREME label is rejected as HELL`() {
        // The EXTREME capsule is tiled over with the card's own purple platform texture: the
        // activation frame stays lit while the difficulty name is gone, like a HELL card (or any
        // label the pack does not ship a template for).
        val original = readFixture("tw-map-ex-covered-20261228.png")
        val frame = eraseExtremeLabelWithPlatformTexture(original)
        val labels = templates.battleLabelTemplates
        val probe = LabyrinthNodeClassifier().detectBattleLabel(frame, OCCLUDED_CARD, labels)
        assertNull("the HELL simulation must not match NORMAL/EXTREME", probe)

        val classifier = LabyrinthNodeClassifier()
        val detections = classifier.classifyMapNodes(frame, templates)
        val clickable = detections.filter { it.isClickable }
        assertTrue("unlabeled glowing card became clickable: $clickable", clickable.isEmpty())
        assertTrue(
            "occluded card was recovered without a label: $detections",
            detections.none { it.blockType == LabyrinthNodeTypes.EX_BATTLE && (it.screenRect?.top ?: Int.MAX_VALUE) < 300 },
        )
    }

    @Test
    fun `packs without label templates skip label matching and recovery`() {
        val frame = readFixture("tw-map-ex-covered-20261228.png")
        val unlabeled = loadTemplates(withLabels = false)
        assertTrue(unlabeled.battleLabelTemplates.isEmpty())
        val classifier = LabyrinthNodeClassifier()
        assertNull(classifier.detectBattleLabel(frame, OCCLUDED_CARD, unlabeled.battleLabelTemplates))
        val detections = classifier.classifyMapNodes(frame, unlabeled)
        assertTrue(
            "without label templates the covered card cannot be recovered: $detections",
            detections.none { it.isClickable && it.blockType == LabyrinthNodeTypes.EX_BATTLE },
        )
        // Non-TW packs still scan structurally on the same frame.
        assertTrue(detections.isNotEmpty())
        val map0 = readFixture("tw-map-battle-labels-20261228.png")
        assertTrue(LabyrinthNodeClassifier().classifyMapNodes(map0, unlabeled).isNotEmpty())
    }

    /**
     * Replaces the capsule area of the occluded EX card (label measured at x 877..1053,
     * y 347..387 with a 20 px margin) with rows from the card's own lower purple platform
     * (y 393..422). Purple activation ratios stay above the recovery prefilter gate while the
     * label text disappears.
     */
    private fun eraseExtremeLabelWithPlatformTexture(frame: PixelImage): PixelImage {
        val pixels = frame.pixels.copyOf()
        for (y in 327 until 407) {
            for (x in 855 until 1075) {
                val sourceX = 848 + (x - 848).mod(280)
                val sourceY = 393 + y.mod(30)
                pixels[y * frame.width + x] = frame[sourceX, sourceY]
            }
        }
        return PixelImage(frame.width, frame.height, pixels)
    }

    private fun readFixture(name: String): PixelImage {
        val file = File(fixtureDir, name)
        assumeTrue("missing fixture $name", file.isFile)
        return readImage(file)
    }

    private fun loadTemplates(withLabels: Boolean): NodeTemplateSet {
        val templates = TEMPLATE_FILES.mapValues { (_, name) -> readImage(File(visionDir, name)) }
        if (!withLabels) return NodeTemplateSet(templates)
        val labels = listOf(
            LabyrinthNodeTypes.NORMAL_BATTLE to "node_label/node_label_normal.png",
            LabyrinthNodeTypes.EX_BATTLE to "node_label/node_label_extreme.png",
        ).mapNotNull { (blockType, path) ->
            val file = File(visionDir, path)
            if (file.isFile) blockType to readImage(file) else null
        }.toMap()
        // Missing pack labels would silently weaken these tests to the pre-label behaviour.
        assumeTrue("tw-sonet battle label templates are missing", labels.size == 2)
        return NodeTemplateSet(templates, labels)
    }

    private fun readImage(file: File): PixelImage {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val image = requireNotNull(imageIo.getMethod("read", File::class.java).invoke(null, file)) {
            "Cannot read $file"
        }
        val width = image.javaClass.getMethod("getWidth").invoke(image) as Int
        val height = image.javaClass.getMethod("getHeight").invoke(image) as Int
        val pixels = IntArray(width * height)
        image.javaClass.getMethod(
            "getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).invoke(image, 0, 0, width, height, pixels, 0, width)
        return PixelImage(width, height, pixels)
    }

    private companion object {
        val OCCLUDED_CARD = EntryPixelRect(848, 90, 280, 350)
        val BATTLE_TYPES = setOf(LabyrinthNodeTypes.NORMAL_BATTLE, LabyrinthNodeTypes.EX_BATTLE)
        val TEMPLATE_FILES = mapOf(
            "node.normal_battle.active" to "node_normal_battle_active.png",
            "node.normal_battle.active.bottom" to "node_normal_battle_active_bottom.png",
            "node.normal_battle.inactive" to "node_normal_battle_inactive.png",
            "node.normal_battle.inactive.bottom" to "node_normal_battle_inactive_bottom.png",
            "node.normal_battle.inactive.video" to "node_normal_battle_inactive_video.png",
            "node.ex_battle.inactive" to "node_ex_battle_inactive.png",
            "node.boss.yellow" to "node_boss_yellow.png",
            "node.boss.dragon" to "node_boss_dragon.png",
            "node.boss.platform" to "node_boss_platform.png",
            "node.clear" to "node_clear.png",
            "node.relic.active" to "node_relic_active.png",
            "node.relic.inactive" to "node_relic_inactive.png",
            "node.relic.map" to "node_relic_map.png",
            "node.event.active" to "node_event_active.png",
            "node.event.active.bottom" to "node_event_active_bottom.png",
            "node.event.inactive" to "node_event_inactive.png",
            "node.event.inactive.bottom" to "node_event_inactive_bottom.png",
            "node.link.active" to "node_link_active.png",
            "node.link.active.map" to "node_link_map.png",
            "node.link.inactive" to "node_link_inactive.png",
            "node.shop.active" to "node_shop_active.png",
        )
    }
}
