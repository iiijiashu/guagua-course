package com.example.npucourse.data.repository

import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import android.os.SystemClock
import android.webkit.WebView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.campus.IcSpaceJson
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 图书馆空间管理系统（ic.nwpu.edu.cn，研修间/座位预约）官方接口客户端。
 *
 * 与校车预约同一路数：站点 WAF（qLx64euN）由页面内 JS 钩子自动签名，
 * 因此所有请求都在已加载 ic.nwpu.edu.cn 的 WebView 里执行 fetch。
 * `token` 头取自官方 userInfo 会话存储（兼容页面 Vuex），lan 沿用官方语言设置。
 *
 * 预约提交（/reserve/bulkAdd）需要 AJ-Captcha 滑块验证：
 *   1) POST /ic-web/captcha/get 拿底图+拼图（base64）与 secretKey/token；
 *   2) 用户在原生界面上拖动拼图对准缺口（x 为 310 基准坐标，y 恒为 5）；
 *   3) pointJson = AES-ECB(JSON {x,y}, secretKey)，POST /captcha/check；
 *   4) captchaVerification = AES-ECB(token + "---" + pointJson, secretKey)，
 *      作为 bulkAdd 的 captcha 字段提交。
 * AES 密钥即 secretKey 的 UTF-8 字节（128 位），ECB/PKCS5Padding，输出 Base64。
 */
class OfficialIcSpaceRepository {
    internal class VerificationRequired(message: String) : IllegalStateException(message)
    private val memberLookupLock = Mutex()
    private var nextMemberLookupAt = 0L

