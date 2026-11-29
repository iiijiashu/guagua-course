package com.example.npucourse.domain.auth

import java.net.URI
import java.util.Locale

object NwpuWebVpnRouter {
    const val GATEWAY = "webvpn.nwpu.edu.cn"
    val loginHosts = setOf(GATEWAY, "uis.nwpu.edu.cn", "authcenter.nwpu.edu.cn")
    private val resources = setOf(
        "ecampus", "jwxt", "ic", "yktapp", "hq-bus", "zizhu", "idle-classroom",
        "baoxiu", "lost-found", "secondhand-market", "opac", "xsgl", "print", "mail", "art-reservation",
        "uis", "authcenter", "wszf", "xgpt", "yktpay",
    ).map { "$it.nwpu.edu.cn" }
    private data class Endpoint(val host: String, val port: Int = 443) {
        val authority = if (port == 443) host else "$host:$port"
        val wrapper = "https-${host.replace('.', '-')}-$port.$GATEWAY"
    }
    private val networkSso = Endpoint("zizhu.nwpu.edu.cn", 8900)
    private val endpoints = resources.map { Endpoint(it) } + networkSso
    private val wrappers = endpoints.associateBy { it.wrapper }

    internal val logoutOrigins = buildSet {
        for (endpoint in endpoints) {
            add("https://${endpoint.authority}")
            add("https://${endpoint.wrapper}")
        }
        add("https://$GATEWAY")
        add("https://nwpu.edu.cn")
        add("https://teacher.nwpu.edu.cn")
        add("https://${Endpoint("teacher.nwpu.edu.cn").wrapper}")
    }

    internal fun schoolOrigin(url: String?): String? {
        val uri = httpsUri(url) ?: return null
        val host = uri.host.lowercase(Locale.ROOT)
        if (host != "nwpu.edu.cn" && !host.endsWith(".nwpu.edu.cn")) return null
        return if (uri.port != -1 && uri.port != 443) "https://$host:${uri.port}" else "https://$host"
    }

    internal fun httpsUri(url: String?): URI? = url?.let {
        runCatching { URI(it) }.getOrNull()?.takeIf { uri ->
            uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.rawUserInfo == null &&
                !uri.rawAuthority.endsWith(':') && (uri.port == -1 || uri.port == 443 ||
                    (uri.port == networkSso.port && uri.host.equals(networkSso.host, ignoreCase = true)))
        }
    }

    private fun endpoint(uri: URI): Endpoint? {
        val host = uri.host.lowercase(Locale.ROOT)
        return when {
            host.endsWith(".$GATEWAY") -> wrappers[host]
            host == "nwpu.edu.cn" || host.endsWith(".nwpu.edu.cn") -> Endpoint(host, if (uri.port == -1) 443 else uri.port)
            else -> null
        }
    }

    fun host(url: String?): String? = httpsUri(url)?.let(::endpoint)?.host

    internal fun authority(url: String): String? = httpsUri(url)?.let(::endpoint)?.authority

    fun isWrapped(url: String?): Boolean = httpsUri(url)?.host?.lowercase(Locale.ROOT) in wrappers

    fun isLoginHost(url: String?): Boolean = host(url) in loginHosts

    fun toWebVpn(url: String): String? = rewrite(url) { it.takeIf { target -> target in endpoints }?.wrapper }

    fun toDirect(url: String): String? = rewrite(url) { it.authority }

    private fun rewrite(url: String, destination: (Endpoint) -> String?): String? {
        val uri = httpsUri(url) ?: return null
        val host = destination(endpoint(uri) ?: return null) ?: return null
        return buildString {
            append("https://").append(host).append(uri.rawPath.ifEmpty { "/" })
            uri.rawQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        }
    }

    fun originGuard(service: String): String {
        require(service in resources)
        return endpoints.filter { it.host == service }.flatMap { listOf(it.authority, it.wrapper) }
            .joinToString("||", "(", ")") { "location.origin==='https://$it'" }
    }

    /** Returns an exact JS `location.origin` check for official direct or WebVPN URLs, or null if unsupported. */
    fun originGuardForUrl(url: String?, service: String): String? {
        val uri = httpsUri(url) ?: return null
        val actualHost = uri.host.lowercase(Locale.ROOT)
        if (!actualHost.matches(Regex("^[a-z0-9.-]+$"))) return null
        if (service == GATEWAY) {
            if (actualHost != GATEWAY || (uri.port != -1 && uri.port != 443)) return null
            return "location.origin==='https://$GATEWAY'"
        }
        val ep = endpoint(uri) ?: return null
        if (ep.host != service) return null
        return if (isWrapped(url)) {
            if (service !in resources) null else "location.origin==='https://${ep.wrapper}'"
        } else {
            if (actualHost != "nwpu.edu.cn" && !actualHost.endsWith(".nwpu.edu.cn")) return null
            val authority = if (uri.port != -1 && uri.port != 443) "$actualHost:${uri.port}" else actualHost
            "location.origin==='https://$authority'"
        }
    }
}
