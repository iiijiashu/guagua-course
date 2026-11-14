package com.example.npucourse.domain.importer

import android.webkit.WebView
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Exact official exam route, current visible rows only, no private student ID in code. */
object NwpuExamWebExtractor {
    const val EXAM_URL = "https://jwxt.nwpu.edu.cn/student/for-std/exam-arrange"
    private val examPath = Regex("^/student/for-std/exam-arrange(?:/info/[A-Za-z0-9_-]{1,128})?/?$")

    fun isOfficialStudentPage(url: String?): Boolean = runCatching {
        if (url == null || url.length > 4096) return@runCatching false
        val uri = URI(url)
        uri.scheme == "https" && uri.host == "jwxt.nwpu.edu.cn" && uri.port in listOf(-1, 443) &&
            uri.userInfo == null && uri.rawPath == uri.path && examPath.matches(uri.path)
    }.getOrDefault(false)

    private const val OFFICIAL_PAGE = """
        function official(win) {
            return win.location.origin === 'https://jwxt.nwpu.edu.cn' &&
                /^\/student\/for-std\/exam-arrange(?:\/info\/[A-Za-z0-9_-]{1,128})?\/?${'$'}/.test(win.location.pathname);
        }
    """

    private const val VISIBLE_ELEMENT = """
        function visible(el) {
            if(!el || !el.getClientRects().length) return false;
            var win = el.ownerDocument.defaultView, current = el, depth = 0;
            while(current && current.nodeType === 1) {
                if(++depth > 80) throw new Error('size');
                var style = win.getComputedStyle(current);
                if(current.hidden || current.getAttribute('aria-hidden') === 'true' ||
                    style.display === 'none' || style.visibility === 'hidden' || style.visibility === 'collapse' ||
                    style.opacity === '0' || current.classList.contains('hide')) return false;
                current = current.parentElement;
            }
            return true;
        }
    """

    // The route alone can show a login/error page or a shell that has yet to render the table.
    internal const val READY_SCRIPT = """
        (function() {
            $OFFICIAL_PAGE
            $VISIBLE_ELEMENT
            function usable(doc, depth) {
                if(doc.querySelector('input[type="password"],form[action*="cas/login"]')) return false;
                var exam = doc.querySelector('#exams.exam-table');
                if(visible(exam) && exam.rows.length <= 500 &&
                    Array.from(exam.rows).some(function(row) {
                        if(!visible(row)) return false;
                        if(row.getAttribute('data-finished') === 'false') return true;
                        var marker = row.querySelector('.no-data-text');
                        return row.matches('.tr-empty') && visible(marker) &&
                            marker.innerText.replace(/\s+/g,'') === '暂无"未结束"的考试安排';
                    })) return true;
                var tables = doc.querySelectorAll('table');
                if(tables.length > 30) return false;
                if(Array.from(tables).some(function(table) {
                    if(table === exam || !visible(table) || table.rows.length > 500) return false;
                    var headings = Array.from(table.rows).filter(visible).slice(0,5).map(function(row) { return row.innerText; }).join(' ');
                    return /考试/.test(headings) && /课程/.test(headings);
                })) return true;
                if(depth >= 2) return false;
                var frames = doc.querySelectorAll('iframe');
                if(frames.length > 20) return false;
                return Array.from(frames).some(function(frame) {
                    try {
                        return visible(frame) && frame.contentDocument &&
                            official(frame.contentWindow) && usable(frame.contentDocument, depth + 1);
                    } catch(e) { return false; }
                });
            }
            return official(window) && document.readyState !== 'loading' && usable(document, 0);
        })();
    """

