package com.landosol.toolbox.protocol.tw

import kotlinx.coroutines.CancellationException
import com.landosol.toolbox.protocol.bilibili.GameLoginResult

/** 单次尝试的脱敏进度（udid 只留前 8 位、viewer/short 掩码）。 */
data class TwVerificationProgress(
    val attempt: Int,
    val maxAttempts: Int,
    val udidPrefix: String,
    val viewerMasked: String,
    val shortPrefix: String,
    val matched: Boolean,
    val detail: String? = null,
)

sealed interface TwVerificationOutcome {
    data class Verified(val credentials: TwCredentials, val attempts: Int) : TwVerificationOutcome
    data class NotFound(val attempts: Int, val message: String) : TwVerificationOutcome
    data class NetworkFailure(val attempts: Int, val message: String) : TwVerificationOutcome
}

/**
 * 台服三要素协议验证器，移植自 docs/tw-credential-extraction-guide.md 的 verify_cred.py：
 * - 若候选中存在 UUID v4，则只用 v4 候选（udid 必然是新版本生成的 UUID v4）；
 * - 依次取前 maxUdid 个 udid、maxViewer 个 viewer_id、maxShort 个 short_udid 做三层笛卡尔积；
 * - 最多尝试 maxTries 次，成功即停；网络错误立即中止（继续尝试无意义）；
 * - 其余失败（拒绝/会话无效/维护/风控/协议错误）继续下一个组合。
 */
class TwCredentialVerifier(
    private val gatewayProvider: () -> TwGameGateway,
    private val maxTries: Int = 12,
    private val maxUdid: Int = 8,
    private val maxViewer: Int = 3,
    private val maxShort: Int = 2,
) {
    suspend fun verify(scan: TwScanResult, onProgress: (TwVerificationProgress) -> Unit = {}): TwVerificationOutcome {
        val udids = selectUdids(scan.udidCandidates)
        val viewers = scan.viewerIdCandidates.map { it.value }.take(maxViewer)
        val shorts = scan.shortUdidCandidates.map { it.value }.take(maxShort)
        if (udids.isEmpty() || viewers.isEmpty() || shorts.isEmpty()) {
            return TwVerificationOutcome.NotFound(
                attempts = 0,
                message = "未能从内存中提取到完整三要素候选（udid ${udids.size} 个 / viewer_id ${viewers.size} 个 / short_udid ${shorts.size} 个）；请确认游戏已进入首页后重新扫描",
            )
        }
        val gateway = gatewayProvider()
        var attempts = 0
        var lastDetail: String? = null
        for (udid in udids) {
            for (viewer in viewers) {
                for (short in shorts) {
                    if (attempts >= maxTries) {
                        return TwVerificationOutcome.NotFound(
                            attempts = attempts,
                            message = "全部 $attempts 次尝试均未验证通过（最近失败：${lastDetail ?: "无"}）；可确认游戏已进入首页后重新扫描",
                        )
                    }
                    attempts += 1
                    val progressBase = TwVerificationProgress(
                        attempt = attempts,
                        maxAttempts = minOf(maxTries, udids.size * viewers.size * shorts.size),
                        udidPrefix = udid.take(8) + "…",
                        viewerMasked = maskDigits(viewer),
                        shortPrefix = short.take(2) + "…",
                        matched = false,
                    )
                    val result = try {
                        gateway.loginAndLoadProfile(TwCredentials(udid, viewer, short))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        GameLoginResult.ProtocolFailure("协议验证异常：${error.message ?: error.javaClass.simpleName}".take(200))
                    }
                    when (result) {
                        is GameLoginResult.Success -> {
                            onProgress(progressBase.copy(matched = true, detail = "登录成功"))
                            return TwVerificationOutcome.Verified(TwCredentials(udid, viewer, short), attempts)
                        }
                        is GameLoginResult.NetworkFailure -> {
                            val message = "第 $attempts 次尝试网络异常：${result.message}；请检查网络环境后重试"
                            onProgress(progressBase.copy(detail = message.take(200)))
                            return TwVerificationOutcome.NetworkFailure(attempts, message)
                        }
                        GameLoginResult.RiskRequired -> {
                            lastDetail = "要求风险验证"
                            onProgress(progressBase.copy(detail = lastDetail))
                        }
                        is GameLoginResult.SessionRejected -> {
                            lastDetail = result.message
                            onProgress(progressBase.copy(detail = result.message))
                        }
                        is GameLoginResult.Rejected -> {
                            lastDetail = result.message
                            onProgress(progressBase.copy(detail = result.message))
                        }
                        is GameLoginResult.Maintenance -> {
                            lastDetail = result.message
                            onProgress(progressBase.copy(detail = result.message))
                        }
                        is GameLoginResult.ProtocolFailure -> {
                            lastDetail = result.message
                            onProgress(progressBase.copy(detail = result.message))
                        }
                    }
                }
            }
        }
        return TwVerificationOutcome.NotFound(
            attempts = attempts,
            message = "全部 $attempts 次尝试均未验证通过（最近失败：${lastDetail ?: "无"}）；可确认游戏已进入首页后重新扫描",
        )
    }

    /** 优先只保留 UUID v4 候选；没有 v4 时退回全部候选。 */
    private fun selectUdids(candidates: List<TwCandidate>): List<String> {
        val values = candidates.map { it.value }
        val v4 = values.filter { UUID_V4.matches(it) }
        return (if (v4.isNotEmpty()) v4 else values).take(maxUdid)
    }

    companion object {
        private val UUID_V4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

        internal fun maskDigits(value: String): String =
            if (value.length <= 4) "****" else value.take(2) + "…" + value.takeLast(2)
    }
}
