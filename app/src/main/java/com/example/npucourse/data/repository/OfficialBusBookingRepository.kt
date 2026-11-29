package com.example.npucourse.data.repository

import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import android.webkit.WebView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.campus.BusBookingJson
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 翱翔门户「校车预约」官方 H5 的接口客户端。
 *
 * 学校的反爬 WAF 会对每个请求附加签名参数（qLx64euN），由页面内 JS 生成，
 * 因此所有接口都必须在已加载 hq-bus.nwpu.edu.cn 页面的 WebView 中执行
 * fetch，签名由页面自身的钩子自动完成（与 OfficialCampusLifeRepository 的
 * 电费查询同一套路）。登录态、验证码全部留在 WebView 中，不落盘。
 */
class OfficialBusBookingRepository {

    class SessionRequiredException :
        IllegalStateException("校车服务需要登录或安全验证，请重新连接或打开学校验证页")

    /** 在已就绪的 WebView 上调用一个校车接口；表单编码、JSON 返回。 */
    suspend fun call(view: WebView, endpoint: String, fields: Map<String, String>): String {
        val body = fields.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        val raw = fetchInPage(view, endpoint, body)
        if (!raw.trimStart().startsWith("{")) throw SessionRequiredException()
        return raw
    }

    /**
     * 我的预约：合并“待核验”（已支付，可取消）与“待支付”（未支付，
     * 官方按 syzfsj 分钟倒计时自动作废）两种状态。
     */
    suspend fun myAppointments(view: WebView, studentNo: String): List<BusBookingJson.Appointment> {
        val active = parseAppointmentReply(
            call(view, "GetMyAppointment", mapOf("YYRGH" to studentNo, "YYZT" to STATUS_ACTIVE, "no" to studentNo))
        )
        val unpaid = parseAppointmentReply(
            call(view, "GetMyAppointment", mapOf("YYRGH" to studentNo, "YYZT" to STATUS_UNPAID, "no" to studentNo))
        )
        return active + unpaid
    }

    suspend fun routes(view: WebView, studentNo: String): BusBookingJson.RouteQuery =
        BusBookingJson.parseRoutes(call(view, "GetRouteByType", mapOf("type" to VEHICLE_TYPE, "no" to studentNo)))

    suspend fun rides(
        view: WebView,
        studentNo: String,
        date: java.time.LocalDate,
        route: BusBookingJson.Route,
    ): List<BusBookingJson.Ride> = BusBookingJson.parseRides(
        call(
            view, "GetReserveInfoList",
            mapOf(
                "rq" to date.format(API_DATE),
                "xllx" to VEHICLE_TYPE,
                "xlId" to route.id,
                "gh" to studentNo,
                "no" to studentNo,
            )
        )
    )

    /** 重复预约检查：若该班次已有预约单，返回非空 [BusBookingJson.OrderCheck]。 */
    suspend fun checkOrder(
        view: WebView,
        studentNo: String,
        date: java.time.LocalDate,
        ride: BusBookingJson.Ride,
    ): BusBookingJson.OrderCheck = BusBookingJson.parseOrderCheck(
        call(
            view, "GetAppointmentOrder",
            mapOf(
                "YYRGH" to studentNo,
                "CCRQ" to date.format(API_DATE),
                "objid" to ride.id,
                "SJD" to ride.departTime,
                "no" to studentNo,
            )
        )
    )

