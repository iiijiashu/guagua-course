package com.example.npucourse

import com.example.npucourse.ui.components.courseGridRoom
import com.example.npucourse.ui.components.courseGridTitle
import org.junit.Assert.assertEquals
import org.junit.Test

class CourseGridLabelsTest {
    @Test
    fun `titles are limited to four code points before the ellipsis`() {
        assertEquals("高等数学", courseGridTitle(" 高等数学 "))
        assertEquals("大学生职…", courseGridTitle("大学生职业生涯规划"))
        assertEquals("实验课🧪…", courseGridTitle("实验课🧪进阶"))
    }

    @Test
    fun `room labels extract known building codes and shorten sports venues`() {
        assertEquals("教东B1-302", courseGridRoom("长安校区 教东 B1－302 多媒体教室"))
        assertEquals("翱体副馆", courseGridRoom("C0502翱翔体育馆辅馆羽毛球场地"))
        assertEquals("翱体主馆", courseGridRoom("翱翔体育馆（主馆）"))
        assertEquals("地点待定", courseGridRoom("  "))
        assertEquals("Online", courseGridRoom("Online"))
    }
}
