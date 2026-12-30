package com.landosol.toolbox.protocol.tw

import com.landosol.toolbox.protocol.bilibili.GameAccountProfile
import com.landosol.toolbox.protocol.bilibili.GameLoginResult
import com.landosol.toolbox.protocol.bilibili.GameSessionResult
import com.landosol.toolbox.protocol.bilibili.BilibiliGameSession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

class TwCredentialExtractionTest {
    private val uuid = "11111111-2222-4333-8444-555555555555"
    private val nonV4 = "11111111-2222-3333-8444-555555555555"
    private val viewer = "1234567890"
    private val short = "123456"

    @Test
    fun `maps parser keeps only anonymous rw regions within size limit`() {
        val maps = """
            1000-2000 rw-p 00000000 00:00 0
            3000-4000 r--p 00000000 00:00 0
            5000-6000 rw-p 00000000 00:00 0 /data/app/base.apk
            7000-8000 rw-p 00000000 00:00 0 [anon:dalvik-main space]
            9000-a000 rw-p 00000000 00:00 0 [anon:thread stack]
            10000-11000 rw-p 00000000 00:00 0 
            20000-20000 rw-p 00000000 00:00 0
            0-100020000 rw-p 00000000 00:00 0
            malformed
        """.trimIndent()
        val regions = TwMemoryMaps.parse(maps)

        assertEquals(listOf(TwMemoryRegion(0x1000, 0x1000), TwMemoryRegion(0x10000, 0x1000)), regions)
        val script = TwMemoryMaps.buildScanScript("4321", regions)
        assertTrue(script.startsWith("set +e\n"))
        assertTrue(script.contains("dd if=/proc/4321/mem iflag=skip_bytes,count_bytes bs=1048576 skip=4096 count=4096 2>/dev/null\n"))
        assertTrue(script.endsWith("exit 0\n"))
    }

    @Test
    fun `scanner finds ascii and utf16 candidates across chunk boundaries and redacts toString`() {
        val bytes = ByteArrayOutputStream()
        bytes.write("noise viewer_id".toByteArray(Charsets.ISO_8859_1))
        bytes.write(0xce)
        bytes.write(byteArrayOf(0x49, 0x96.toByte(), 0x02, 0xd2.toByte())) // 1234567890 big-endian uint32
        bytes.write(" short_udid".toByteArray(Charsets.ISO_8859_1))
        bytes.write(0xa6)
        bytes.write(short.toByteArray(Charsets.ISO_8859_1))
        bytes.write(" pad".toByteArray(Charsets.ISO_8859_1))
        bytes.write(uuid.toByteArray(Charsets.ISO_8859_1))
        // 奇数偏移开始的 UTF-16LE 文本，只能被 align=1 层命中。
        bytes.write("x".toByteArray(Charsets.ISO_8859_1))
        bytes.write("\"viewer_id\":$viewer".toByteArray(Charsets.UTF_16LE))
        val data = bytes.toByteArray()

        val scanner = TwMemoryScanner()
        var offset = 0
        while (offset < data.size) {
            val length = minOf(7, data.size - offset)
            scanner.feed(data, offset, length)
            offset += length
        }
        val result = scanner.snapshot("tw.sonet.princessconnect", "1234")

        assertEquals(data.size.toLong(), result.scannedBytes)
        assertTrue(result.udidCandidates.any { it.value == uuid && it.hitsAscii > 0 })
        assertEquals(listOf(viewer), result.viewerIdCandidates.map { it.value })
        assertTrue(result.viewerIdCandidates.first().hitsUtf16 > 0)
        assertEquals(listOf(short), result.shortUdidCandidates.map { it.value })
        assertTrue(result.shortUdidCandidates.first().hitsAscii > 0)
        assertTrue(result.udidCandidates.first().contextPreviews.all { context -> context.all { it.code in 32..126 } })
        assertFalse(result.toString().contains(uuid))
        assertFalse(result.viewerIdCandidates.first().toString().contains(viewer))
        assertFalse(TwCredentials(uuid, viewer, short).toString().contains(uuid))
    }

