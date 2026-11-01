package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.domain.campuslife.ECardJson
import com.example.npucourse.domain.campuslife.ECardAccount
import com.example.npucourse.domain.campuslife.NetworkFeeAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 翱翔门户「校园卡 / 网费」小部件客户端。
 *
 * 接口在门户页面上下文（ecampus.nwpu.edu.cn）执行 fetch，
 * 必须携带门户 JWT：`X-Id-Token` 头（取自页面 Vuex user.token）。
 *
 * getMyECard 返回的 appUrl 是一条 CAS 免密跳转链：
 *   uis CAS（门户会话自动签发 ticket）→ 一卡通 berserker-auth 验票
 *   → 聚合支付页 yktpay.nwpu.edu.cn/cashier-mobile/charge
 * 在该页可用支付宝/微信充值，全程无需一卡通交易密码。
 */
class OfficialCardAccountRepository {

    /** 校园卡余额 + 最近流水 + 充值 SSO 链接。 */
    suspend fun cardAccount(view: WebView): ECardAccount = ECardJson.parseECard(
        portalApi(view, "personalData/getMyECard")
    )

    /** 网费余额 + 套餐 + 自助服务 SSO 链接。 */
    suspend fun networkFee(view: WebView): NetworkFeeAccount = ECardJson.parseNetworkFee(
        portalApi(view, "personalData/getNetworkFeeInfo")
    )

    /** 门户 WebView 是否就绪（已登录 ecampus）。 */
    fun isPortalReady(url: String?): Boolean = runCatching {
        val uri = java.net.URI(url.orEmpty())
        uri.scheme == "https" && uri.host == "ecampus.nwpu.edu.cn" &&
            uri.port in listOf(-1, 443) && uri.userInfo == null
    }.getOrDefault(false)

    /** 从页面 Vuex 取门户 JWT。 */
    suspend fun portalToken(view: WebView): String? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
              try{
                const v=JSON.parse(localStorage.getItem('vuex')||'{}');
                if(v.user&&v.user.token)return v.user.token;
              }catch(e){}
              return '';
            })()
            """.trimIndent()
        )
        raw.ifBlank { null }
    }

    private suspend fun portalApi(view: WebView, path: String): String {
        check(isPortalReady(view.url)) { "请先在应用内打开翱翔门户并完成登录" }
        val key = "__npuPortal_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val start = evaluate(
            view,
            """
            (()=>{
              if(location.origin!=='https://ecampus.nwpu.edu.cn')return 'blocked';
              let token='';
              try{const v=JSON.parse(localStorage.getItem('vuex')||'{}');token=(v.user&&v.user.token)||'';}catch(e){}
              if(!token)return 'no-token';
              const slot=window['$key']={result:null,controller:new AbortController()};
              const timer=setTimeout(()=>slot.controller.abort(),20000);
              fetch('/portal-api/v2/$path',{method:'GET',credentials:'same-origin',mode:'same-origin',redirect:'error',
                headers:{'X-Requested-With':'XMLHttpRequest','X-Id-Token':token,'X-Device-Info':'PC','X-Terminal-Info':'PC'},signal:slot.controller.signal})
                .then(async r=>{if(r.status!==200){slot.result={status:r.status};return;}const t=await r.text();slot.result={status:200,raw:t};})
                .catch(()=>{slot.result={status:0};}).finally(()=>clearTimeout(timer));return 'started';
            })()
            """.trimIndent()
        )
        check(start == "started") { "门户页面尚未就绪，请先打开翱翔门户完成登录" }
        check(start != "no-token") { "门户登录态已失效，请重新打开翱翔门户登录" }
        try {
            return withTimeout(25_000) {
                while (true) {
                    val result = evaluate(view, "JSON.stringify(window['$key']?.result||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        val status = reply.getInt("status")
                        check(status == 200) { "门户服务暂时无法响应（HTTP $status）" }
                        return@withTimeout reply.getString("raw")
                    }
                    delay(150)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } finally {
            view.evaluateJavascript("window['$key']?.controller?.abort();delete window['$key'];", null)
        }
    }

    private suspend fun evaluate(view: WebView, script: String): String =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                view.evaluateJavascript(script) { raw ->
                    if (continuation.isActive) {
                        continuation.resume(
                            runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                        )
                    }
                }
            }
        }

    companion object {
        const val PORTAL_URL = "https://ecampus.nwpu.edu.cn/main.html#/Index"
    }
}
