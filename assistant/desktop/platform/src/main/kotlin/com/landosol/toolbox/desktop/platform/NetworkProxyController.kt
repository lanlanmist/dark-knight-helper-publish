package com.landosol.toolbox.desktop.platform

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

private fun isHttpScheme(uri: URI): Boolean =
    uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)

/** 手动代理只接受有效的 IPv4/IPv6/主机名与 1..65535 端口；否则视为未配置。 */
private fun manualHttpProxy(host: String, port: Int?): Proxy? {
    val cleaned = host.trim()
    if (cleaned.isEmpty() || cleaned.any { it.isWhitespace() }) return null
    if (port == null || port !in 1..65535) return null
    return Proxy(Proxy.Type.HTTP, InetSocketAddress(cleaned, port))
}

/**
 * 只把 http/https 查询交给 [original]，其它 scheme（尤其是 Socket 内部查询的 socket://）一律直连。
 * JDK 在 Windows 上（java.net.useSystemProxies）会把系统 HTTP 代理对 socket:// 查询报成 SOCKS，
 * 而 Socket 默认实现 SocksSocketImpl 会拿 socket:// 去查默认 ProxySelector，结果对 HTTP 代理做 SOCKS 握手直到超时。
 */
private class HttpOnlyProxySelector(private val original: ProxySelector?) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> =
        if (isHttpScheme(uri)) original?.select(uri) ?: listOf(Proxy.NO_PROXY)
        else listOf(Proxy.NO_PROXY)
    override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) {
        original?.connectFailed(uri, address, failure)
    }
}

/** 必须在任何网络请求之前调用（main 入口，supervisor 与 worker 进程都经过）：给默认 selector 装上只代理 http/https 的保护层。 */
fun installHttpOnlySystemProxyGuard() {
    val current = ProxySelector.getDefault() ?: return
    if (current is HttpOnlyProxySelector) return
    ProxySelector.setDefault(HttpOnlyProxySelector(current))
}

/** Install before constructing gateways: existing OkHttp clients retain this mutable selector. */
class NetworkProxyController(private val original: ProxySelector? = ProxySelector.getDefault()) : AutoCloseable {
    @Volatile private var mode = NetworkMode.SYSTEM
    @Volatile private var manual: Proxy? = null
    private val system = if (original is HttpOnlyProxySelector) original else HttpOnlyProxySelector(original)
    private val selector = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = when (mode) {
            NetworkMode.DIRECT -> listOf(Proxy.NO_PROXY)
            NetworkMode.SYSTEM -> system.select(uri)
            // 手动代理同样只代理 http/https；未配置或配置无效时直连，绝不回落系统代理。
            NetworkMode.MANUAL -> if (!isHttpScheme(uri)) listOf(Proxy.NO_PROXY) else manual?.let(::listOf) ?: listOf(Proxy.NO_PROXY)
        }
        override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) {
            if (mode == NetworkMode.SYSTEM) original?.connectFailed(uri, address, failure)
        }
    }
    init { ProxySelector.setDefault(selector) }
    fun setMode(value: NetworkMode) { mode = value }
    fun setManualProxy(host: String, port: Int?) { manual = manualHttpProxy(host, port) }
    fun configure(settings: DesktopSettings) {
        // 先更新端点再切模式，避免短暂使用旧端点。
        setManualProxy(settings.proxyHost, settings.proxyPort)
        setMode(settings.networkMode)
    }
    override fun close() { if (ProxySelector.getDefault() === selector) ProxySelector.setDefault(original) }
}
