package com.example.npucourse.domain.importer

import android.webkit.WebView
import com.example.npucourse.domain.school.WduAcademicSession
import com.example.npucourse.domain.school.WduLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.util.WeakHashMap
import kotlin.coroutines.resume

/** Carries one portal card's provenance into the same WebView; ticket URLs stay inside the page. */
object WduAcademicBridge {
    private val sessions = WeakHashMap<WebView, WduAcademicSession>()

    fun attach(webView: WebView, session: WduAcademicSession) { sessions[webView] = session }
    fun detach(webView: WebView) { sessions.remove(webView)?.clear() }

    fun academicOrigin(webView: WebView): String? = sessions[webView]?.let {
        it.academicOrigin.takeIf { _ -> it.allowsTimetableRead(webView.url) }
    }
    fun allowsTimetableRead(webView: WebView, url: String?): Boolean =
        sessions[webView]?.allowsTimetableRead(url) == true

    suspend fun followCard(webView: WebView): String = withContext(Dispatchers.Main) {
        val session = sessions[webView] ?: return@withContext "unavailable"
        if (!session.active) return@withContext "cancelled"
        val portalUrl = webView.url
        if (!WduLogin.isPortal(portalUrl)) return@withContext "wrong-page"
        val initial = decode(evaluate(webView, CARD_SCRIPT))
        if (initial.optString("code") != "waiting") return@withContext initial.optString("code", "missing")
        try {
            repeat(48) {
                if (!session.active) return@withContext "cancelled"
                if (webView.url != portalUrl) return@withContext "navigated"
                val status = decode(evaluate(webView, STATUS_SCRIPT))
                when (val code = status.optString("code")) {
                    "target" -> {
                        if (!session.active || webView.url != portalUrl) return@withContext "cancelled"
                        if (!session.bindPortalTarget(portalUrl, status.optString("origin"))) return@withContext "untrusted"
                        val result = evaluate(webView, "window.__npucourseWduPortalHandoff && window.__npucourseWduPortalHandoff.continueTo(${JSONObject.quote(session.academicOrigin)});")
                        return@withContext if (runCatching { JSONTokener(result).nextValue() }.getOrNull() == "navigating") "clicked" else "untrusted"
                    }
                    "waiting" -> delay(250)
                    else -> return@withContext code.ifBlank { "missing" }
                }
            }
            "timeout"
        } finally {
            if (webView.url == portalUrl) evaluate(webView, CLOSE_SCRIPT)
        }
    }

    suspend fun openTimetable(webView: WebView): String = withContext(Dispatchers.Main) {
        if (academicOrigin(webView) == null) return@withContext "untrusted"
        val pageUrl = webView.url
        val initial = runCatching { JSONTokener(evaluate(webView, TIMETABLE_SCRIPT)).nextValue() as? String }.getOrNull() ?: "missing"
        if (initial != "waiting") return@withContext initial
        try {
            repeat(48) {
                if (webView.url != pageUrl) return@withContext "clicked"
                val code = runCatching { JSONTokener(evaluate(webView, "(window.__npucourseWduTimetable || {}).code || 'missing'")).nextValue() as? String }.getOrNull()
                if (code != "waiting") return@withContext code ?: "missing"
                delay(250)
            }
            "timeout"
        } finally {
            if (webView.url == pageUrl) evaluate(webView, "if(window.__npucourseWduTimetable)window.__npucourseWduTimetable.close();")
        }
    }

    private fun decode(raw: String): JSONObject = runCatching {
        val value = JSONTokener(raw).nextValue()
        if (value is String) JSONObject(value) else value as? JSONObject ?: JSONObject()
    }.getOrElse { JSONObject() }

