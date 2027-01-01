package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.automation.session.SessionBlockKind
import com.landosol.toolbox.labyrinth.labyrinthGenericConfirmDialogRect
import com.landosol.toolbox.labyrinth.labyrinthSessionBlockObservation
import com.landosol.toolbox.vision.PixelImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 2027-01-01 TW live: after picking the gamble event's give-up choice the game showed the
 * one-button 「無法獲得獎勵」 popup. The CN confirm template is a「确认」byte copy in tw-sonet,
 * so it never matched the TW 確定/關閉 button and the node search kept swiping the map behind
 * the modal. Recognition now falls back to the structural one-button dialog detector.
 */
class LabyrinthSingleButtonDialogRecognitionTest {
    private val projectRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(6)
        .firstOrNull { File(it, "desktop/core/build.gradle.kts").isFile }
    private val assetRoot = projectRoot?.let { File(it, "desktop/core/src/main/resources/assets/resource-packs/cn-bilibili/vision") }
    private val fixtureRoot = projectRoot?.let { File(it, "desktop/core/src/test/resources/labyrinth") }
    private val battleFixtureRoot = projectRoot?.let { File(it, "desktop/core/src/test/resources/battle") }

    @Test
    fun `structural detector finds the one-button dialog and rejects two-button dialogs`() {
        assumeTrue(fixtureRoot?.isDirectory == true && battleFixtureRoot?.isDirectory == true)
        val detector = LabyrinthSingleButtonDialogDetector()

        val rect = requireNotNull(detector.detect(readImage(File(fixtureRoot, "event-no-reward-confirm-live-20260918.png"))))
        assertEquals(EntryPixelRect(750, 690, 415, 102), rect)

        // TW two/three-button dialogs share the chrome but carry a blue button on the right.
        for (name in listOf(
            "tw-node-confirm-20261225.png",
            "tw-return-reward-dialog-20261225.png",
            "tw-retreat-refund-dialog-20261225.png",
            "event-move-confirmation-20260913.png",
        )) {
            assertNull(name, detector.detect(readImage(File(fixtureRoot, name))))
        }
        for (name in listOf(
            "ex_end_confirm_choice_20260917.png",
            "ex_end_confirm_retreat_20260917.png",
        )) {
            assertNull(name, detector.detect(readImage(File(battleFixtureRoot, name))))
        }
    }

    @Test
    fun `generic confirm falls back to the structural rect without the confirm template`() {
        // TW popup scores: 错误提示 title bar still matches, the CN 确认 template does not.
        val rect = EntryPixelRect(750, 690, 415, 102)
        fun result(
            state: LabyrinthEntryPageState = LabyrinthEntryPageState.NODE_SELECTION,
            structuralRect: EntryPixelRect? = rect,
            nodeMove: LabyrinthNodeMoveConfirmationObservation? = null,
        ) = LabyrinthEntryFrameResult(
            observation = LabyrinthEntryPageObservation(
                state = state,
                confidence = 0.90,
                stateScores = mapOf(state to 0.90),
                anchorScores = LabyrinthAnchorScores(
                    mapOf(
                        EntryAnchorId.SESSION_ERROR_TITLE to 0.64,
                        EntryAnchorId.SESSION_RETURN_TITLE to 0.0,
                        EntryAnchorId.SESSION_DATE_CHANGE_TITLE to 0.47,
                    ),
                ),
            ),
            matchedFeatures = emptyList(),
            elapsedMillis = 1,
            frameWidth = 1920,
            frameHeight = 1080,
            nodeMoveConfirmation = nodeMove,
            singleButtonDialogRect = structuralRect,
        )

        val twPopup = result()
        assertEquals(rect, labyrinthGenericConfirmDialogRect(twPopup))
        assertEquals(SessionBlockKind.NONE, labyrinthSessionBlockObservation(twPopup).kind)

        // Pages with their own dialogs and two-button modal chrome are still excluded.
        assertNull(labyrinthGenericConfirmDialogRect(result(state = LabyrinthEntryPageState.SHOP)))
        assertNull(
            labyrinthGenericConfirmDialogRect(
                result(
                    nodeMove = LabyrinthNodeMoveConfirmationObservation(
                        confidence = 0.9,
                        confirmButtonRect = EntryPixelRect(975, 690, 415, 105),
                        cancelButtonRect = EntryPixelRect(545, 690, 415, 105),
                    ),
                ),
            ),
        )
        assertNull(labyrinthGenericConfirmDialogRect(result(structuralRect = null)))
    }

    @Test
    fun `processor exposes the structural one-button dialog rect and skips the map scan`() {
        assumeTrue(fixtureRoot?.isDirectory == true)
        val processor = LabyrinthEntryFrameProcessor(templates = loadShippedTemplates())
        val result = processor.process(readImage(File(fixtureRoot, "event-no-reward-confirm-live-20260918.png")))
        val rect = requireNotNull(result.singleButtonDialogRect)
        assertEquals(EntryPixelRect(750, 690, 415, 102), rect)
        // On the CN fixture the 确认 template still wins; the structural rect is the centre there.
        val generic = requireNotNull(labyrinthGenericConfirmDialogRect(result))
        assertTrue(kotlin.math.abs((rect.left + rect.width / 2) - (generic.left + generic.width / 2)) <= 5)
        assertTrue(kotlin.math.abs((rect.top + rect.height / 2) - (generic.top + generic.height / 2)) <= 5)
        assertTrue("node scan ran behind the modal", result.nodeSearchMode == "none")

        val twoButton = processor.process(readImage(File(fixtureRoot, "tw-node-confirm-20261225.png")))
        assertNotNull(twoButton.nodeMoveConfirmation)
        assertNull(twoButton.singleButtonDialogRect)
    }

    private fun loadShippedTemplates(): LabyrinthEntryTemplateSet {
        val all = LabyrinthEntryTemplateLoader.TEMPLATE_PATHS + LabyrinthEntryTemplateLoader.OPTIONAL_TEMPLATE_PATHS
        val prefix = "resource-packs/cn-bilibili/vision/"
        return LabyrinthEntryTemplateSet(
            all.mapNotNull { (id, path) ->
                val file = File(assetRoot, path.removePrefix(prefix))
                if (file.isFile) id to readImage(file) else null
            }.toMap(),
        )
    }

    private fun readImage(file: File): PixelImage {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val image = requireNotNull(imageIo.getMethod("read", File::class.java).invoke(null, file))
        val width = image.javaClass.getMethod("getWidth").invoke(image) as Int
        val height = image.javaClass.getMethod("getHeight").invoke(image) as Int
        val pixels = IntArray(width * height)
        image.javaClass.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).invoke(image, 0, 0, width, height, pixels, 0, width)
        return PixelImage(width, height, pixels)
    }
}