    /** 官方拦截器读取 sessionStorage.userInfo；兼容仍挂载 Vuex 的页面。 */
    suspend fun pageToken(view: WebView): String? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
              if(!${NwpuWebVpnRouter.originGuard("ic.nwpu.edu.cn")})return '';
              try{
                const user=JSON.parse(sessionStorage.getItem('userInfo')||'null');
                if(user&&user.token)return String(user.token);
              }catch(e){}
              try{
                const root=(()=>{let el=document.querySelector('#app');while(el&&!el.__vue__)el=el.parentElement;return el?el.__vue__:null;})();
                const t=root&&root.${'$'}store&&root.${'$'}store.state&&root.${'$'}store.state.userInfo&&root.${'$'}store.state.userInfo.token;
                if(t)return t;
              }catch(e){}
              try{
                const v=JSON.parse(sessionStorage.getItem('vuex')||'null');
                if(v&&v.userInfo&&v.userInfo.token)return v.userInfo.token;
              }catch(e){}
              return '';
            })()
            """.trimIndent()
        )
        raw.ifBlank { null }
    }

    suspend fun categories(view: WebView): List<IcSpaceJson.Category> =
        IcSpaceJson.parseCategories(getWithRetry(view, "roomMenu", emptyMap()))

    /**
     * 查询某分类在 [begin]..[end]（含）期间的房间与规则。
     * 服务端按天返回开放时段；earliestResvTime 是最远可预约时间。
     * resvInfo 同时返回日期段内每个房间的已占用时段。
     */
    suspend fun rooms(
        view: WebView,
        kindId: Long,
        begin: LocalDate,
        end: LocalDate = begin,
    ): List<IcSpaceJson.Room> = IcSpaceJson.parseRooms(
        getWithRetry(
            view, "reserve",
            mapOf(
                "sysKind" to SYS_KIND.toString(),
                "resvDates" to "${begin.format(API_DATE)},${end.format(API_DATE)}",
                "kindIds" to kindId.toString(),
            )
        )
    )

    /** 我的预约：needStatus=6（未开始|已开始 两个状态位）。 */
    suspend fun myReservations(
        view: WebView,
        begin: LocalDate,
        end: LocalDate,
    ): List<IcSpaceJson.Reservation> = IcSpaceJson.parseReservations(
        getWithRetry(
            view, "reserve/resvInfo",
            mapOf(
                "beginDate" to begin.format(API_DAY),
                "endDate" to end.format(API_DAY),
                "needStatus" to "6",
                "page" to "1",
                "pageNum" to "50",
                "orderKey" to "gmt_create",
                "orderModel" to "desc",
            )
        )
    )

    /** 拉取统一认证登录链：GET auth/address 返回 authcenter 登录页 URL
     * （登录成功后回跳 ic 并写入 ic-cookie 登录态，持久生效）。
     * WebView 检测到未登录时自动跳转此 URL。
     */
    suspend fun casLoginUrl(view: WebView): String {
        val raw = getWithRetry(view, "auth/address", emptyMap())
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceJson.IcSpaceException("登录链获取失败") }
        if (root.optInt("code", -1) != 0) throw IcSpaceJson.IcSpaceException(root.optString("message", "登录链获取失败"))
        return root.optString("data").ifBlank { throw IcSpaceJson.IcSpaceException("登录链为空") }
    }

    // ---------- 自修室座位预约（sysKind=8 查询 / 32 提交，与研修间同源） ----------

    /** 座位区域树（校区→楼层→区域，含实时余位）。 */
    suspend fun seatAreas(view: WebView): List<IcSpaceJson.SeatArea> =
        IcSpaceJson.parseSeatAreas(getWithRetry(view, "seatMenu", emptyMap()))

    /** 某区域的全部座位及所选日期的占用时段。 */
    suspend fun seats(
        view: WebView,
        areaId: Long,
        date: LocalDate,
    ): List<IcSpaceJson.Seat> = IcSpaceJson.parseSeats(
        getWithRetry(
            view, "reserve",
            mapOf(
                "sysKind" to SEAT_QUERY_KIND.toString(),
                "resvDates" to "${date.format(API_DATE)},${date.format(API_DATE)}",
                "roomIds" to areaId.toString(),
            )
        )
    )

    /**
     * 提交座位预约（POST /reserve/quickResv，参数走 query string，与官方 H5 一致）。
     * 提交前做本地校验：开放时段、时长、粒度、占用冲突。
     */
    suspend fun bookSeat(
        view: WebView,
        seat: IcSpaceJson.Seat,
        date: LocalDate,
        beginTime: String,
        endTime: String,
        captchaVerification: String,
        accNo: Long,
    ): String {
        validateTime(seat.schedule, date, beginTime, endTime)
        val params = JSONObject()
            .put("sysKind", SEAT_SUBMIT_KIND)
            .put("appAccNo", accNo)
            .put("memberKind", 1)
            .put("resvMember", JSONArray().put(accNo))
            .put("resvBeginTime", "${date.format(API_DAY)} $beginTime:00")
            .put("resvEndTime", "${date.format(API_DAY)} $endTime:00")
            .put("testName", "")
            .put("captcha", captchaVerification)
            .put("resvProperty", SEAT_SUBMIT_KIND)
            .put("resvDev", JSONArray().put(seat.devId))
            .put("memo", "")
        val qs = StringBuilder()
        val keyNames = params.keys()
        while (keyNames.hasNext()) {
            val k = keyNames.next()
            if (qs.isNotEmpty()) qs.append('&')
            qs.append(java.net.URLEncoder.encode(k, "UTF-8")).append('=').append(java.net.URLEncoder.encode(params.getString(k), "UTF-8"))
        }
        val key = slotKey()
        // headers 必须以 JS 对象字面量嵌入（quote 会生成字符串字面量，fetch 直接抛 Request 构造错误）
        val head = headers(view).toJsObject()
        val origin = icOrigin(view)
        val start = mutationReply { evaluate(
            view,
            """
            (function(){
              if(location.origin!=='$origin')return 'blocked';
              var controller=new AbortController();
              var slot=window['$key']={result:null,controller:controller};
              var timer=setTimeout(function(){controller.abort();},${CampusNetworkAdvisor.API_MILLIS - 500});
              fetch('$origin/ic-web/reserve/quickResv?$qs',{method:'POST',signal:controller.signal,credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head})
                .then(function(r){r.text().then(function(t){slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        ) }
        val root = mutationReply { JSONObject(awaitSlot(view, key, start, "座位预约")) }
        val code = root.optInt("code", Int.MIN_VALUE)
        if (code == Int.MIN_VALUE) throw IcSpaceJson.BookingUnconfirmedException()
        if (code != 0) {
            throw IcSpaceJson.IcSpaceException(root.optString("message", "").ifBlank { "座位预约失败" })
        }
        return root.optString("message", "预约成功")
    }

    // ---------- 信用分 / 空闲聚合 ----------

    /** 信用分概况（当前可用分与分项上限）。 */
    suspend fun creditSummary(view: WebView): IcSpaceJson.CreditSummary =
        IcSpaceJson.parseCreditSummary(getWithRetry(view, "creditPunishRec/surPlus", emptyMap()))

    /** 信用分流水（违约/守约记录）。 */
    suspend fun creditRecords(view: WebView): List<IcSpaceJson.CreditRecord> =
        IcSpaceJson.parseCreditRecords(
            getWithRetry(
                view, "creditRec/getOwn",
                mapOf("page" to "1", "pageNum" to "20")
            )
        )

    /** 各类型研修间实时空闲（首页聚合，无需房间查询）。 */
    suspend fun idleSummary(view: WebView): List<IcSpaceJson.IdleSummary> =
        IcSpaceJson.parseIdleSummary(getWithRetry(view, "home/page/room/idle", emptyMap()))

    /** 拉取滑块验证码。 */
    suspend fun captcha(view: WebView): Captcha {
        val body = JSONObject().put("captchaType", "blockPuzzle").put("clientUid", CLIENT_UID).put("ts", System.currentTimeMillis())
        val raw = postJson(view, "captcha/get", body)
        val root = JSONObject(raw)
        if (root.opt("repCode") != "0000") {
            throw IcSpaceJson.IcSpaceException(root.optString("repMsg").ifBlank { "验证码获取失败" })
        }
        val data = root.optJSONObject("repData") ?: JSONObject()
        if (data.optString("token").isBlank() || data.optString("originalImageBase64").isBlank() || data.optString("jigsawImageBase64").isBlank()) {
            throw IcSpaceJson.IcSpaceException("学校返回的验证码图片不完整，请重新获取")
        }
        return Captcha(
            secretKey = data.optString("secretKey"),
            token = data.optString("token"),
            backgroundImageBase64 = data.optString("originalImageBase64"),
            pieceImageBase64 = data.optString("jigsawImageBase64"),
        )
    }

    /**
     * 校验滑块位置并返回预约所需的 captchaVerification。
     * [offsetX] 为用户拖动的拼图位置，按 310 × 页面位移 / 渲染宽度换算，y 恒为 5。
     */
    suspend fun verifyCaptcha(view: WebView, captcha: Captcha, offsetX: Float): String {
        val pointJson = IcSpaceJson.captchaPointJson(offsetX)
        val encrypted = if (captcha.secretKey.isBlank()) pointJson else aesEcb(pointJson, captcha.secretKey)
        val body = JSONObject()
            .put("captchaType", "blockPuzzle")
            .put("pointJson", encrypted)
            .put("token", captcha.token)
        val raw = postJson(view, "captcha/check", body)
        IcSpaceJson.requireCaptchaVerified(raw)
        val verification = "${captcha.token}---$pointJson"
        return if (captcha.secretKey.isBlank()) verification else aesEcb(verification, captcha.secretKey)
    }

    /** A lookup is independent of the room's minimum party size. */
    suspend fun searchRoomCompanions(
        view: WebView,
        input: String,
    ): List<IcSpaceJson.MemberIdentity> {
        val query = IcSpaceJson.memberSearchQuery(input)
        return memberLookupLock.withLock {
            val remaining = nextMemberLookupAt - SystemClock.elapsedRealtime()
            if (remaining > 0) delay(remaining)
            nextMemberLookupAt = SystemClock.elapsedRealtime() + 2_100L
            val raw = getWithRetry(view, "account/getMembers", companionSearchParams(query))
            IcSpaceJson.parseMemberCandidates(raw, query)
        }
    }

    internal fun companionSearchParams(query: String): Map<String, String> =
        mapOf("key" to query, "page" to "1", "pageNum" to "10")

    /** 提交一笔研修间预约，包含发起人及同行成员。 */
    suspend fun book(
        view: WebView,
        room: IcSpaceJson.Room,
        date: LocalDate,
        beginTime: String, // "HH:mm"
        endTime: String,   // "HH:mm"
        theme: String,
        memo: String,
        captchaVerification: String,
        accNo: Long,
        companionAccNos: List<Long>,
    ): IcSpaceJson.BookOutcome {
        validateTime(room.schedule, date, beginTime, endTime)
        val payload = buildRoomBookingPayload(room, date, beginTime, endTime, theme, memo, captchaVerification, accNo, companionAccNos)
        val raw = mutationReply { postJson(view, "reserve/bulkAdd", payload) }
        val first = IcSpaceJson.parseBookOutcomes(raw).singleOrNull() ?: throw IcSpaceJson.BookingUnconfirmedException()
        if (!first.success) {
            throw IcSpaceJson.IcSpaceException(first.error ?: "预约失败")
        }
        return first
    }

    internal fun buildRoomBookingPayload(
        room: IcSpaceJson.Room,
        date: LocalDate,
        beginTime: String,
        endTime: String,
        theme: String,
        memo: String,
        captchaVerification: String,
        accNo: Long,
        companionAccNos: List<Long>,
    ): JSONObject {
        if (room.onlyView) throw IcSpaceJson.IcSpaceException("该研修间未开放线上预约")
        val members = listOf(accNo) + companionAccNos
        IcSpaceJson.roomMemberCountError(room, members.size)?.let { throw IcSpaceJson.IcSpaceException(it) }
        if (members.any { it <= 0 } || members.distinct().size != members.size) {
            throw IcSpaceJson.IcSpaceException("预约成员账号无效或重复，请核对后重试")
        }
        val item = JSONObject()
            .put("sysKind", SYS_KIND)
            .put("appAccNo", accNo)
            .put("memberKind", if (members.size > 1) 2 else 1)
            .put("resvMember", JSONArray(members))
            .put("resvBeginTime", "${date.format(API_DAY)} $beginTime:00")
            .put("resvEndTime", "${date.format(API_DAY)} $endTime:00")
            .put("testName", theme)
            .put("resvKind", RESV_KIND_ROOM)
            .put("resvProperty", 0)
            .put("appUrl", "")
            .put("resvDev", JSONArray().put(room.devId))
            .put("memo", memo)
            .put("captcha", captchaVerification)
            .put("addServices", JSONArray())
        return JSONObject().put("reserveInfoList", JSONArray().put(item))
    }

    /** 提交前重新按学校时区校验，防止选中时段已过。 */
    fun validateTime(schedule: IcSpaceJson.Schedule, date: LocalDate, beginTime: String, endTime: String) {
        val choices = schedule.choices(date)
        if (endTime !in choices.ends(beginTime)) {
            throw IcSpaceJson.IcSpaceException(choices.reason ?: "所选时段已不可约，请刷新后重新选择")
        }
    }

    /**
     * 提交类调用的结果分类：只有"结果不确定"的失败才升级为
     * [IcSpaceJson.BookingUnconfirmedException]（触发 pendingReceipt 流程）。
     * 确定未执行的失败必须原样抛出，否则 UI 会把确定失败误报成
     * "结果未知"并锁死预约入口：VerificationRequired（WAF/登录层拒绝，
     * 业务端点未到达）与 fetch 发出前的"页面尚未就绪"。超时、网络中断
     * 与 5xx 无法确定学校端是否执行，保守按未确认处理。
     */
    private suspend fun <T> mutationReply(read: suspend () -> T): T = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (unconfirmed: IcSpaceJson.BookingUnconfirmedException) {
        throw unconfirmed
    } catch (rejected: VerificationRequired) {
        throw rejected
    } catch (failure: IllegalStateException) {
        if (failure.message?.contains("页面尚未就绪") == true) throw IcSpaceJson.IcSpaceException(requireNotNull(failure.message))
        throw IcSpaceJson.BookingUnconfirmedException()
    } catch (failure: Exception) {
        throw IcSpaceJson.BookingUnconfirmedException()
    }

    suspend fun commonSeats(view: WebView): List<IcSpaceJson.Seat> = IcSpaceJson.parseCommonSeats(
        get(view, "seat/common/use", mapOf("pastTime" to "7", "sortEnum" to "RESERVE_DURATION", "page" to "1", "pageNum" to "20"))
    )

    // H5 index_1791875373286 passes these commands as {method:"post", url, params}.
    // Shared module b480 calls axios[method](url, params): each POST sends a JSON body.
    // The duration GET instead receives {params:{resvId}}, producing a query string.
    suspend fun expandReservation(view: WebView, resvId: Long): Result<String> = campusAction {
        require(resvId > 0)
        val response = get(view, "reserve/time/expand/duration", mapOf("resvId" to resvId.toString()))
        val duration = IcSpaceJson.firstExtensionMinutes(response)
        val body = JSONObject().put("resvId", resvId).put("duration", duration)
        IcSpaceJson.quickActionMessage(postJson(view, "reserve/time/expand", body), "已续时 ${duration} 分钟")
    }

    suspend fun tempLeave(view: WebView, resvId: Long): Result<String> = campusAction {
        require(resvId > 0)
        val raw = postJson(view, "seatOperation/tempLeave", JSONObject().put("resvId", resvId))
        IcSpaceJson.quickActionMessage(raw, "已登记暂离")
    }

    /** Official seatDevice/tempLeave is a status lookup keyed by device ID. */
    suspend fun readTempLeaveUntil(view: WebView, devId: Long): Long? {
        require(devId > 0)
        return IcSpaceJson.tempLeaveUntil(get(view, "seatDevice/tempLeave", mapOf("devId" to devId.toString())), devId)
    }

    suspend fun endEarly(view: WebView, resvId: Long): Result<String> = endEarly(view, resvId, null)

    /** The older endAhaed endpoint identifies a reservation by UUID, the newer one by numeric ID. */
    suspend fun endEarly(view: WebView, resvId: Long, uuid: String?): Result<String> = campusAction {
        require(resvId > 0)
        val legacy = if (uuid.isNullOrBlank()) null else try {
            postJson(view, "reserve/endAhaed", JSONObject().put("uuid", uuid))
        } catch (_: EndpointMissing) { null }
        val raw = legacy ?: postJson(view, "reserve/endReserve", JSONObject().put("resvId", resvId))
        IcSpaceJson.quickActionMessage(raw, "预约已提前结束")
    }

    private class EndpointMissing : IllegalStateException("当前校园系统未提供该接口")

    /** 取消预约。 */
    suspend fun cancel(view: WebView, reservation: IcSpaceJson.Reservation): String =
        IcSpaceJson.parseCancel(
            mutationReply {
                postJson(
                    view, "reserve/delete",
                    JSONObject().put("uuid", reservation.uuid).put("resvId", reservation.resvId)
                )
            }
        )

    /** 从官方 userInfo 会话存储读取 accNo，兼容页面 Vuex。 */
    suspend fun accNo(view: WebView): Long? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
              if(!${NwpuWebVpnRouter.originGuard("ic.nwpu.edu.cn")})return '';
              try{
                const user=JSON.parse(sessionStorage.getItem('userInfo')||'null');
                if(user&&user.accNo)return String(user.accNo);
              }catch(e){}
              try{
                const root=(()=>{let el=document.querySelector('#app');while(el&&!el.__vue__)el=el.parentElement;return el?el.__vue__:null;})();
                const n=root&&root.${'$'}store&&root.${'$'}store.state&&root.${'$'}store.state.userInfo&&root.${'$'}store.state.userInfo.accNo;
                if(n)return String(n);
              }catch(e){}
              try{
                const v=JSON.parse(sessionStorage.getItem('vuex')||'null');
                if(v&&v.userInfo&&v.userInfo.accNo)return String(v.userInfo.accNo);
              }catch(e){}
              return '';
            })()
            """.trimIndent()
        )
        raw.toLongOrNull()
    }

    /** WebView 是否已停在可调用接口的 ic 页面（直连或 WebVPN 包裹域名均可）。 */
    fun isReady(url: String?): Boolean = NwpuWebVpnRouter.host(url) == "ic.nwpu.edu.cn"

    private suspend fun icOrigin(view: WebView): String = withContext(Dispatchers.Main) {
        val url = view.url
        check(isReady(url)) { "请先打开学校图书馆并完成验证" }
        "https://" + requireNotNull(NwpuWebVpnRouter.httpsUri(url)).host
    }

    private suspend fun headers(view: WebView): JSONObject {
        val language = evaluate(view, "(()=>{try{const lang=JSON.parse(sessionStorage.getItem('lang')||'null');if(lang&&lang.value!=null)return String(lang.value);}catch(e){}return '1';})()")
        val h = JSONObject().put("X-Requested-With", "XMLHttpRequest").put("lan", language.ifBlank { "1" })
        pageToken(view)?.let { h.put("token", it) }
        return h
    }

    private suspend fun get(view: WebView, path: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") {
            java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
        }
        val key = slotKey()
        val head = headers(view).toJsObject()
        val origin = icOrigin(view)
        val start = evaluate(
            view,
            """
            (function(){
              if(location.origin!=='$origin')return 'blocked';
              var controller=new AbortController();
              var slot=window['$key']={result:null,controller:controller};
              var timer=setTimeout(function(){controller.abort();},${CampusNetworkAdvisor.API_MILLIS - 500});
              fetch('$origin/ic-web/$path${if (query.isBlank()) "" else "?$query"}',{method:'GET',signal:controller.signal,credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head})
                .then(function(r){r.text().then(function(t){slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        )
        return awaitSlot(view, key, start, "研修间服务")
    }

    /**
     * 带限流退避的查询重试：服务端对同一接口按“短窗 2 次”限流
     * （实测连发第 3 次起返回 code=1 “请求频繁,请稍后重试”，约 2 秒后恢复）。
     * 只重试只读查询；提交类接口绝不自动重发，避免重复下单。
     *
     * 限流预算：最多 2 次重试、总预算 ~6 秒。之前是 3 次 × 2/4/6 秒退避且
     * **末次返回限流响应原样交给解析器**，一次进页面最坏 36 秒全在 sleep。
     * 现在重试耗尽直接抛"服务繁忙"，绝不能把限流体当数据返回。
     */
    private suspend fun getWithRetry(view: WebView, path: String, params: Map<String, String>): String {
        var last = ""
        for (attempt in 0 until 3) {
            last = get(view, path, params)
            val throttled = runCatching {
                JSONObject(last).optInt("code", 0) != 0 && JSONObject(last).optString("message").contains("频繁")
            }.getOrDefault(false)
            if (!throttled) return last
            if (attempt == 2) throw IcSpaceJson.IcSpaceException("学校服务器正忙（请求过于频繁），请等 30 秒左右再刷新")
            delay(1_500L * (attempt + 1))
        }
        throw IcSpaceJson.IcSpaceException("学校服务器正忙（请求过于频繁），请等 30 秒左右再刷新")
    }

    private suspend fun postJson(view: WebView, path: String, body: JSONObject): String {
        val key = slotKey()
        val head = headers(view).put("Content-Type", "application/json").toJsObject()
        val origin = icOrigin(view)
        val start = evaluate(
            view,
            """
            (function(){
              if(location.origin!=='$origin')return 'blocked';
              var controller=new AbortController();
              var slot=window['$key']={result:null,controller:controller};
              var timer=setTimeout(function(){controller.abort();},${CampusNetworkAdvisor.API_MILLIS - 500});
              fetch('$origin/ic-web/$path',{method:'POST',signal:controller.signal,credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head,body:${JSONObject.quote(body.toString())}})
                .then(function(r){r.text().then(function(t){slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        )
        return awaitSlot(view, key, start, "研修间服务")
    }

    /**
     * 轮询页面里 JS 写入的结果槽。
     *
     * 注意：超时（[TimeoutCancellationException]）是 CancellationException 的子类，
     * 必须在这里单独转成业务异常 —— 否则调用方 `catch (CancellationException) { throw }`
     * 会把它当"用户离开页面"重新抛出，界面表现为转圈 25 秒然后什么都不发生。
     */
    private suspend fun awaitSlot(view: WebView, key: String, start: String, what: String): String {
        check(start == "started") { "$what 页面尚未就绪，请在应用内打开该页面完成登录" }
        try {
            return withTimeout(CampusNetworkAdvisor.API_MILLIS) {
                while (true) {
                    // ES5：老版本 WebView（Chrome<80）不支持可选链，脚本会语法错误导致永久静默
                    val result = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null)||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        val status = reply.getInt("status")
                        if (status == 404 || status == 405) throw EndpointMissing()
                        if (status == 412) throw VerificationRequired("$what 需要安全验证，请在应用内打开该页面后重试")
                        if (status == 401 || status == 403) throw VerificationRequired("$what 登录已过期，请退出校园账号后重新登录")
                        check(status == 200) {
                            when (status) {
                                0 -> "$what 没有响应：可能登录已过期或网络中断，请点「重试」；多次失败请退出校园账号后重新登录"
                                else -> CampusNetworkAdvisor.http(status)
                            }
                        }
                        return@withTimeout reply.getString("raw")
                    }
                    delay(225)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IcSpaceJson.IcSpaceException("$what 响应超时，请检查网络后重试")
        } finally {
            if (!NwpuWebViewPool.isDiscarded(view)) view.evaluateJavascript("if(window['$key'])window['$key'].controller.abort(); delete window['$key'];", null)
        }
    }

    private fun slotKey() = "__npuIc_" + java.util.UUID.randomUUID().toString().replace("-", "")

    /** JSONObject → JS 对象字面量（值统一 JSON 字符串化，键为合法标识符）。 */
    private fun JSONObject.toJsObject(): String {
        val fields = mutableListOf<String>()
        val names = keys()
        while (names.hasNext()) {
            val k = names.next()
            fields.add(JSONObject.quote(k) + ":" + JSONObject.quote(getString(k)))
        }
        return "{" + fields.joinToString(",") + "}"
    }

    private suspend fun evaluate(view: WebView, script: String): String =
        withContext(Dispatchers.Main.immediate) {
            if (NwpuWebViewPool.isDiscarded(view)) throw CancellationException("学校页面已关闭")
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

    /** AES-ECB/PKCS5Padding，密钥为 secretKey 的 UTF-8 字节，输出 Base64。 */
    private fun aesEcb(plaintext: String, key: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charset.forName("UTF-8")), "AES"))
        return java.util.Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.toByteArray(Charset.forName("UTF-8"))))
    }

    /** 验证码会话（一次获取、一次校验）。 */
    data class Captcha(
        val secretKey: String,
        val token: String,
        val backgroundImageBase64: String,
        val pieceImageBase64: String,
    ) {
        /** 底图 PNG（310×155）。 */
        fun decodeBackground(): android.graphics.Bitmap =
            decode(backgroundImageBase64)

        /** 拼图块 PNG（47×155，含透明通道）。 */
        fun decodePiece(): android.graphics.Bitmap =
            decode(pieceImageBase64)

        private fun decode(base64: String): android.graphics.Bitmap {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IcSpaceJson.IcSpaceException("验证码图片解码失败")
        }

    }

    companion object {
        const val ENTRY_URL = "https://ic.nwpu.edu.cn/"

        /** 学校 WebVPN 对 ic 的包裹入口：校外/移动网络被校园网网关拦截时自动切换到此域名。 */
        const val WEBVPN_ENTRY_URL = "https://https-ic-nwpu-edu-cn-443.webvpn.nwpu.edu.cn/"

        /** 研修间（space）业务类别，与官方页面一致。 */
        const val SYS_KIND = 1

        /** bulkAdd 的 resvKind=2 表示房间预约（官方页面对研修间固定传 2）。 */
        const val RESV_KIND_ROOM = 2

        /** 座位查询用 sysKind=8（GET /reserve?roomIds=…），实测返回座位列表。 */
        const val SEAT_QUERY_KIND = 8

        /** 座位提交 quickResv 的 sysKind=resvProperty=32（官方页面硬编码）。 */
        const val SEAT_SUBMIT_KIND = 32

        /** 验证码 clientUid 前缀（官方用 slider-<uuid>，换新即可）。 */
        const val CLIENT_UID = "slider-npucourse-android"

        val API_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        val API_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

        /** resvStatus 位：未开始。 */
        const val STATUS_UPCOMING = 2
    }
}
