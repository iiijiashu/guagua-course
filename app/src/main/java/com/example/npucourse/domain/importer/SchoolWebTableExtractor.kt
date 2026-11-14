package com.example.npucourse.domain.importer

import android.webkit.WebView
import com.example.npucourse.domain.school.SchoolCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

data class SchoolWebTableResult(
    val csv: String,
    val rowCount: Int,
    val issues: List<String>,
    /** DOM access cannot establish whether other pages/weeks/semesters exist. */
    val isComplete: Boolean = false
)

/** Reads an already-open course list; does not call APIs, inspect login fields or submit forms. */
object SchoolWebTableExtractor {
    suspend fun extract(webView: WebView, schoolId: String): Result<SchoolWebTableResult> = try {
        if (schoolId == "wdu") WduTimetableExtractor.extract(webView) else Result.success(withContext(Dispatchers.Main) {
            val school = SchoolCatalog.find(schoolId) ?: error("未找到学校配置")
            require(school.allowsTimetableRead(webView.url)) { "当前网页尚未验证为该校安全课表来源，请从官方入口导出文件后导入。" }
            val expectedUrl = webView.url
            val script = SCRIPT.replace("__ALLOWED_HOSTS__", org.json.JSONArray(school.allowedHosts.toList()).toString())
                .replace("__GMU_GRID_READER__", if (schoolId == "gmu") GmuTimetableGrid.SCRIPT else "null")
            val raw = withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<String> { continuation ->
                    webView.evaluateJavascript(script) { value ->
                        if (continuation.isActive) continuation.resume(value ?: "null")
                    }
                }
            } ?: error("网页读取超时，请等待课表加载完成后重试。")
            require(webView.url == expectedUrl) { "页面已跳转，请打开课表后重新读取。" }
            decode(raw)
        })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    internal fun decode(raw: String): SchoolWebTableResult {
        require(raw.length <= 2_000_000) { "网页课表超过读取上限，请导出文件后导入。" }
        val decoded = JSONTokener(raw).nextValue()
        val result = if (decoded is String) JSONObject(decoded) else decoded as? JSONObject
            ?: error("未能读取网页表格")
        if (!result.optBoolean("ok")) {
            error(when (result.optString("code")) {
                "MULTIPLE_TABLES" -> "页面包含多份课程表，请仅打开需要导入的那份，或导出文件后选择。"
                "MERGED_CELLS" -> "网页含合并单元格，请导出 Excel 文件以保留表格结构。"
                "MISALIGNED_ROW" -> "网页明细行与表头列数不同，请导出文件保留原始结构。"
                "TOO_LARGE" -> "网页课表超过读取上限，请导出文件后导入。"
                "UNSUPPORTED_PAGE" -> "当前网页不是已允许的学校 HTTPS 来源。"
                "COURSE_SELECTION" -> "当前是选课列表，不能当作个人课表导入。请打开“我的课表”或“课表查询”；若选课期间学校关闭了查询，请稍后重试，已有本地课表会保留。"
                "LOGIN_PAGE" -> "请先完成教务登录，再点“教务首页”打开个人课表。"
                "PORTAL_PAGE" -> "当前仍在教务门户，请先点右上角“教务首页”，再打开“我的课表”后读取。选课列表不会作为个人课表导入。"
                "GMU_LOADING" -> "课表尚未加载完成，请等待学校课表显示后重试。"
                "GMU_FILTERED_WEEKS" -> "当前课表筛选了部分周次。请清空网页的起止周次，显示全学期后再读取。"
                "GMU_GRID_FORMAT" -> "学校课表中有尚不能确认的节次、周次或备注，已停止读取以免漏课。请保留当前页面并反馈。"
                else -> "未找到课程名称和时间字段组成的明细表。请打开课程列表，或导出 Excel 后导入。"
            })
        }
        // WebView 返回的 JSON 缺字段或数值越界时，统一给出可操作的中文提示。
        val count = runCatching { result.getInt("rowCount") }.getOrElse {
            error("网页课表数据不完整，请刷新页面后重试")
        }
        val csv = runCatching { result.getString("csv") }.getOrElse {
            error("网页课表数据不完整，请刷新页面后重试")
        }
        require(count in 1..30_000 && csv.isNotBlank() && csv.length <= 800_000) {
            "网页课表数据不完整，请刷新页面后重试"
        }
        val summary = if (result.optString("format") == "gmu-grid")
            "已读取学校 ${result.optString("term")} 课表：${result.optInt("scheduledCount")} 条排课、${result.optInt("unscheduledCount")} 条未安排时间记录。请核对目标学期、课程和作息后确认。"
        else "仅读取当前页面中的课程明细，未验证分页、未加载内容及全学期完整性。请核对后再确认替换。"
        return SchoolWebTableResult(csv, count, listOf(summary))
    }

