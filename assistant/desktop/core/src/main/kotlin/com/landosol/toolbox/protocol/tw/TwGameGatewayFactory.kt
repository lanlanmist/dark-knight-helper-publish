package com.landosol.toolbox.protocol.tw

import com.landosol.toolbox.protocol.bilibili.GameProtocolProfile
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

object TwGameGatewayFactory {
    const val API_ROOT = "https://api-pc.so-net.tw/"
    const val APP_VERSION = "6.0.1"

    /**
     * 抓包得到的台服客户端指纹字段（与账号无关，不含任何凭据）。
     * DEVICE-ID 由网关每次随机构造；SID / PARAM / SHORT-UDID 由请求算法按账号生成。
     */
    val REQUEST_HEADERS: Map<String, String> = linkedMapOf(
        "User-Agent" to "UnityPlayer/6000.0.75f1 (UnityWebRequest/1.0, libcurl/8.10.1-DEV)",
        "Accept" to "*/*",
        "Accept-Encoding" to "deflate, gzip",
        "DEVICE" to "2",
        "APP-VER" to APP_VERSION,
        "RES-VER" to "00620027",
        "DEVICE-NAME" to "HUAWEI BRA-AL00",
        "GRAPHICS-DEVICE-NAME" to "Adreno (TM) 640",
        "IP-ADDRESS" to "10.0.2.15",
        "PLATFORM-OS-VERSION" to "Android OS 15 / API-35 (V417IR/1500)",
        "PLATFORM" to "2",
        "LOCALE" to "Jpn",
        "BATTLE-LOGIC-VERSION" to "4",
        "Content-Type" to "application/octet-stream",
        "X-Unity-Version" to "6000.0.75f1",
    )

    fun create(): TwGameGateway = TwGameProtocolGateway(
        client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build(),
        apiRoot = API_ROOT.toHttpUrl(),
        profile = GameProtocolProfile(appVersion = APP_VERSION, headers = REQUEST_HEADERS),
    )
}
