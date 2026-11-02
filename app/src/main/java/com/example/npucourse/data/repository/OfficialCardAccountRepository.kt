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
            (function(){
              if(location.origin!=='https://ecampus.nwpu.edu.cn')return 'blocked';
              var token='';
              try{var v=JSON.parse(localStorage.getItem('vuex')||'{}');token=(v.user&&v.user.token)||'';}catch(e){}
              if(!token)return 'no-token';
              var slot=window['$key']={result:null};
              var timer=setTimeout(function(){if(!slot.result)slot.result={status:0,timeout:true};},20000);
              fetch('/portal-api/v2/$path',{method:'GET',credentials:'same-origin',mode:'same-origin',redirect:'error',
                headers:{'X-Requested-With':'XMLHttpRequest','X-Id-Token':token,'X-Device-Info':'PC','X-Terminal-Info':'PC'}})
                .then(function(r){r.text().then(function(t){slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        )
        // no-token 要先判，否则会先抛"尚未就绪"（两条 check 顺序反了）
        check(start != "no-token") { "门户登录已失效，请重新登录翱翔门户" }
        check(start == "started") { "门户页面尚未就绪，请先打开翱翔门户完成登录" }
        try {
            return withTimeout(12_000) {
                while (true) {
                    // ES5：老版本 WebView 不支持可选链
                    val result = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null)||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        val status = reply.getInt("status")
                        check(status == 200) {
                            when (status) {
                                0 -> "门户没有响应：可能登录已过期，请重新登录翱翔门户"
                                401, 403 -> "门户登录已过期，请重新登录翱翔门户"
                                else -> "门户服务暂时无法响应（状态 $status）"
                            }
                        }
                        return@withTimeout reply.getString("raw")
                    }
                    delay(120)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IllegalStateException("门户响应超时，请检查网络后重试")
        } finally {
            view.evaluateJavascript("delete window['$key'];", null)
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
