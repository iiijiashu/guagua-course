package com.example.npucourse.data.preferences

import android.content.Context
import androidx.core.content.edit
import com.example.npucourse.domain.campus.BusDayType
import com.example.npucourse.domain.campus.NpuBusSchedule
import java.time.LocalDate

internal class BusDayPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("bus_day_override", Context.MODE_PRIVATE)

    fun override(date: LocalDate): BusDayType? =
        BusDayType.entries.firstOrNull { it.name == preferences.getString(date.toString(), null) }

    fun dayType(date: LocalDate): BusDayType = override(date) ?: NpuBusSchedule.defaultDayTypeOf(date)

    fun set(date: LocalDate, type: BusDayType?) {
        preferences.edit { putString(date.toString(), type?.name) }
    }
}
