package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.vision.PixelImage

/**
 * Detects the plain one-button dialog shell over the map (and similar pages): blue title bar,
 * light body, and a single pale button bottom-centre (2026-09-17 CN: 「无法获得报酬」 after an
 * event; 2027-01-01 TW: 「無法獲得獎勵」 after picking the gamble event's give-up choice).
 *
 * The CN path originally recognised the dialog only through [EntryAnchorId.SESSION_DATE_CHANGE_CONFIRM],
 * which is the 确认 artwork shared with the date-change popup. The TW resource pack ships a byte
 * copy of the CN template (「确认」), so a TW 確定/關閉 button never matches it and the dialog was
 * routed to the node search, which kept swiping the map behind the modal. Recognition here uses
 * only the stable structure — the same approach as [LabyrinthNodeMoveConfirmationDetector] — so
 * it is independent of the button copy.
 *
 * Two- and three-button dialogs (node move, end-of-run, battle-end) are rejected by the blue
 * button slot on the right: this dialog has nothing blue in the bottom button row.
 */
class LabyrinthSingleButtonDialogDetector(
    private val minTitleBlueCoverage: Double = 0.55,
    private val minBodyLightCoverage: Double = 0.75,
    private val minButtonLightCoverage: Double = 0.75,
    private val maxButtonBlueCoverage: Double = 0.10,
    private val maxRightSlotBlueCoverage: Double = 0.10,
) {
    init {
        require(minTitleBlueCoverage in 0.0..1.0)
        require(minBodyLightCoverage in 0.0..1.0)
        require(minButtonLightCoverage in 0.0..1.0)
        require(maxButtonBlueCoverage in 0.0..1.0)
        require(maxRightSlotBlueCoverage in 0.0..1.0)
    }

    fun detect(frame: PixelImage): EntryPixelRect? {
        if (frame.width <= frame.height) return null
        val titleBar = map(frame, TITLE_BAR_SAMPLE) ?: return null
        val body = map(frame, DIALOG_BODY_SAMPLE) ?: return null
        val buttonSample = map(frame, BUTTON_SAMPLE) ?: return null
        val rightSlot = map(frame, RIGHT_BUTTON_SLOT_SAMPLE) ?: return null
        val buttonRect = map(frame, BUTTON_RECT) ?: return null

        val titleBlue = coverage(frame, titleBar, ::isDialogBlue)
        val bodyLight = coverage(frame, body, ::isDialogLight)
        val buttonLight = coverage(frame, buttonSample, ::isDialogLight)
        val buttonBlue = coverage(frame, buttonSample, ::isDialogBlue)
        val rightBlue = coverage(frame, rightSlot, ::isDialogBlue)
        if (
            titleBlue < minTitleBlueCoverage ||
            bodyLight < minBodyLightCoverage ||
            buttonLight < minButtonLightCoverage ||
            buttonBlue > maxButtonBlueCoverage ||
            rightBlue > maxRightSlotBlueCoverage
        ) {
            return null
        }
        return buttonRect
    }

    private fun map(frame: PixelImage, rect: EntryReferenceRect): EntryPixelRect? =
        ReferenceFitMapper.map(
            frameWidth = frame.width,
            frameHeight = frame.height,
            referenceSize = STANDARD_REFERENCE,
            referenceRect = rect,
        )

    private fun coverage(
        frame: PixelImage,
        rect: EntryPixelRect,
        predicate: (red: Int, green: Int, blue: Int) -> Boolean,
    ): Double {
        var matches = 0
        var samples = 0
        var y = rect.top
        while (y < rect.top + rect.height) {
            var x = rect.left
            while (x < rect.left + rect.width) {
                val color = frame[x, y]
                if (predicate(color shr 16 and 0xff, color shr 8 and 0xff, color and 0xff)) matches++
                samples++
                x += SAMPLE_STEP
            }
            y += SAMPLE_STEP
        }
        return if (samples == 0) 0.0 else matches.toDouble() / samples
    }

    private companion object {
        val STANDARD_REFERENCE = EntryReferenceSize(1920, 1080)
        val TITLE_BAR_SAMPLE = EntryReferenceRect(485, 260, 950, 65)
        val DIALOG_BODY_SAMPLE = EntryReferenceRect(500, 330, 920, 300)
        /** The single pale button slot bottom-centre (「确认」/「確定」/「關閉」). */
        val BUTTON_SAMPLE = EntryReferenceRect(760, 700, 400, 80)
        /** Right-hand blue confirm slot of the two/three-button dialogs; empty here. */
        val RIGHT_BUTTON_SLOT_SAMPLE = EntryReferenceRect(1_000, 710, 350, 60)
        val BUTTON_RECT = EntryReferenceRect(750, 690, 415, 102)
        const val SAMPLE_STEP = 4

        fun isDialogBlue(red: Int, green: Int, blue: Int): Boolean =
            blue >= 150 && blue - red >= 35 && blue - green >= 10

        fun isDialogLight(red: Int, green: Int, blue: Int): Boolean =
            red >= 205 && green >= 205 && blue >= 205
    }
}
