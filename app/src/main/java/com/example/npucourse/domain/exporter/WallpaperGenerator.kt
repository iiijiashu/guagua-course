package com.example.npucourse.domain.exporter

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import java.io.File
import java.io.FileOutputStream

object WallpaperGenerator {

    /**
     * 生成 9:16 极简工科美学手机锁屏课表壁纸 (1080 x 2340 高清分辨率)
     */
    fun generateWallpaper(
        context: Context,
        semester: Semester,
        courses: List<Course>,
        targetWeek: Int,
        showWeekend: Boolean = false
    ): Uri {
        val width = 1080
        val height = 2340
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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

        // 3. 绘制 7x12 课表卡片
        val gridTop = topPadding + 80f
        val gridBottom = height - 120f
        val gridLeft = 40f
        val gridRight = width - 40f

        val totalDays = if (showWeekend) 7 else 5
        val colWidth = (gridRight - gridLeft - 60f) / totalDays
        val rowHeight = (gridBottom - gridTop - 40f) / 12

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

        for (c in courses) {
            if (c.weekday > totalDays) continue
            val isActive = c.isActiveInWeek(targetWeek)

            val left = gridLeft + 60f + (c.weekday - 1) * colWidth + 4f
            val right = left + colWidth - 8f
            val top = gridTop + (c.startSection - 1) * rowHeight + 4f
            val bottom = top + c.sectionCount * rowHeight - 8f

            val baseColor = c.colorHex.toInt()
            cardBgPaint.color = if (isActive) {
                baseColor
            } else {
                android.graphics.Color.argb(50, 100, 116, 139)
            }

            val rect = RectF(left, top, right, bottom)
            canvas.drawRoundRect(rect, 14f, 14f, cardBgPaint)

            // 绘制课程名称与教室
            if (isActive) {
                val title = if (c.displayShortTitle.length > 5) c.displayShortTitle.substring(0, 4) + ".." else c.displayShortTitle
                canvas.drawText(title, left + 10f, top + 34f, textPaint)
                canvas.drawText("@${c.room}", left + 10f, bottom - 14f, roomPaint)
            }
        }

        // 4. 导出为本地文件并获取 Uri
        val file = File(context.cacheDir, "npu_timetable_wallpaper.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}
