package com.example.npucourse.data.preferences

import android.content.Context
import androidx.core.content.edit
import com.example.npucourse.domain.campuslife.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class CampusLifeStore(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("campus_life", Context.MODE_PRIVATE)
    var selection: DormSelection?
        get() = preferences.getString("dorm", null)?.let { runCatching { CampusBalanceParser.json.decodeFromString<DormSelection>(it) }.getOrNull() }
        set(value) { synchronized(ELECTRICITY_LOCK) {
            if (selection == value) return@synchronized
            preferences.edit {
                putString("dorm", value?.let { CampusBalanceParser.json.encodeToString(it) })
                remove("electricity")
                remove("lastElectricityError")
            }
            notifyChanged()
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
    val networkCenter: NetworkCenterSummary?
        get() = synchronized(NETWORK_LOCK) {
            preferences.getString("network-center", null)?.let {
                runCatching { CampusBalanceParser.json.decodeFromString<NetworkCenterSummary>(it) }.getOrNull()
            }
        }

    fun saveNetworkCenterIfCurrent(expectedRevision: Long, value: NetworkCenterSummary): Boolean = synchronized(NETWORK_LOCK) {
        if (expectedRevision != networkAccountRevision) return@synchronized false
        preferences.edit { putString("network-center", CampusBalanceParser.json.encodeToString(value)) }
        notifyChanged()
        true
    }

    val networkAccountRevision: Long
        get() = synchronized(NETWORK_LOCK) { preferences.getLong("network-account-revision", 0) }

    fun invalidateNetworkAccount() = synchronized(NETWORK_LOCK) {
        preferences.edit {
            remove("network")
            remove("network-center")
            putLong("network-account-revision", networkAccountRevision + 1)
        }
        notifyChanged()
    }

    private fun clearAccountCaches() {
        PortalCacheStore(app).clear()
        GradeCacheStore(app).clear()
        PickupClipboardStore(app).clear()
    }

    fun clearCachedBalances() = synchronized(ELECTRICITY_LOCK) {
        clearAccountCaches()
        ZongceStore(app).markReauthPending()
        synchronized(NETWORK_LOCK) {
            preferences.edit {
                remove("electricity")
                remove("lastElectricityError")
                remove("network")
                remove("network-center")
                preferences.all.keys.filter { it.startsWith("lastNotificationDay_") }.forEach { remove(it) }
                putLong("network-account-revision", networkAccountRevision + 1)
            }
            notifyChanged()
        }
    }

    fun clearAllCampusData() = synchronized(ELECTRICITY_LOCK) {
        clearAccountCaches()
        ZongceStore(app).clear()
        synchronized(NETWORK_LOCK) {
            preferences.edit {
                remove("dorm")
                remove("electricity")
                remove("lastElectricityError")
                remove("network")
                remove("network-center")
                preferences.all.keys.filter { it.startsWith("lastNotificationDay_") }.forEach { remove(it) }
                putLong("network-account-revision", networkAccountRevision + 1)
            }
            notifyChanged()
        }
    }

    fun saveNetworkIfCurrent(expectedRevision: Long, result: CampusBalance): Boolean = synchronized(NETWORK_LOCK) {
        if (expectedRevision != networkAccountRevision) return@synchronized false
        network = result
        true
    }
    var remindersEnabled: Boolean
        get() = preferences.getBoolean("reminders", false)
        set(value) { preferences.edit { putBoolean("reminders", value) } }
    var yuanThreshold: String
        get() = preferences.getString("yuanThreshold", "10")!!
        set(value) { preferences.edit { putString("yuanThreshold", value) } }
    var kwhThreshold: String
        get() = preferences.getString("kwhThreshold", "10")!!
        set(value) { preferences.edit { putString("kwhThreshold", value) } }
    var lastNotificationDay: String?
        get() = selection?.let { preferences.getString("lastNotificationDay_${it.key}", null) }
        set(value) { selection?.let { preferences.edit { putString("lastNotificationDay_${it.key}", value) } } }
    var lastElectricityError: String?
        get() = preferences.getString("lastElectricityError", null)
        set(value) { preferences.edit { putString("lastElectricityError", value?.take(500)) } }
    private fun balance(key: String) = preferences.getString(key, null)?.let { runCatching { CampusBalanceParser.json.decodeFromString<CampusBalance>(it) }.getOrNull() }
    private fun saveBalance(key: String, balance: CampusBalance?) {
        preferences.edit { putString(key, balance?.let { CampusBalanceParser.json.encodeToString(it) }) }
        notifyChanged()
    }
    companion object {
        /** All store instances, room switches, conditional writes and notifications share this lock. */
        val ELECTRICITY_LOCK = Any()
        private val NETWORK_LOCK = Any()
        private val changeCounter = MutableStateFlow(0L)
        val updates: StateFlow<Long> = changeCounter.asStateFlow()
        private fun notifyChanged() {
            changeCounter.update { it + 1 }
        }
    }
}