    @Test
    fun `scanner keeps cross chunk uuid and sorts candidates by hits`() {
        val chunk1 = ("A".repeat(600) + uuid.substring(0, 10)).toByteArray(Charsets.ISO_8859_1)
        val chunk2 = (uuid.substring(10) + "B".repeat(10) + nonV4).toByteArray(Charsets.ISO_8859_1)
        val scanner = TwMemoryScanner()
        scanner.feed(chunk1)
        scanner.feed(chunk2)

        val result = scanner.snapshot("tw.sonet.princessconnect", "1234")

        assertTrue(result.udidCandidates.any { it.value == uuid && it.hits >= 1 })
        assertTrue(result.udidCandidates.any { it.value == nonV4 })
    }

    @Test
    fun `verifier prefers uuid v4 stops at first success and masks progress`() = runTest {
        val gateway = RecordingTwGateway(
            listOf(
                GameLoginResult.Rejected("不匹配"),
                successfulLogin(9876543210L),
            ),
        )
        val scan = scanResult(
            udids = listOf(nonV4, uuid),
            viewers = listOf(viewer, "1234567891"),
            shorts = listOf(short),
        )
        val progress = mutableListOf<TwVerificationProgress>()
        val verifier = TwCredentialVerifier(gatewayProvider = { gateway })

        val outcome = verifier.verify(scan) { progress += it }

        assertTrue(outcome is TwVerificationOutcome.Verified)
        outcome as TwVerificationOutcome.Verified
        assertEquals(2, outcome.attempts)
        assertEquals(TwCredentials(uuid, "1234567891", short), outcome.credentials)
        assertEquals(2, gateway.attempted.size)
        // 非 v4 候选被过滤掉，第一次尝试就是 v4 + viewer + short
        assertEquals(TwCredentials(uuid, viewer, short), gateway.attempted[0])
        assertEquals("11111111…", progress.last().udidPrefix)
        assertEquals("12…91", progress.last().viewerMasked)
        assertEquals("12…", progress.last().shortPrefix)
        assertTrue(progress.last().matched)
        assertFalse(progress.toString().contains(viewer))
    }

    @Test
    fun `verifier aborts on network failure and respects max tries`() = runTest {
        val flaky = RecordingTwGateway(listOf(GameLoginResult.NetworkFailure("请求失败"), successfulLogin(1L)))
        val networkOutcome = TwCredentialVerifier(gatewayProvider = { flaky }).verify(
            scanResult(listOf(uuid), listOf(viewer, "2234567890"), listOf(short, "654321")),
        )
        assertTrue(networkOutcome is TwVerificationOutcome.NetworkFailure)
        assertEquals(1, flaky.attempted.size)

        val alwaysRejected = RecordingTwGateway(List(10) { GameLoginResult.Rejected("拒绝") })
        val notFound = TwCredentialVerifier(gatewayProvider = { alwaysRejected }, maxTries = 3).verify(
            scanResult(listOf(uuid), listOf(viewer, "2234567890", "3234567890"), listOf(short, "654321")),
        )
        assertTrue(notFound is TwVerificationOutcome.NotFound)
        assertEquals(3, (notFound as TwVerificationOutcome.NotFound).attempts)
        assertEquals(3, alwaysRejected.attempted.size)

        val missing = TwCredentialVerifier(gatewayProvider = { RecordingTwGateway(emptyList()) })
            .verify(scanResult(emptyList(), listOf(viewer), listOf(short)))
        assertTrue(missing is TwVerificationOutcome.NotFound)
        assertEquals(0, (missing as TwVerificationOutcome.NotFound).attempts)
    }

    @Test
    fun `extractor scans streamed memory verifies credentials and cleans remote script`() = runTest {
        val memory = ByteArrayOutputStream().apply {
            write("viewer_id".toByteArray(Charsets.ISO_8859_1))
            write(0xce)
            write(byteArrayOf(0x49, 0x96.toByte(), 0x02, 0xd2.toByte()))
            write(" short_udid".toByteArray(Charsets.ISO_8859_1))
            write(0xa6)
            write(short.toByteArray(Charsets.ISO_8859_1))
            write(" ".toByteArray(Charsets.ISO_8859_1))
            write(uuid.toByteArray(Charsets.ISO_8859_1))
        }.toByteArray()
        val transport = FakeTransport(memory, chunkSize = 9)
        val gateway = RecordingTwGateway(listOf(successfulLogin(1234567890L)))
        val progress = mutableListOf<TwExtractionProgress>()
        val extractor = TwCredentialExtractor(transport, TwCredentialVerifier(gatewayProvider = { gateway }))

        val outcome = extractor.extract { progress += it }

        assertTrue(outcome is TwExtractionOutcome.Success)
        outcome as TwExtractionOutcome.Success
        assertEquals(TwCredentials(uuid, viewer, short), outcome.credentials)
        assertEquals(1, outcome.attempts)
        assertEquals(memory.size.toLong(), outcome.scannedBytes)
        assertTrue(transport.rooted)
        assertTrue(transport.pushedScript.contains("dd if=/proc/4321/mem"))
        assertTrue(transport.removedRemote)
        assertTrue(progress.any { it.stage.contains("第 1/1 次尝试验证通过") })
        assertTrue(progress.none { it.stage.contains(uuid) || it.stage.contains(viewer) })
    }

