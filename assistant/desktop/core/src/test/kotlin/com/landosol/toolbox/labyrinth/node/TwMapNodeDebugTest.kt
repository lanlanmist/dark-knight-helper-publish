package com.landosol.toolbox.labyrinth.node

import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.GradientTemplateMatcher
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import org.junit.Test

/** Temporary diagnostic: classify a live TW map screenshot and dump detections + label evidence. */
class TwMapNodeDebugTest {
    @Test
    fun `dump classifications for live tw map screenshots`() {
        val templates = loadTemplates("tw-sonet")
        for (name in listOf("exp_map0.png", "exp_map_back.png", "exp_step3.png")) {
            val frame = readImage(File("d:/Code/dark-knight-helper/.cache/$name"))
            val classifier = LabyrinthNodeClassifier()
            val started = System.nanoTime()
            val detections = classifier.classifyMapNodes(frame, templates)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            println(
                "MAP-DEBUG image=$name total=${detections.size} mode=${classifier.lastSearchMode} " +
                    "ms=$elapsedMs",
            )
            val secondStarted = System.nanoTime()
            val second = classifier.classifyMapNodes(frame, templates)
            val secondMs = (System.nanoTime() - secondStarted) / 1_000_000
            println(
                "MAP-DEBUG image=$name second total=${second.size} mode=${classifier.lastSearchMode} " +
                    "ms=$secondMs click=${second.count { it.isClickable }} " +
                    "types=${second.map { "${it.column}/${it.row}:${it.blockType}:${it.isClickable}" }}",
            )
            detections.sortedWith(compareBy({ it.column }, { it.row })).forEach { n ->
                println(
                    "MAP-DEBUG   node col=${n.column} row=${n.row} type=${n.blockType} " +
                        "conf=${"%.2f".format(n.confidence)} typeConf=${"%.2f".format(n.typeConfidence)} " +
                        "click=${n.isClickable} rect=${n.screenRect} template=${n.templateId} " +
                        "cyan=${"%.2f".format(n.cyanGlowScore)} purple=${"%.2f".format(n.purpleGlowScore)} " +
                        "side=${"%.2f".format(n.purpleGlowSideScore)} lower=${"%.2f".format(n.purpleGlowLowerScore)} " +
                        "rows=${"%.2f".format(n.purpleGlowRowCoverage)} colorRoi=${"%.2f".format(n.colorRoiScore)}",
                )
            }
            // Probe the occluded EX rect and the previously suppressed EX candidate explicitly.
            if (name == "exp_map_back.png") {
                for (rect in listOf(EntryPixelRect(795, 70, 280, 350), EntryPixelRect(597, 70, 280, 350))) {
                    val raw = classifier.classifyNode(frame, rect, templates)
                    val label = classifier.detectBattleLabel(frame, rect, templates.battleLabelTemplates)
                    println("MAP-DEBUG   probe rect=$rect rawType=${raw?.blockType} rawClick=${raw?.isClickable} " +
                        "rawConf=${raw?.confidence} purple=${raw?.purpleGlowScore} label=$label")
                }
            }
        }
    }

