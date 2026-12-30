package com.landosol.toolbox.protocol.tw

import kotlinx.coroutines.CancellationException
import java.nio.file.Files
import java.nio.file.Path

/** 设备侧 ADB 操作抽象，便于 core 测试与桌面端解耦。 */
interface TwScanTransport : AutoCloseable {
    /** 尝试 `adb root` 并等待 adbd 重启；模拟器不支持 root 时应抛出带中文说明的异常。 */
    suspend fun enableRoot()

    /** 执行设备 shell 命令（参数列表，不是整条命令行字符串）。 */
    suspend fun shell(arguments: List<String>, timeoutMillis: Long = 60_000): String

    /** 把宿主临时文件推送到设备。 */
    suspend fun push(localFile: Path, remotePath: String)

    /** `adb exec-out sh <remotePath>`，把输出流式回调给调用方（不整包驻留内存）。 */
    suspend fun streamRemoteScript(remotePath: String, onChunk: (ByteArray, Int) -> Unit)

    /** 删除设备端临时脚本（忽略失败）。 */
    suspend fun removeRemote(remotePath: String)

    override fun close() {}
}

data class TwExtractionProgress(val stage: String, val fraction: Double? = null)

sealed interface TwExtractionOutcome {
    /** 验证通过的三要素（等同凭据，toString 脱敏由 TwCredentials 保证）。 */
    data class Success(val credentials: TwCredentials, val attempts: Int, val scannedBytes: Long) : TwExtractionOutcome
    data class Failure(val message: String, val scannedBytes: Long = 0L) : TwExtractionOutcome
}

/**
 * 台服三要素提取器：对应 docs/tw-credential-extraction-guide.md 的 collect_cred.py + verify_cred.py 流程。
 * 1. adb root 获取内存读取权限；
 * 2. pidof 找台服进程，读 /proc/<pid>/maps 过滤匿名 rw 区域；
 * 3. 生成设备端 sh 脚本一次 exec-out 流式读回宿主，边读边扫描（[TwMemoryScanner]）；
 * 4. 用 [TwCredentialVerifier] 真实登录验证候选，成功即返回。
 */
class TwCredentialExtractor(
    private val transport: TwScanTransport,
    private val verifier: TwCredentialVerifier,
    private val packageName: String = "tw.sonet.princessconnect",
) {
    suspend fun extract(onProgress: (TwExtractionProgress) -> Unit = {}): TwExtractionOutcome {
        return try {
            onProgress(TwExtractionProgress("正在获取 ADB root 权限…"))
            transport.enableRoot()

            onProgress(TwExtractionProgress("正在查找台服游戏进程…"))
            val pidOutput = transport.shell(listOf("pidof", packageName)).trim()
            val pid = PID.find(pidOutput)?.value
                ?: return TwExtractionOutcome.Failure("游戏进程不存在：请先启动台服客户端并进入首页（$packageName）")

            onProgress(TwExtractionProgress("正在读取内存映射…"))
            val maps = transport.shell(listOf("cat", "/proc/$pid/maps"))
            val regions = TwMemoryMaps.parse(maps)
            if (regions.isEmpty()) {
                return TwExtractionOutcome.Failure("未找到可扫描的游戏内存区域；请确认游戏已进入首页，且模拟器支持 adb root")
            }

            val totalBytes = regions.sumOf { it.size }
            val scanner = TwMemoryScanner()
            val localScript = Files.createTempFile("tw_scan_mem", ".sh")
            var lastReportedBytes = 0L
            try {
                Files.writeString(localScript, TwMemoryMaps.buildScanScript(pid, regions))
                onProgress(TwExtractionProgress("正在上传内存扫描脚本…"))
                transport.push(localScript, REMOTE_SCRIPT_PATH)

                onProgress(TwExtractionProgress("正在扫描游戏内存（0 / ${formatSize(totalBytes)}）…", 0.0))
                transport.streamRemoteScript(REMOTE_SCRIPT_PATH) { chunk, length ->
                    scanner.feed(chunk, 0, length)
                    if (scanner.scannedBytes - lastReportedBytes >= PROGRESS_STEP_BYTES) {
                        lastReportedBytes = scanner.scannedBytes
                        val fraction = if (totalBytes > 0) (scanner.scannedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 0.99) else null
                        onProgress(TwExtractionProgress("正在扫描游戏内存（${formatSize(scanner.scannedBytes)} / ${formatSize(totalBytes)}）…", fraction))
                    }
                }
            } finally {
                runCatching { Files.deleteIfExists(localScript) }
                runCatching { transport.removeRemote(REMOTE_SCRIPT_PATH) }
            }

            val scan = scanner.snapshot(packageName, pid)
            if (scan.scannedBytes <= 0L) {
                return TwExtractionOutcome.Failure("未读取到任何游戏内存：请确认模拟器支持 adb root，且台服客户端已进入首页")
            }

            onProgress(TwExtractionProgress("内存扫描完成（${formatSize(scan.scannedBytes)}），正在验证候选三要素…", 0.99))
            val outcome = verifier.verify(scan) { progress ->
                val stage = if (progress.matched) {
                    "第 ${progress.attempt}/${progress.maxAttempts} 次尝试验证通过"
                } else {
                    "第 ${progress.attempt}/${progress.maxAttempts} 次尝试未通过：udid=${progress.udidPrefix} viewer=${progress.viewerMasked} short=${progress.shortPrefix}" +
                        (progress.detail?.let { "（$it）" } ?: "")
                }
                onProgress(TwExtractionProgress(stage.take(MAX_MESSAGE_LENGTH), null))
            }
            when (outcome) {
                is TwVerificationOutcome.Verified -> {
                    onProgress(TwExtractionProgress("三要素验证通过", 1.0))
                    TwExtractionOutcome.Success(outcome.credentials, outcome.attempts, scan.scannedBytes)
                }
                is TwVerificationOutcome.NotFound -> TwExtractionOutcome.Failure(outcome.message, scan.scannedBytes)
                is TwVerificationOutcome.NetworkFailure -> TwExtractionOutcome.Failure(outcome.message, scan.scannedBytes)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            TwExtractionOutcome.Failure((error.message ?: error.javaClass.simpleName).take(MAX_MESSAGE_LENGTH))
        }
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format(java.util.Locale.ROOT, "%.1f GB", mb / 1024.0) else String.format(java.util.Locale.ROOT, "%.0f MB", mb)
    }

    companion object {
        const val REMOTE_SCRIPT_PATH = "/data/local/tmp/tw_scan_mem.sh"
        const val PROGRESS_STEP_BYTES = 64L * 1024 * 1024
        const val MAX_MESSAGE_LENGTH = 200
        private val PID = Regex("\\d+")
    }
}