    suspend fun awaitReady(webView: WebView, url: String): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!isOfficialStudentPage(url)) return@withContext false
        withTimeoutOrNull(8_000) {
            while (webView.url == url) {
                val ready = withTimeoutOrNull(750) {
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        webView.evaluateJavascript(READY_SCRIPT) { value ->
                            if (continuation.isActive) continuation.resume(value == "true")
                        }
                    }
                }
                if (ready == true) return@withTimeoutOrNull webView.url == url
                delay(250)
            }
            false
        } ?: false
    }

    internal const val SCRIPT = """
        (function() {
            $OFFICIAL_PAGE
            $VISIBLE_ELEMENT
            if(!official(window)) return JSON.stringify({error:'请打开官方教务系统中的考试安排页面'});
            var tables = [], officialTables = [], count = 0;
            function text(el) {
                var value = (el && el.innerText || '').trim();
                count += value.length;
                if(value.length > 512 || count > 300000) throw new Error('size');
                return value;
            }
            function collect(doc, depth) {
                var allTables = Array.from(doc.querySelectorAll('table'));
                if(allTables.length > 30) throw new Error('size');
                allTables.forEach(function(table) {
                    if(!visible(table)) return;
                    var rows = Array.from(table.rows);
                    if(rows.length > 500) throw new Error('size');
                    if(table.matches('#exams.exam-table')) {
                        var result = {rows:[], emptyMarkerVisible:false};
                        rows.forEach(function(row) {
                            if(!visible(row)) return;
                            var cells = Array.from(row.cells);
                            if(row.matches('tr.tr-empty')) {
                                if(cells.length === 1 && cells[0].colSpan === 3) {
                                    var marker = row.querySelector('.no-data-text');
                                    if(visible(marker) && text(marker).replace(/\s+/g,'') === '暂无"未结束"的考试安排')
                                        result.emptyMarkerVisible = true;
                                }
                                return;
                            }
                            if(row.getAttribute('data-finished') === 'true') return;
                            if(row.getAttribute('data-finished') !== 'false' || cells.length !== 3 ||
                                cells.some(function(cell){return cell.rowSpan !== 1 || cell.colSpan !== 1;}))
                                throw new Error('dialect');
                            var time = cells[0].querySelector('div.time');
                            var courseBlock = cells[1].querySelector('div');
                            var course = courseBlock && courseBlock.querySelector('span:not(.tag-span)');
                            var places = [];
                            Array.from(cells[0].children).forEach(function(child) {
                                if(child === time || child.tagName !== 'DIV') return;
                                Array.from(child.querySelectorAll('span')).forEach(function(span){
                                    if(visible(span)) { var value = text(span); if(value) places.push(value); }
                                });
                            });
                            var room = places.join(' ');
                            if(room.length > 512) throw new Error('size');
                            result.rows.push({courseName:text(course),time:text(time),room:room,visible:true,finished:false});
                        });
                        officialTables.push(result);
                        return;
                    }
                    var headings = rows.filter(visible).slice(0,5).map(function(row){return text(row);}).join(' ');
                    if(!/考试/.test(headings) || !/课程/.test(headings)) return;
                    if(tables.length >= 30) throw new Error('size');
                    tables.push(rows.filter(visible).map(function(row) {
                        if(row.cells.length > 32) throw new Error('size');
                        return Array.from(row.cells).map(function(cell) {
                            if(cell.rowSpan !== 1 || cell.colSpan !== 1) throw new Error('merged');
                            return text(cell);
                        });
                    }));
                });
                if(depth < 2) {
                    var frames = Array.from(doc.querySelectorAll('iframe'));
                    if(frames.length > 20) throw new Error('size');
                    frames.forEach(function(frame) {
                        if(!visible(frame)) return;
                        try { if(frame.contentDocument && official(frame.contentWindow)) collect(frame.contentDocument, depth + 1); }
                        catch(e) { if(['size','merged','dialect'].indexOf(e.message) >= 0) throw e; }
                    });
                }
            }
            try {
                collect(document, 0);
                if(officialTables.length > 1) throw new Error('dialect');
                if(officialTables.length === 1) return JSON.stringify({dialect:'official-arrange-v1',rows:officialTables[0].rows,emptyMarkerVisible:officialTables[0].emptyMarkerVisible});
                return JSON.stringify({dialect:'header-v1',tables:tables});
            } catch(e) {
                return JSON.stringify({error:e.message === 'size' ? '考试页面内容过大，请缩小显示范围' :
                    e.message === 'merged' ? '考试表格包含合并单元格，请使用明细表或手动录入' : '考试页面结构不完整，请等待加载完成后重试'});
            }
        })();
    """

    suspend fun extract(webView: WebView, semesterId: Long): NwpuExamParseResult = withContext(Dispatchers.Main.immediate) {
        val sourceUrl = webView.url
        require(isOfficialStudentPage(sourceUrl)) { "请先登录教务系统，并打开考试安排页面" }
        val raw = try { withTimeout(10000) {
            suspendCancellableCoroutine<String> { continuation ->
                webView.evaluateJavascript(SCRIPT) { value -> if (continuation.isActive) continuation.resume(value) }
            }
        } } catch (_: TimeoutCancellationException) { throw IllegalStateException("读取考试页面超时，请等待加载完成后重试") }
        require(webView.url == sourceUrl && isOfficialStudentPage(webView.url)) { "页面已变化，请重新打开考试安排" }
        withContext(Dispatchers.Default) {
            require(raw.length <= 2_000_000) { "考试页面内容超过安全上限" }
            val decoded = JSONTokener(raw).nextValue() as? String ?: error("无法读取考试网页，请等待页面加载完毕")
            val envelope = JSONObject(decoded)
            if (envelope.has("error")) throw IllegalArgumentException(envelope.getString("error"))
            if (envelope.getString("dialect") == "official-arrange-v1") {
                val array = envelope.getJSONArray("rows")
                require(array.length() <= 500)
                val rows = (0 until array.length()).map { index ->
                    val row = array.getJSONObject(index)
                    NwpuOfficialExamRow(row.getString("courseName"),row.getString("time"),row.getString("room"),row.getBoolean("visible"),row.getBoolean("finished"))
                }
                return@withContext NwpuExamTableParser.parseOfficialArrange(rows, semesterId, envelope.getBoolean("emptyMarkerVisible"))
            }
            require(envelope.getString("dialect") == "header-v1")
            val array = envelope.getJSONArray("tables")
            require(array.length() <= 30)
            val tables = (0 until array.length()).map { t ->
                val rows = array.getJSONArray(t)
                require(rows.length() <= 500)
                (0 until rows.length()).map { r ->
                    val cells = rows.getJSONArray(r)
                    require(cells.length() <= 32)
                    (0 until cells.length()).map { cells.getString(it) }
                }
            }
            NwpuExamTableParser.parse(tables, semesterId)
        }
    }
}