    @Test
    fun `label template matching experiment`() {
        val map0 = readImage(File("d:/Code/dark-knight-helper/.cache/exp_map0.png"))
        val back = readImage(File("d:/Code/dark-knight-helper/.cache/exp_map_back.png"))
        val extreme = crop(map0, EntryPixelRect(451, 347, 176, 40))
        val normal = crop(map0, EntryPixelRect(447, 607, 176, 40))
        save(extreme, "d:/Code/dark-knight-helper/.cache/lab_tpl_extreme.png")
        save(normal, "d:/Code/dark-knight-helper/.cache/lab_tpl_normal.png")
        val matcher = GradientTemplateMatcher(maxSamples = 2_400)
        val cases = listOf(
            Triple("map0 EXTREME-active", map0, EntryPixelRect(451, 347, 176, 40)),
            Triple("map0 NORMAL-active", map0, EntryPixelRect(447, 607, 176, 40)),
            Triple("map0 NORMAL-dark", map0, EntryPixelRect(447, 867, 176, 40)),
            Triple("back EXTREME-player", back, EntryPixelRect(872, 347, 176, 40)),
            Triple("back NORMAL-dark-mid", back, EntryPixelRect(872, 607, 176, 40)),
            Triple("back NORMAL-dark-low", back, EntryPixelRect(872, 864, 176, 40)),
            Triple("map0 CLEAR-area(negative)", map0, EntryPixelRect(320, 350, 176, 40)),
            Triple("map0 EVENT-area(negative)", map0, EntryPixelRect(1010, 270, 176, 40)),
            Triple("map0 LINK-area(negative)", map0, EntryPixelRect(1010, 600, 176, 40)),
            Triple("back CLEAR(negative)", back, EntryPixelRect(350, 350, 176, 40)),
            Triple("back SHOP(negative)", back, EntryPixelRect(350, 610, 176, 40)),
            Triple("back EVENT-top(negative)", back, EntryPixelRect(1440, 260, 176, 40)),
            Triple("back LINK(negative)", back, EntryPixelRect(1440, 600, 176, 40)),
        )
        for ((label, frame, rect) in cases) {
            var bestE = -1.0
            var bestN = -1.0
            var atE = "?"
            var atN = "?"
            for (dy in -10..10 step 2) {
                for (dx in -10..10 step 2) {
                    val r = rect.copy(left = rect.left + dx, top = rect.top + dy)
                    val se = matcher.score(frame, r, extreme)
                    val sn = matcher.score(frame, r, normal)
                    if (se > bestE) { bestE = se; atE = "($dx,$dy)" }
                    if (sn > bestN) { bestN = sn; atN = "($dx,$dy)" }
                }
            }
            println("LABEL-DEBUG $label extreme=${"%.3f".format(bestE)}$atE normal=${"%.3f".format(bestN)}$atN")
        }
    }

    @Test
    fun `label band experiment`() {
        val map0 = readImage(File("d:/Code/dark-knight-helper/.cache/exp_map0.png"))
        val back = readImage(File("d:/Code/dark-knight-helper/.cache/exp_map_back.png"))
        val extreme = readImage(File("d:/Code/dark-knight-helper/.cache/lab_tpl_extreme.png"))
        val normal = readImage(File("d:/Code/dark-knight-helper/.cache/lab_tpl_normal.png"))
        for (cap in listOf(2400, 600)) {
            val matcher = GradientTemplateMatcher(maxSamples = cap)
            val cases = listOf(
                Triple("map0 EX-active rect(424,56)", map0, EntryPixelRect(424, 56, 280, 350)),
                Triple("map0 NORMAL-active rect(369,387)", map0, EntryPixelRect(369, 387, 280, 350)),
                Triple("map0 dark-NORMAL rect(369,647)", map0, EntryPixelRect(369, 647, 280, 350)),
                Triple("map0 dark-NORMAL anchor(330,650)", map0, EntryPixelRect(330, 650, 280, 350)),
                Triple("back EX-player anchor(820,70)", back, EntryPixelRect(820, 70, 280, 350)),
                Triple("back EX-player rect(795,70)", back, EntryPixelRect(795, 70, 280, 350)),
                Triple("back susp rect(597,70)", back, EntryPixelRect(597, 70, 280, 350)),
                Triple("back NORMAL-mid anchor(820,350)", back, EntryPixelRect(820, 350, 280, 350)),
                Triple("back NORMAL-low anchor(820,650)", back, EntryPixelRect(820, 650, 280, 350)),
                Triple("back SHOP anchor(330,650)", back, EntryPixelRect(330, 650, 280, 350)),
                Triple("back CLEAR anchor(0,330)", back, EntryPixelRect(0, 330, 280, 350)),
                Triple("back EVENT anchor(1360,70)", back, EntryPixelRect(1360, 70, 280, 350)),
                Triple("back LINK anchor(1360,350)", back, EntryPixelRect(1360, 350, 280, 350)),
            )
            for ((label, frame, rect) in cases) {
                val start = System.nanoTime()
                val e = bandBest(matcher, frame, rect, extreme, 8)
                val n = bandBest(matcher, frame, rect, normal, 8)
                val ms = (System.nanoTime() - start) / 1_000_000.0
                println(
                    "BAND-DEBUG cap=$cap $label extreme=${"%.3f".format(e.score)}@(${e.dx},${e.dy}) " +
                        "normal=${"%.3f".format(n.score)}@(${n.dx},${n.dy}) ms=${"%.1f".format(ms)}",
                )
            }
        }
    }