    /**
     * 提交预约。返回订单号；若返回支付单号则表示需要继续支付。
     * 需要支付时返回 [PaymentNeeded]，由界面引导用户到官方页面支付。
     */
    suspend fun book(
        view: WebView,
        studentNo: String,
        date: java.time.LocalDate,
        ride: BusBookingJson.Ride,
    ): BookResult {
        // 与官方页面一致的重复预约检查：已有非“未支付”订单时直接拦截。
        val existing = BusBookingJson.parseOrderCheck(
            call(
                view, "GetAppointmentOrder",
                mapOf(
                    "YYRGH" to studentNo,
                    "CCRQ" to date.format(API_DATE),
                    "objid" to ride.id,
                    "SJD" to ride.departTime,
                    "no" to studentNo,
                )
            )
        )
        if (existing.hasOrder && existing.status != "未支付") {
            throw BusBookingJson.BusBookingException("您已预约该车次，不能重复预约")
        }
        val orderNo = BusBookingJson.parseTextResult(
            call(
                view, "ConfirmAppointment",
                mapOf("PBGLID" to ride.id, "date" to date.format(API_DATE), "account" to studentNo, "no" to studentNo)
            )
        )
        check(orderNo.isNotBlank()) { "校车预约未返回订单号" }
        // 官方页面在拿到订单号后轮询支付状态：“0” 表示无需支付、预约成功。
        val prepay = try {
            withTimeoutOrNull(CampusNetworkAdvisor.API_MILLIS) { pollPrePayOrderNo(view, studentNo, date, ride.id, orderNo) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return BookResult.Pending(orderNo)
        }
        return when (prepay) {
            "0" -> BookResult.Confirmed(orderNo)
            null -> BookResult.Pending(orderNo)
            else -> BookResult.NeedsPayment(orderNo, prepay)
        }
    }

    /**
     * 轮询支付状态：返回 "0" 表示无需支付，非空为支付单号，
     * 一段时间内未出结果则返回 null（订单已创建、状态待确认）。
     */
    private suspend fun pollPrePayOrderNo(
        view: WebView,
        studentNo: String,
        date: java.time.LocalDate,
        rideId: String,
        orderNo: String,
    ): String? {
        repeat(12) {
            val prepay = BusBookingJson.parseTextResult(
                call(
                    view, "GetPrePayOrderNo",
                    mapOf(
                        "orderNo" to orderNo,
                        "date" to date.format(API_DATE),
                        "schedulingMngID" to rideId,
                        "no" to studentNo,
                    )
                )
            )
            if (prepay.isNotBlank()) return prepay
            delay(2_000)
        }
        return null
    }

    suspend fun cancel(
        view: WebView,
        studentNo: String,
        appointment: BusBookingJson.Appointment,
    ): String = BusBookingJson.parseCancel(
        call(view, "CancelTheReservation", mapOf("objid" to appointment.id, "no" to studentNo))
    )

    /** 从页面 URL 或 localStorage 提取学号（SSO 跳转后在 ?NO= 学号）。 */
    suspend fun studentNo(view: WebView): String? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
              if(!${NwpuWebVpnRouter.originGuard("hq-bus.nwpu.edu.cn")})return '';
              const m=location.hash.match(/[?&]NO=([^&]+)/);
              if(m)return m[1];
              return localStorage.getItem('NO')||'';
            })()
            """.trimIndent()
        )
        raw.ifBlank { null }
    }

    /** WebView 是否已停在可调用接口的校车页面。 */
    fun isReady(url: String?): Boolean = runCatching {
        val uri = java.net.URI(url.orEmpty())
        NwpuWebVpnRouter.host(url) == "hq-bus.nwpu.edu.cn" &&
            (uri.path == "/h5/" || uri.path == "/h5" || uri.path == "/bs" || uri.path.startsWith("/bs/"))
    }.getOrDefault(false)

    private suspend fun fetchInPage(view: WebView, endpoint: String, body: String): String {
        check(isReady(view.url)) { "请先打开校车预约页并完成登录/验证" }
        val key = "__npuBus_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val start = evaluate(
            view,
            """
            (function(){
              if(!${NwpuWebVpnRouter.originGuard("hq-bus.nwpu.edu.cn")})return 'blocked';
              var controller=new AbortController();
              var slot=window['$key']={result:null,controller:controller};
              var timer=setTimeout(function(){controller.abort();},${CampusNetworkAdvisor.API_MILLIS - 500});
              fetch('/api/$endpoint',{method:'POST',signal:controller.signal,credentials:'same-origin',mode:'same-origin',redirect:'error',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:${JSONObject.quote(body)}})
                .then(function(r){
                  r.text().then(function(t){
                    if(t&&t.length>1000000)t=t.substring(0,1000000);
                    slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};
                    clearTimeout(timer);
                  });
                })
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        )
        check(start == "started") { "校车预约页尚未就绪" }
        try {
            return withTimeout(CampusNetworkAdvisor.API_MILLIS) {
                while (true) {
                    // ES5：老版本 WebView（Chrome<80）不支持可选链
                    val result = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null)||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        checkReplyStatus(reply.getInt("status"))
                        return@withTimeout reply.getString("raw")
                    }
                    delay(225)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IllegalStateException("校车服务响应超时，请检查网络后重试")
        } finally {
            if (!NwpuWebViewPool.isDiscarded(view)) view.evaluateJavascript("if(window['$key'])window['$key'].controller.abort(); delete window['$key'];", null)
        }
    }

    private suspend fun evaluate(view: WebView, script: String): String =
        withContext(Dispatchers.Main.immediate) {
            if (NwpuWebViewPool.isDiscarded(view)) throw CancellationException("校车页面已关闭")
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

    sealed interface BookResult {
        /** 预约成功，无需支付。 */
        data class Confirmed(val orderNo: String) : BookResult

        /** 订单已创建，需要支付（返回支付单号）。 */
        data class NeedsPayment(val orderNo: String, val prepayId: String) : BookResult

        /** 订单已创建，支付状态查询超时，请在“我的预约”中确认。 */
        data class Pending(val orderNo: String) : BookResult
    }

    companion object {
        internal fun checkReplyStatus(code: Int) {
            if (code == 401 || code == 403 || code == 412) throw SessionRequiredException()
            check(code == 200) {
                when (code) {
                    0 -> "校车服务没有响应，请检查连接或打开学校验证页"
                    429 -> "校车服务请求过于频繁，请稍后刷新"
                    else -> CampusNetworkAdvisor.http(code)
                }
            }
        }

        internal fun parseAppointmentReply(raw: String): List<BusBookingJson.Appointment> {
            val root = JSONObject(raw)
            if (root.optBoolean("isSuccess")) {
                val list = root.optJSONObject("data")?.optJSONArray("list")
                check(list != null && (0 until list.length()).all { list.optJSONObject(it) != null }) {
                    "校车服务未返回完整的预约列表，请刷新后重试"
                }
            }
            return BusBookingJson.parseAppointments(raw)
        }

        /** SSO 入口：打开后自动经翱翔门户登录并跳转到校车预约 H5。 */
        const val ENTRY_URL = "https://hq-bus.nwpu.edu.cn/bs"
        const val VEHICLE_TYPE = "通勤车"

        /** 与官方 H5 一致的状态筛选：只看“待核验”（已支付、可取消）的预约。 */
        const val STATUS_ACTIVE = "待核验"

        /** “待支付”：下单后未支付，官方按倒计时自动作废。 */
        const val STATUS_UNPAID = "待支付"
        val API_DATE: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("yyyy/M/d")
    }
}
