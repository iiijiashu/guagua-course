package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.academic.AcademicGradesSnapshot
import com.example.npucourse.domain.academic.GradeJson
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

class OfficialGradeRepository {
    class LoginRequired : IllegalStateException("请在教务页面完成登录后重新读取成绩")

    suspend fun fetchGrades(view: WebView): AcademicGradesSnapshot = withContext(Dispatchers.Main.immediate) {
        val key = "__npuGrades_" + UUID.randomUUID().toString().replace("-", "")
        try {
            var preview: AcademicGradesSnapshot? = null
            var detectedEndpoint: String? = null
            var detectedStudentToken: String? = null
            val rawResult = withTimeoutOrNull(CampusNetworkAdvisor.PAGE_MILLIS) {
                var navigatedFromHome = false
                var previewSince = 0L
                var previousRows: String? = null
                var totalRows: Int? = null
                var paginated = false
                val initial = view.url.orEmpty()
                if (initial.isBlank() || initial == "about:blank" || NwpuWebVpnRouter.host(initial) == HOST &&
                    !isSheet(initial) && !NwpuAuthPolicy.isJwxtSsoReturn(initial)) {
                    val entry = if (NwpuWebVpnRouter.isWrapped(initial)) NwpuWebVpnRouter.toWebVpn(SHEET_URL)
                        else null
                    view.loadUrl(entry ?: CampusNetwork.routes.resolve(SHEET_URL))
                }
                while (true) {
                    val url = view.url.orEmpty()
                    val host = NwpuWebVpnRouter.host(url)
                    if (host in NwpuWebVpnRouter.loginHosts) {
                        // CAS can silently redirect an active session. Only a visible form needs the user's input.
                        val login = view.campusDocument(requireNotNull(host), LOGIN_FORM)
                        if (login?.optBoolean("login") == true) throw LoginRequired()
                        delay(240)
                        continue
                    }
                    if (url.isNotBlank() && url != "about:blank" && host != HOST) error("教务页面已离开校园服务")
                    val state = view.campusDocument(HOST, """
                        var slot=window['$key'];
                        if(slot)return {login:slot.login,failed:slot.failed,payload:slot.payload,pending:!slot.failed && !slot.payload,studentToken:slot.studentToken||''};
                        $LOGIN_FORM
                        if(document.readyState==='loading')return {};
                        $GRADE_DOM
                    """.trimIndent())
                    if (state?.optBoolean("login") == true) throw LoginRequired()
                    state?.optString("endpoint")?.takeIf { it.isNotBlank() }?.let { detectedEndpoint = it }
                    state?.optString("studentToken")?.takeIf { it.isNotBlank() }?.let { detectedStudentToken = it }
                    state?.optJSONObject("preview")?.let {
                        val raw = it.toString()
                        if (raw != previousRows) {
                            previousRows = raw
                            preview = withContext(Dispatchers.Default) { runCatching { GradeJson.parse(raw) }.getOrNull() }
                        }
                        totalRows = it.optInt("totalRows", -1).takeIf { count -> count >= 0 }
                        paginated = it.optBoolean("partial")
                        if (previewSince == 0L) previewSince = android.os.SystemClock.elapsedRealtime()
                    }
                    if (state?.has("payload") == true && !state.isNull("payload")) {
                        val raw = state.get("payload").toString()
                        val api = withContext(Dispatchers.Default) { runCatching { GradeJson.parse(raw) } }.getOrElse {
                            return@withTimeoutOrNull preview?.withAccountKey(
                                extractAccountDigest(url, detectedEndpoint, detectedStudentToken, raw)
                            ) ?: throw it
                        }
                        return@withTimeoutOrNull selectSnapshot(api, preview, totalRows, paginated).withAccountKey(
                            extractAccountDigest(url, detectedEndpoint, detectedStudentToken, raw)
                        )
                    }
                    if (state?.optBoolean("failed") == true) {
                        val fallback = preview ?: error("教务成绩接口未能返回数据，请在教务页面核对")
                        return@withTimeoutOrNull fallback.withAccountKey(
                            extractAccountDigest(url, detectedEndpoint, detectedStudentToken, previousRows)
                        )
                    }
                    if (state?.has("preview") == true && !state.has("endpoint") &&
                        state.optJSONObject("preview")?.optBoolean("partial") != true &&
                        android.os.SystemClock.elapsedRealtime() - previewSince >= 1200L) {
                        preview?.let {
                            return@withTimeoutOrNull it.withAccountKey(
                                extractAccountDigest(url, detectedEndpoint, detectedStudentToken, previousRows)
                            )
                        }
                    }
                    if (!navigatedFromHome && NwpuAuthPolicy.isJwxtSsoReturn(url) && state != null && state.has("home")) {
                        val link = state.optString("home")
                        val destination = link.takeIf { isSheet(it) && URI(it).authority == URI(url).authority }
                            ?: URI(url).resolve(URI(SHEET_URL).rawPath).toString()
                        view.loadUrl(destination)
                        navigatedFromHome = true
                    }
                    if (isSheet(url) && state?.has("endpoint") == true) {
                        view.campusDocument(HOST, """
                            if(window['$key'])return null;
                            var path=${org.json.JSONObject.quote(state.getString("endpoint"))},u=new URL(path,location.href);
                            if(u.origin!==location.origin || !/^\/student\/for-std\/grade\/sheet\/info(?:\/|$)/.test(u.pathname))return null;
                            var ctrl=new AbortController(),slot=window['$key']={ctrl:ctrl,studentToken:${org.json.JSONObject.quote(detectedStudentToken.orEmpty())}};
                            var timeout=setTimeout(()=>ctrl.abort(),${CampusNetworkAdvisor.API_MILLIS - 500});
                            fetch(u.href,{credentials:'same-origin',mode:'same-origin',redirect:'error',signal:ctrl.signal})
                              .then(r=>{if(r.status===401||r.status===403){slot.login=true;return;}if(!r.ok)throw Error();return r.json();})
                              .then(data=>{if(data!=null)slot.payload=data;else if(!slot.login)slot.failed=true;})
                              .catch(()=>{slot.failed=true;}).finally(()=>clearTimeout(timeout));
                            return {};
                        """.trimIndent())
                    }
                    delay(240)
                }
                @Suppress("UNREACHABLE_CODE") AcademicGradesSnapshot()
            } ?: preview?.takeIf { isSheet(view.url.orEmpty()) }?.withAccountKey(
                extractAccountDigest(view.url, detectedEndpoint, detectedStudentToken, null)
            ) ?: error("成绩单尚未就绪，请检查连接或在教务页面完成验证")
            rawResult
        } finally {
            if (!com.example.npucourse.data.auth.NwpuWebViewPool.isDiscarded(view)) {
                view.evaluateJavascript("if(window['$key']){window['$key'].ctrl.abort();delete window['$key'];}", null)
            }
        }
    }

