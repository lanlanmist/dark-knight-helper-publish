package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.vision.PixelImage
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the three-choice role reward icon geometry recovery.
 *
 * On the 2026-12-26 live run the right reward card settled with its portrait shifted and shrunk
 * inside the fixed slot (about 232px at (1399,393) instead of 240px at (1395,365)). The fixed crop
 * matched a different role while the true 6-star 伊緒 template was nowhere near the top. The
 * bounded whole-card search may only run on the three reward slots and only replaces the initial
 * match with a strictly higher-confidence, independently-margined crop.
 */
class LabyrinthRoleRewardGeometryTest {
    private val rewardMask = LabyrinthCharacterIconMask(
        ignoreRightEdge = true,
        ignoreBottomLeft = true,
    )

    @Test
    fun `displaced and shrunk reward portrait is recovered by whole-card geometry search`() {
        val target = portrait(seed = 1)
        val rival = portrait(seed = 2)
        val matcher = matcher(target, rival)
        val recognizer = LabyrinthCharacterRecognizer(matcher)
        val frame = rewardFrame()
        // Same displacement/shrink measured on the 2026-12-26 live right reward card.
        pasteScaled(frame, target, left = 1399, top = 393, size = 232)

        val fixed = matcher.match(frame, EntryPixelRect(1395, 365, 240, 240), rewardMask)
        assertTrue(
            "fixed crop must miss the strong reward line: $fixed",
            fixed.confidence < 0.60 || fixed.rivalMargin < 0.12,
        )

        val recovered = recognizer.recognizeRoleRewardSlot(frame, "role_reward_right")
        assertTrue("recovered=$recovered", recovered.trusted)
        assertEquals("1018", recovered.characterId)
        assertEquals("61", recovered.iconVariant)
        assertTrue("recovered=$recovered", recovered.confidence > fixed.confidence)
        assertTrue("recovered=$recovered", recovered.confidence >= 0.50)
        assertTrue("recovered=$recovered", recovered.rivalMargin >= 0.10)
    }

    @Test
    fun `aligned reward portrait stays on the unrefined fast path`() {
        val target = portrait(seed = 1)
        val rival = portrait(seed = 2)
        val matcher = matcher(target, rival)
        val recognizer = LabyrinthCharacterRecognizer(matcher)
        val frame = rewardFrame()
        pasteScaled(frame, target, left = 1395, top = 365, size = 240)

        val fixed = matcher.match(frame, EntryPixelRect(1395, 365, 240, 240), rewardMask)
        assertTrue("fixed=$fixed", fixed.trusted)
        assertEquals("1018", fixed.characterId)
        assertTrue("fixed=$fixed", fixed.confidence >= 0.60 && fixed.rivalMargin >= 0.12)

        val recognized = recognizer.recognizeRoleRewardSlot(frame, "role_reward_right")
        assertEquals("1018", recognized.characterId)
        assertTrue("recognized=$recognized", recognized.trusted)
        assertEquals(EntryPixelRect(1395, 365, 240, 240), recognized.screenRect)
        assertEquals(fixed.confidence, recognized.confidence, 1e-9)
        assertEquals(fixed.rivalMargin, recognized.rivalMargin, 1e-9)
    }

    @Test
    fun `empty reward slot is not invented by whole-card geometry search`() {
        val target = portrait(seed = 1)
        val rival = portrait(seed = 2)
        val matcher = matcher(target, rival)
        val recognizer = LabyrinthCharacterRecognizer(matcher)
        val frame = rewardFrame()

        val recognized = recognizer.recognizeRoleRewardSlot(frame, "role_reward_right")

        assertFalse("recognized=$recognized", recognized.trusted)
        assertEquals(null, recognized.characterId)
    }

    private fun matcher(target: PixelImage, rival: PixelImage) = LabyrinthCharacterIconMatcher(
        listOf(
            LabyrinthBattleCharacterTemplate("1018", "伊绪", "61", target),
            LabyrinthBattleCharacterTemplate("1014", "香澄", "61", rival),
        ),
    )

    private fun rewardFrame(): PixelImage = PixelImage(1920, 1080, IntArray(1920 * 1080) { 0xff202020.toInt() })

