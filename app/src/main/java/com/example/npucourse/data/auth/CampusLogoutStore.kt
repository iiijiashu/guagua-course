package com.example.npucourse.data.auth

import android.content.SharedPreferences
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only canonical origins and a retry flag are stored, in backup-excluded private preferences. */
internal class CampusLogoutStore(private val prefs: SharedPreferences) {
    private val pendingState = MutableStateFlow(prefs.getString(PENDING, null) != null)
    val pending = pendingState.asStateFlow()

    private fun visited() = prefs.getString(VISITED, "").orEmpty().lineSequence()
        .mapNotNull(NwpuWebVpnRouter::schoolOrigin).toSet()

    fun recordVisitedUrl(url: String?) {
        val origin = NwpuWebVpnRouter.schoolOrigin(url) ?: return
        if (origin in NwpuWebVpnRouter.logoutOrigins) return
        val saved = visited()
        if (origin !in saved) check(prefs.edit().putString(VISITED, (saved + origin).joinToString("\n")).commit())
    }

    fun begin(): Set<String> {
        check(prefs.edit().putString(PENDING, "1").commit())
        pendingState.value = true
        return NwpuWebVpnRouter.logoutOrigins + visited()
    }

    fun complete(cleaned: Set<String>) {
        // A newly opened service must survive this cleanup for the next attempt.
        check((visited() - cleaned).isEmpty()) { "清理期间访问了新的校园服务" }
        check(prefs.edit().remove(VISITED).remove(PENDING).commit())
        pendingState.value = false
    }

    private companion object {
        const val VISITED = "campus_visited_origins"
        const val PENDING = "campus_logout_pending"
    }
}
