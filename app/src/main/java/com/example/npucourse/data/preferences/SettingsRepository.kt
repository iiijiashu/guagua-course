package com.example.npucourse.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.scheduler.RollingAlarmPlanner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class UiDensity { COMPACT, NORMAL, SPACIOUS }
enum class ThemeStyle(val label: String) {
    PAPER("晴空纸笺"), PASTEL("薄荷花园"), NIGHT("深海夜航"),
    SAKURA("樱花粉"), SUNSET("落日暖橙"), ICE("清透冰蓝")
}

data class AppSettings(
    val themeStyle: ThemeStyle = ThemeStyle.PAPER,
    val showMascot: Boolean = true,
    val mascotAnimations: Boolean = true,
    val mascotSleepStartHour: Int = 23,
    val mascotSleepEndHour: Int = 6,
    val courseFontSize: Float = 13f,
    val courseCardAlpha: Float = 0.94f,
    val backgroundImage: String = "",
    val backgroundPosition: Float = 0.5f,
    val backgroundHorizontalPosition: Float = 0.5f,
    val backgroundDim: Float = 0.35f,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = false,
    val uiDensity: UiDensity = UiDensity.NORMAL,
    val defaultCampus: CampusType = CampusType.CHANG_AN,
    val reminderMinutes: Int = 10,          // 上课前提前提醒分钟数 (0 = 准时, -1 = 关闭)
    val reminderSoundEnabled: Boolean = true,
    val reminderVibrationEnabled: Boolean = true,
    val showWeekend: Boolean = true,        // 是否展示周末
    val showSectionTime: Boolean = true,    // 网格侧边是否显示时刻
    val enableLiveNotification: Boolean = true, // 临课智能通知胶囊
    val widgetBackgroundAlpha: Float = 0.85f // 桌面组件透明度
)

data class LegacyCompatibleSettings(
    val activeSemesterId: Long?,
    val themeMode: ThemeMode?,
    val uiDensity: UiDensity?,
    val defaultCampus: CampusType?,
    val reminderMinutes: Int?,
    val showWeekend: Boolean?,
    val showSectionTime: Boolean?
)

enum class LegacySettingsWriteOutcome { IMPORTED, ALREADY_COMPLETED }