    internal const val SCRIPT = """
        (function() {
            var hosts = __ALLOWED_HOSTS__;
            if (location.protocol !== 'https:' || (location.port && location.port !== '443') || hosts.indexOf(location.hostname) < 0) {
                return JSON.stringify({ok:false,code:'UNSUPPORTED_PAGE'});
            }
            function normalized(s) { return String(s || '').replace(/[\s\u3000]/g, ''); }
            function quote(s) { return '"' + String(s).replace(/"/g, '""') + '"'; }
            function text(cell) { return String(cell.innerText || '').trim(); }
            function visible(el) { return el.getClientRects().length > 0; }
            // Teaching portals often put the active page inside a same-origin frame.
            // Never cross an origin, read a hidden frame, or inspect account documents.
            var documents = [], tables = [], tooLarge = false, loginPage = false;
            var readGmuGrid=__GMU_GRID_READER__, gmuGrids=[];
            var portalRoot = location.hostname === 'gmu.jw.chaoxing.com' && /^\/admin\/?$/.test(location.pathname || '');
            function collect(doc, depth) {
                if (documents.indexOf(doc) >= 0) return;
                if (documents.length >= 12 || depth > 3) { tooLarge = true; return; }
                documents.push(doc);
                if (Array.from(doc.querySelectorAll('input[type="password"]')).some(visible)) {
                    if (depth === 0) loginPage = true;
                    return;
                }
                if (readGmuGrid) {
                    var gmuResult=readGmuGrid(doc);
                    if (gmuResult) { gmuGrids.push(gmuResult); return; }
                }
                // The selection landing page is not a personal timetable. Only its
                // visible same-origin child page may provide course data.
                var localTables = portalRoot && depth === 0 ? [] : doc.querySelectorAll('table');
                for (var i=0; i<localTables.length; i++) {
                    if (tables.length >= 100) { tooLarge=true; return; }
                    tables.push(localTables[i]);
                }
                var frames = doc.querySelectorAll('iframe,frame');
                if (frames.length > 32) { tooLarge=true; return; }
                for (var f=0; f<frames.length; f++) {
                    if (!visible(frames[f])) continue;
                    try {
                        var childLocation = frames[f].contentWindow.location;
                        if (childLocation.protocol !== location.protocol || childLocation.hostname !== location.hostname ||
                            (childLocation.port || '443') !== (location.port || '443') ||
                            /^\/admin\/(login|scanlogin|caslogin|forgetpass)(\/|;|$)/i.test(childLocation.pathname)) continue;
                        if (frames[f].contentDocument) collect(frames[f].contentDocument, depth+1);
                    } catch (_) { /* Browser-enforced cross-origin boundary. */ }
                }
            }
            collect(document, 0);
            if (loginPage) return JSON.stringify({ok:false,code:'LOGIN_PAGE'});
            if (tooLarge) return JSON.stringify({ok:false,code:'TOO_LARGE'});
            if (gmuGrids.length) return JSON.stringify(gmuGrids.length===1 ? gmuGrids[0] : {ok:false,code:'MULTIPLE_TABLES'});
            var matches = [], oversized = false, selection = false;
            for (var t=0; t<tables.length; t++) {
                var table = tables[t];
                if (!visible(table) || table.querySelector('table')) continue;
                var rows = table.rows;
                if (!rows) continue;
                if (rows.length > 30001) { oversized=true; continue; }
                for (var h=0; h<Math.min(rows.length, 20); h++) {
                    if (!visible(rows[h])) continue;
                    var cells = rows[h].cells;
                    if (!cells || cells.length > 64) continue;
                    var headers = Array.from(cells).map(function(c) { return normalized(text(c)); });
                    var name = headers.some(function(s) { return /^(课程名称|课程名|科目|课程)$/.test(s); });
                    var time = headers.some(function(s) { return /^(上课时间|授课时间|星期|星期几|周几|日期|上课日期)$/.test(s); });
                    if (name && time) {
                        if (headers.some(function(s) { return /选课|退课|选退|可选人数|剩余容量|课程容量|已选人数|余量/.test(s); })) selection = true;
                        else matches.push({table:table,header:h});
                        break;
                    }
                }
            }
            if (oversized) return JSON.stringify({ok:false,code:'TOO_LARGE'});
            if (selection) return JSON.stringify({ok:false,code:'COURSE_SELECTION'});
            if (matches.length !== 1) return JSON.stringify({ok:false,code:matches.length ? 'MULTIPLE_TABLES' : portalRoot ? 'PORTAL_PAGE' : 'NO_COURSE_TABLE'});
            var match = matches[0], output = [], length=0;
            var columnCount=match.table.rows[match.header].cells.length;
            for (var r=match.header; r<match.table.rows.length; r++) {
                var row = match.table.rows[r];
                if (!visible(row)) continue;
                var values=[];
                if (row.cells.length > 64) return JSON.stringify({ok:false,code:'TOO_LARGE'});
                if (row.cells.length !== columnCount) return JSON.stringify({ok:false,code:'MISALIGNED_ROW'});
                for (var c=0; c<row.cells.length; c++) {
                    var cell = row.cells[c];
                    if (cell.rowSpan !== 1 || cell.colSpan !== 1) return JSON.stringify({ok:false,code:'MERGED_CELLS'});
                    var value=text(cell);
                    if (value.length > 4000) return JSON.stringify({ok:false,code:'TOO_LARGE'});
                    values.push(quote(value));
                }
                var line=values.join(','); length += line.length + 2;
                if (length > 800000) return JSON.stringify({ok:false,code:'TOO_LARGE'});
                output.push(line);
            }
            if (output.length < 2) return JSON.stringify({ok:false,code:'NO_COURSE_TABLE'});
            return JSON.stringify({ok:true,csv:output.join('\r\n'),rowCount:output.length-1});
        })()
    """
}
