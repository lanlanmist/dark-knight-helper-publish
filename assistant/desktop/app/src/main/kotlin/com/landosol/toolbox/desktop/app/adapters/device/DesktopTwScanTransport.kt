package com.landosol.toolbox.desktop.app.adapters.device

import com.landosol.toolbox.desktop.device.AdbLocation
import com.landosol.toolbox.desktop.device.AdbResult
import com.landosol.toolbox.desktop.device.AdbServerClient
import com.landosol.toolbox.desktop.device.ProcessAdbExecutor
import com.landosol.toolbox.protocol.tw.TwScanTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path

/**
 * 桌面端 [TwScanTransport] 实现：使用独立 [ProcessAdbExecutor] 直接调用所选 ADB。
 * 不能复用 manager 的 ADB 路径切换逻辑（设备 Ready 时 prepare 会要求先断开），
 * 因此由调用方传入 [AdbLocation] 与已连接设备的序列号。
 */
class DesktopTwScanTransport(
    location: AdbLocation,
    private val serial: String,
) : TwScanTransport {
    private val adb = ProcessAdbExecutor(location.path, server = AdbServerClient())

    override suspend fun enableRoot() {
        val result = adb.execute(listOf("root"), serial, 30_000)
        val text = when (result) {
            is AdbResult.Success -> (result.text() + "\n" + result.stderr).trim()
            is AdbResult.Failure -> throw IllegalStateException("adb root 失败：${result.detail}")
        }
        if ("cannot run as root" in text.lowercase() || "adbd cannot run as root" in text.lowercase()) {
            throw IllegalStateException("模拟器不支持 adb root，无法读取游戏内存。请换用可 root 的模拟器或测试环境")
        }
        // adbd 会以 root 重启，等待其恢复后再继续。
        delay(1_000)
    }

    override suspend fun shell(arguments: List<String>, timeoutMillis: Long): String {
        val result = adb.shell(serial, arguments, timeoutMillis)
        return when (result) {
            is AdbResult.Success -> result.text()
            is AdbResult.Failure -> throw IllegalStateException("ADB 命令失败：${result.detail}")
        }
    }

    override suspend fun push(localFile: Path, remotePath: String) {
        val result = adb.execute(listOf("push", localFile.toAbsolutePath().toString(), remotePath), serial, 60_000)
        if (result is AdbResult.Failure) throw IllegalStateException("上传扫描脚本失败：${result.detail}")
    }

    override suspend fun streamRemoteScript(remotePath: String, onChunk: (ByteArray, Int) -> Unit) {
        withContext(Dispatchers.IO) {
            val process = try {
                adb.openInteractive(listOf("exec-out", "sh", remotePath), serial)
            } catch (error: IOException) {
                throw IllegalStateException("无法启动 adb exec-out：${error.message}", error)
            }
            val stderrCollector = BoundedStderr(process.errorStream)
            stderrCollector.start()
            try {
                val buffer = ByteArray(4 * 1024 * 1024)
                process.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        currentCoroutineContext().ensureActive()
                        onChunk(buffer, read)
                    }
                }
                val exitCode = runInterruptibleWait(process)
                stderrCollector.join(1_000)
                if (exitCode != 0) {
                    val detail = stderrCollector.text().trim()
                    throw IllegalStateException(if (detail.isNotEmpty()) "读取游戏内存失败：$detail" else "读取游戏内存失败（emulator shell 退出码 $exitCode）")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                adb.release(process)
            }
        }
    }

    override suspend fun removeRemote(remotePath: String) {
        runCatching { adb.shell(serial, listOf("rm", "-f", remotePath), 5_000) }
    }

    override fun close() {
        adb.close()
    }

    private suspend fun runInterruptibleWait(process: Process): Int = kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
        var exitCode: Int? = null
        while (exitCode == null) {
            exitCode = if (process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS)) process.exitValue() else null
        }
        exitCode
    }

    /** 旁路读取 stderr，最多保留 16KB 后丢弃，避免管道写满阻塞设备端脚本。 */
    private class BoundedStderr(private val stream: java.io.InputStream) : Thread("TwScanStderr") {
        private val buffer = java.io.ByteArrayOutputStream()
        private var truncated = false

        init {
            isDaemon = true
        }

        override fun run() {
            try {
                val chunk = ByteArray(1024)
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    synchronized(buffer) {
                        if (!truncated) {
                            if (buffer.size() + read > MAX_BYTES) {
                                buffer.write(chunk, 0, (MAX_BYTES - buffer.size()).coerceAtLeast(0))
                                truncated = true
                            } else {
                                buffer.write(chunk, 0, read)
                            }
                        }
                    }
                }
            } catch (_: IOException) {
            }
        }

        fun text(): String = synchronized(buffer) { buffer.toString(Charsets.UTF_8) }

        companion object {
            private const val MAX_BYTES = 16 * 1024
        }
    }
}