    companion object {
        const val SHEET_URL = "https://jwxt.nwpu.edu.cn/student/for-std/grade/sheet"
        internal fun selectSnapshot(api: AcademicGradesSnapshot, dom: AcademicGradesSnapshot?,
                                    totalRows: Int? = null, paginated: Boolean = false): AcademicGradesSnapshot {
            if (dom == null) return api
            val fuller = if (dom.items.size > api.items.size) dom else api
            val official = api.officialGpa ?: dom.officialGpa
            val note = when {
                fuller === dom -> dom.coverageNote
                totalRows != null && api.items.size + api.unmatchedRows < totalRows ->
                    "${api.coverageNote}；成绩单共 ${totalRows} 条，接口仅返回部分记录"
                totalRows == null && paginated && api.items.size <= dom.items.size ->
                    "${api.coverageNote}；页面含分页，完整性待核对"
                else -> api.coverageNote
            }
            return fuller.copy(officialGpa = official, gpa = official ?: fuller.gpa, coverageNote = note)
        }

        private const val HOST = "jwxt.nwpu.edu.cn"
        internal fun isSheet(url: String) = NwpuWebVpnRouter.host(url) == HOST &&
            URI(url).path.let { it == "/student/for-std/grade/sheet" || it.startsWith("/student/for-std/grade/sheet/") }

        private const val LOGIN_FORM = """
            if(Array.from(document.querySelectorAll('input[type=password],#fm1,#fm2,form[action*="/cas/login"]'))
              .some(e=>e.getClientRects().length && getComputedStyle(e).visibility!=='hidden'))return {login:true};
        """

        internal const val GRADE_DOM = """
            var sheet=/^\/student\/for-std\/grade\/sheet(?:\/|$)/;
            if(!sheet.test(location.pathname)){
              var entry=Array.from(document.querySelectorAll('a[href],iframe[src]')).map(a=>a.href||a.src)
                .find(u=>{try{var p=new URL(u,location.href);return p.origin===location.origin && sheet.test(p.pathname);}catch(e){return false;}});
              return {home:entry||''};
            }
            var items=[],body=document.body.innerText||'';
            var aliases={'课程名称':'courseName','课程名':'courseName','课号':'courseCode','课程类别':'courseType','课程性质':'courseType',
              '培养方案模块':'moduleName','课程归属':'moduleName','修读类别':'examType','考试性质':'examType',
              '成绩方式':'gradingScale','计分制':'gradingScale','是否通过':'passed'};
            for(var table of document.querySelectorAll('table')){
              var rows=Array.from(table.rows),header=rows.findIndex(r=>/课程名|课程名称/.test(r.innerText) && /成绩|绩点/.test(r.innerText));
              if(header<0)continue;
              var cols=Array.from(rows[header].cells).map(c=>c.innerText.trim().split(/[（(\n]/)[0].trim());
              var caption=table.caption && table.caption.innerText || '';
              var term=/学期/.test(caption) ? caption.trim() : '';
              for(var r of rows.slice(header+1)){
                var text=(r.innerText||'').trim();
                if(!text || /^(暂无成绩|暂无数据|未查询到成绩|合计|总计)/.test(text) || r.querySelector('th'))continue;
                if(r.cells.length!==cols.length){items.push(null);continue;}
                var item={};Array.from(r.cells).forEach((c,i)=>{
                  var value=c.innerText.trim(),key=aliases[cols[i]]||cols[i];
                  if(value && !item[key])item[key]=value;
                });
                item.recordId=r.getAttribute('data-grade-id')||r.getAttribute('data-lesson-id')||r.getAttribute('data-id')||'';
                if(term && !item['学期'] && !item['学年学期'])item.term=term;
                items.push(item);
              }
            }
            var gpa=body.match(/(?:平均学分绩点|平均绩点|GPA)\s*[:：]?\s*(\d+(?:\.\d+)?)/i);
            var pager=document.querySelector('.pagination,.pager,.el-pagination,.ant-pagination,[aria-label*=分页]');
            var total=body.match(/共\s*([\d,]+)\s*(?:条|门)/);
            var next=pager && Array.from(pager.querySelectorAll('a,button,li')).some(e=>
              !e.closest('[disabled],[aria-disabled=true],.disabled,.is-disabled,.ant-pagination-disabled') &&
              (/上一页|下一页|prev|next/i.test([e.innerText,e.title,e.className,e.getAttribute('aria-label')].join(' ')) ||
               /^\d+$/.test(e.innerText.trim()) && Number(e.innerText)>1));
            var preview=(items.length || /暂无成绩|尚无成绩|未查询到成绩/.test(body)) ?
              {items:items,gpa:gpa?gpa[1]:null,totalRows:total?Number(total[1].replace(/,/g,'')):null,
               partial:!!next || !!(total && Number(total[1].replace(/,/g,''))>items.length)} : null;
            var candidates=performance.getEntriesByType('resource').map(e=>e.name)
              .concat(Array.from(document.querySelectorAll('[href],[data-url]')).map(e=>e.getAttribute('data-url')||e.getAttribute('href')));
            var endpoint=candidates.filter(Boolean).map(v=>{try{return new URL(v,location.href);}catch(e){return null;}})
              .find(u=>u && u.origin===location.origin && /^\/student\/for-std\/grade\/sheet\/info(?:\/|$)/.test(u.pathname));
            if(!endpoint){
              // Some sheet versions advertise the JSON route in the inline page bootstrap.
              for(var script of document.scripts){
                if(script.src)continue;
                var match=script.textContent.match(/["'](\/student\/for-std\/grade\/sheet\/info(?:\/[\w/-]+)?(?:\?[\w%=&+-]+)?)["']/);
                if(match){endpoint=new URL(match[1],location.origin);break;}
              }
            }
            var sidMatch=(location.pathname+' '+(endpoint?endpoint.pathname:'')).match(/\/student\/for-std\/grade\/sheet\/(?:info|semester-index|index)\/([A-Za-z0-9_-]{3,64})/);
            var sidDom=!sidMatch && body.match(/(?:学号|Student\s*ID)\s*[:：]?\s*([A-Za-z0-9_-]{6,20})/i);
            var studentToken=(sidMatch&&sidMatch[1])||(sidDom&&sidDom[1])||'';
            var result={};
            if(endpoint)result.endpoint=endpoint.href;
            if(preview)result.preview=preview;
            if(studentToken)result.studentToken=studentToken;
            return result;
        """

        private fun AcademicGradesSnapshot.withAccountKey(key: String): AcademicGradesSnapshot =
            if (key.isBlank() || accountKey == key) this else copy(accountKey = key)

        private val validAccountId = Regex("""^[A-Za-z0-9_-]{3,64}$""")
        private val placeholderIds = setOf("null", "undefined", "none", "nan")
        private fun String.isUsableAccountId(): Boolean =
            validAccountId.matches(this) &&
                lowercase(java.util.Locale.ROOT) !in placeholderIds &&
                any { it != '0' }

        internal fun extractScalarId(value: Any?): String? = when (value) {
            null, org.json.JSONObject.NULL -> null
            is String -> value.trim().takeIf { it.isUsableAccountId() }
            is Number -> {
                val text = if (value is Double || value is Float) {
                    val d = value.toDouble()
                    if (!d.isFinite() || d % 1.0 != 0.0) null else d.toLong().toString()
                } else value.toString()
                text?.takeIf { it.isUsableAccountId() }
            }
            is org.json.JSONObject -> listOf("id", "code", "studentId", "studentCode", "stdId", "xh")
                .firstNotNullOfOrNull { subKey -> extractScalarId(value.opt(subKey)) }
            else -> null
        }

        internal fun extractAccountDigest(
            url: String?,
            endpoint: String?,
            domToken: String?,
            rawPayload: String?,
        ): String {
            val idPattern = Regex("""/student/for-std/grade/sheet/(?:info|semester-index|index)/([A-Za-z0-9_-]{3,64})""")
            val idKeys = listOf("studentId", "studentAssoc", "studentCode", "stdPersonId", "stdId", "userCode", "student")
            val jsonToken = rawPayload?.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching {
                    val obj = org.json.JSONTokener(raw).nextValue() as? org.json.JSONObject ?: return@runCatching null
                    val containers = listOfNotNull(obj.optJSONObject("data"), obj)
                    containers.firstNotNullOfOrNull { container ->
                        idKeys.firstNotNullOfOrNull { key -> extractScalarId(container.opt(key)) }
                    }
                }.getOrNull()
            }
            val rawId = extractScalarId(domToken)
                ?: endpoint?.let { idPattern.find(it)?.groupValues?.getOrNull(1) }?.let(::extractScalarId)
                ?: url?.let { idPattern.find(it)?.groupValues?.getOrNull(1) }?.let(::extractScalarId)
                ?: jsonToken
                ?: return ""
            val bytes = MessageDigest.getInstance("SHA-256").digest(("jwxt:$rawId").toByteArray(Charsets.UTF_8))
            return bytes.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}
