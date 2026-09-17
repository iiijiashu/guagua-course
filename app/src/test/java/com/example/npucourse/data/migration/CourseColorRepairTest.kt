package com.example.npucourse.data.migration

import com.example.npucourse.domain.model.CourseColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseColorRepairTest {

    @Test
    fun `default blue and legacy hash colors are recolored into the palette`() {
        val rows = listOf(
            CourseColorRepair.CourseColorRow(1, "高等数学", CourseColorPalette.DEFAULT_COLOR_HEX),
            CourseColorRepair.CourseColorRow(2, "大学英语", 0xFF1E5AA8L),
            CourseColorRepair.CourseColorRow(3, "大学物理", 0L)
        )

        val recolors = CourseColorRepair.computeRecolors(rows)

        assertEquals(setOf(1L, 2L, 3L), recolors.keys)
        assertTrue(recolors.values.all { it in CourseColorPalette.colors })
    }

    @Test
    fun `user chosen palette colors are kept untouched`() {
        val rows = listOf(
            CourseColorRepair.CourseColorRow(1, "高等数学", 0xFFC2185BL),
            CourseColorRepair.CourseColorRow(2, "大学英语", 0xFF2E7D32L)
        )

        val recolors = CourseColorRepair.computeRecolors(rows)

        assertTrue(recolors.isEmpty())
    }

    @Test
    fun `same name recolors to the same color and distinct names differ`() {
        val rows = listOf(
            CourseColorRepair.CourseColorRow(1, "高等数学", 0L),
            CourseColorRepair.CourseColorRow(2, "大学英语", 0L),
            CourseColorRepair.CourseColorRow(3, "大学物理", 0L),
            CourseColorRepair.CourseColorRow(4, "高等数学", CourseColorPalette.DEFAULT_COLOR_HEX)
        )

        val recolors = CourseColorRepair.computeRecolors(rows)

        assertEquals(recolors[1L], recolors[4L])
        assertTrue(recolors[1L] != recolors[2L])
        assertTrue(recolors[2L] != recolors[3L])
    }

    @Test
    fun `default blue is not treated as a user chosen color`() {
        assertFalse(CourseColorPalette.isUserChosenColor(CourseColorPalette.DEFAULT_COLOR_HEX))
        assertFalse(CourseColorPalette.isUserChosenColor(0xFF1E5AA8L))
        assertTrue(CourseColorPalette.isUserChosenColor(0xFFC2185BL))
    }
}
