package com.example.npucourse.domain.exporter

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId

object WallpaperGenerator {

    /**
     * 生成手机锁屏课表壁纸 (1080 x 2340 高清分辨率)
     */
    fun generateWallpaper(
        context: Context,
        semester: Semester,
        courses: List<Course>,
        targetWeek: Int,
        showWeekend: Boolean = true,
        overrides: List<CourseOverride> = emptyList()
    ): Uri {
        val weekDate = Instant.ofEpochMilli(semester.startMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .plusWeeks((targetWeek - 1).toLong())
        val resolved = CourseOccurrenceResolver.forWeek(semester, courses, overrides, targetWeek, weekDate)
        require(resolved.issues.isEmpty()) { "课程或调课记录存在异常，请检查后再导出" }
        val width = 1080
        val height = 2340
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
        val canvas = Canvas(bitmap)

        // 1. 背景渐变 (深邃西工大三航深蓝渐变)
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(
                    android.graphics.Color.parseColor("#0F172A"),
                    android.graphics.Color.parseColor("#1E293B"),
                    android.graphics.Color.parseColor("#0A0F1D")
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 2. 绘制顶部标题与西工大二次元水印
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 52f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#94A3B8")
            textSize = 28f
        }

        val topPadding = 260f // 避开系统锁屏时钟区域
        canvas.drawText("${semester.name} · 第 ${targetWeek} 周", 60f, topPadding, titlePaint)
        canvas.drawText("NORTHWESTERN POLYTECHNICAL UNIVERSITY · NPU COURSE", 60f, topPadding + 44f, subPaint)

        // 3. Draw a profile-aware timetable grid.
        val gridTop = topPadding + 80f
        val gridBottom = height - 120f
        val gridLeft = 40f
        val gridRight = width - 40f

        val totalDays = if (showWeekend) 7 else 5
        val colWidth = (gridRight - gridLeft - 60f) / totalDays
        val totalSections = ScheduleConfig.getSchedule(semester.scheduleProfile, weekDate).size
        val rowHeight = (gridBottom - gridTop - 40f) / totalSections

        val dayNames = listOf("一", "二", "三", "四", "五", "六", "日")
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#CBD5E1")
            textSize = 24f
            textAlign = Paint.Align.CENTER
        }

        // 绘制星期表头
        for (d in 0 until totalDays) {
            val cx = gridLeft + 60f + d * colWidth + colWidth / 2f
            canvas.drawText("周${dayNames[d]}", cx, gridTop - 15f, headerPaint)
        }

        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val roomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#F1F5F9")
            textSize = 18f
        }

        for (occurrence in resolved.occurrences) {
            if (occurrence.weekday > totalDays) continue
            val c = occurrence.course

            val left = gridLeft + 60f + (occurrence.weekday - 1) * colWidth + 4f
            val right = left + colWidth - 8f
            val top = gridTop + (occurrence.startSection - 1) * rowHeight + 4f
            val bottom = top + (occurrence.endSection - occurrence.startSection + 1) * rowHeight - 8f

            val baseColor = c.colorHex.toInt()
            cardBgPaint.color = baseColor

            val rect = RectF(left, top, right, bottom)
            canvas.drawRoundRect(rect, 14f, 14f, cardBgPaint)

            // 绘制课程名称与教室
            val title = if (c.displayShortTitle.length > 5) c.displayShortTitle.substring(0, 4) + ".." else c.displayShortTitle
            canvas.drawText(title, left + 10f, top + 34f, textPaint)
            canvas.drawText("@${occurrence.room}", left + 10f, bottom - 14f, roomPaint)
        }

        // 4. 导出为本地文件并获取 Uri
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "npu_timetable_wallpaper.png")
        FileOutputStream(file).use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "壁纸写入失败" }
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } finally {
            bitmap.recycle()
        }
    }
}
