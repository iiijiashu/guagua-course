package com.example.npucourse.data.repository

import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.campuslife.*
import com.example.npucourse.domain.campus.field
import com.example.npucourse.domain.campus.objects
import java.net.URL
import java.net.HttpURLConnection
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlin.coroutines.resume
import org.json.JSONObject
import org.json.JSONTokener
import org.json.JSONArray

class OfficialCampusLifeRepository(context: Context) {
    private val appContext = context.applicationContext
    val store = CampusLifeStore(context)
    suspend fun campuses(browser: WebView? = null) = CampusBalanceParser.options(request(mapOf("type" to "select", "level" to "0"), browser))
    suspend fun buildings(campus: DormOption, browser: WebView? = null) = CampusBalanceParser.options(request(mapOf("type" to "select", "level" to "1", "campus" to campus.value), browser))
    suspend fun rooms(campus: DormOption, building: DormOption, browser: WebView? = null) = CampusBalanceParser.options(request(mapOf("type" to "select", "level" to "2", "campus" to campus.value, "building" to building.value), browser))
    suspend fun electricity(browser: WebView? = null): CampusBalance {
        val selection = store.selection ?: throw IllegalStateException("请先选择宿舍")
        val result = readElectricity(browser, selection)
        check(store.saveElectricityIfCurrent(selection, result)) { "宿舍已更改，请重新查询" }
        return result
    }

    internal suspend fun readElectricity(browser: WebView?, selection: DormSelection): CampusBalance {
        val raw = request(mapOf("type" to "IEC", "level" to "3", "campus" to selection.campus.value,
            "building" to selection.building.value, "room" to selection.room.value), browser)
        return CampusBalanceParser.electricity(raw, selection, System.currentTimeMillis())
    }

    internal suspend fun readNetworkBalance(view: WebView): CampusBalance? = withContext(Dispatchers.Main.immediate) {
        val url = view.url.orEmpty()
        if (NwpuWebVpnRouter.host(url) != "zizhu.nwpu.edu.cn") return@withContext null
        val raw = evaluate(view, """
            (()=>{
              if(!${NwpuWebVpnRouter.originGuard("zizhu.nwpu.edu.cn")}||visible(document.getElementById('login-form')))return JSON.stringify([]);
              const labels=['账户总余额','帐户总余额','账户余额','帐户余额','钱包余额','可用余额','账号余额'];
              const result=[];
              function visible(el) {
                if(!el || !el.getClientRects().length)return false;
                for(let node=el;node;node=node.parentElement) {
                  const css=getComputedStyle(node);
                  if(node.hidden || node.getAttribute('aria-hidden')==='true' ||
                     css.display==='none' || css.visibility==='hidden' || Number(css.opacity)===0)return false;
                }
                return true;
              }
              function text(el) {
                if(!el || el.textContent.trim().length>=80 || !visible(el))return '';
                const walker=document.createTreeWalker(el,NodeFilter.SHOW_TEXT);
                let value='';
                while(walker.nextNode()) {
                  const node=walker.currentNode;
                  if(visible(node.parentElement))value+=node.nodeValue;
                }
                return value.replace(/\s+/g,' ').trim();
              }
              function hasCurrencyCue(el) {
                for (let scope=el, depth=0; scope && depth<4; scope=scope.parentElement, depth++) {
                  if (!visible(scope)) break;
                  if (/^(UL|TBODY|TABLE|FORM|BODY)$/i.test(scope.tagName)) break;
                  if (scope !== el && text(scope).length > 60) break;
                  const nodes = [scope, ...scope.querySelectorAll('i,span,svg,em')];
                  for (const n of nodes) {
                    if (!visible(n)) continue;
                    const cls = typeof n.className === 'string' ? n.className : (n.getAttribute('class') || '');
                    if (/(?:fa|glyphicon|icon)[-_a-z0-9]*(?:jpy|rmb|yen|cny)/i.test(cls)) return true;
                    const before = getComputedStyle(n, '::before').content || '';
                    if (before.indexOf('¥') >= 0 || before.indexOf('￥') >= 0 || before.indexOf(String.fromCharCode(0xF157)) >= 0) return true;
                    if (/^[¥￥]$/.test(n.textContent.trim())) return true;
                  }
                  if (/^(TR|LI)$/i.test(scope.tagName)) break;
                }
                return false;
              }
              function normalizeValue(raw, allowCue) {
                if (!raw) return '';
                if (/[¥￥元]|RMB|CNY/i.test(raw)) return raw;
                if (!allowCue) return '';
                const cleaned = raw.replace(/\s*(?:缴费|充值|在线缴费|去缴费|详情|明细|更多)(?:\s*[>›»])?\s*$/g, '').trim();
                return /^-?\d{1,8}(?:\.\d{1,4})?$/.test(cleaned) ? ('¥' + cleaned) : '';
              }
              for(const el of document.querySelectorAll('label,th,td,dt,dd,span,p,div,li,tr,strong,b')) {
                const rawRow=text(el);
                const leadingYen=/^[¥￥]\s*/.test(rawRow);
                const row=leadingYen ? rawRow.replace(/^[¥￥]\s*/, '') : rawRow;
                const label=labels.find(key=>row.startsWith(key));
                if(!label)continue;
                const inline=row.slice(label.length).replace(/^\s*[:：]?\s*/,'');
                if(inline) {
                  const val=normalizeValue(inline, leadingYen || hasCurrencyCue(el));
                  if(val)result.push({label,value:val});
                } else {
                  // Ascend through label-only wrappers, stopping before the next unrelated row.
                  for(let node=el;node && text(node)===rawRow;node=node.parentElement) {
                    const siblingText=text(node.nextElementSibling);
                    const val=normalizeValue(
                      siblingText,
                      leadingYen || hasCurrencyCue(el) || hasCurrencyCue(node) ||
                        hasCurrencyCue(node.previousElementSibling) || hasCurrencyCue(node.parentElement)
                    );
                    if(val)result.push({label,value:val});
                  }
                }
              }
              return JSON.stringify(result);
            })()
        """.trimIndent())
        if (view.url != url) return@withContext null
        uniqueVisibleNetworkBalance(raw, System.currentTimeMillis())
    }