    private data class BandBest(val score: Double, val dx: Int, val dy: Int)

    private fun bandBest(
        matcher: GradientTemplateMatcher,
        frame: PixelImage,
        iconRect: EntryPixelRect,
        template: PixelImage,
        step: Int,
    ): BandBest {
        val scale = iconRect.width / 280.0
        val w = Math.round(176 * scale).toInt()
        val h = Math.round(40 * scale).toInt()
        val dxMin = Math.round(-30 * scale).toInt()
        val dxMax = Math.round(140 * scale).toInt()
        val dyMin = Math.round(150 * scale).toInt()
        val dyMax = Math.round(340 * scale).toInt()
        var best = BandBest(-1.0, 0, 0)
        fun tryAt(dx: Int, dy: Int, current: BandBest): BandBest {
            val left = iconRect.left + dx
            val top = iconRect.top + dy
            if (left < 0 || top < 0 || left + w > frame.width || top + h > frame.height) return current
            val score = matcher.score(frame, EntryPixelRect(left, top, w, h), template)
            return if (score > current.score) BandBest(score, dx, dy) else current
        }
        var dy = dyMin
        while (dy <= dyMax) {
            var dx = dxMin
            while (dx <= dxMax) {
                best = tryAt(dx, dy, best)
                dx += step
            }
            dy += step
        }
        var fine = best
        for (dyy in best.dy - step..best.dy + step step 2) {
            for (dxx in best.dx - step..best.dx + step step 2) {
                fine = tryAt(dxx, dyy, fine)
            }
        }
        return fine
    }

    private fun crop(frame: PixelImage, rect: EntryPixelRect): PixelImage {
        val pixels = IntArray(rect.width * rect.height)
        for (y in 0 until rect.height) for (x in 0 until rect.width) {
            pixels[y * rect.width + x] = frame[rect.left + x, rect.top + y]
        }
        return PixelImage(rect.width, rect.height, pixels)
    }

    private fun save(image: PixelImage, path: String) {
        val buffered = java.awt.image.BufferedImage(image.width, image.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        buffered.setRGB(0, 0, image.width, image.height, image.pixels, 0, image.width)
        javax.imageio.ImageIO.write(buffered, "png", File(path))
    }

    private fun loadTemplates(pack: String): NodeTemplateSet {
        val visionRoot = File(
            "d:/Code/dark-knight-helper/desktop/desktop/core/src/main/resources/assets/resource-packs/$pack/vision",
        )
        return NodeTemplateSet(
            TEMPLATE_FILES.mapValues { (_, name) -> readImage(File(visionRoot, name)) },
            mapOf(
                LabyrinthNodeTypes.NORMAL_BATTLE to readImage(File(visionRoot, "node_label/node_label_normal.png")),
                LabyrinthNodeTypes.EX_BATTLE to readImage(File(visionRoot, "node_label/node_label_extreme.png")),
            ),
        )
    }

    private fun readImage(file: File): PixelImage {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val image = requireNotNull(imageIo.getMethod("read", File::class.java).invoke(null, file)) { "Cannot read $file" }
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
