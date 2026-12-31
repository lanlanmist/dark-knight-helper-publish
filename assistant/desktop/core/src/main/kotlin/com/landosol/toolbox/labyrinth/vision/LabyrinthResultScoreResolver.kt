package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.core.MonotonicClock
import com.landosol.toolbox.core.logging.AppLogger
import com.landosol.toolbox.vision.NativeBitmap

/** Read only the large total under RESULT, never reward amounts or template confidence. */
class LabyrinthResultScoreResolver(
    submitTextRead: (NativeBitmap, (String?) -> Unit) -> Unit = DesktopChineseRoleNameOcr::readAsync,
) {
    private val ocr = RelicRoiOcr(submitTextRead)
    private var onResultPage = false
    private var lastLoggedText: String? = null
    private var lastLoggedConfirmations = 0
    private var lastPendingLogAt = Long.MIN_VALUE

    fun resolve(bitmap: NativeBitmap, result: LabyrinthEntryFrameResult): LabyrinthEntryFrameResult {
        if (result.observation.state != LabyrinthEntryPageState.RUN_CLEAR_RESULT) {
            if (onResultPage) {
                onResultPage = false
                AppLogger.i(LOG_TAG, "run-score-ocr leave next=${result.observation.state.name}")
            }
            lastLoggedText = null
            lastLoggedConfirmations = 0
            lastPendingLogAt = Long.MIN_VALUE
            ocr.clear()
            return result
        }
        if (!onResultPage) {
            onResultPage = true
            AppLogger.i(LOG_TAG, "run-score-ocr enter frame=${bitmap.width}x${bitmap.height}")
        }
        val rect = ReferenceFitMapper.map(bitmap.width, bitmap.height,
            EntryReferenceSize(1920, 1080), EntryReferenceRect(730, 195, 460, 105))
        if (rect == null) {
            AppLogger.w(LOG_TAG, "run-score-ocr roi-map-failed frame=${bitmap.width}x${bitmap.height}")
            return result
        }
        val read = ocr.read(bitmap, "run_total_score", rect)
        if (read == null) {
            val now = MonotonicClock.elapsedRealtime()
            if (now - lastPendingLogAt >= PENDING_LOG_INTERVAL_MILLIS) {
                lastPendingLogAt = now
                AppLogger.i(LOG_TAG, "run-score-ocr pending (no read yet) frame=${bitmap.width}x${bitmap.height}")
            }
            return result.copy(runResultScore = null)
        }
        val parsed = read.text?.let(::parseRunResultScore)
        if (read.text != lastLoggedText || read.confirmations != lastLoggedConfirmations) {
            lastLoggedText = read.text
            lastLoggedConfirmations = read.confirmations
            AppLogger.i(
                LOG_TAG,
                "run-score-ocr text='${read.text}' confirmations=${read.confirmations} parsed=$parsed " +
                    "confirmed=${read.confirmations >= 2}",
            )
        }
        return result.copy(runResultScore = read.takeIf { it.confirmations >= 2 }?.text?.let(::parseRunResultScore))
    }

    private companion object {
        const val LOG_TAG = "RunScoreResolver"
        const val PENDING_LOG_INTERVAL_MILLIS = 1_500L
    }
}

internal fun parseRunResultScore(text: String): Long? {
    val value = text.trim().replace('，', ',')
    if (!Regex("(?:[0-9]{1,9}|[0-9]{1,3}(?:,[0-9]{3}){1,2})").matches(value)) return null
    return value.replace(",", "").toLongOrNull()?.takeIf { it > 0 }
}