data class LegacySettingsWriteResult(
    val outcome: LegacySettingsWriteOutcome,
    val activeSemesterId: Long?
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BROWSING_SEMESTER = longPreferencesKey("browsing_semester_id")
        val STYLE = stringPreferencesKey("theme_style")
        val SHOW_MASCOT = booleanPreferencesKey("show_mascot")
        val MASCOT_ANIMATIONS = booleanPreferencesKey("mascot_animations")
        val MASCOT_SLEEP_START = intPreferencesKey("mascot_sleep_start")
        val MASCOT_SLEEP_END = intPreferencesKey("mascot_sleep_end")
        val FONT = floatPreferencesKey("course_font")
        val CARD_ALPHA = floatPreferencesKey("course_card_alpha")
        val BACKGROUND = stringPreferencesKey("background_image")
        val BACKGROUND_POSITION = floatPreferencesKey("background_position")
        val BACKGROUND_HORIZONTAL = floatPreferencesKey("background_horizontal")
        val BACKGROUND_DIM = floatPreferencesKey("background_dim")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val UI_DENSITY = stringPreferencesKey("ui_density")
        val DEFAULT_CAMPUS = stringPreferencesKey("default_campus")
        val REMINDER_MINUTES = intPreferencesKey("reminder_minutes")
        val REMINDER_SOUND = booleanPreferencesKey("reminder_sound")
        val REMINDER_VIBRATION = booleanPreferencesKey("reminder_vibration")
        val SHOW_WEEKEND = booleanPreferencesKey("show_weekend")
        val SHOW_SECTION_TIME = booleanPreferencesKey("show_section_time")
        val ENABLE_LIVE_NOTIF = booleanPreferencesKey("enable_live_notif")
        val WIDGET_ALPHA = floatPreferencesKey("widget_alpha")
        val LEGACY_201_MIGRATED = booleanPreferencesKey("legacy_201_settings_migrated")
        val LEGACY_ACTIVE_SEMESTER_ID = longPreferencesKey("legacy_active_semester_id")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            themeStyle = prefs[Keys.STYLE]?.let { runCatching { ThemeStyle.valueOf(it) }.getOrNull() } ?: ThemeStyle.PAPER,
            showMascot = prefs[Keys.SHOW_MASCOT] ?: true,
            mascotAnimations = prefs[Keys.MASCOT_ANIMATIONS] ?: true,
            mascotSleepStartHour = (prefs[Keys.MASCOT_SLEEP_START] ?: 23).coerceIn(0, 23),
            mascotSleepEndHour = (prefs[Keys.MASCOT_SLEEP_END] ?: 6).coerceIn(0, 23),
            courseFontSize = (prefs[Keys.FONT] ?: 13f).takeIf { it.isFinite() }?.coerceIn(12f, 20f) ?: 13f,
            courseCardAlpha = (prefs[Keys.CARD_ALPHA] ?: 0.94f).takeIf { it.isFinite() }?.coerceIn(0.5f, 1f) ?: 0.94f,
            backgroundImage = prefs[Keys.BACKGROUND] ?: "",
            backgroundPosition = (prefs[Keys.BACKGROUND_POSITION] ?: 0.5f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f,
            backgroundHorizontalPosition = (prefs[Keys.BACKGROUND_HORIZONTAL] ?: 0.5f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f,
            backgroundDim = (prefs[Keys.BACKGROUND_DIM] ?: 0.35f).takeIf { it.isFinite() }?.coerceIn(0f, 0.85f) ?: 0.35f,
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
            uiDensity = prefs[Keys.UI_DENSITY]?.let { runCatching { UiDensity.valueOf(it) }.getOrNull() } ?: UiDensity.NORMAL,
            defaultCampus = prefs[Keys.DEFAULT_CAMPUS]?.let { runCatching { CampusType.valueOf(it) }.getOrNull() } ?: CampusType.CHANG_AN,
            reminderMinutes = (prefs[Keys.REMINDER_MINUTES] ?: 10)
                .takeIf { it in -1..RollingAlarmPlanner.MAX_REMINDER_MINUTES }
                ?: 10,
            reminderSoundEnabled = prefs[Keys.REMINDER_SOUND] ?: true,
            reminderVibrationEnabled = prefs[Keys.REMINDER_VIBRATION] ?: true,
            showWeekend = prefs[Keys.SHOW_WEEKEND] ?: true,
            showSectionTime = prefs[Keys.SHOW_SECTION_TIME] ?: true,
            enableLiveNotification = prefs[Keys.ENABLE_LIVE_NOTIF] ?: true,
            widgetBackgroundAlpha = prefs[Keys.WIDGET_ALPHA] ?: 0.85f
        )
    }

    val browsingSemesterId: Flow<Long?> = context.dataStore.data.map { it[Keys.BROWSING_SEMESTER] }
    suspend fun setBrowsingSemester(id: Long) {
        require(id > 0)
        context.dataStore.edit { it[Keys.BROWSING_SEMESTER] = id }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setThemeStyle(style: ThemeStyle) {
        context.dataStore.edit {
            it[Keys.STYLE] = style.name
            it[Keys.USE_DYNAMIC_COLOR] = false
            if (style == ThemeStyle.NIGHT) it[Keys.THEME_MODE] = ThemeMode.DARK.name
        }
    }
    suspend fun setShowMascot(value: Boolean) { context.dataStore.edit { it[Keys.SHOW_MASCOT] = value } }
    suspend fun setMascotAnimations(value: Boolean) { context.dataStore.edit { it[Keys.MASCOT_ANIMATIONS] = value } }
    suspend fun setMascotSleepHours(start: Int, end: Int) {
        require(start in 0..23 && end in 0..23 && start != end)
        context.dataStore.edit { it[Keys.MASCOT_SLEEP_START] = start; it[Keys.MASCOT_SLEEP_END] = end }
    }
    suspend fun setCourseFontSize(value: Float) {
        require(value.isFinite()); context.dataStore.edit { it[Keys.FONT] = value.coerceIn(12f, 20f) }
    }
    suspend fun setCourseCardAlpha(value: Float) {
        require(value.isFinite()); context.dataStore.edit { it[Keys.CARD_ALPHA] = value.coerceIn(0.5f, 1f) }
    }
    suspend fun setBackgroundImage(fileName: String) {
        require(fileName.isEmpty() || fileName.matches(Regex("background-[a-f0-9-]+\\.jpg")))
        context.dataStore.edit { it[Keys.BACKGROUND] = fileName }
    }
    suspend fun setBackgroundPosition(value: Float) {
        require(value.isFinite()); context.dataStore.edit { it[Keys.BACKGROUND_POSITION] = value.coerceIn(0f, 1f) }
    }
    suspend fun setBackgroundHorizontalPosition(value: Float) {
        require(value.isFinite()); context.dataStore.edit { it[Keys.BACKGROUND_HORIZONTAL] = value.coerceIn(0f, 1f) }
    }
    suspend fun setBackgroundDim(value: Float) {
        require(value.isFinite()); context.dataStore.edit { it[Keys.BACKGROUND_DIM] = value.coerceIn(0f, 0.85f) }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setUiDensity(density: UiDensity) {
        context.dataStore.edit { it[Keys.UI_DENSITY] = density.name }
    }

    suspend fun setDefaultCampus(campus: CampusType) {
        context.dataStore.edit { it[Keys.DEFAULT_CAMPUS] = campus.name }
    }

    suspend fun setReminderMinutes(minutes: Int) {
        require(minutes in -1..RollingAlarmPlanner.MAX_REMINDER_MINUTES) {
            "Reminder minutes must be -1 (disabled) or between 0 and " +
                RollingAlarmPlanner.MAX_REMINDER_MINUTES
        }
        context.dataStore.edit { it[Keys.REMINDER_MINUTES] = minutes }
    }

    suspend fun setReminderSoundEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMINDER_SOUND] = enabled }
    }

    suspend fun setReminderVibrationEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMINDER_VIBRATION] = enabled }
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

    suspend fun legacySettingsMigrationState(): LegacySettingsWriteResult? {
        val preferences = context.dataStore.data.first()
        if (preferences[Keys.LEGACY_201_MIGRATED] != true) return null
        return LegacySettingsWriteResult(
            LegacySettingsWriteOutcome.ALREADY_COMPLETED,
            preferences[Keys.LEGACY_ACTIVE_SEMESTER_ID]?.takeIf { it > 0 }
        )
    }

    suspend fun importLegacySettings(settings: LegacyCompatibleSettings): LegacySettingsWriteResult {
        var result: LegacySettingsWriteResult? = null
        context.dataStore.edit { preferences ->
            if (preferences[Keys.LEGACY_201_MIGRATED] == true) {
                result = LegacySettingsWriteResult(
                    LegacySettingsWriteOutcome.ALREADY_COMPLETED,
                    preferences[Keys.LEGACY_ACTIVE_SEMESTER_ID]?.takeIf { it > 0 }
                )
                return@edit
            }
            if (preferences[Keys.THEME_MODE] == null) {
                settings.themeMode?.let { preferences[Keys.THEME_MODE] = it.name }
            }
            if (preferences[Keys.UI_DENSITY] == null) {
                settings.uiDensity?.let { preferences[Keys.UI_DENSITY] = it.name }
            }
            if (preferences[Keys.DEFAULT_CAMPUS] == null) {
                settings.defaultCampus?.let { preferences[Keys.DEFAULT_CAMPUS] = it.name }
            }
            if (preferences[Keys.REMINDER_MINUTES] == null) {
                settings.reminderMinutes?.let { preferences[Keys.REMINDER_MINUTES] = it }
            }
            if (preferences[Keys.SHOW_WEEKEND] == null) {
                settings.showWeekend?.let { preferences[Keys.SHOW_WEEKEND] = it }
            }
            if (preferences[Keys.SHOW_SECTION_TIME] == null) {
                settings.showSectionTime?.let { preferences[Keys.SHOW_SECTION_TIME] = it }
            }
            if (preferences[Keys.LEGACY_ACTIVE_SEMESTER_ID] == null) {
                settings.activeSemesterId?.takeIf { it > 0 }?.let {
                    preferences[Keys.LEGACY_ACTIVE_SEMESTER_ID] = it
                }
            }
            preferences[Keys.LEGACY_201_MIGRATED] = true
            result = LegacySettingsWriteResult(
                LegacySettingsWriteOutcome.IMPORTED,
                preferences[Keys.LEGACY_ACTIVE_SEMESTER_ID]?.takeIf { it > 0 }
            )
        }
        return checkNotNull(result)
    }
}
