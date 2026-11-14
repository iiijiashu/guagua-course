package com.example.npucourse.data.repository

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.campuslife.*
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
        if (!com.example.npucourse.domain.auth.NwpuAuthPolicy.isOfficialPage(url) ||
            android.net.Uri.parse(url).host != "zizhu.nwpu.edu.cn"
        ) return@withContext null
        val raw = evaluate(view, """
            (()=>{
              if(location.origin!=='https://zizhu.nwpu.edu.cn'||document.getElementById('login-form'))return JSON.stringify([]);
              const labels=['账户余额','帐户余额','钱包余额','可用余额','账号余额'];const result=[];
              for(const el of document.querySelectorAll('label,th,dt,span,p,div')){
                if(el.children.length)continue;
                const label=el.textContent.trim().replace(/[:：]$/,'').trim();if(!labels.includes(label))continue;
                const siblings=[el.nextElementSibling,el.parentElement?.nextElementSibling];
                const row=el.closest('tr');if(row)siblings.push(row.lastElementChild);
                for(const sibling of siblings){const value=sibling?.textContent.trim();if(value&&value.length<80)result.push({label,value});}
                const parent=el.parentElement?.textContent.trim().replace(el.textContent,'').trim();if(parent&&parent.length<80)result.push({label,value:parent});
                if(result.length>=30)break;
              }
              return JSON.stringify(result.slice(0,30));
            })()
        """.trimIndent())
        if (view.url != url) return@withContext null
        val pairs = runCatching { JSONArray(raw) }.getOrNull() ?: return@withContext null
        (0 until pairs.length()).mapNotNull { index ->
            val pair = pairs.optJSONObject(index) ?: return@mapNotNull null
            runCatching { CampusBalanceParser.networkVisible(pair.getString("label"), pair.getString("value"), System.currentTimeMillis()) }.getOrNull()
        }.distinctBy { it.amount }.singleOrNull()
    }

    private suspend fun request(fields: Map<String, String>, browser: WebView?): String {
        val body = (mapOf("feeitemid" to "182") + fields).entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        return if (browser != null) browserRequest(browser, body) else withContext(Dispatchers.IO) {
            val connection = URL(ELECTRIC_ENDPOINT).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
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
                check(!raw.trimStart().startsWith('<')) { "学校服务需要登录或安全验证，请在应用内打开验证页面" }
                raw
            } finally { connection.disconnect() }
        }
    }

    private suspend fun browserRequest(view: WebView, body: String): String = withContext(Dispatchers.Main) {
        check(android.net.Uri.parse(view.url.orEmpty()).let { it.scheme == "https" && it.host == "yktapp.nwpu.edu.cn" && it.port in listOf(-1,443) && it.userInfo == null }) {
            "请在应用内完成电费服务验证，再重试查询"
        }
        val key = "__npuElectric_" + java.util.UUID.randomUUID().toString().replace("-", "")
        evaluate(view, """
            (function(){
              if(location.origin!=='https://yktapp.nwpu.edu.cn')return 'blocked';
              var slot=window['$key']={result:null};
              var timer=setTimeout(function(){if(!slot.result)slot.result={status:0,timeout:true};},20000);
              fetch('/jfdt/charge/feeitem/getThirdData',{method:'POST',credentials:'same-origin',mode:'same-origin',redirect:'error',headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8'},body:${JSONObject.quote(body)}})
                .then(function(r){r.text().then(function(t){if(t&&t.length>1000000)t=t.substring(0,1000000);slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
        """.trimIndent()).also { check(it == "started") { "学校服务页面尚未就绪" } }
        try {
            withTimeout(12_000) {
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
        } finally { view.evaluateJavascript("delete window['$key'];", null) }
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
        const val ELECTRIC_PAGE = "https://yktapp.nwpu.edu.cn/jfdt/"
        const val ELECTRIC_ENDPOINT = "https://yktapp.nwpu.edu.cn/jfdt/charge/feeitem/getThirdData"
        const val NETWORK_PAGE = "https://zizhu.nwpu.edu.cn/"
    }
}
