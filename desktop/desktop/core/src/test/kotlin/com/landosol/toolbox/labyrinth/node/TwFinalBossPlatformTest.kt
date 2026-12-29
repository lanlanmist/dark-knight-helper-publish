package com.landosol.toolbox.labyrinth.node

import com.landosol.toolbox.vision.PixelImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Pins the Taiwan final-Boss nameplate asset (`tw-sonet/vision/node_boss_platform.png`, whose
 * label crop reads "BOSS") to a live D7 area-5 final-Boss map capture.
 *
 * The TW pack used to ship the CN nameplate ("首领"), so `FinalBossPlatformLocator` never reached
 * the confidence gate on TW frames and the live run scrolled the map forever looking for the
 * final Boss. The fixture `tw-final-boss-platform-20261228.png` is the real 1080p TW node map
 * that exposed the mismatch (Boss#50801 visible on the bottom-right platform).
 */
class TwFinalBossPlatformTest {
    private val repoRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(8)
        .firstOrNull {
            File(it, "desktop/desktop/core/src/main/resources/assets/resource-packs/tw-sonet").isDirectory
        }
        ?: File(".").canonicalFile
    private val twVisionDir = File(
        repoRoot,
        "desktop/desktop/core/src/main/resources/assets/resource-packs/tw-sonet/vision",
    )
    private val fixtureDir = File(repoRoot, "desktop/desktop/core/src/test/resources/labyrinth")

    @Test
    fun `tw BOSS nameplate locates the live final boss platform and authorizes its click rect`() {
        val frame = readFixture("tw-final-boss-platform-20261228.png")
        val template = readImage(File(twVisionDir, "node_boss_platform.png"))
        val locator = FinalBossPlatformLocator(template)

        val matches = locator.locate(frame)

        assertEquals("matches=$matches candidates=${locator.lastCandidates}", 1, matches.size)
        val match = matches.single()
        assertTrue(
            "confidence=${match.confidence} color=${match.colorScore} purple=${match.purpleActivationScore}",
            match.confidence >= 0.90 && match.colorScore >= 0.80,
        )
        assertTrue(
            "label=${match.labelRect}",
            match.labelRect.left in 1370..1400 && match.labelRect.top in 590..610 &&
                match.labelRect.width == 122 && match.labelRect.height == 46,
        )

        val rect = requireNotNull(finalBossPlatformClickRect(matches, frame.width, frame.height, null))
        // The fitted viewport hint from the same run (1460) keeps the target authorized.
        assertNotNull(finalBossPlatformClickRect(matches, frame.width, frame.height, 1460.0))
        val (x, y) = LabyrinthNodeActionPlanner().getBaseClickPosition(rect)
        assertTrue("click=$x,$y", x in 1400..1490 && y in 605..640)
    }

    @Test
    fun `tw nameplate is not the CN label so the CN pack cannot authorize this frame`() {
        val frame = readFixture("tw-final-boss-platform-20261228.png")
        val cnTemplate = readImage(File(
            repoRoot,
            "desktop/desktop/core/src/main/resources/assets/resource-packs/cn-bilibili/vision/node_boss_platform.png",
        ))
        val matches = FinalBossPlatformLocator(cnTemplate).locate(frame)
        assertTrue("cnPackMatches=$matches", matches.isEmpty())
    }

    private fun readFixture(name: String): PixelImage {
        val file = File(fixtureDir, name)
        assumeTrue("missing fixture $name", file.isFile)
        return readImage(file)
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
}
