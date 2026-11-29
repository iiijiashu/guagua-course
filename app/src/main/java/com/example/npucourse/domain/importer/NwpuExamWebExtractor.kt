package com.example.npucourse.domain.importer

import android.webkit.WebView
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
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
        NwpuWebVpnRouter.host(url) == "jwxt.nwpu.edu.cn" && uri.rawPath == uri.path && examPath.matches(uri.path)
    }.getOrDefault(false)

    private const val OFFICIAL_PAGE = """
        function official(win) {
            return (win.location.origin === 'https://jwxt.nwpu.edu.cn' ||
                win.location.origin === 'https://https-jwxt-nwpu-edu-cn-443.webvpn.nwpu.edu.cn') &&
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

    private const val EXAM_TABLE = """
        function emptyMarker(row) {
            if(!visible(row) || !row.matches('tr.tr-empty')) return false;
            var marker = row.querySelector('.no-data-text');
            return visible(marker) && marker.innerText.length <= 512 &&
                /暂无["“”]?未结束["“”]?(?:的)?考试安排/.test(marker.innerText.replace(/\s+/g,''));
        }
        function finishedOnly(table, rows) {
            if(!table.tBodies.length ||
                !rows.some(function(row){return row.getAttribute('data-finished') === 'true';}) ||
                rows.some(function(row){return row.getAttribute('data-finished') === 'false';})) return false;
            return Array.from(table.tBodies).every(function(body) {
                return Array.from(body.rows).every(function(row) {
                    return row.matches('tr.tr-empty') || row.getAttribute('data-finished') === 'true' ||
                        row.cells.length > 0 && Array.from(row.cells).every(function(cell){return cell.tagName === 'TH';});
                });
            });
        }
        function hasOfficialRow(row) {
            if(!visible(row) || row.getAttribute('data-finished') !== 'false') return false;
            var cells = Array.from(row.cells);
            if(cells.length !== 3 || cells.some(function(cell){return cell.rowSpan !== 1 || cell.colSpan !== 1;})) return false;
            var time = cells[0].querySelector('div.time');
            var courseBlock = cells[1].querySelector('div');
            var course = courseBlock && courseBlock.querySelector('span:not(.tag-span)');
            return !!(time && course);
        }
        function hasExamHeadings(headings) {
            return /课程/.test(headings) && /考试|时间安排/.test(headings);
        }
    """

    // The route alone can show a login/error page or a shell that has yet to render the table.
    internal const val READY_SCRIPT = """
        (function() {
            $OFFICIAL_PAGE
            $VISIBLE_ELEMENT
            $EXAM_TABLE
            function usable(doc, depth) {
                if(doc.querySelector('input[type="password"],form[action*="cas/login"]')) return false;
                var exam = doc.querySelector('#exams.exam-table');
                if(visible(exam) && exam.rows.length <= 500) {
                    var rows = Array.from(exam.rows);
                    if(rows.some(emptyMarker) || finishedOnly(exam, rows) || rows.some(hasOfficialRow)) return true;
                }
                var tables = doc.querySelectorAll('table');
                if(tables.length > 30) return false;
                if(Array.from(tables).some(function(table) {
                    if(!visible(table) || table.rows.length > 500) return false;
                    var headings = Array.from(table.rows).filter(visible).slice(0,5).map(function(row) { return row.innerText; }).join(' ');
                    return hasExamHeadings(headings);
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
            $EXAM_TABLE
            if(!official(window)) return JSON.stringify({error:'请打开官方教务系统中的考试安排页面'});
            var tables = [], officialTables = [], count = 0, paginated = false;
            var invalidDialect = false, merged = false, unfinishedOnly = false;
            var hiddenUnfinished = 0;
            function text(el) {
                var value = (el && el.innerText || '').trim();
                count += value.length;
                if(value.length > 512 || count > 300000) throw new Error('size');
                return value;
            }
            function readOfficial(table, rows) {
                var result = {rows:[], emptyMarkerVisible:rows.some(emptyMarker) || finishedOnly(table, rows)};
                rows.filter(visible).forEach(function(row) {
                    var cells = Array.from(row.cells);
                    var finished = row.getAttribute('data-finished');
                    if(row.matches('tr.tr-empty') || finished === 'true' ||
                        row.parentElement.tagName === 'THEAD' ||
                        cells.length && cells.every(function(cell){return cell.tagName === 'TH';})) return;
                    if(finished !== 'false' || cells.length !== 3 ||
                        cells.some(function(cell){return cell.rowSpan !== 1 || cell.colSpan !== 1;}))
                        throw new Error('dialect');
                    var time = cells[0].querySelector('div.time');
                    var courseBlock = cells[1].querySelector('div');
                    var course = courseBlock && courseBlock.querySelector('span:not(.tag-span)');
                    if(!time || !course) throw new Error('dialect');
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
                if(!result.rows.length && !result.emptyMarkerVisible) throw new Error('dialect');
                return result;
            }
            function collect(doc, depth) {
                var pagers = Array.from(doc.querySelectorAll('.pagination,.pager,.el-pagination,.ant-pagination,[aria-label*=分页]'));
                if(pagers.filter(visible).some(function(pager) {
                    return Array.from(pager.querySelectorAll('button,a,li')).some(function(el) {
                        if(!visible(el)) return false;
                        var label = (el.innerText || '').trim();
                        if(/^\d+$/.test(label) && Number(label) > 1) return true;
                        return !el.closest('[disabled],[aria-disabled=true],.disabled,.is-disabled,.ant-pagination-disabled') &&
                            /上一页|下一页|prev|next/i.test([label,el.title,el.className,el.getAttribute('aria-label')].join(' '));
                    });
                })) paginated = true;
                var allTables = Array.from(doc.querySelectorAll('table'));
                if(allTables.length > 30) throw new Error('size');
                allTables.forEach(function(table) {
                    if(!visible(table)) return;
                    var rows = Array.from(table.rows);
                    if(rows.length > 500) throw new Error('size');
                    var isArrange = table.matches('#exams.exam-table');
                    if(isArrange) {
                        hiddenUnfinished += rows.filter(function(row) {
                            return row.getAttribute('data-finished') === 'false' && !visible(row);
                        }).length;
                        try {
                            officialTables.push(readOfficial(table, rows));
                            return;
                        } catch(e) {
                            if(e.message !== 'dialect') throw e;
                        }
                    }
                    var candidates = rows.filter(function(row) {
                        return visible(row) && (!isArrange ||
                            !row.matches('tr.tr-empty,[data-finished="true"]'));
                    });
                    var headings = candidates.slice(0,5).map(function(row){return text(row);}).join(' ');
                    if(!hasExamHeadings(headings)) {
                        if(isArrange) invalidDialect = true;
                        return;
                    }
                    if(candidates.some(function(row) {
                        return Array.from(row.cells).some(function(cell){return cell.rowSpan !== 1 || cell.colSpan !== 1;});
                    })) {
                        merged = true;
                        return;
                    }
                    if(tables.length >= 30) throw new Error('size');
                    if(isArrange) unfinishedOnly = true;
                    tables.push(candidates.map(function(row) {
                        if(row.cells.length > 32) throw new Error('size');
                        return Array.from(row.cells).map(text);
                    }));
                });
                if(depth < 2) {
                    var frames = Array.from(doc.querySelectorAll('iframe'));
                    if(frames.length > 20) throw new Error('size');
                    frames.forEach(function(frame) {
                        if(!visible(frame)) return;
                        try { if(frame.contentDocument && official(frame.contentWindow)) collect(frame.contentDocument, depth + 1); }
                        catch(e) { if(e.message === 'size') throw e; }
                    });
                }
            }
            try {
                collect(document, 0);
                if(officialTables.length > 1) throw new Error('dialect');
                var baseComplete = !paginated && !invalidDialect && !merged && hiddenUnfinished === 0;
                if(officialTables.length === 1 && !(officialTables[0].rows.length === 0 && tables.length > 0)) {
                    return JSON.stringify({dialect:'official-arrange-v1',complete:baseComplete && tables.length === 0,rows:officialTables[0].rows,emptyMarkerVisible:officialTables[0].emptyMarkerVisible});
                }
                if(!tables.length && (merged || invalidDialect)) throw new Error(merged ? 'merged' : 'dialect');
                return JSON.stringify({dialect:'header-v1',complete:baseComplete && officialTables.length === 0,tables:tables,unfinishedOnly:unfinishedOnly});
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
                return@withContext NwpuExamTableParser.parseOfficialArrange(rows, semesterId,
                    envelope.getBoolean("emptyMarkerVisible"), envelope.getBoolean("complete"))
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
            NwpuExamTableParser.parse(tables, semesterId).copy(
                completeSnapshot = envelope.optBoolean("complete", true),
                unfinishedOnly = envelope.optBoolean("unfinishedOnly"),
            )
        }
    }
}