    private suspend fun evaluate(webView: WebView, script: String): String = withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value -> if (continuation.isActive) continuation.resume(value ?: "null") }
        }
    } ?: "null"

    internal const val CARD_SCRIPT = """
        (function() {
            var page = new URL(location.href);
            if (page.origin !== 'https://portal.wdu.edu.cn' || page.username || page.password ||
                !/^(\/|\/main\.html)?${'$'}/.test(page.pathname)) return JSON.stringify({code:'wrong-page'});
            function visible(node) {
                if (!node || !node.getClientRects().length) return false;
                var style=getComputedStyle(node); return style.display!=='none' && style.visibility!=='hidden';
            }
            var labels=document.querySelectorAll('.services-content-ul-li .serviceName,.mini_app .vertical_app-name,.mini_app1 .horizontal_app-name');
            var cards=[];
            for(var i=0;i<labels.length;i++) {
                var label=labels[i];
                if(visible(label) && String(label.innerText||'').replace(/\s+/g,'')==='教务系统') {
                    var node=label.closest('.vertical_app,.horizontal_app')||label;
                    if(cards.indexOf(node)<0) cards.push(node);
                }
            }
            if(!cards.length) {
                var buttons=document.querySelectorAll('button,a'),login=[];
                for(var b=0;b<buttons.length;b++) if(visible(buttons[b]) && !buttons[b].disabled &&
                    /^(立即登录|登录|登錄|LOGIN)${'$'}/i.test(String(buttons[b].innerText||'').replace(/\s+/g,''))) login.push(buttons[b]);
                if(login.length===1) { login[0].click(); return JSON.stringify({code:'login-clicked'}); }
                return JSON.stringify({code:login.length>1?'ambiguous':'missing'});
            }
            if(cards.length!==1) return JSON.stringify({code:'ambiguous'});
            if(window.__npucourseWduPortalHandoff) window.__npucourseWduPortalHandoff.close();
            var originalOpen=window.open,pending=null,origin=null,code='waiting',closed=false;
            function capture(url) {
                if(closed) return originalOpen.apply(window,arguments);
                try {
                    var target=new URL(String(url),location.href);
                    if(target.username||target.password||(target.port&&target.port!=='443'&&target.port!=='80')) code='untrusted';
                    else {
                        // The portal's observed ticket handoff is HTTP. TLS and authenticated HTTPS
                        // academic pages were verified; upgrade this exact route before any request.
                        if(target.protocol==='http:' && target.hostname==='zfjw.wdu.edu.cn' && !target.port && !target.hash &&
                            (target.pathname==='/sso/ddlogin'||target.pathname==='/jwglxt/ticketlogin'||
                            target.pathname==='/jwglxt/xtgl/login_slogin.html'||target.pathname==='/jwglxt/xtgl/index_initMenu.html')) target.protocol='https:';
                        if(target.protocol!=='https:'||(target.port&&target.port!=='443')) code='insecure-target';
                        else { pending=target.href;origin=target.origin;code='target'; }
                    }
                } catch(_) { code='untrusted'; }
                return null;
            }
            function close() { closed=true;if(window.open===capture) window.open=originalOpen; }
            window.__npucourseWduPortalHandoff={
                status:function(){return JSON.stringify({code:code,origin:origin});},
                close:close,
                continueTo:function(expectedOrigin){
                    if(code!=='target'||!pending||origin!==expectedOrigin) return 'untrusted';
                    var target=pending;pending=null;close();location.assign(target);return 'navigating';
                }
            };
            window.open=capture;
            setTimeout(close,15000);
            try { cards[0].click(); } catch(_) { close();return JSON.stringify({code:'unavailable'}); }
            return JSON.stringify({code:'waiting'});
        })()
    """

    internal const val STATUS_SCRIPT = """
        (function(){if(location.origin!=='https://portal.wdu.edu.cn')return JSON.stringify({code:'wrong-page'});
            var bridge=window.__npucourseWduPortalHandoff;return bridge?bridge.status():JSON.stringify({code:'missing'});})()
    """
    internal const val CLOSE_SCRIPT = """
        (function(){if(location.origin==='https://portal.wdu.edu.cn' && window.__npucourseWduPortalHandoff) window.__npucourseWduPortalHandoff.close();})()
    """

    internal const val TIMETABLE_SCRIPT = """
        (function(){
            var page=new URL(location.href);
            if(page.protocol!=='https:'||page.username||page.password||(page.port&&page.port!=='443'))return 'untrusted';
            if(page.pathname==='/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html')return 'opened';
            function visible(n){return n.getClientRects().length && getComputedStyle(n).visibility!=='hidden';}
            var all=document.querySelectorAll('a[onclick]'),nodes=[],route=null;
            if(all.length>2000)return 'missing';
            for(var i=0;i<all.length;i++){
                var n=all[i],label=String(n.innerText||'').replace(/\s+/g,'');
                if(!visible(n)||label!=='个人课表查询')continue;
                var match=/^\s*clickMenu\(\s*['"][^'"\\]+['"]\s*,\s*['"]([^'"\\]+)['"]\s*,/.exec(n.getAttribute('onclick')||'');
                if(!match || match[1]!=='/kbcx/xskbcx_cxXskbcxIndex.html')return 'ambiguous';
                if(route && route!==match[1])return 'ambiguous';route=match[1];nodes.push(n);
            }
            if(!nodes.length)return 'missing';
            // Two official menu IDs may expose the same observed personal timetable route.
            if(window.__npucourseWduTimetable)window.__npucourseWduTimetable.close();
            var originalOpen=window.open,closed=false,state={code:'waiting'};
            function close(){closed=true;if(window.open===capture)window.open=originalOpen;}
            function capture(url){
                if(closed)return originalOpen.apply(window,arguments);
                try{var target=new URL(String(url),page.href);
                    if(target.origin!==page.origin||target.username||target.password||
                        target.pathname!=='/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html'){state.code='untrusted';close();return null;}
                    state.code='clicked';close();location.assign(target.href);
                }catch(_){state.code='untrusted';close();}
                return null;
            }
            state.close=close;window.__npucourseWduTimetable=state;window.open=capture;setTimeout(close,15000);
            try{nodes[0].click();}catch(_){close();return 'unavailable';}return 'waiting';
        })()
    """
}
