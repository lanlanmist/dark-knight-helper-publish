package com.landosol.toolbox.desktop.app.adapters.score

import com.landosol.toolbox.core.logging.AppLogger
import com.landosol.toolbox.vision.NativeBitmap
import com.landosol.toolbox.desktop.ocr.OcrEngine
import com.landosol.toolbox.desktop.ocr.OnnxOcrEngine
import com.landosol.toolbox.labyrinth.vision.EntryReferenceRect
import com.landosol.toolbox.labyrinth.vision.EntryReferenceSize
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryPageState
import com.landosol.toolbox.labyrinth.vision.ReferenceFitMapper
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** Owns copied pixels and a separate OCR engine. No actions, shared OCR queue, or session callbacks. */
internal class RunScoreSidecar(
    private val save: (String, Long) -> Unit,
    private val notice: (String) -> Unit,
    private val engineFactory: () -> OcrEngine = ::OnnxOcrEngine,
    private val modelIdleMillis: Long = 60_000,
    private val readTimeoutMillis: Long = 30_000,
    private val minFrameSpanMillis: Long = 0L,
) {
    private data class Crop(val width: Int, val height: Int, val pixels: IntArray)
    private data class Frame(val timestamp: Long, val title: Crop, val total: Crop)
    private class Pending(val recordId: String, val frames: ArrayDeque<Frame> = ArrayDeque()) {
        var cropFailureLogged = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Pending>(4)
    private var pending: Pending? = null
    private var closed = false
    private var engine: OcrEngine? = null // Owned by the queue consumer, including native teardown.
    private val outstandingReads = ConcurrentHashMap.newKeySet<Any>()
    private val worker = scope.launch {
        try {
            while (true) {
                try {
                    val candidate = nextCandidate() ?: break
                    recognize(candidate)?.let { save(candidate.recordId, it) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    AppLogger.w(LOG_TAG, "sidecar worker failed: ${failure.javaClass.simpleName}", failure)
                    notice("分数旁路识别未完成，保留原任务流程：${failure.message}")
                }
                catch (failure: LinkageError) {
                    AppLogger.w(LOG_TAG, "sidecar OCR linkage failed: ${failure.message}")
                    notice("分数旁路 OCR 不可用：${failure.message}")
                }
            }
        } finally {
            releaseEngine()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun nextCandidate(): Pending? {
        while (engine != null) {
            // The receive and timeout compete atomically; a result arriving at expiry stays in the queue.
            val next = select<ChannelResult<Pending>?> {
                queue.onReceiveCatching { it }
                onTimeout(modelIdleMillis) { null }
            }
            if (next != null) return next.getOrNull()
            // A timed-out native request may still be running. Keep its engine until it calls back.
            if (outstandingReads.isEmpty()) releaseEngine()
        }
        return queue.receiveCatching().getOrNull()
    }

    private fun releaseEngine() {
        val owned = engine
        engine = null
        owned?.close()
    }

    /** Called before the borrowed bitmap is recycled. Only two small pixel copies happen here. */
    @Synchronized fun observe(recordId: String?, page: LabyrinthEntryPageState, bitmap: NativeBitmap, timestamp: Long) {
        if (closed) return
        try {
            if (pending?.recordId != recordId || page != LabyrinthEntryPageState.RUN_CLEAR_RESULT) seal()
            if (recordId == null || page != LabyrinthEntryPageState.RUN_CLEAR_RESULT) return
            val current = pending ?: Pending(recordId).also {
                pending = it
                AppLogger.i(LOG_TAG, "observe-start record=$recordId frame=${bitmap.width}x${bitmap.height} ts=$timestamp")
            }
            if (current.frames.lastOrNull()?.timestamp?.let { timestamp <= it } == true) return
            val title = crop(bitmap, TITLE_RECT)
            val total = crop(bitmap, TOTAL_RECT)
            if (title == null || total == null) {
                if (!current.cropFailureLogged) {
                    current.cropFailureLogged = true
                    AppLogger.w(
                        LOG_TAG,
                        "observe-crop-null record=$recordId frame=${bitmap.width}x${bitmap.height} " +
                            "title=${title != null} total=${total != null}",
                    )
                }
                return
            }
            current.frames.addLast(Frame(timestamp, title, total))
            // Keep a bounded window so high-FPS capture still retains an earlier frame >= minFrameSpanMillis back.
            trimFrames(current.frames)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            pending = null
            AppLogger.w(LOG_TAG, "observe failed record=$recordId", failure)
            notice("分数画面未缓存，保留原任务流程：${failure.message}")
        }
    }

    private fun trimFrames(frames: ArrayDeque<Frame>) {
        if (frames.size <= MAX_BUFFERED_FRAMES) return
        if (minFrameSpanMillis <= 0L) {
            while (frames.size > MAX_BUFFERED_FRAMES) frames.removeFirst()
            return
        }
        val latestTs = frames.last().timestamp
        while (frames.size > MAX_BUFFERED_FRAMES) {
            if (frames.size >= 2 && latestTs - frames[1].timestamp >= minFrameSpanMillis) {
                // Slide past earlier count-up frames once the remaining window still spans >= minFrameSpanMillis.
                frames.removeFirst()
            } else {
                // Ultra-high FPS (>120fps): preserve the anchor at index 0 and thin the densest interior gap.
                var dropIndex = 1
                var smallestGap = Long.MAX_VALUE
                for (i in 1 until frames.size - 1) {
                    val gap = frames[i + 1].timestamp - frames[i - 1].timestamp
                    if (gap < smallestGap) {
                        smallestGap = gap
                        dropIndex = i
                    }
                }
                frames.removeAt(dropIndex)
            }
        }
    }

    private fun crop(bitmap: NativeBitmap, reference: EntryReferenceRect): Crop? {
        val rect = ReferenceFitMapper.map(bitmap.width, bitmap.height, EntryReferenceSize(1920, 1080), reference) ?: return null
        val pixels = IntArray(rect.width * rect.height)
        bitmap.getPixels(pixels, 0, rect.width, rect.left, rect.top, rect.width, rect.height)
        return Crop(rect.width, rect.height, pixels)
    }

    private fun seal() {
        val candidate = pending ?: return
        pending = null
        if (candidate.frames.size < 2) {
            AppLogger.i(LOG_TAG, "seal-skip record=${candidate.recordId} reason=insufficient_frames frames=${candidate.frames.size}")
            return
        }
        val latest = candidate.frames.last()
        val spacedPrevious = if (minFrameSpanMillis > 0L) {
            candidate.frames.dropLast(1)
                .lastOrNull { latest.timestamp - it.timestamp >= minFrameSpanMillis }
                ?: run {
                    val span = latest.timestamp - candidate.frames.first().timestamp
                    AppLogger.i(
                        LOG_TAG,
                        "seal-skip record=${candidate.recordId} reason=span_too_short frames=${candidate.frames.size} " +
                            "spanMs=$span requiredMs=$minFrameSpanMillis",
                    )
                    return
                }
        } else {
            candidate.frames[candidate.frames.size - 2]
        }
        val pair = Pending(candidate.recordId).apply {
            frames.addLast(spacedPrevious)
            frames.addLast(latest)
        }
        val span = latest.timestamp - spacedPrevious.timestamp
        // An OCR backlog never delays capture/actions. Keep memory bounded even if OCR stalls.
        val queued = queue.trySend(pair).isSuccess
        AppLogger.i(
            LOG_TAG,
            "seal record=${candidate.recordId} frames=${candidate.frames.size} spanMs=$span queued=$queued",
        )
        if (!queued) {
            AppLogger.w(LOG_TAG, "seal queue busy record=${candidate.recordId} spanMs=$span")
            notice("分数识别队列繁忙，本次保持未识别")
        }
    }

    private suspend fun recognize(candidate: Pending): Long? {
        // Read the last two distinct captured frames after leaving RESULT, avoiding early count-up frames.
        val latest = candidate.frames.last()
        val latestTitle = read(latest.title)
        if (!isScoreDetailsTitle(latestTitle)) {
            AppLogger.i(LOG_TAG, "recognize-miss record=${candidate.recordId} reason=latest_title title='$latestTitle'")
            return null
        }
        val latestTotal = read(latest.total)
        val score = parseSidecarScore(latestTotal)
        if (score == null) {
            AppLogger.i(LOG_TAG, "recognize-miss record=${candidate.recordId} reason=latest_total total='$latestTotal'")
            return null
        }
        val previous = candidate.frames.first()
        val previousTitle = read(previous.title)
        // An early transition frame may still lack the panel title; the latest frame above already proved it.
        if (!previousTitle.isNullOrBlank() && !isScoreDetailsTitle(previousTitle)) {
            AppLogger.i(LOG_TAG, "recognize-miss record=${candidate.recordId} reason=previous_title title='$previousTitle'")
            return null
        }
        val previousTotal = read(previous.total)
        val previousScore = parseSidecarScore(previousTotal)
        if (previousScore != score) {
            AppLogger.i(
                LOG_TAG,
                "recognize-miss record=${candidate.recordId} reason=score_mismatch latest='$latestTotal'($score) " +
                    "previous='$previousTotal'($previousScore) spanMs=${latest.timestamp - previous.timestamp}",
            )
            return null
        }
        AppLogger.i(
            LOG_TAG,
            "recognize-hit record=${candidate.recordId} score=$score latestTitle='$latestTitle' latestTotal='$latestTotal' " +
                "previousTitle='$previousTitle' previousTotal='$previousTotal' spanMs=${latest.timestamp - previous.timestamp}",
        )
        return score
    }

    private suspend fun read(crop: Crop): String? {
        val ownEngine = engine ?: engineFactory().also { engine = it }
        return withTimeoutOrNull(readTimeoutMillis) {
            suspendCancellableCoroutine { continuation ->
                val request = Any()
                outstandingReads.add(request)
                try {
                    ownEngine.submit(crop.width, crop.height, crop.pixels) { text ->
                        if (outstandingReads.remove(request)) continuation.resume(text)
                    }
                } catch (failure: Throwable) {
                    outstandingReads.remove(request)
                    throw failure
                }
            }
        }
    }

    suspend fun closeAndJoin() {
        synchronized(this) {
            if (!closed) {
                closed = true
                seal()
                queue.close()
            }
        }
        try {
            withTimeoutOrNull(5_000) { worker.join() }
        } finally {
            scope.cancel()
            withContext(NonCancellable) { worker.join() }
        }
    }

    private companion object {
        const val LOG_TAG = "RunScoreSidecar"
        const val MAX_BUFFERED_FRAMES = 30
        val TITLE_RECT = EntryReferenceRect(245, 447, 165, 51)
        val TOTAL_RECT = EntryReferenceRect(730, 195, 460, 105)
    }
}

/** Traditional glyphs shown by the TW client for the same panel title (TW uses 細分 instead of 明細). */
private val SCORE_DETAILS_TITLE_EQUIVALENTS = mapOf(
    '數' to '数',
    '細' to '细',
)
private val SCORE_DETAILS_TITLES = setOf("分数明细", "分数细分")

internal fun isScoreDetailsTitle(text: String?): Boolean = text
    ?.filterNot(Char::isWhitespace)
    ?.map { character -> SCORE_DETAILS_TITLE_EQUIVALENTS[character] ?: character }
    ?.joinToString("")
    ?.let { it in SCORE_DETAILS_TITLES } == true

internal fun parseSidecarScore(text: String?): Long? {
    val value = text?.trim()?.replace('，', ',') ?: return null
    if (!Regex("(?:[0-9]{1,9}|[0-9]{1,3}(?:,[0-9]{3}){1,2})").matches(value)) return null
    return value.replace(",", "").toLongOrNull()?.takeIf { it > 0 }
}
