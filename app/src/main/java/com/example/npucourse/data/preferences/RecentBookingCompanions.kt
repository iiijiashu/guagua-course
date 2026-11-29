package com.example.npucourse.data.preferences

import android.content.Context
import androidx.core.content.edit
import com.example.npucourse.domain.campus.IcSpaceJson.MemberIdentity
import org.json.JSONArray
import org.json.JSONObject

internal class RecentBookingCompanions(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("ic-companions", Context.MODE_PRIVATE)

    fun clearAll() = preferences.edit { clear() }

    fun read(organizer: Long?): List<MemberIdentity> {
        if (organizer == null) return emptyList()
        return decodeRecentCompanions(preferences.getString("account-$organizer", "[]"))
    }

    fun remember(organizer: Long?, member: MemberIdentity): List<MemberIdentity> {
        if (organizer == null || organizer == member.accNo) return read(organizer)
        val next = recentCompanions(read(organizer), member)
        preferences.edit { putString("account-$organizer", encodeRecentCompanions(next)) }
        return next
    }

    companion object {
        const val LIMIT = 8
    }
}

internal fun recentCompanions(current: List<MemberIdentity>, member: MemberIdentity): List<MemberIdentity> =
    (listOf(member) + current.filterNot { it.studentId == member.studentId || it.accNo == member.accNo })
        .take(RecentBookingCompanions.LIMIT)


internal fun encodeRecentCompanions(members: List<MemberIdentity>): String = JSONArray().apply {
    members.take(RecentBookingCompanions.LIMIT).forEach {
        put(JSONObject().put("account", it.accNo).put("student", it.studentId).put("name", it.trueName.orEmpty()))
    }
}.toString()

internal fun decodeRecentCompanions(raw: String?): List<MemberIdentity> = runCatching {
    val entries = JSONArray(raw ?: "[]")
    List(entries.length().coerceAtMost(RecentBookingCompanions.LIMIT)) { index ->
        val item = entries.getJSONObject(index)
        MemberIdentity(item.getLong("account"), item.getString("student"), item.optString("name").ifBlank { null })
    }
}.getOrDefault(emptyList())
