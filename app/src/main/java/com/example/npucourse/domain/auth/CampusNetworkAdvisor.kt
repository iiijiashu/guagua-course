package com.example.npucourse.domain.auth

data class CampusNetworkEnvironment(
    val network: Long? = null,
    val wifi: Boolean = false,
    val cellular: Boolean = false,
    val vpn: Boolean = false,
    val validated: Boolean = false,
)

enum class CampusRoute { Direct, WebVpn }

object CampusNetworkAdvisor {
    const val SLOW_MILLIS = 5_500L
    const val PAGE_MILLIS = 12_000L
    const val API_MILLIS = 9_000L

    fun waiting(environment: CampusNetworkEnvironment, failed: Boolean): String = when {
        environment.vpn -> "${if (failed) "校园服务未能连接" else "正在等待校园网响应"}。检测到系统 VPN，可在代理应用中将瓜瓜课程表设为绕过，或试用学校 WebVPN。"
        environment.network == null -> "当前暂无可用网络。连接 Wi-Fi 或移动数据后可重试。"
        else -> "${if (failed) "校园服务暂未响应" else "正在等待校园网响应"}。校外可改走学校 WebVPN；已登录时可稍后重试。"
    }

    fun webError(errorCode: Int, description: String?, host: String?, environment: CampusNetworkEnvironment): String {
        // Full browser descriptions can include URLs and ticket values.
        val hint = Regex("""\bERR_[A-Z_0-9]+\b""").find(description.orEmpty())?.value
        val reason = when (errorCode) {
            -2 -> "DNS 域名解析失败"
            -5 -> "代理服务器要求认证"
            -6 -> "连接失败"
            -7 -> "连接中断"
            -8 -> "连接超时"
            -11 -> "SSL 握手失败"
            -4 -> "网页身份认证失败"
            -10 -> "不支持的网页协议"
            else -> "网页加载失败"
        }
        val endpoint = host?.takeIf { it.isNotBlank() } ?: "学校服务"
        return "$reason（$endpoint${hint?.let { " · $it" }.orEmpty()}）。" + waiting(environment, failed = true)
    }

    fun http(status: Int): String = when (status) {
        401, 403, 412 -> "学校要求登录或完成网页验证，请在学校页面继续（$status）。"
        429 -> "学校服务暂时限制访问频率，请稍后重试（429）。"
        in 500..599 -> "学校服务暂时不可用，可能正在维护（$status）。"
        else -> "学校页面暂时无法访问（$status）。"
    }
}

/** Process-local preferences, scoped to the network observed when a route was selected. */
class CampusRouteMemory {
    private data class RouteNetwork(val handle: Long?, val vpn: Boolean)

    private var network: RouteNetwork? = null
    private val routes = mutableMapOf<String, CampusRoute>()
    private var globalRoute: CampusRoute? = null

    @Synchronized
    fun update(next: CampusNetworkEnvironment) {
        val identity = RouteNetwork(next.network, next.vpn)
        if (network != identity) {
            routes.clear()
            globalRoute = null
        }
        network = identity
    }

    @Synchronized
    fun prefer(url: String, route: CampusRoute) {
        NwpuWebVpnRouter.authority(url)?.let { routes[it] = route }
    }

    @Synchronized
    fun preferGlobal(route: CampusRoute?) { globalRoute = route }

    @Synchronized
    fun resolve(url: String): String = when (routes[NwpuWebVpnRouter.authority(url)]
        ?: globalRoute?.takeIf { NwpuWebVpnRouter.toWebVpn(url) != null }) {
        CampusRoute.WebVpn -> NwpuWebVpnRouter.toWebVpn(url) ?: url
        CampusRoute.Direct -> NwpuWebVpnRouter.toDirect(url) ?: url
        null -> url
    }
}
