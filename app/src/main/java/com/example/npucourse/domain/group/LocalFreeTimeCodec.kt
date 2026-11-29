package com.example.npucourse.domain.group

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Base64

internal data class LocalWeekAvailability(val monday: LocalDate, val name: String, val occupied: List<Boolean>)
internal data class LocalBusyTime(val dayIndex: Int, val startMinute: Int, val endMinute: Int)

/** Five-minute cells are rounded outwards so differing school clocks cannot create a false opening. */
internal object LocalFreeTimeCodec {
    private const val PREFIX = "NPUFREE1:"
    private const val DAY_CELLS = 288
    private const val CELL_COUNT = 7 * DAY_CELLS
    private const val BITMAP_BYTES = CELL_COUNT / 8
    private const val NAME_BYTES = 64
    private val alphabet = Regex("[A-Za-z0-9_-]+")

    fun week(monday: LocalDate, name: String, busy: List<LocalBusyTime>): LocalWeekAvailability {
        require(validMonday(monday))
        require(validName(name))
        val occupied = BooleanArray(CELL_COUNT)
        busy.forEach { time ->
            require(time.dayIndex in 0..6 && time.startMinute in 0..1439 && time.endMinute in (time.startMinute + 1)..1440)
            val day = time.dayIndex * DAY_CELLS
            occupied.fill(true, day + time.startMinute / 5, day + (time.endMinute + 4) / 5)
        }
        return LocalWeekAvailability(monday, name, occupied.toList())
    }

    fun encode(week: LocalWeekAvailability): String {
        require(validMonday(week.monday) && validName(week.name) && week.occupied.size == CELL_COUNT)
        val name = week.name.toByteArray(Charsets.UTF_8)
        val bitmap = ByteArray(BITMAP_BYTES)
        week.occupied.forEachIndexed { index, busy ->
            if (busy) bitmap[index / 8] = (bitmap[index / 8].toInt() or (1 shl (index % 8))).toByte()
        }
        val bytes = ByteBuffer.allocate(5 + name.size + bitmap.size)
            .putInt(Math.toIntExact(week.monday.toEpochDay())).put(name.size.toByte()).put(name).put(bitmap).array()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun decode(text: String): LocalWeekAvailability? = runCatching {
        require(text.length <= 460)
        val code = text.trim()
        require(code.startsWith(PREFIX))
        val payload = code.removePrefix(PREFIX)
        require(alphabet.matches(payload))
        val buffer = ByteBuffer.wrap(Base64.getUrlDecoder().decode(payload))
        require(buffer.remaining() in (6 + BITMAP_BYTES)..(5 + NAME_BYTES + BITMAP_BYTES))
        val date = LocalDate.ofEpochDay(buffer.int.toLong())
        require(validMonday(date))
        val length = buffer.get().toInt()
        require(length in 1..NAME_BYTES && buffer.remaining() == length + BITMAP_BYTES)
        val nameBytes = ByteArray(length).also { buffer.get(it) }
        val name = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(nameBytes)).toString()
        require(validName(name))
        val bitmap = ByteArray(BITMAP_BYTES).also { buffer.get(it) }
        LocalWeekAvailability(date, name, List(CELL_COUNT) { (bitmap[it / 8].toInt() and (1 shl (it % 8))) != 0 })
    }.getOrNull()

    fun isFree(weeks: List<LocalWeekAvailability>, dayIndex: Int, start: Int, end: Int): Boolean {
        if (weeks.isEmpty() || dayIndex !in 0..6 || start !in 0..1439 || end !in (start + 1)..1440) return false
        val day = dayIndex * DAY_CELLS
        return weeks.all { week ->
            week.monday == weeks.first().monday && week.occupied.size == CELL_COUNT &&
                (day + start / 5 until day + (end + 4) / 5).none { week.occupied[it] }
        }
    }

    private fun validName(name: String) =
        name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= NAME_BYTES && name.none(Char::isISOControl)

    private fun validMonday(date: LocalDate) = date.year in 2000..2100 && date.dayOfWeek == DayOfWeek.MONDAY
}
