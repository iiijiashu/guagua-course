package com.example.npucourse.ui.screens.timetable

internal data class TimetableConflictGroup(
    val indices: List<Int>,
    val sections: IntRange
)

/** Connected inclusive section overlaps stack at full day width; adjacency is separate. */
internal fun groupTimetableConflicts(ranges: List<IntRange>): List<TimetableConflictGroup> {
    ranges.forEach { require(it.first <= it.last) { "Invalid timetable range: $it" } }
    val sorted = ranges.withIndex().sortedWith(
        compareBy<IndexedValue<IntRange>>({ it.value.first }, { it.value.last }, { it.index })
    )
    val groups = mutableListOf<TimetableConflictGroup>()
    var position = 0
    while (position < sorted.size) {
        val first = sorted[position].value.first
        var end = sorted[position].value.last
        val indices = mutableListOf(sorted[position].index)
        position++
        while (position < sorted.size && sorted[position].value.first <= end) {
            indices += sorted[position].index
            end = maxOf(end, sorted[position].value.last)
            position++
        }
        groups += TimetableConflictGroup(indices, first..end)
    }
    return groups
}
