package com.example.npucourse

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.npucourse.data.preferences.BackgroundTexture
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.ui.components.NoticeKind
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.issueTone
import com.example.npucourse.ui.screens.today.TodayPanel
import com.example.npucourse.ui.screens.today.todayPanels
import com.example.npucourse.ui.theme.amoledColorScheme
import com.example.npucourse.ui.theme.brandShapes
import com.example.npucourse.ui.theme.themeColorScheme
import com.example.npucourse.ui.theme.withAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class CampusUiRegressionTest {
    @Test fun surfaceContainersAreBrandedInBothModes() {
        val defaultLight = lightColorScheme().surfaceContainer
        val defaultDark = darkColorScheme().surfaceContainer
        for (style in ThemeStyle.entries) {
            assertNotEquals("$style light", defaultLight, themeColorScheme(style, dark = false).surfaceContainer)
            assertNotEquals("$style dark", defaultDark, themeColorScheme(style, dark = true).surfaceContainer)
        }
        assertEquals(Color(0xFF3A5AE8), themeColorScheme(ThemeStyle.PAPER, dark = false).primary)
    }

    @Test fun primaryActionButtonsMeetWcagAaContrastAcrossThemes() {
        for (style in ThemeStyle.entries) {
            for (dark in listOf(false, true)) {
                val scheme = themeColorScheme(style, dark = dark)
                val ratio = contrastRatio(scheme.primary, scheme.onPrimary)
                assertTrue("$style dark=$dark contrast $ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    @Test fun amoledModeOverridesSurfaceContainersToPureAndLowOledGrays() {
        val base = themeColorScheme(ThemeStyle.PAPER, dark = true)
        val amoled = amoledColorScheme(base)
        assertEquals(Color.Black, amoled.background)
        assertEquals(Color.Black, amoled.surfaceContainerLowest)
        assertTrue(relativeLuminance(amoled.surfaceContainer) < 0.01)
        assertTrue(relativeLuminance(amoled.surfaceContainerHigh) < 0.02)
        assertTrue(relativeLuminance(amoled.surfaceContainerHighest) < 0.03)
    }

    @Test fun paperPastelAndNightHaveDistinctDarkPrimaryColors() {
        val primaries = listOf(ThemeStyle.PAPER, ThemeStyle.PASTEL, ThemeStyle.NIGHT, ThemeStyle.AOXIANG, ThemeStyle.BAMBOO)
            .map { themeColorScheme(it, dark = true).primary }
        assertEquals(primaries.size, primaries.toSet().size)
    }

    @Test fun customAccentPreservesContrastAndTextureCatalogIsNonEmpty() {
        val accents = listOf(0xFF1A4B8CL, 0xFF1E6B52L, 0xFFB84C1CL, 0xFF9C3866L, 0xFF60439BL)
        for (accent in accents) {
            for (dark in listOf(false, true)) {
                val scheme = themeColorScheme(ThemeStyle.PAPER, dark).withAccentColor(accent, dark)
                assertTrue(contrastRatio(scheme.primary, scheme.onPrimary) >= 4.5)
            }
        }
        assertEquals(5, BackgroundTexture.entries.size)
        assertNotEquals(brandShapes(8).medium, brandShapes(20).medium)
    }

    @Test fun channelIssuesAndBookingNoticesUseSemanticTones() {
        val channels = mapOf(
            CampusChannelState.Verify to StatusTone.Warning,
            CampusChannelState.SeparateLogin to StatusTone.Warning,
            CampusChannelState.SelectDorm to StatusTone.Warning,
            CampusChannelState.Unavailable to StatusTone.Error,
            CampusChannelState.Ready to null,
            CampusChannelState.Checking to null,
            CampusChannelState.Queued to null,
            CampusChannelState.Deferred to null,
        )
        assertEquals(channels, CampusChannelState.entries.associateWith { it.issueTone() })
        assertEquals(StatusTone.Success, NoticeKind.SUCCESS.tone)
        assertEquals(StatusTone.Info, NoticeKind.PENDING.tone)
        assertEquals(StatusTone.Error, NoticeKind.ERROR.tone)
    }

    @Test fun todaysReminderPanelsAppearEvenWithoutParcels() {
        val reminders = listOf(TodayPanel.CampusTrip, TodayPanel.LocalReminders, TodayPanel.Exam)
        assertEquals(reminders, todayPanels(hasParcels = false))
        assertEquals(reminders + TodayPanel.Parcels, todayPanels(hasParcels = true))
        assertEquals(
            listOf(TodayPanel.Exam),
            todayPanels(hasParcels = false, showCampusTrip = false, showCampusReminders = false),
        )
        assertEquals(
            listOf(TodayPanel.Exam, TodayPanel.Parcels),
            todayPanels(hasParcels = true, showCampusTrip = false, showCampusReminders = false),
        )
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }
}