    private fun pasteScaled(frame: PixelImage, image: PixelImage, left: Int, top: Int, size: Int) {
        for (y in 0 until size) {
            val sourceY = ((y + 0.5) * image.height / size - 0.5).coerceIn(0.0, (image.height - 1).toDouble())
            for (x in 0 until size) {
                val sourceX = ((x + 0.5) * image.width / size - 0.5).coerceIn(0.0, (image.width - 1).toDouble())
                frame.pixels[(top + y) * frame.width + left + x] = bilinear(image, sourceX, sourceY)
            }
        }
    }

    private fun bilinear(image: PixelImage, x: Double, y: Double): Int {
        val x0 = floor(x).toInt().coerceIn(0, image.width - 1)
        val y0 = floor(y).toInt().coerceIn(0, image.height - 1)
        val x1 = (x0 + 1).coerceAtMost(image.width - 1)
        val y1 = (y0 + 1).coerceAtMost(image.height - 1)
        val fx = x - x0
        val fy = y - y0
        val topLeft = image[x0, y0]
        val topRight = image[x1, y0]
        val bottomLeft = image[x0, y1]
        val bottomRight = image[x1, y1]
        fun blend(shift: Int): Int {
            val tl = topLeft ushr shift and 0xff
            val tr = topRight ushr shift and 0xff
            val bl = bottomLeft ushr shift and 0xff
            val br = bottomRight ushr shift and 0xff
            val upper = tl * (1 - fx) + tr * fx
            val lower = bl * (1 - fx) + br * fx
            return (upper * (1 - fy) + lower * fy).roundToInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
    }

    /**
     * Smooth, low-frequency portrait: survives 128 -> 232 resampling, yet has enough vertical
     * structure that a 28px displacement inside a 240px slot drops correlation below the line.
     */
    private fun portrait(seed: Int): PixelImage {
        val colors: List<Triple<Int, Int, Int>>
        val blobs: List<DoubleArray>
        if (seed == 1) {
            colors = listOf(
                Triple(238, 132, 190),
                Triple(255, 228, 210),
                Triple(118, 64, 158),
                Triple(60, 188, 188),
            )
            blobs = listOf(
                doubleArrayOf(0.30, 0.28, 0.20),
                doubleArrayOf(0.68, 0.36, 0.16),
                doubleArrayOf(0.50, 0.72, 0.24),
                doubleArrayOf(0.22, 0.80, 0.14),
                doubleArrayOf(0.82, 0.78, 0.15),
            )
        } else {
            colors = listOf(
                Triple(120, 176, 238),
                Triple(244, 214, 176),
                Triple(66, 116, 164),
                Triple(216, 92, 118),
            )
            blobs = listOf(
                doubleArrayOf(0.72, 0.24, 0.18),
                doubleArrayOf(0.28, 0.42, 0.20),
                doubleArrayOf(0.50, 0.74, 0.18),
                doubleArrayOf(0.20, 0.84, 0.16),
                doubleArrayOf(0.84, 0.62, 0.17),
            )
        }
        return PixelImage(128, 128, IntArray(128 * 128) { index ->
            val x = (index % 128) / 127.0
            val y = (index / 128) / 127.0
            var red = 70.0 + 96.0 * x - 24.0 * y
            var green = 84.0 + 52.0 * y + 16.0 * x
            var blue = 112.0 - 36.0 * x + 28.0 * y
            blobs.forEachIndexed { blobIndex, blob ->
                val dx = (x - blob[0]) / blob[2]
                val dy = (y - blob[1]) / (blob[2] * 1.15)
                val weight = exp(-(dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                if (weight <= 0.01) return@forEachIndexed
                val color = colors[blobIndex % colors.size]
                red += (color.first - red) * weight
                green += (color.second - green) * weight
                blue += (color.third - blue) * weight
            }
            val ripple = seed * 1.3
            red += 24.0 * sin((x * 1.6 + y * 2.4) * TWO_PI + ripple)
            green += 24.0 * cos((x * 2.2 - y * 1.7) * TWO_PI + ripple * 0.7)
            blue += 24.0 * sin((x * 1.9 + y * 2.1) * TWO_PI + ripple * 1.9)
            fun channel(value: Double) = value.roundToInt().coerceIn(0, 255)
            (0xff shl 24) or (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
        })
    }

    private companion object {
        const val TWO_PI = Math.PI * 2.0
    }
}
