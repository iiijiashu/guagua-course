package com.example.npucourse

import com.example.npucourse.domain.model.CourseColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseColorPaletteTest {

    @Test
    fun `first pass over palette assigns unique colors per unique name`() {
        val assigner = CourseColorPalette.Assigner()
        val names = (1..CourseColorPalette.colors.size).map { "课程$it" }

        val colors = names.map(assigner::colorFor)

        assertEquals(colors.size, colors.toSet().size)
        assertTrue(colors.all { it in CourseColorPalette.colors })
    }

    @Test
    fun `same name always resolves to the same color`() {
        val assigner = CourseColorPalette.Assigner()

        val first = assigner.colorFor("高等数学")
        val second = assigner.colorFor("高等数学")

        assertEquals(first, second)
    }

    @Test
    fun `assignment wraps around after exhausting the palette`() {
        val assigner = CourseColorPalette.Assigner()

        val wrapped = (1..CourseColorPalette.colors.size + 1)
            .map { assigner.colorFor("课程$it") }
            .last()

        assertEquals(CourseColorPalette.colors[0], wrapped)
    }
}
