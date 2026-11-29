package com.example.npucourse.data.preferences

import android.content.Context
import com.example.npucourse.domain.campus.IcSpaceJson
import kotlinx.serialization.Serializable

@Serializable
internal data class BookingPreset(val areaId: Long, val minutes: Int) {
    fun valid(): Boolean = areaId > 0 && minutes in 1..720

    fun applyTo(times: IcSpaceJson.TimeChoices): Pair<String, String>? {
        if (!valid()) return null
        return times.starts.firstNotNullOfOrNull { start ->
            times.ends(start).firstOrNull { IcSpaceJson.durationMinutes(start, it) == minutes }?.let { start to it }
        }
    }
}

internal class BookingPresetStore(context: Context) {
    private val store = CampusDisplayStore(context)
    fun read(key: String): BookingPreset? = store.read<BookingPreset>("preset-$key")?.data?.takeIf(BookingPreset::valid)
    fun save(key: String, areaId: Long, start: String, end: String) {
        val preset = BookingPreset(areaId, IcSpaceJson.durationMinutes(start, end) ?: return)
        if (preset.valid()) store.save("preset-$key", preset)
    }
}
