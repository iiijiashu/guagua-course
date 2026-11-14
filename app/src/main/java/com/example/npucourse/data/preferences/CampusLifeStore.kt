package com.example.npucourse.data.preferences

import android.content.Context
import com.example.npucourse.domain.campuslife.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class CampusLifeStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("campus_life", Context.MODE_PRIVATE)
    var selection: DormSelection?
        get() = preferences.getString("dorm", null)?.let { runCatching { CampusBalanceParser.json.decodeFromString<DormSelection>(it) }.getOrNull() }
        set(value) { synchronized(ELECTRICITY_LOCK) {
            if (selection == value) return@synchronized
            preferences.edit().putString("dorm", value?.let { CampusBalanceParser.json.encodeToString(it) })
                .remove("electricity").remove("lastElectricityError").apply()
        } }
    var electricity: CampusBalance?
        get() = synchronized(ELECTRICITY_LOCK) { balance("electricity")?.takeIf { LowElectricityPolicy.matchesSelection(it, selection) } }
        private set(value) { saveBalance("electricity", value) }
    fun saveElectricityIfCurrent(expected: DormSelection, result: CampusBalance): Boolean = synchronized(ELECTRICITY_LOCK) {
        if (!LowElectricityPolicy.canSaveForSelection(expected, selection, result)) return@synchronized false
        electricity = result
        true
    }
    var network: CampusBalance?
        get() = synchronized(NETWORK_LOCK) { balance("network") }
        private set(value) { saveBalance("network", value) }
    val networkAccountRevision: Long
        get() = synchronized(NETWORK_LOCK) { preferences.getLong("network-account-revision", 0) }

    fun invalidateNetworkAccount() = synchronized(NETWORK_LOCK) {
        preferences.edit().remove("network")
            .putLong("network-account-revision", networkAccountRevision + 1).apply()
    }

    fun saveNetworkIfCurrent(expectedRevision: Long, result: CampusBalance): Boolean = synchronized(NETWORK_LOCK) {
        if (expectedRevision != networkAccountRevision) return@synchronized false
        network = result
        true
    }
    var remindersEnabled: Boolean
        get() = preferences.getBoolean("reminders", false)
        set(value) { preferences.edit().putBoolean("reminders", value).apply() }
    var yuanThreshold: String
        get() = preferences.getString("yuanThreshold", "10")!!
        set(value) { preferences.edit().putString("yuanThreshold", value).apply() }
    var kwhThreshold: String
        get() = preferences.getString("kwhThreshold", "10")!!
        set(value) { preferences.edit().putString("kwhThreshold", value).apply() }
    var lastNotificationDay: String?
        get() = selection?.let { preferences.getString("lastNotificationDay_${it.key}", null) }
        set(value) { selection?.let { preferences.edit().putString("lastNotificationDay_${it.key}", value).apply() } }
    var lastElectricityError: String?
        get() = preferences.getString("lastElectricityError", null)
        set(value) { preferences.edit().putString("lastElectricityError", value?.take(500)).apply() }
    private fun balance(key: String) = preferences.getString(key, null)?.let { runCatching { CampusBalanceParser.json.decodeFromString<CampusBalance>(it) }.getOrNull() }
    private fun saveBalance(key: String, balance: CampusBalance?) {
        preferences.edit().putString(key, balance?.let { CampusBalanceParser.json.encodeToString(it) }).apply()
    }
    companion object {
        /** All store instances, room switches, conditional writes and notifications share this lock. */
        val ELECTRICITY_LOCK = Any()
        private val NETWORK_LOCK = Any()
    }
}
