package com.example.npucourse.domain.importer

import android.webkit.WebView
import com.example.npucourse.domain.school.SchoolCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONTokener
import kotlin.coroutines.resume

data class SchoolTimetableLink(val label: String, val url: String)

/** Finds links offered by the current page. Does not invent endpoints or click selection controls. */
object SchoolTimetableNavigation {
    suspend fun openAcademicHome(webView: WebView): Result<Unit> = try {
        withContext(Dispatchers.Main) {
            val school = requireNotNull(SchoolCatalog.find("gmu"))
            require(school.allowsTimetableNavigation(webView.url)) { "请先进入学校教务系统。" }
            val raw = withTimeoutOrNull(5_000L) {
                suspendCancellableCoroutine<String> { continuation ->
                    webView.evaluateJavascript(HOME_SCRIPT) { value ->
                        if (continuation.isActive) continuation.resume(value ?: "null")
                    }
                }
            } ?: error("页面未响应，请稍后重试。")
            require(JSONTokener(raw).nextValue() == "clicked") {
                "尚未找到可操作的“教务首页”。请先完成教务登录，再点网页右上角的“教务首页”。"
            }
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    suspend fun findLinks(webView: WebView, schoolId: String): Result<List<SchoolTimetableLink>> = try {
        Result.success(withContext(Dispatchers.Main) {
            val school = requireNotNull(SchoolCatalog.find(schoolId))
            val expectedUrl = webView.url
            require(if (schoolId == "wdu") WduAcademicBridge.academicOrigin(webView) != null
                else school.allowsTimetableNavigation(expectedUrl)) { "请先通过学校官方入口进入教务，再查找课表。" }
            val raw = withTimeoutOrNull(5_000L) {
                suspendCancellableCoroutine<String> { continuation ->
                    webView.evaluateJavascript(SCRIPT) { value ->
                        if (continuation.isActive) continuation.resume(value ?: "null")
                    }
                }
            } ?: error("页面尚未加载完成，请稍后重试。")
            require(webView.url == expectedUrl) { "页面已跳转，请重新查找课表入口。" }
            require(raw.length <= 40_000) { "页面入口过多，请使用网页菜单打开课表。" }
            val decoded = JSONTokener(raw).nextValue()
            val links = if (decoded is String) JSONArray(decoded) else decoded as? JSONArray
                ?: error("未能识别页面入口，请使用网页菜单打开课表。")
            (0 until minOf(links.length(), 8)).map { index ->
                val link = links.getJSONObject(index)
                SchoolTimetableLink(link.getString("label"), link.getString("url"))
            }.filter { if (schoolId == "wdu") WduAcademicBridge.allowsTimetableRead(webView, it.url)
                else school.allowsTimetableRead(it.url) }.distinctBy { it.url }
        })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    internal const val SCRIPT = """
        (function() {
            var origin = new URL(location.href);
            if (origin.protocol !== 'https:' || origin.username || origin.password || (origin.port && origin.port !== '443')) return '[]';
            var labels = /^(我的课表|个人课表|学生课表|学期课表|课表查询|查看课表|返回教务系统|进入教务系统|教务系统首页|教务首页|信息查询)$/;
            var nodes = document.querySelectorAll('a[href],a[data-url],a[data-href]'), links = [];
            if (nodes.length > 1000) return '[]';
            for (var i=0; i<nodes.length; i++) {
                var node = nodes[i], label = String(node.innerText || '').replace(/\s+/g, '');
                if (origin.hostname === 'gmu.jw.chaoxing.com' && label === '信信息查询') label = '信息查询';
                if (!node.getClientRects().length || !labels.test(label)) continue;
                if (label === '信息查询' && origin.hostname !== 'gmu.jw.chaoxing.com') continue;
                var raw = node.getAttribute('data-url') || node.getAttribute('data-href') || node.getAttribute('href');
                if (origin.hostname === 'gmu.jw.chaoxing.com' && (!raw || /^(javascript:|#)/i.test(raw.trim()))) {
                    // Read the literal URL of the observed school menu, never evaluate its handler.
                    var menu = /^\s*openTabForMain\(\s*(['"])(\/admin\/[^'"\\]*)\1\s*,/.exec(node.getAttribute('onclick') || '');
                    if (menu) raw = menu[2];
                }
                if (!raw || /^(javascript:|#)/i.test(raw.trim())) continue;
                try {
                    var target = new URL(raw, origin.href);
                    if (target.origin !== origin.origin || target.username || target.password || target.href === origin.href ||
                        /(^|\/)(logout|delete|remove|drop|choose|selectCourse)(\/|$)/i.test(target.pathname)) continue;
                    if (!links.some(function(link) { return link.url === target.href; })) links.push({label:label,url:target.href});
                    if (links.length === 8) break;
                } catch (_) { /* Malformed and unsupported links are not navigation targets. */ }
            }
            return JSON.stringify(links);
        })()
    """

    internal const val HOME_SCRIPT = """
        (function() {
            if (location.protocol !== 'https:' || location.hostname !== 'gmu.jw.chaoxing.com' ||
                (location.port && location.port !== '443')) return 'unavailable';
            var all = document.querySelectorAll('a,button,[role="button"],[onclick]');
            if (all.length > 1000) return 'unavailable';
            var nodes = Array.from(all).filter(function(node) {
                return node.getClientRects().length && !node.disabled && node.getAttribute('aria-disabled') !== 'true' &&
                    !(node.form && node.type === 'submit') && String(node.innerText || '').replace(/\s+/g,'') === '教务首页';
            });
            nodes = nodes.filter(function(node) { return !nodes.some(function(other) { return node !== other && node.contains(other); }); });
            if (nodes.length !== 1) return 'unavailable';
            nodes[0].click();
            return 'clicked';
        })()
    """
}
