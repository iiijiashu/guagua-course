package com.example.npucourse.domain.school

import java.net.URI

/** Official entries; authentication pages never confer permission to read a timetable. */
object WduLogin {
    const val PORTAL_URL = "https://portal.wdu.edu.cn/main.html#/Tourist"
    const val ACTIVATION_URL = "https://authx-service.wdu.edu.cn/active-account"
    const val PASSWORD_RESET_URL = "https://authx-service.wdu.edu.cn/find-pwd"

    fun isOfficialNavigation(url: String?): Boolean = secureUri(url)?.host?.lowercase()?.let {
        it == "wdu.edu.cn" || it.endsWith(".wdu.edu.cn")
    } == true

    fun isPortal(url: String?): Boolean = secureUri(url)?.let {
        it.host.equals("portal.wdu.edu.cn", true) && it.normalize().path.orEmpty() in setOf("", "/", "/main.html")
    } == true

    fun isCasLogin(url: String?): Boolean = secureUri(url)?.let {
        it.host.equals("cas.wdu.edu.cn", true) && it.normalize().path.trimEnd('/') == "/cas/login"
    } == true

    /** Upgrade only the observed official GET handoff chain; HTTP itself is never allowed. */
    fun secureAcademicRedirect(url: String?): String? = runCatching {
        val uri = URI(url ?: return null)
        if (!uri.scheme.equals("http", true) || !uri.host.equals("zfjw.wdu.edu.cn", true) ||
            uri.rawUserInfo != null || uri.port !in setOf(-1, 80) || uri.rawFragment != null ||
            uri.rawPath !in setOf("/sso/ddlogin", "/jwglxt/ticketlogin", "/jwglxt/xtgl/login_slogin.html",
                "/jwglxt/xtgl/index_initMenu.html")) return null
        "https://zfjw.wdu.edu.cn${uri.rawPath}" + (uri.rawQuery?.let { "?$it" } ?: "")
    }.getOrNull()

    internal fun isAccountHost(host: String?): Boolean = host?.lowercase() in
        setOf("cas.wdu.edu.cn", "authx-service.wdu.edu.cn")

    internal fun secureUri(url: String?): URI? = runCatching {
        URI(url ?: return null).takeIf {
            it.scheme.equals("https", true) && it.rawUserInfo == null && it.host != null &&
                !it.host.endsWith('.') && (it.port == -1 || it.port == 443)
        }
    }.getOrNull()

    internal fun origin(url: String?): String? = secureUri(url)?.let { "https://${it.host.lowercase()}" }
}

/** Trust belongs to one WebView and the live card click; no school/vendor wildcard grants course access. */
class WduAcademicSession {
    sealed interface Action {
        data class Navigate(val url: String) : Action
        data object AwaitLogin : Action
        data object FollowPortalCard : Action
        data object Complete : Action
        data object None : Action
        data object Failed : Action
    }

    var active = false
        private set
    var academicOrigin: String? = null
        private set
    private var cardAttempted = false

    fun cancel() { active = false }
    fun clear() { cancel(); academicOrigin = null; cardAttempted = false }

    fun allowsNavigation(url: String?): Boolean = WduLogin.isOfficialNavigation(url) ||
        (academicOrigin != null && WduLogin.origin(url) == academicOrigin)

    fun allowsTimetableRead(url: String?): Boolean {
        val uri = WduLogin.secureUri(url) ?: return false
        if (academicOrigin == null || WduLogin.origin(url) != academicOrigin ||
            WduLogin.isPortal(url) || WduLogin.isAccountHost(uri.host)) return false
        val path = uri.normalize().path.orEmpty().lowercase().substringBefore(';').trimEnd('/')
        return !Regex("(^|/)(cas|auth|sso|login|logout)(/|$|[_.])").containsMatchIn(path)
    }

    /** Called only after the verified portal's unique academic card invokes its original handler. */
    fun bindPortalTarget(portalUrl: String?, targetOrigin: String?): Boolean {
        if (!WduLogin.isPortal(portalUrl)) return false
        val target = WduLogin.secureUri(targetOrigin) ?: return false
        if (target.rawQuery != null || target.rawFragment != null ||
            target.path.orEmpty() !in setOf("", "/") || WduLogin.isAccountHost(target.host) ||
            target.host.equals("portal.wdu.edu.cn", true)) return false
        academicOrigin = WduLogin.origin(targetOrigin)
        return true
    }

    fun start(currentUrl: String?): Action {
        active = true
        cardAttempted = false
        return if (allowsNavigation(currentUrl)) onPageFinished(currentUrl)
        else Action.Navigate(WduLogin.PORTAL_URL)
    }

    fun onPageFinished(url: String?): Action {
        if (WduLogin.isAccountHost(WduLogin.secureUri(url)?.host)) {
            academicOrigin = null
            cardAttempted = false
            return if (active) Action.AwaitLogin else Action.None
        }
        if (!active) return Action.None
        if (!allowsNavigation(url)) { cancel(); return Action.Failed }
        return when {
            WduLogin.isPortal(url) -> if (cardAttempted) Action.None else {
                cardAttempted = true
                Action.FollowPortalCard
            }
            allowsTimetableRead(url) -> { cancel(); Action.Complete }
            else -> Action.None
        }
    }
}