    suspend fun readNetworkBalanceWithWait(view: WebView, timeoutMillis: Long = 4_000L): CampusBalance? =
        withContext(Dispatchers.Main.immediate) {
            val page = view.url ?: return@withContext null
            if (NwpuWebVpnRouter.host(page) != "zizhu.nwpu.edu.cn") return@withContext null
            kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
                var balance: CampusBalance? = null
                while (view.url == page && balance == null) {
                    balance = readNetworkBalance(view)
                    if (balance == null && view.url == page) delay(300)
                }
                balance
            }
        }

    suspend fun readNetworkCenterDetails(view: WebView): NetworkCenterSummary? = withContext(Dispatchers.Main.immediate) {
        val revision = store.networkAccountRevision
        val page = view.url
        val data = view.campusDocument(NETWORK_HOST, """
            $NETWORK_DOM
            if(!document.body || login())return null;
            var fields={},devices=[],links={};
            var names={packageName:['当前套餐','上网套餐','产品名称','当前产品','当前资费'],
              nextPackageName:['下月套餐','下周期套餐','预约套餐','下期产品'],
              usedFluxText:['已用流量','本月流量','已使用流量'],remainFluxText:['剩余流量','可用流量'],
              lockedAmountText:['锁定金额','冻结金额','锁定余额'],accountStatus:['账户状态','账号状态','用户状态']};
            document.querySelectorAll('dt,dd,td,th,label,span,b,p,div,li').forEach(el=>{
              if(el.children.length>2 || !visible(el))return;
              var line=(el.innerText||'').trim();
              if(!line || line.length>100)return;
              Object.keys(names).forEach(key=>{
                if(fields[key])return;
                var name=names[key].find(n=>line===n || line.indexOf(n+'：')===0 || line.indexOf(n+':')===0);
                if(!name)return;
                var value=line.slice(name.length).replace(/^[\s:：]+/,'') || (visible(el.nextElementSibling)?el.nextElementSibling.innerText:'');
                if(value && value.trim().length<80)fields[key]=value.trim();
              });
            });
            document.querySelectorAll('table').forEach(table=>{
              var rows=Array.from(table.rows),cols=rows.length ? Array.from(rows[0].cells).map(c=>c.innerText.trim()):[];
              var ip=cols.findIndex(c=>/^(IP|IP地址|IP 地址)$/i.test(c)),mac=cols.findIndex(c=>/^MAC(地址| 地址)?$/i.test(c));
              if(ip<0 && mac<0)return;
              rows.slice(1).filter(visible).forEach(row=>{
                var cell=i=>row.cells[i]?row.cells[i].innerText.trim():'';
                if(!cell(ip)&&!cell(mac))return;
                devices.push({ip:cell(ip),mac:cell(mac),loginTime:cell(cols.findIndex(c=>/上线时间|登录时间|接入时间/.test(c))),
                  trafficText:cell(cols.findIndex(c=>/流量/.test(c)))});
              });
            });
            document.querySelectorAll('a[href]').forEach(a=>{
              var u=new URL(a.href,location.href);
              if(u.origin===location.origin && u.pathname==='/user/change-product')links.changePackageUrl=u.origin+u.pathname;
              if(u.origin==='https://wszf.nwpu.edu.cn' && u.pathname==='/caslogin_zf.aspx')links.payUrl=u.origin+u.pathname;
            });
            return Object.assign(fields,links,{devices:devices});
        """.trimIndent()) ?: return@withContext null
        val balance = readNetworkBalance(view)?.value?.toPlainString().orEmpty()
        if (view.url != page) return@withContext null
        val devices = data.optJSONArray("devices")?.objects().orEmpty().map {
            NetworkDevice(it.field("ip"), it.field("mac"), it.field("loginTime"), it.field("trafficText"))
        }
        val options = readPackageChangeOptions(view)
        if (view.url != page || listOf("packageName","nextPackageName","usedFluxText","remainFluxText","lockedAmountText","accountStatus")
                .all { data.field(it).isEmpty() } && balance.isEmpty() && devices.isEmpty() && options.isEmpty()) return@withContext null
        val defaults = NetworkCenterSummary()
        val result = NetworkCenterSummary(balance, data.field("packageName"), data.field("nextPackageName"), data.field("usedFluxText"),
            data.field("remainFluxText"), data.field("lockedAmountText"), accountStatus = data.field("accountStatus"),
            onlineDevices = devices, availablePackages = options, source = "网络自助服务", updatedAt = System.currentTimeMillis(),
            changePackageUrl = data.field("changePackageUrl").ifBlank { defaults.changePackageUrl },
            payUrl = data.field("payUrl").ifBlank { defaults.payUrl })
        result.takeIf { store.saveNetworkCenterIfCurrent(revision, it) }
    }

    suspend fun readPackageChangeOptions(view: WebView): List<NetworkPackageOption> {
        val data = view.campusDocument(NETWORK_HOST, """
            $NETWORK_DOM
            if(!onChangePage())return null;
            return {options:options().map(el=>({id:el.value,name:optionName(el),selected:el.selected||el.checked||false,
              description:el.getAttribute('title')||''}))};
        """.trimIndent())
        return data?.optJSONArray("options")?.objects().orEmpty().map {
            NetworkPackageOption(it.field("id"), it.field("name"), it.field("description"), it.optBoolean("selected"))
        }
    }

    suspend fun submitPackageChange(view: WebView, optionId: String): Result<String> = campusAction {
        val feedback = "Array.from(document.querySelectorAll('[role=alert],.alert,.swal-text,.swal2-html-container,.sweet-alert p,.toast,.help-block')).filter(visible).map(e=>e.innerText.trim()).filter(Boolean).join(' ')"
        val sent = view.campusDocument(NETWORK_HOST, """
            $NETWORK_DOM
            if(!onChangePage())return null;
            var option=options().find(el=>el.value===${JSONObject.quote(optionId)});
            if(!option)return null;
            var control=option.tagName==='OPTION'?option.closest('select'):option, form=control.form;
            var scope=form || control.closest('section,main,.panel') || document.body;
            if(form && new URL(form.action,location.href).origin!==location.origin)return null;
            var button=Array.from(scope.querySelectorAll('button,input[type=submit],input[type=button]')).find(el=>
              visible(el) && !el.disabled && /提交|确认变更|预约变更|更改套餐|确定/.test(el.innerText||el.value));
            if(!button || button.formAction && new URL(button.formAction,location.href).origin!==location.origin)return null;
            var previous=$feedback;
            if(option.tagName==='OPTION')control.value=option.value;else control.checked=true;
            control.dispatchEvent(new Event('change',{bubbles:true}));
            button.click();return {previous:previous};
        """.trimIndent()) ?: error("请打开学校套餐变更页面，选择可用套餐")
        val previous = sent.field("previous")
        val message = kotlinx.coroutines.withTimeoutOrNull(4_000) {
            var reply: String? = null
            while (reply == null) {
                val data = view.campusDocument(NETWORK_HOST, "$NETWORK_DOM\nreturn {message:$feedback};")
                reply = data?.field("message")?.takeIf { it.isNotBlank() && it != previous }
                if (reply == null) delay(180)
            }
            reply
        } ?: error("尚未收到变更回执，请在学校页面核对预约记录")
        check(!Regex("失败|错误|无权|禁止|不可|无法").containsMatchIn(message)) { message }
        check(Regex("成功|已提交|已受理|已预约|已变更").containsMatchIn(message)) { "请在学校页面继续确认：$message" }
        message
    }

    private suspend fun request(fields: Map<String, String>, browser: WebView?): String {
        val body = (mapOf("feeitemid" to "182") + fields).entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        if (browser != null) return browserRequest(browser, body)
        val accountRevision = com.example.npucourse.domain.auth.NwpuSession.accountChanges.value
        return withContext(Dispatchers.IO) {
            val connection = URL(ELECTRIC_ENDPOINT).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 7_000
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                connection.setRequestProperty("Referer", ELECTRIC_PAGE)
                connection.setRequestProperty("User-Agent", withContext(Dispatchers.Main) { android.webkit.WebSettings.getDefaultUserAgent(appContext) })
                connection.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
                // Cookie read is restricted to the actual service origin; never logged or persisted here.
                withContext(Dispatchers.Main) { CookieManager.getInstance().getCookie(ELECTRIC_PAGE) }
                    ?.let { connection.setRequestProperty("Cookie", it) }
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                checkStatus(connection.responseCode)
                withContext(Dispatchers.Main) {
                    if (com.example.npucourse.domain.auth.NwpuSession.accountChanges.value != accountRevision) {
                        throw VerificationRequired("账号状态已变化，请重新登录")
                    }
                    connection.headerFields.filterKeys { it?.equals("Set-Cookie", true) == true }.values.flatten()
                        .forEach { CookieManager.getInstance().setCookie(ELECTRIC_PAGE, it) }
                    CookieManager.getInstance().flush()
                }
                val bytes = connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    while (true) {
                        val count = input.read(chunk)
                        if (count < 0) break
                        require(output.size() + count <= 1_000_000) { "学校响应超过安全上限" }
                        output.write(chunk, 0, count)
                    }
                    output.toByteArray()
                }
                require(bytes.size <= 1_000_000) { "学校响应超过安全上限" }
                val raw = bytes.toString(Charsets.UTF_8)
                if (raw.trimStart().startsWith('<')) throw VerificationRequired("请在应用内完成学校安全验证")
                if (com.example.npucourse.domain.auth.NwpuSession.accountChanges.value != accountRevision) {
                    throw VerificationRequired("账号状态已变化，请重新登录")
                }
                raw
            } finally { connection.disconnect() }
        }
    }

    private suspend fun browserRequest(view: WebView, body: String): String = withContext(Dispatchers.Main) {
        check(NwpuWebVpnRouter.host(view.url) == "yktapp.nwpu.edu.cn") {
            "请在应用内完成电费服务验证，再重试查询"
        }
        val key = "__npuElectric_" + java.util.UUID.randomUUID().toString().replace("-", "")
        evaluate(view, """
            (function(){
              if(!${NwpuWebVpnRouter.originGuard("yktapp.nwpu.edu.cn")})return 'blocked';
              var controller=new AbortController();
              var slot=window['$key']={result:null,controller:controller};
              var timer=setTimeout(function(){controller.abort();},${CampusNetworkAdvisor.API_MILLIS - 500});
              fetch('/jfdt/charge/feeitem/getThirdData',{method:'POST',signal:controller.signal,credentials:'same-origin',mode:'same-origin',redirect:'error',headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8'},body:${JSONObject.quote(body)}})
                .then(function(r){r.text().then(function(t){if(t&&t.length>1000000)t=t.substring(0,1000000);slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
        """.trimIndent()).also { check(it == "started") { "学校服务页面尚未就绪" } }
        try {
            withTimeout(CampusNetworkAdvisor.API_MILLIS) {
                while (true) {
                    // ES5：老版本 WebView 不支持可选链
                    val result = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null)||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        checkStatus(reply.getInt("status"))
                        val raw = reply.getString("raw")
                        if (raw.trimStart().startsWith('<')) throw VerificationRequired("学校服务要求重新登录或验证")
                        return@withTimeout raw
                    }
                    delay(120)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IllegalStateException("学校服务响应超时，请检查网络后重试")
        } finally {
            if (!com.example.npucourse.data.auth.NwpuWebViewPool.isDiscarded(view)) {
                view.evaluateJavascript("if(window['$key'])window['$key'].controller.abort(); delete window['$key'];", null)
            }
        }
    }
    private suspend fun evaluate(view: WebView, script: String): String = suspendCancellableCoroutine { continuation ->
        view.evaluateJavascript(script) { raw -> if (continuation.isActive) continuation.resume(runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()) }
    }
    private fun checkStatus(code: Int) {
        if (code == 412) throw VerificationRequired("学校电费服务需要安全验证（HTTP 412），请在应用内打开验证页面后重试")
        if (code in listOf(301,302,303,307,308,401,403)) throw VerificationRequired("学校电费服务需要登录，请在应用内打开验证页面")
        check(code == 200) { "学校电费服务暂时无法响应（HTTP $code），上次余额保持不变" }
    }
    internal class VerificationRequired(message: String) : IllegalStateException(message)
    companion object {
        internal fun uniqueVisibleNetworkBalance(raw: String, now: Long): CampusBalance? {
            val pairs = runCatching { JSONArray(raw) }.getOrNull() ?: return null
            return (0 until pairs.length()).mapNotNull { index ->
                val pair = pairs.optJSONObject(index) ?: return@mapNotNull null
                runCatching { CampusBalanceParser.networkVisible(pair.getString("label"), pair.getString("value"), now) }.getOrNull()
            }.distinctBy { it.value.stripTrailingZeros() }.singleOrNull()
        }

        private const val NETWORK_HOST = "zizhu.nwpu.edu.cn"
        private const val NETWORK_DOM = """
            function visible(el){return !!(el && el.getClientRects().length && getComputedStyle(el).visibility!=='hidden');}
            function login(){return Array.from(document.querySelectorAll('input[type=password],#login-form')).some(visible);}
            function onChangePage(){return !login() && (location.pathname.replace(/\/$/,'')==='/user/change-product' ||
              /^#\/?user\/change-product(?:[?]|$)/.test(location.hash));}
            function optionName(el){return (el.label || (el.labels && el.labels[0] && el.labels[0].innerText) || el.title || el.value).trim();}
            function options(){return Array.from(document.querySelectorAll('select option,input[type=radio]')).filter(el=>{
              var control=el.closest('select') || el;
              return !control.disabled && !el.disabled && el.value && !/请选择/.test(optionName(el)) &&
                (visible(control) || (control.labels && Array.from(control.labels).some(visible)));
            });}
        """
        const val ELECTRIC_PAGE = "https://yktapp.nwpu.edu.cn/jfdt/"
        const val ELECTRIC_ENDPOINT = "https://yktapp.nwpu.edu.cn/jfdt/charge/feeitem/getThirdData"
        const val NETWORK_PAGE = "https://zizhu.nwpu.edu.cn/"
        const val NETWORK_SSO_PAGE = "https://zizhu.nwpu.edu.cn:8900/sso/ids/index"
    }
}
