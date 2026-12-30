package com.landosol.toolbox.protocol.tw

import java.nio.charset.StandardCharsets
import java.util.Locale

/** /proc/<pid>/maps 中一段待扫描的内存区域（起始地址 + 长度）。 */
data class TwMemoryRegion(val start: Long, val size: Long)

object TwMemoryMaps {
    /** 单区域上限：跳过超大映射（如 Unity 保留区）。 */
    const val MAX_REGION_SIZE = 256L * 1024 * 1024
    private val WHITESPACE = Regex("\\s+")
    private val PID = Regex("\\d+")

    /**
     * 过滤 /proc/<pid>/maps：只保留匿名（无 `/` 路径）、可读写（`rw`）、非 dalvik/stack、单区域 ≤ 256MB 的区域。
     */
    fun parse(maps: String): List<TwMemoryRegion> = buildList {
        for (rawLine in maps.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            // 格式：start-end perms offset dev inode [path]
            val parts = line.split(WHITESPACE, limit = 6)
            if (parts.size < 2) continue
            val range = parts[0]
            val perm = parts[1]
            val dash = range.indexOf('-')
            if (dash <= 0 || dash == range.lastIndex) continue
            val start = range.substring(0, dash).toLongOrNull(16) ?: continue
            val end = range.substring(dash + 1).toLongOrNull(16) ?: continue
            val name = if (parts.size > 5) parts[5].trim() else ""
            if (!perm.startsWith("rw")) continue
            if (name.startsWith("/")) continue
            if ("dalvik" in name || "stack" in name) continue
            val size = end - start
            if (size <= 0 || size > MAX_REGION_SIZE) continue
            add(TwMemoryRegion(start, size))
        }
    }

    /**
     * 把全部区域拼成一个设备端 sh 脚本，一次 exec-out 流式读回；
     * 不能逐区域调用 adb（极慢），也不能 `adb exec-out sh` 读 stdin（模拟器上会进交互 shell）。
     */
    fun buildScanScript(pid: String, regions: List<TwMemoryRegion>): String {
        require(PID.matches(pid)) { "无效的游戏进程 ID" }
        require(regions.isNotEmpty()) { "没有可扫描的内存区域" }
        return buildString {
            append("set +e\n")
            for (region in regions) {
                append("dd if=/proc/").append(pid).append("/mem iflag=skip_bytes,count_bytes bs=1048576 skip=")
                    .append(region.start).append(" count=").append(region.size).append(" 2>/dev/null\n")
            }
            append("exit 0\n")
        }
    }
}

/** 单个候选值（udid / viewer_id / short_udid）及命中统计。候选值等同凭据，toString 脱敏。 */
data class TwCandidate(
    val value: String,
    val hitsAscii: Int,
    val hitsUtf16: Int,
    val contextPreviews: List<String>,
) {
    val hits: Int get() = hitsAscii + hitsUtf16

    override fun toString(): String =
        "TwCandidate(value=REDACTED, hitsAscii=$hitsAscii, hitsUtf16=$hitsUtf16, contexts=${contextPreviews.size})"
}

data class TwScanResult(
    val packageName: String,
    val pid: String,
    val scannedBytes: Long,
    val udidCandidates: List<TwCandidate>,
    val viewerIdCandidates: List<TwCandidate>,
    val shortUdidCandidates: List<TwCandidate>,
) {
    override fun toString(): String =
        "TwScanResult(udid=${udidCandidates.size}, viewerId=${viewerIdCandidates.size}, shortUdid=${shortUdidCandidates.size}, scannedBytes=$scannedBytes)"
}

/**
 * 台服三要素内存扫描器，移植自 docs/tw-credential-extraction-guide.md 的 collect_cred.py：
 * - udid：ASCII 与 UTF-16LE（奇/偶两种字节对齐各解一次）UUID 形态字符串；
 * - viewer_id / short_udid：紧跟 key 的 msgpack 整数/字符串，或 JSON/文本数字。
 *
 * 流式扫描细节：跨块保留 512 字节 tail；已扫描过的旧 tail 字节不会重复计数；
 * 命中 buffer 末尾的匹配视为可能被截断而推迟到下一块（[snapshot] 时做最后一次收尾扫描）。
 */
class TwMemoryScanner {
    private class Entry(var ascii: Int = 0, var utf16: Int = 0) {
        val contexts = ArrayList<String>(MAX_CONTEXTS)
    }

    private val udids = LinkedHashMap<String, Entry>()
    private val viewers = LinkedHashMap<String, Entry>()
    private val shorts = LinkedHashMap<String, Entry>()
    private var tail = ByteArray(0)
    private var finalized = false

    var scannedBytes: Long = 0L
        private set

    fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset) {
        require(offset >= 0 && length >= 0 && offset + length <= chunk.size) { "无效的扫描块范围" }
        if (length <= 0) return
        finalized = false
        val buf = ByteArray(tail.size + length)
        System.arraycopy(tail, 0, buf, 0, tail.size)
        System.arraycopy(chunk, offset, buf, tail.size, length)
        scanBuffer(buf, onlyAfterByte = tail.size, allowEnd = false)
        scannedBytes += length
        // 保留跨块边界，避免 UUID/密钥被块切分后漏命中。
        tail = if (buf.size > TAIL_SIZE) buf.copyOfRange(buf.size - TAIL_SIZE, buf.size) else buf
    }

    fun snapshot(packageName: String, pid: String): TwScanResult {
        if (!finalized && tail.isNotEmpty()) {
            // 收尾：只补扫“紧贴 tail 末尾”的匹配（流式阶段为避免截断而推迟的）。
            scanBuffer(tail, onlyAfterByte = tail.size, allowEnd = true)
            finalized = true
        }
        return TwScanResult(
            packageName = packageName,
            pid = pid,
            scannedBytes = scannedBytes,
            udidCandidates = toCandidates(udids),
            viewerIdCandidates = toCandidates(viewers),
            shortUdidCandidates = toCandidates(shorts),
        )
    }

    private fun scanBuffer(buf: ByteArray, onlyAfterByte: Int, allowEnd: Boolean) {
        // ISO-8859-1 与原始字节一一对应，ASCII 正则/字符串查找在 1 字节字符串上与原字节扫描等价。
        val binary = String(buf, StandardCharsets.ISO_8859_1)
        for (match in UUID_ASCII.findAll(binary)) {
            val endExclusive = match.range.last + 1
            if (shouldSkip(endExclusive, buf.size, onlyAfterByte, allowEnd)) continue
            val context = binary.substring(maxOf(0, match.range.first - 60), minOf(binary.length, endExclusive + 60))
            addHit(udids, match.value.lowercase(Locale.ROOT), ascii = true, context)
        }
        for ((key, store) in listOf("viewer_id" to viewers, "short_udid" to shorts)) {
            valuesAfterKeyBytes(binary, buf, key) { value, keyIndex, endExclusive ->
                if (!shouldSkip(endExclusive, buf.size, onlyAfterByte, allowEnd)) {
                    addHit(store, value, ascii = true, binary.substring(maxOf(0, keyIndex - 40), minOf(binary.length, endExclusive + 60)))
                }
            }
        }

        // UTF-16LE 层：奇/偶两种字节对齐各解一次，否则会漏掉一半命中。
        for (align in 0..1) {
            if (align >= buf.size) continue
            val evenLength = (buf.size - align) and 1.inv()
            if (evenLength <= 0) continue
            val text = String(buf, align, evenLength, StandardCharsets.UTF_16LE)
            for (match in UUID_TEXT.findAll(text)) {
                val endChar = match.range.last + 1
                val endByte = align + 2 * endChar
                if (shouldSkipChar(endByte, endChar, text.length, onlyAfterByte, allowEnd)) continue
                val context = text.substring(maxOf(0, match.range.first - 50), minOf(text.length, endChar + 50))
                addHit(udids, match.value.lowercase(Locale.ROOT), ascii = false, context)
            }
            for ((key, store) in listOf("viewer_id" to viewers, "short_udid" to shorts)) {
                valuesAfterKeyText(text, key) { value, keyIndex, endChar ->
                    val endByte = align + 2 * endChar
                    if (!shouldSkipChar(endByte, endChar, text.length, onlyAfterByte, allowEnd)) {
                        addHit(store, value, ascii = false, text.substring(maxOf(0, keyIndex - 40), minOf(text.length, endChar + 60)))
                    }
                }
            }
        }
    }

    /** 旧 tail 内已统计过的匹配（endExclusive < onlyAfterByte）跳过；紧贴 buffer 末尾的匹配在流式阶段推迟。 */
    private fun shouldSkip(endExclusive: Int, bufferSize: Int, onlyAfterByte: Int, allowEnd: Boolean): Boolean =
        if (allowEnd) endExclusive < bufferSize
        else endExclusive >= bufferSize || endExclusive < onlyAfterByte

    private fun shouldSkipChar(endByteExclusive: Int, endChar: Int, textLength: Int, onlyAfterByte: Int, allowEnd: Boolean): Boolean =
        if (allowEnd) endChar < textLength
        else endChar >= textLength || endByteExclusive < onlyAfterByte

    /**
     * 原始字节层：在 key 后紧跟的 24 字节内解析 msgpack（0xcc~0xcf 整数、0xa0~0xbf/0xd9/0xda 字符串）或 JSON/文本数字。
     * 回调参数为 (value, keyIndex, valueEndExclusiveByte)。
     */
    private fun valuesAfterKeyBytes(binary: String, raw: ByteArray, key: String, emit: (String, Int, Int) -> Unit) {
        var from = 0
        while (true) {
            val index = binary.indexOf(key, from)
            if (index < 0) return
            val start = index + key.length
            from = start
            val tailEnd = minOf(start + 24, binary.length)
            if (start >= tailEnd) return
            val tail = binary.substring(start, tailEnd)
            val b0 = raw[start].toInt() and 0xff
            var value: String? = null
            var endExclusive = start
            when {
                b0 == 0xcc || b0 == 0xcd || b0 == 0xce || b0 == 0xcf -> {
                    val width = when (b0) {
                        0xcc -> 1
                        0xcd -> 2
                        0xce -> 4
                        else -> 8
                    }
                    if (tail.length >= 1 + width) {
                        endExclusive = start + 1 + width
                        var v = 0L
                        var overflow = false
                        for (i in 1..width) {
                            if (v > (Long.MAX_VALUE shr 8)) {
                                overflow = true
                                break
                            }
                            v = (v shl 8) or (raw[start + i].toLong() and 0xff)
                        }
                        if (!overflow && v >= MIN_MSG_PACK_VALUE && v < MAX_MSG_PACK_VALUE) value = v.toString()
                    }
                }
                b0 in 0xa1..0xbf || b0 == 0xd9 || b0 == 0xda -> {
                    var length = -1
                    var offset = 0
                    when (b0) {
                        0xd9 -> if (tail.length >= 2) {
                            length = tail[1].code
                            offset = 2
                        }
                        0xda -> if (tail.length >= 3) {
                            length = (tail[1].code shl 8) or tail[2].code
                            offset = 3
                        }
                        else -> {
                            length = b0 and 0x1f
                            offset = 1
                        }
                    }
                    if (length in 5..12 && tail.length >= offset + length) {
                        endExclusive = start + offset + length
                        val candidate = tail.substring(offset, offset + length)
                        if (candidate.all { it in '0'..'9' }) value = candidate
                    }
                }
                else -> {
                    val match = TEXT_VALUE_AT_START.matchAt(tail, 0)
                    if (match != null) {
                        value = match.groupValues[1]
                        endExclusive = start + match.range.last + 1
                    }
                }
            }
            if (value != null) emit(value, index, endExclusive)
        }
    }

    /** UTF-16LE 解码后的文本层：key 后跟的 JSON/文本数字。回调参数为 (value, keyIndex, endCharExclusive)。 */
    private fun valuesAfterKeyText(text: String, key: String, emit: (String, Int, Int) -> Unit) {
        var from = 0
        while (true) {
            val index = text.indexOf(key, from)
            if (index < 0) return
            val start = index + key.length
            from = start
            val tailEnd = minOf(start + 24, text.length)
            if (start >= tailEnd) continue
            val match = TEXT_VALUE_AT_START.matchAt(text.substring(start, tailEnd), 0) ?: continue
            emit(match.groupValues[1], index, start + match.range.last + 1)
        }
    }

    private fun addHit(store: MutableMap<String, Entry>, value: String, ascii: Boolean, context: String) {
        val entry = store.getOrPut(value) { Entry() }
        if (ascii) entry.ascii++ else entry.utf16++
        val cleaned = cleanText(context)
        if (cleaned.isNotEmpty() && cleaned !in entry.contexts && entry.contexts.size < MAX_CONTEXTS) entry.contexts += cleaned
    }

    private fun toCandidates(store: Map<String, Entry>): List<TwCandidate> =
        store.map { (value, entry) -> TwCandidate(value, entry.ascii, entry.utf16, entry.contexts.toList()) }
            .sortedWith(compareByDescending<TwCandidate> { it.hits }.thenBy { it.value })

    companion object {
        private const val TAIL_SIZE = 512
        private const val MAX_CONTEXTS = 3
        private const val MAX_CONTEXT_LENGTH = 160
        private const val MIN_MSG_PACK_VALUE = 100_000L
        private const val MAX_MSG_PACK_VALUE = 1_000_000_000_000L
        private val WHITESPACE = Regex("\\s+")
        private val UUID_ASCII = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)
        private val UUID_TEXT = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)
        private val TEXT_VALUE_AT_START = Regex("[\"']?\\s*[:=]?\\s*[\"']?(\\d{6,12})(?!\\d)")

        /** 对照 collect_cred.py 的 clean_text：仅保留可打印 ASCII，合并空白并截断。 */
        internal fun cleanText(value: String): String {
            val builder = StringBuilder(value.length)
            for (ch in value) builder.append(if (ch.code in 32..126) ch else ' ')
            return builder.toString().trim().replace(WHITESPACE, " ").take(MAX_CONTEXT_LENGTH)
        }
    }
}
