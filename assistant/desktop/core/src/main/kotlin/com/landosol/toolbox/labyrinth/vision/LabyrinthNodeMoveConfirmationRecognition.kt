package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.vision.PixelImage
import kotlinx.serialization.Serializable

@Serializable
enum class LabyrinthNodeMoveConfirmationVariant {
    /** Ordinary node-move confirmation: confirming moves the party to the tapped map node. */
    NODE_MOVE,
    /** Retreat without reward that refunds the ticket; the only end dialog whose confirm may be tapped. */
    RETREAT_REFUND,
    /**
     * Any other two-button end/return dialog (for example 返回（有獎勵）). Its chrome is identical
     * to a node-move confirmation, so the detector classifies it explicitly and never lets the
     * confirm button be treated as a safe target.
     */
    NON_REFUND_END,
}

@Serializable
data class LabyrinthNodeMoveConfirmationObservation(
    val confidence: Double,
    val confirmButtonRect: EntryPixelRect,
    /** Light cancel button; the only in-dialog control that closes the modal without moving. */
    val cancelButtonRect: EntryPixelRect,
    /**
     * Which two-button dialog this is. Defaults to [LabyrinthNodeMoveConfirmationVariant.NODE_MOVE]
     * so hand-built observations keep their historical node-move meaning; the detector itself
     * always classifies against the frame and defaults to the non-refund refusal.
     */
    val variant: LabyrinthNodeMoveConfirmationVariant = LabyrinthNodeMoveConfirmationVariant.NODE_MOVE,
)

/**
 * Detects the common two-button dialog shown after selecting any labyrinth map node.
 *
 * The node icon and message vary by node type, so recognition deliberately uses only the stable
 * dialog structure: blue title bar, light body, light cancel button, and blue confirm button.
 * The session applies this result only while a node transition is pending.
 *
 * The same chrome is also used by end-of-run confirmations. Those are separated by two stable
 * text bands inside the dialog body: a red refund warning line (撤退無獎勵) and the dark body
 * message of an ordinary node confirmation. Anything without either signature is refused as
 * [LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END].
 */
class LabyrinthNodeMoveConfirmationDetector(
    private val minTitleBlueCoverage: Double = 0.55,
    private val minBodyLightCoverage: Double = 0.75,
    private val minConfirmBlueCoverage: Double = 0.65,
    private val minCancelLightCoverage: Double = 0.55,
    private val minRefundRedCoverage: Double = 0.20,
    private val minMessageInkCoverage: Double = 0.04,
) {
    init {
        require(minTitleBlueCoverage in 0.0..1.0)
        require(minBodyLightCoverage in 0.0..1.0)
        require(minConfirmBlueCoverage in 0.0..1.0)
        require(minCancelLightCoverage in 0.0..1.0)
        require(minRefundRedCoverage in 0.0..1.0)
        require(minMessageInkCoverage in 0.0..1.0)
    }

    fun detect(frame: PixelImage): LabyrinthNodeMoveConfirmationObservation? {
        if (frame.width <= frame.height) return null
        val titleBar = map(frame, TITLE_BAR_SAMPLE) ?: return null
        val body = map(frame, DIALOG_BODY_SAMPLE) ?: return null
        val confirmSample = map(frame, CONFIRM_BUTTON_SAMPLE) ?: return null
        val cancelSample = map(frame, CANCEL_BUTTON_SAMPLE) ?: return null
        val confirmButton = map(frame, CONFIRM_BUTTON_RECT) ?: return null
        val cancelButton = map(frame, CANCEL_BUTTON_RECT) ?: return null

        val titleBlue = coverage(frame, titleBar, ::isDialogBlue)
        val bodyLight = coverage(frame, body, ::isDialogLight)
        val confirmBlue = coverage(frame, confirmSample, ::isDialogBlue)
        val cancelLight = coverage(frame, cancelSample, ::isDialogLight)
        if (
            titleBlue < minTitleBlueCoverage ||
            bodyLight < minBodyLightCoverage ||
            confirmBlue < minConfirmBlueCoverage ||
            cancelLight < minCancelLightCoverage
        ) {
            return null
        }

        return LabyrinthNodeMoveConfirmationObservation(
            confidence = (titleBlue + bodyLight + confirmBlue + cancelLight) / 4.0,
            confirmButtonRect = confirmButton,
            cancelButtonRect = cancelButton,
            variant = classifyVariant(frame),
        )
    }

    private fun classifyVariant(frame: PixelImage): LabyrinthNodeMoveConfirmationVariant {
        val refundWarning = map(frame, REFUND_WARNING_SAMPLE) ?: return LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END
        if (coverage(frame, refundWarning, ::isRefundWarningRed) >= minRefundRedCoverage) {
            return LabyrinthNodeMoveConfirmationVariant.RETREAT_REFUND
        }
        val messageInk = map(frame, MESSAGE_INK_SAMPLE) ?: return LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END
        if (coverage(frame, messageInk, ::isDialogInk) >= minMessageInkCoverage) {
            return LabyrinthNodeMoveConfirmationVariant.NODE_MOVE
        }
        return LabyrinthNodeMoveConfirmationVariant.NON_REFUND_END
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
                val red = color shr 16 and 0xff
                val green = color shr 8 and 0xff
                val blue = color and 0xff
                if (predicate(red, green, blue)) matches++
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
        val DIALOG_BODY_SAMPLE = EntryReferenceRect(500, 330, 920, 350)
        val CANCEL_BUTTON_SAMPLE = EntryReferenceRect(570, 710, 340, 60)
        val CONFIRM_BUTTON_SAMPLE = EntryReferenceRect(1_000, 710, 350, 60)
        val CONFIRM_BUTTON_RECT = EntryReferenceRect(975, 690, 415, 105)
        val CANCEL_BUTTON_RECT = EntryReferenceRect(545, 690, 415, 105)
        /** Red warning line inside a retreat dialog (將會退還迷宮通行證), below the body message. */
        val REFUND_WARNING_SAMPLE = EntryReferenceRect(770, 626, 370, 44)
        /** Dark body message directly above the buttons on ordinary node-move confirmations. */
        val MESSAGE_INK_SAMPLE = EntryReferenceRect(705, 578, 500, 66)
        const val SAMPLE_STEP = 4

        fun isDialogBlue(red: Int, green: Int, blue: Int): Boolean =
            blue >= 150 && blue - red >= 35 && blue - green >= 10

        fun isDialogLight(red: Int, green: Int, blue: Int): Boolean =
            red >= 205 && green >= 205 && blue >= 205

        fun isRefundWarningRed(red: Int, green: Int, blue: Int): Boolean =
            red >= 140 && red - green >= 50 && red - blue >= 50

        fun isDialogInk(red: Int, green: Int, blue: Int): Boolean =
            red < 130 && green < 130 && blue < 130
    }
}
