package com.example.npucourse.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.npucourse.domain.model.CampusType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class UiDensity { COMPACT, NORMAL, SPACIOUS }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val uiDensity: UiDensity = UiDensity.NORMAL,
    val defaultCampus: CampusType = CampusType.CHANG_AN,
    val reminderMinutes: Int = 20,          // 上课前提前提醒分钟数 (0 = 准时, -1 = 关闭)
    val showWeekend: Boolean = false,       // 是否展示周末
    val showSectionTime: Boolean = true,    // 网格侧边是否显示时刻
    val enableLiveNotification: Boolean = true, // 临课智能通知胶囊
    val widgetBackgroundAlpha: Float = 0.85f // 桌面组件透明度
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val UI_DENSITY = stringPreferencesKey("ui_density")
        val DEFAULT_CAMPUS = stringPreferencesKey("default_campus")
        val REMINDER_MINUTES = intPreferencesKey("reminder_minutes")
        val SHOW_WEEKEND = booleanPreferencesKey("show_weekend")
        val SHOW_SECTION_TIME = booleanPreferencesKey("show_section_time")
        val ENABLE_LIVE_NOTIF = booleanPreferencesKey("enable_live_notif")
        val WIDGET_ALPHA = floatPreferencesKey("widget_alpha")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            uiDensity = prefs[Keys.UI_DENSITY]?.let { runCatching { UiDensity.valueOf(it) }.getOrNull() } ?: UiDensity.NORMAL,
            defaultCampus = prefs[Keys.DEFAULT_CAMPUS]?.let { runCatching { CampusType.valueOf(it) }.getOrNull() } ?: CampusType.CHANG_AN,
            reminderMinutes = prefs[Keys.REMINDER_MINUTES] ?: 20,
            showWeekend = prefs[Keys.SHOW_WEEKEND] ?: false,
            showSectionTime = prefs[Keys.SHOW_SECTION_TIME] ?: true,
            enableLiveNotification = prefs[Keys.ENABLE_LIVE_NOTIF] ?: true,
            widgetBackgroundAlpha = prefs[Keys.WIDGET_ALPHA] ?: 0.85f
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUiDensity(density: UiDensity) {
        context.dataStore.edit { it[Keys.UI_DENSITY] = density.name }
    }

    suspend fun setDefaultCampus(campus: CampusType) {
        context.dataStore.edit { it[Keys.DEFAULT_CAMPUS] = campus.name }
    }

    suspend fun setReminderMinutes(minutes: Int) {
        context.dataStore.edit { it[Keys.REMINDER_MINUTES] = minutes }
    }

    suspend fun setShowWeekend(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_WEEKEND] = show }
    }

    suspend fun setShowSectionTime(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_SECTION_TIME] = show }
    }

    suspend fun setEnableLiveNotification(enable: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_LIVE_NOTIF] = enable }
    }

    suspend fun setWidgetBackgroundAlpha(alpha: Float) {
        context.dataStore.edit { it[Keys.WIDGET_ALPHA] = alpha }
    }
}
