package com.example.npucourse.data.migration

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.UiDensity
import com.example.npucourse.domain.model.CampusType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacySettingsMigratorTest {

    @Test
    fun migratesCompatible201PreferencesAndKeepsActiveSemesterId() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val legacyFile = context.preferencesDataStoreFile("npu_course_settings")
        val targetFile = context.preferencesDataStoreFile("app_settings")
        legacyFile.delete()
        targetFile.delete()

        val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val legacyStore = PreferenceDataStoreFactory.create(scope = writerScope) { legacyFile }
        legacyStore.edit { preferences ->
            preferences[stringPreferencesKey("campus")] = "YOUYI"
            preferences[intPreferencesKey("reminder_minutes")] = 30
            preferences[booleanPreferencesKey("show_weekends")] = false
            preferences[longPreferencesKey("active_semester_id")] = 42L
            preferences[stringPreferencesKey("theme_mode")] = "DARK"
            preferences[stringPreferencesKey("ui_density")] = "STANDARD"
            preferences[booleanPreferencesKey("show_section_times")] = false
        }
        writerScope.cancel()
        writerScope.coroutineContext[Job]?.join()

        val repository = SettingsRepository(context)
        repository.setThemeMode(ThemeMode.LIGHT)
        val first = LegacySettingsMigrator.migrateIfNeeded(context, repository)
        val settings = repository.settingsFlow.first()
        val second = LegacySettingsMigrator.migrateIfNeeded(context, repository)

        assertEquals(LegacySettingsMigrationOutcome.IMPORTED, first.outcome)
        assertEquals(42L, first.activeSemesterId)
        assertEquals(CampusType.YOU_YI, settings.defaultCampus)
        assertEquals(30, settings.reminderMinutes)
        assertEquals(false, settings.showWeekend)
        assertEquals(false, settings.showSectionTime)
        assertEquals(ThemeMode.LIGHT, settings.themeMode)
        assertEquals(UiDensity.NORMAL, settings.uiDensity)
        assertEquals(LegacySettingsMigrationOutcome.ALREADY_COMPLETED, second.outcome)
        assertEquals(42L, second.activeSemesterId)
    }
}
