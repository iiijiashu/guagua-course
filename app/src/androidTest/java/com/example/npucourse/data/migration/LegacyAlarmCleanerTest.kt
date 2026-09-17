package com.example.npucourse.data.migration

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.notification.CourseAlarmReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyAlarmCleanerTest {

    @Test
    fun cancelsExact201PendingIntentIdentityAndClearsRegistry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val uri = Uri.parse("npucourse://course-reminder/123/7")
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, CourseAlarmReceiver::class.java).apply { data = uri },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        preferences.edit().putStringSet(KEY_URIS, setOf(uri.toString())).commit()

        val result = LegacyAlarmCleaner.cleanup(context)
        val remaining = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, CourseAlarmReceiver::class.java).apply { data = uri },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )

        assertEquals(LegacyAlarmCleanupOutcome.CLEANED, result.outcome)
        assertEquals(1, result.cancelledCount)
        assertNull(remaining)
        assertTrue(preferences.getStringSet(KEY_URIS, emptySet()).orEmpty().isEmpty())
    }

    @Test
    fun preservesMalformedRegistryIdentityForVisibleRetry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        preferences.edit().putStringSet(KEY_URIS, setOf("https://unexpected.example/alarm")).commit()

        val result = LegacyAlarmCleaner.cleanup(context)

        assertEquals(LegacyAlarmCleanupOutcome.PARTIAL_FAILURE, result.outcome)
        assertEquals(1, result.remainingCount)
        assertEquals(
            setOf("https://unexpected.example/alarm"),
            preferences.getStringSet(KEY_URIS, emptySet())
        )
        preferences.edit().clear().commit()
    }

    private companion object {
        const val PREFS_NAME = "course_alarm_registry"
        const val KEY_URIS = "scheduled_alarm_uris"
    }
}
