package com.example.npucourse.data.migration

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.npucourse.data.preferences.LegacyCompatibleSettings
import com.example.npucourse.data.preferences.LegacySettingsWriteOutcome
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.UiDensity
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.scheduler.RollingAlarmPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first

enum class LegacySettingsMigrationOutcome {
    CHECKING,
    NOT_PRESENT,
    ALREADY_COMPLETED,
    IMPORTED,
    FAILED
}

data class LegacySettingsMigrationStatus(
    val outcome: LegacySettingsMigrationOutcome = LegacySettingsMigrationOutcome.CHECKING,
    val activeSemesterId: Long? = null,
    val detail: String? = null
)

/** Migrates the independent Preferences DataStore shipped by version 2.0.1. */
object LegacySettingsMigrator {

    private const val LEGACY_STORE_NAME = "npu_course_settings"

    suspend fun migrateIfNeeded(
        context: Context,
        target: SettingsRepository
    ): LegacySettingsMigrationStatus {
        target.legacySettingsMigrationState()?.let { state ->
            return LegacySettingsMigrationStatus(
                outcome = LegacySettingsMigrationOutcome.ALREADY_COMPLETED,
                activeSemesterId = state.activeSemesterId
            )
        }

        val appContext = context.applicationContext
        val legacyFile = appContext.preferencesDataStoreFile(LEGACY_STORE_NAME)
        if (!legacyFile.isFile) {
            return LegacySettingsMigrationStatus(LegacySettingsMigrationOutcome.NOT_PRESENT)
        }

        val readScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return try {
            val legacyStore = PreferenceDataStoreFactory.create(scope = readScope) { legacyFile }
            val preferences = legacyStore.data.first()
            val invalid = mutableListOf<String>()
            val campus = parseCampus(preferences[Keys.CAMPUS] ?: "CHANGAN")
                ?: invalidValue("campus", invalid)
            val theme = parseTheme(preferences[Keys.THEME_MODE] ?: "SYSTEM")
                ?: invalidValue("theme_mode", invalid)
            val density = parseDensity(preferences[Keys.UI_DENSITY] ?: "STANDARD")
                ?: invalidValue("ui_density", invalid)
            val reminder = (preferences[Keys.REMINDER_MINUTES] ?: 10).let { value ->
                value.takeIf { it in -1..RollingAlarmPlanner.MAX_REMINDER_MINUTES }
                    ?: invalidValue("reminder_minutes", invalid)
            }
            val activeSemesterId = (preferences[Keys.ACTIVE_SEMESTER_ID] ?: 0L)
                .takeIf { it > 0 }

            val write = target.importLegacySettings(
                LegacyCompatibleSettings(
                    activeSemesterId = activeSemesterId,
                    themeMode = theme,
                    uiDensity = density,
                    defaultCampus = campus,
                    reminderMinutes = reminder,
                    showWeekend = preferences[Keys.SHOW_WEEKENDS] ?: true,
                    showSectionTime = preferences[Keys.SHOW_SECTION_TIMES] ?: true
                )
            )
            val detail = buildList {
                if (invalid.isNotEmpty()) add("未迁移无效字段：${invalid.joinToString()}")
                add("旧设置按键合并，未覆盖新版中已经修改的值")
                add("旧版强调色、动态取色和课程卡片样式在新版暂无等价项")
            }.joinToString("；")
            LegacySettingsMigrationStatus(
                outcome = when (write.outcome) {
                    LegacySettingsWriteOutcome.IMPORTED -> LegacySettingsMigrationOutcome.IMPORTED
                    LegacySettingsWriteOutcome.ALREADY_COMPLETED ->
                        LegacySettingsMigrationOutcome.ALREADY_COMPLETED
                },
                activeSemesterId = write.activeSemesterId,
                detail = detail
            )
        } catch (_: Exception) {
            LegacySettingsMigrationStatus(
                outcome = LegacySettingsMigrationOutcome.FAILED,
                detail = "旧版设置读取失败；原设置文件保持不变"
            )
        } finally {
            readScope.cancel()
        }
    }

    private fun parseCampus(raw: String): CampusType? = when (raw.uppercase()) {
        "CHANGAN", "CHANG_AN" -> CampusType.CHANG_AN
        "YOUYI", "YOU_YI" -> CampusType.YOU_YI
        "TAICANG", "TAI_CANG" -> CampusType.TAI_CANG
        "CUSTOM" -> CampusType.CUSTOM
        else -> null
    }

    private fun parseTheme(raw: String): ThemeMode? = when (raw.uppercase()) {
        "SYSTEM" -> ThemeMode.SYSTEM
        "LIGHT" -> ThemeMode.LIGHT
        "DARK" -> ThemeMode.DARK
        else -> null
    }

    private fun parseDensity(raw: String): UiDensity? = when (raw.uppercase()) {
        "COMPACT" -> UiDensity.COMPACT
        "STANDARD", "NORMAL" -> UiDensity.NORMAL
        "SPACIOUS", "COMFORTABLE" -> UiDensity.SPACIOUS
        else -> null
    }

    private fun <T> invalidValue(name: String, invalid: MutableList<String>): T? {
        invalid += name
        return null
    }

    private object Keys {
        val CAMPUS = stringPreferencesKey("campus")
        val REMINDER_MINUTES = intPreferencesKey("reminder_minutes")
        val SHOW_WEEKENDS = booleanPreferencesKey("show_weekends")
        val ACTIVE_SEMESTER_ID = longPreferencesKey("active_semester_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val UI_DENSITY = stringPreferencesKey("ui_density")
        val SHOW_SECTION_TIMES = booleanPreferencesKey("show_section_times")
    }
}
