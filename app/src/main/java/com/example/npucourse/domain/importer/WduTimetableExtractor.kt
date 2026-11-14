package com.example.npucourse.domain.importer

import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Reads the school's observed personal-timetable query, using this WebView's portal-bound session. */
object WduTimetableExtractor {
    suspend fun extract(webView: WebView): Result<SchoolWebTableResult> = try {
        Result.success(withContext(Dispatchers.Main) {
            val origin = WduAcademicBridge.academicOrigin(webView)
            require(origin == WDUT_ORIGIN) { "请先通过智慧校园的“教务系统”进入本人课表。" }
            val expectedUrl = webView.url
            val readId = System.nanoTime().toString()
            try {
                val started = evaluate(
                    webView,
                    // 绑定侧与脚本侧共用同一来源常量，杜绝双轨信任漂移。
                    READ_SCRIPT.replace("__ORIGIN__", JSONObject.quote(origin))
                        .replace("__READ_ID__", JSONObject.quote(readId))
                )
                val initial = json(started)
                if (!initial.optBoolean("pending")) return@withContext decode(started)
                repeat(48) {
                    require(webView.url == expectedUrl && WduAcademicBridge.academicOrigin(webView) == origin) {
                        "学校页面已跳转，请重新打开本人课表后读取。"
                    }
                    val raw = evaluate(webView, """
                        (function(){var s=window.__npucourseWduTimetableRead;
                            return s&&s.id===${JSONObject.quote(readId)}?JSON.stringify(s.result):JSON.stringify({ok:false,code:'WDU_CHANGED'});})()
                    """.trimIndent())
                    val result = json(raw)
                    if (!result.optBoolean("pending")) return@withContext decode(raw)
                    delay(250)
                }
                error("学校课表读取超时，请稍后重试。")
            } finally {
                if (webView.url == expectedUrl) webView.evaluateJavascript("""
                    (function(){var s=window.__npucourseWduTimetableRead;if(s&&s.id===${JSONObject.quote(readId)}){
                        if(s.cancel)s.cancel();delete window.__npucourseWduTimetableRead;}})()
                """.trimIndent(), null)
            }
        })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    private suspend fun evaluate(webView: WebView, script: String): String = withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value -> if (continuation.isActive) continuation.resume(value ?: "null") }
        }
    } ?: error("学校页面未响应，请稍后重试。")

    private fun json(raw: String): JSONObject {
        require(raw.length <= 2_000_000) { "学校课表超过读取上限，请导出文件后导入。" }
        val value = JSONTokener(raw).nextValue()
        return if (value is String) JSONObject(value) else value as? JSONObject ?: error("未能读取学校课表。")
    }

    internal fun decode(raw: String): SchoolWebTableResult {
        val result = json(raw)
        require(result.optBoolean("ok")) {
            when (result.optString("code")) {
                "WDU_PAGE" -> "请先点“打开课表”，进入学校的“个人课表查询”页面再读取。"
                "WDU_CHANGED" -> "学校页面或所选学期已变更，请重新读取。"
                "WDU_BLOCKED" -> "学校尚未授权查询该学期课表，请查看当前教务网页提示。"
                "WDU_UNSCHEDULED" -> "学校另有 ${result.optInt("practicalCount")} 条实践课、${result.optInt("segmentCount")} 条教学环节记录，排课结构尚不能确认。为避免漏课已停止读取，请导出完整课表后导入。"
                "WDU_EMPTY" -> "学校当前学期没有返回课程记录，请核对所选学年学期。"
                "WDU_TOO_LARGE" -> "学校课表超过读取上限，请导出文件后导入。"
                "WDU_NETWORK" -> "学校课表请求未完成，请查看网页登录状态后重试。"
                else -> "学校课表包含无法确认的课程、周次或节次，已停止读取以免漏课。请保留当前页面并反馈。"
            }
        }
        val decoded = SchoolWebTableExtractor.decode(raw)
        val note = "已读取学校 ${result.optString("term")} 课表：${result.optInt("scheduledCount")} 条排课、${result.optInt("unscheduledCount")} 条待安排记录。请核对目标学期、课程和作息后确认。"
        val filterNote = if (result.optBoolean("hasFilters")) listOf("保留了学校页面当前的课程筛选条件；请核对是否覆盖所需全部课程。") else emptyList()
        return decoded.copy(issues = listOf(note, "请核对所选学年学期、周次和学校作息，确认无误后导入。") + filterNote,
            isComplete = false)
    }

    internal const val NORMALIZE = """
        (function(data,params){
            function fail(code){return {ok:false,code:code||'WDU_FORMAT'};}
            function enabled(v){return v===true||v===1||v==='1'||v==='true';}
            if(!data||typeof data!=='object'||!data.xsxx||typeof data.xsxx!=='object'||Array.isArray(data.xsxx)||
                !enabled(data.xkkg)||!enabled(data.jfckbkg)||data.xnxqsfkz===true||data.xnxqsfkz==='true')return fail('WDU_BLOCKED');
            if(!Array.isArray(data.kbList)||!Array.isArray(data.sjkList)||!Array.isArray(data.jxhjkcList))return fail();
            if(data.kbList.length>5000||data.sjkList.length>1000||data.jxhjkcList.length>1000)return fail('WDU_TOO_LARGE');
            var output=[],scheduled=0,unscheduled=0,length=0;
            function clean(value,max){if(value===undefined||value===null)return '';if(typeof value!=='string'&&typeof value!=='number')return null;
                var text=String(value).replace(/^\s+|\s+${'$'}/g,'');return text.length<=(max||1000)?text:null;}
            function csv(values){var quoted=[];for(var q=0;q<values.length;q++)quoted.push('"'+String(values[q]).replace(/"/g,'""')+'"');
                var line=quoted.join(',');length+=line.length+2;if(length>800000)return false;output.push(line);return true;}
            function weeks(value){
                var raw=String(value||'').replace(/\s/g,'').replace(/[，、]/g,','),parts=raw.split(','),seen={},out=[];
                if(!raw)return '';
                for(var i=0;i<parts.length;i++){
                    var m=/^(\d{1,2})(?:[-–—～~－](\d{1,2}))?(?:周)?(?:[（(](单|双)(?:周)?[）)])?(?:周)?${'$'}/.exec(parts[i]);
                    if(!m)return null;var start=Number(m[1]),end=Number(m[2]||m[1]);
                    if(start<1||end>60||end<start)return null;
                    for(var w=start;w<=end;w++)if(!m[3]||w%2===(m[3]==='单'?1:0))seen[w]=true;
                }
                for(var n=1;n<=60;n++)if(seen[n])out.push(n);return out.length?out.join(','):null;
            }
            var term=clean(params.termLabel,200)||String(params.xnm)+'学年；学期代码'+String(params.xqm);
            csv(['学年学期','课程名称','上课时间','周次','教师','教室','授课内容']);
            for(var k=0;k<data.kbList.length;k++){
                var row=data.kbList[k];if(!row||typeof row!=='object')return fail();
                var name=clean(row.kcmc,250),teacher=clean(row.xm),room=clean(row.cdmc),week=weeks(row.zcd);
                if(!name||teacher===null||room===null||week===null)return fail();
                if((row.xnm!==undefined&&String(row.xnm)!==String(params.xnm))||
                    (row.xqm!==undefined&&String(row.xqm)!==String(params.xqm)))return fail('WDU_CHANGED');
                var day=clean(row.xqj,2),sections=clean(row.jcs||row.jc,30),time='';
                if(!day&&!sections&&!week)unscheduled++;
                else {
                    var part=/^(\d{1,2})(?:-(\d{1,2}))?(?:节)?${'$'}/.exec(sections||'');
                    if(!/^[1-7]${'$'}/.test(day||'')||!part||!week)return fail();
                    var startSection=Number(part[1]),endSection=Number(part[2]||part[1]);
                    if(startSection<1||endSection<startSection||endSection>40)return fail();
                    time='星期'+'一二三四五六日'[Number(day)-1]+' 第'+startSection+'-'+endSection+'节';scheduled++;
                }
                if(!csv([term,name,time,week,teacher,room,'学校个人课表；原周次：'+String(row.zcd||'')]))return fail('WDU_TOO_LARGE');
            }
            var groups=[data.sjkList,data.jxhjkcList];
            for(var g=0;g<groups.length;g++)for(var j=0;j<groups[g].length;j++){
                var extra=groups[g][j],extraName=extra&&clean(extra.kcmc,250);
                if(!extraName)return {ok:false,code:'WDU_UNSCHEDULED',practicalCount:data.sjkList.length,segmentCount:data.jxhjkcList.length};
                var extraTeacher=clean(extra.xm),extraRoom=clean(extra.cdmc),description=clean(extra.sjkcgs||extra.qtkcgs||extra.jxhjkcgs,4000);
                if(extraTeacher===null||extraRoom===null||description===null)return fail();
                // These lists are shown separately by the school's own page. Keep every item
                // as a pending record; its formatted description is never guessed into times.
                if(!csv([term,extraName,'','',extraTeacher,extraRoom,(g===0?'实践课程':'教学环节')+'；待核对学校排课；'+description]))return fail('WDU_TOO_LARGE');
                unscheduled++;
            }
            if(!scheduled&&!unscheduled)return fail('WDU_EMPTY');
            return {ok:true,format:'wdu-api',csv:output.join('\r\n'),rowCount:scheduled+unscheduled,scheduledCount:scheduled,
                unscheduledCount:unscheduled,term:term,hasFilters:!!(params.xsdm||params.kclbdm||params.kclxdm)};
        })
    """

    internal const val WDUT_ORIGIN = "https://zfjw.wdu.edu.cn"

    internal val READ_SCRIPT = """
        (function(){
            var root=new URL(location.href);
            if(root.origin!==__ORIGIN__||root.username||root.password)return JSON.stringify({ok:false,code:'WDU_PAGE'});
            var candidates=[],seen=[],tooMany=false;
            function collect(win,depth){
                if(seen.indexOf(win)>=0)return;if(depth>3||seen.length>=12){tooMany=true;return;}seen.push(win);
                try {
                    var loc=new URL(win.location.href);if(loc.origin!==root.origin||loc.username||loc.password)return;                    if(loc.pathname==='/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html')candidates.push(win);
                    var frames=win.document.querySelectorAll('iframe,frame');if(frames.length>32){tooMany=true;return;}
                    for(var i=0;i<frames.length;i++)if(frames[i].getClientRects().length)collect(frames[i].contentWindow,depth+1);
                }catch(_){}
            }
            collect(window,0);
            if(tooMany||candidates.length!==1)return JSON.stringify({ok:false,code:'WDU_PAGE'});
            var source=candidates[0],doc=source.document,pageUrl=source.location.href;
            if(typeof source.paramMap!=='function')return JSON.stringify({ok:false,code:'WDU_PAGE'});
            var params=source.paramMap(),year=doc.getElementById('xnm'),term=doc.getElementById('xqm');
            if(!params||!year||!term||!/^20\d{2}${'$'}/.test(String(params.xnm))||!/^\d{1,2}${'$'}/.test(String(params.xqm))||
                String(params.xnm)!==String(year.value)||String(params.xqm)!==String(term.value)||params.kzlx!=='ck')return JSON.stringify({ok:false,code:'WDU_PAGE'});
            var snapshot={xnm:String(params.xnm),xqm:String(params.xqm),xsdm:params.xsdm||'',kclbdm:params.kclbdm||'',kclxdm:params.kclxdm||''};
            function label(select){return select.options&&select.selectedIndex>=0?String(select.options[select.selectedIndex].text||'').replace(/^\s+|\s+${'$'}/g,''):String(select.value);}
            snapshot.termLabel=label(year)+' '+label(term);
            var normalize=__NORMALIZE__,state={id:__READ_ID__,result:{pending:true}},xhr=new source.XMLHttpRequest();
            if(window.__npucourseWduTimetableRead&&window.__npucourseWduTimetableRead.cancel)window.__npucourseWduTimetableRead.cancel();
            window.__npucourseWduTimetableRead=state;state.cancel=function(){if(xhr.readyState!==4)xhr.abort();};
            function finish(result){if(window.__npucourseWduTimetableRead===state)state.result=result;}
            xhr.open('POST',root.origin+'/jwglxt/kbcx/xskbcx_cxXsgrkb.html',true);xhr.timeout=10000;xhr.withCredentials=true;
            xhr.setRequestHeader('Content-Type','application/x-www-form-urlencoded;charset=UTF-8');xhr.setRequestHeader('X-Requested-With','XMLHttpRequest');
            xhr.onload=function(){
                if(source.document!==doc||source.location.href!==pageUrl||String(year.value)!==snapshot.xnm||String(term.value)!==snapshot.xqm){finish({ok:false,code:'WDU_CHANGED'});return;}
                if(xhr.status!==200){finish({ok:false,code:'WDU_NETWORK'});return;}
                if(xhr.responseText.length>2000000){finish({ok:false,code:'WDU_TOO_LARGE'});return;}
                try{finish(normalize(JSON.parse(xhr.responseText),snapshot));}catch(_){finish({ok:false,code:'WDU_FORMAT'});}
            };
            xhr.onerror=xhr.ontimeout=function(){finish({ok:false,code:'WDU_NETWORK'});};
            var keys=['xnm','xqm','kzlx','xsdm','kclbdm','kclxdm'],body=[];
            if(doc.getElementById('validate'))keys.push('validate');
            for(var q=0;q<keys.length;q++)body.push(encodeURIComponent(keys[q])+'='+encodeURIComponent(params[keys[q]]==null?'':String(params[keys[q]])));
            xhr.send(body.join('&'));return JSON.stringify({pending:true});
        })()
    """.replace("__NORMALIZE__", NORMALIZE)
}