    @Test
    fun `extractor reports missing process and empty memory without verifying`() = runTest {
        val missingProcess = FakeTransport(ByteArray(0), pid = "")
        val gateway = RecordingTwGateway(emptyList())
        val outcome = TwCredentialExtractor(missingProcess, TwCredentialVerifier(gatewayProvider = { gateway })).extract()
        assertTrue(outcome is TwExtractionOutcome.Failure)
        assertTrue((outcome as TwExtractionOutcome.Failure).message.contains("游戏进程不存在"))
        assertTrue(gateway.attempted.isEmpty())

        val emptyMemory = FakeTransport(ByteArray(0))
        val emptyOutcome = TwCredentialExtractor(emptyMemory, TwCredentialVerifier(gatewayProvider = { gateway })).extract()
        assertTrue(emptyOutcome is TwExtractionOutcome.Failure)
        assertTrue((emptyOutcome as TwExtractionOutcome.Failure).message.contains("未读取到任何游戏内存"))
    }

    private fun scanResult(udids: List<String>, viewers: List<String>, shorts: List<String>) = TwScanResult(
        packageName = "tw.sonet.princessconnect",
        pid = "4321",
        scannedBytes = 1024L,
        udidCandidates = udids.map { TwCandidate(it, 1, 0, emptyList()) },
        viewerIdCandidates = viewers.map { TwCandidate(it, 1, 0, emptyList()) },
        shortUdidCandidates = shorts.map { TwCandidate(it, 1, 0, emptyList()) },
    )

    private class RecordingTwGateway(private val results: List<GameLoginResult>) : TwGameGateway {
        val attempted = mutableListOf<TwCredentials>()
        private val pending = results.toMutableList()

        override suspend fun loginAndLoadProfile(credentials: TwCredentials): GameLoginResult {
            attempted += credentials
            return pending.removeAt(0)
        }
    }

    private class FakeTransport(
        private val stdout: ByteArray,
        private val pid: String = "4321",
        private val chunkSize: Int = 64,
    ) : TwScanTransport {
        var rooted = false
        var pushedScript = ""
        var removedRemote = false

        override suspend fun enableRoot() {
            rooted = true
        }

        override suspend fun shell(arguments: List<String>, timeoutMillis: Long): String = when (arguments.firstOrNull()) {
            "pidof" -> pid
            "cat" -> if (arguments.lastOrNull() == "/proc/$pid/maps") "1000-3000 rw-p 00000000 00:00 0" else ""
            else -> ""
        }

        override suspend fun push(localFile: Path, remotePath: String) {
            pushedScript = Files.readString(localFile)
        }

        override suspend fun streamRemoteScript(remotePath: String, onChunk: (ByteArray, Int) -> Unit) {
            var offset = 0
            while (offset < stdout.size) {
                val length = minOf(chunkSize, stdout.size - offset)
                onChunk(stdout.copyOfRange(offset, offset + length), length)
                offset += length
            }
        }

        override suspend fun removeRemote(remotePath: String) {
            removedRemote = true
        }
    }

    private companion object {
        fun successfulLogin(viewerId: Long): GameLoginResult.Success {
            val profile = GameAccountProfile(viewerId, "台服玩家", 50, "1.0.0")
            return GameLoginResult.Success(profile, FakeSession(profile))
        }
    }

    private class FakeSession(override val profile: GameAccountProfile) : BilibiliGameSession {
        override suspend fun request(path: String, fields: LinkedHashMap<String, Any?>): GameSessionResult =
            GameSessionResult.ProtocolFailure("not used")
    }
}
