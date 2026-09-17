package com.example.npucourse.widget

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetProviderIdentityTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun legacyProviderComponentNamesRemainRegisteredWithGlanceMetadata() {
        assertProvider(
            providerClass = TodayScheduleWidgetProvider::class.java,
            expectedName = "com.example.npucourse.widget.TodayScheduleWidgetProvider",
            expectedMetadata = R.xml.widget_today_info
        )
        assertProvider(
            providerClass = NextCourseWidgetProvider::class.java,
            expectedName = "com.example.npucourse.widget.NextCourseWidgetProvider",
            expectedMetadata = R.xml.widget_next_info
        )
    }

    @Suppress("DEPRECATION")
    private fun assertProvider(
        providerClass: Class<*>,
        expectedName: String,
        expectedMetadata: Int
    ) {
        val receiver = context.packageManager.getReceiverInfo(
            ComponentName(context, providerClass),
            PackageManager.GET_META_DATA
        )

        assertEquals(expectedName, receiver.name)
        assertNotNull(receiver.metaData)
        assertEquals(
            expectedMetadata,
            receiver.metaData.getInt("android.appwidget.provider")
        )
    }
}
