package com.example.npucourse.domain.school

import java.net.URI

/** One user request, one account handoff. Never substitutes a school password login. */
class GmuAcademicSession {
    enum class Destination(val url: String) {
        TIMETABLE(ChaoxingGmuLogin.TIMETABLE_URL), HOME(ChaoxingGmuLogin.SELECTION_ENTRY_URL)
    }
    sealed interface Action {
        data class Navigate(val url: String) : Action
        data object FollowAccountCard : Action
        data object AwaitLogin : Action
        data object None : Action
        data object Complete : Action
        data object Failed : Action
        data object Unavailable : Action
    }
    var active = false
        private set
    private var destination = Destination.TIMETABLE
    private var bridgeAttempted = false
    private var accountRequested = false
    private var destinationRequested = false

    fun cancel() { active = false }

    fun start(target: Destination, currentUrl: String?): Action {
        destination = target
        active = true
        bridgeAttempted = false
        accountRequested = false
        destinationRequested = false
        val uri = trusted(currentUrl)
        return if (uri?.host == "gmu.jw.chaoxing.com" && !isLogin(uri) && !isCallback(uri)) {
            requestDestination()
        } else if (uri?.host == "passport2.chaoxing.com" || uri?.host == "i.chaoxing.com") {
            onPageFinished(currentUrl)
        } else accountEntry()
    }

    fun onPageFinished(url: String?): Action {
        if (!active) return Action.None
        val uri = trusted(url) ?: return fail()
        return when (uri.host) {
            "passport2.chaoxing.com" -> Action.AwaitLogin
            "i.chaoxing.com" -> if (uri.path == "/base") {
                if (bridgeAttempted) Action.None else {
                    bridgeAttempted = true
                    Action.FollowAccountCard
                }
            } else accountEntry()
            "gmu.jw.chaoxing.com" -> when {
                isLogin(uri) -> if (bridgeAttempted) fail() else accountEntry()
                isCallback(uri) -> Action.None // Wait for the site's account callback redirect.
                destination == Destination.HOME || uri.path.replace(Regex("/+"), "/") == URI(destination.url).path.replace(Regex("/+"), "/") -> {
                    active = false
                    Action.Complete
                }
                else -> requestDestination()
            }
            else -> fail()
        }
    }

    private fun accountEntry(): Action = if (accountRequested) Action.None else {
        accountRequested = true
        destinationRequested = false // A newly established school session may open the target once.
        Action.Navigate(ChaoxingAccountLogin.ENTRY_URL)
    }
    private fun requestDestination(): Action = if (destinationRequested) {
        active = false
        Action.Unavailable
    } else {
        destinationRequested = true
        Action.Navigate(destination.url)
    }
    private fun fail(): Action { active = false; return Action.Failed }
    private fun trusted(url: String?): URI? = if (SchoolCatalog.find("gmu")!!.allowsNavigation(url)) URI(url).normalize() else null
    private fun isLogin(uri: URI): Boolean = uri.path.lowercase().substringBefore(';').trimEnd('/').let {
        it == "/admin/login" || it.startsWith("/admin/login/") || it.startsWith("/admin/forgetpass")
    }
    private fun isCallback(uri: URI): Boolean = uri.path.equals("/admin/scanLogin", true) || uri.path.equals("/admin/casLogin", true)
}
