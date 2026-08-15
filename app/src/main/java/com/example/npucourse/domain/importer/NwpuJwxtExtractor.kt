package com.example.npucourse.domain.importer

import android.webkit.WebView
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.WeekMode
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

object NwpuJwxtExtractor {

    /**
     * 针对西工大新老教务系统（微服务/翱翔门户/正方）的高鲁棒性 DOM 抓取脚本
     */
    const val INJECT_EXTRACTOR_JS = """
    (function() {
        try {
            function clean(text) {
                if (!text) return "";
                return text.replace(/\s+/g, " ").trim();
            }

            var records = [];
            var seen = {};

            // 1. 尝试探测新版微服务/正方/翱翔微应用中的全局 JSON 数据对象
            if (window.__INITIAL_STATE__ && window.__INITIAL_STATE__.courses) {
                // 优先直接使用前端 State
            }

            // 2. 遍历标准课表网格单元格 (table/td/div)
            var cells = document.querySelectorAll("td, div[class*='course'], div[class*='kbcx'], div[class*='cell']");

            cells.forEach(function(cell) {
                var text = clean(cell.innerText || cell.textContent || "");
                if (text.length < 4 || text.indexOf("周") === -1) return;

                // 匹配包含周次和节次的典型课程段落
                // 如: 高等数学 (1~16周) 张老师 教北101 (1-2节)
                // 或: 机械原理 (1-8周(单)) 李教授 玛院A102 (3-4节)
                var lines = text.split("\n").map(clean).filter(function(l) { return l.length > 0; });
                if (lines.length === 0) return;

                // 探测星期 (根据所属 column 或父级 table cell 索引)
                var weekday = 1;
                var parentTd = cell.closest("td");
                if (parentTd && parentTd.cellIndex) {
                    weekday = parentTd.cellIndex;
                }

                // 正则捕获 (周次) 与 (节次)
                var weekMatch = text.match(/\(([^()]*周[^()]*)\)|（([^（）]*周[^（）]*)）/);
                var secMatch = text.match(/\((\d+)(?:\s*[-~～至]\s*(\d+))?\s*节\)|（(\d+)(?:\s*[-~～至]\s*(\d+))?\s*节）/);

                if (weekMatch && secMatch) {
                    var weekStr = weekMatch[1] || weekMatch[2] || "";
                    var startSec = parseInt(secMatch[1] || secMatch[3], 10);
                    var endSec = parseInt(secMatch[2] || secMatch[4] || secMatch[1] || secMatch[3], 10);

                    // 课程名通常是第一行或周次前面的文字
                    var courseName = lines[0];
                    if (courseName.indexOf("周") !== -1 && lines.length > 1) {
                        courseName = lines[1];
                    }

                    // 教室与教师探测
                    var room = "未填写";
                    var teacher = "未填写";
                    lines.forEach(function(l) {
                        if (l.match(/(?:教[东西南北]|玛院|公字楼|毅字楼|学院楼|楼|馆|室|机房|\d{3})/)) {
                            room = l;
                        } else if (l.match(/(?:教授|老师|讲师|副教授|博士)/) || (l.length >= 2 && l.length <= 4 && l !== courseName && l !== room)) {
                            teacher = l;
                        }
                    });

                    var key = [courseName, weekday, startSec, endSec, weekStr, room].join("|");
                    if (!seen[key]) {
                        seen[key] = true;
                        records.push({
                            name: courseName,
                            weekday: Math.max(1, Math.min(7, weekday)),
                            startSection: startSec,
                            endSection: endSec,
                            weekText: weekStr,
                            room: room,
                            teacher: teacher
                        });
                    }
                }
            });

            return JSON.stringify({
                ok: true,
                count: records.length,
                records: records
            });
        } catch(e) {
            return JSON.stringify({ ok: false, error: e.message });
        }
    })();
    """

    /**
     * 在 WebView 中异步执行抽取
     */
    suspend fun extractFromWebView(webView: WebView, semesterId: Long): Result<List<Course>> =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(INJECT_EXTRACTOR_JS) { rawJson ->
                try {
                    if (rawJson.isNullOrBlank() || rawJson == "null") {
                        continuation.resume(Result.failure(Exception("网页未返回课表数据，请确认已进入个人课表页面")))
                        return@evaluateJavascript
                    }

                    val unescaped = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                        JSONTokener(rawJson).nextValue().toString()
                    } else rawJson

                    val jsonObj = JSONObject(unescaped)
                    if (!jsonObj.optBoolean("ok", false)) {
                        val errMsg = jsonObj.optString("error", "未能成功抓取课表")
                        continuation.resume(Result.failure(Exception(errMsg)))
                        return@evaluateJavascript
                    }

                    val jsonArray = jsonObj.getJSONArray("records")
                    val courseList = mutableListOf<Course>()

                    for (i in 0 until jsonArray.length()) {
                        val item = jsonArray.getJSONObject(i)
                        val name = item.getString("name").trim()
                        val weekday = item.getInt("weekday")
                        val startSec = item.getInt("startSection")
                        val endSec = item.getInt("endSection")
                        val weekText = item.getString("weekText")
                        val room = item.optString("room", "未填写")
                        val teacher = item.optString("teacher", "未填写")

                        val parsedWeek = WeekRuleParser.parse(weekText)
                        if (parsedWeek != null) {
                            courseList.add(
                                Course(
                                    semesterId = semesterId,
                                    name = name,
                                    room = room,
                                    teacher = teacher,
                                    weekday = weekday,
                                    startSection = startSec,
                                    endSection = endSec,
                                    startWeek = parsedWeek.startWeek,
                                    endWeek = parsedWeek.endWeek,
                                    weekMode = parsedWeek.weekMode,
                                    customWeeks = parsedWeek.customWeeks,
                                    colorHex = generateColor(name)
                                )
                            )
                        }
                    }

                    if (courseList.isEmpty()) {
                        continuation.resume(Result.failure(Exception("课表页面已定位，但未识别到具体课程，请检查是否处于非教学周")))
                    } else {
                        continuation.resume(Result.success(courseList))
                    }
                } catch (e: Exception) {
                    continuation.resume(Result.failure(e))
                }
            }
        }

    private fun generateColor(name: String): Long {
        val colors = listOf(
            0xFF2962FFL, 0xFF00C853L, 0xFFFF6D00L, 0xFFAA00FFL,
            0xFF00B8D4L, 0xFFFFD600L, 0xFF304FFEL, 0xFFFF1744L,
            0xFF00BFA5L, 0xFF6200EAL, 0xFFFFAB00L, 0xFF0091EAL
        )
        val hash = Math.abs(name.hashCode())
        return colors[hash % colors.size]
    }
}
