package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.domain.campus.IcSpaceJson
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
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
 * 额外需要的 `token` 头取自页面 Vuex（登录后由 /auth/userInfo 下发）。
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

    /** 页面 Vuex 里的登录 token（请求头）。 */
    suspend fun pageToken(view: WebView): String? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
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
     * 服务端按天返回开放时段；最早提前 earliestResvTime 分钟。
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
        validateSeatLocally(seat, date, beginTime, endTime)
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
        val start = evaluate(
            view,
            """
            (function(){
              if(location.origin!=='$origin')return 'blocked';
              var slot=window['$key']={result:null};
              var timer=setTimeout(function(){if(!slot.result)slot.result={status:0,timeout:true};},20000);
              fetch('$origin/ic-web/reserve/quickResv?$qs',{method:'POST',credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head})
                .then(function(r){r.text().then(function(t){slot.result=(r.status===200)?{status:200,raw:t}:{status:r.status};clearTimeout(timer);});})
                .catch(function(){slot.result={status:0};clearTimeout(timer);});
              return 'started';
            })()
            """.trimIndent()
        )
        val raw = awaitSlot(view, key, start, "座位预约")
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceJson.IcSpaceException("座位预约返回了无法解析的内容") }
        if (root.optInt("code", -1) != 0) {
            throw IcSpaceJson.IcSpaceException(root.optString("message", "").ifBlank { "座位预约失败" })
        }
        return root.optString("message", "预约成功")
    }

    /** 座位的本地规则校验（与房间一致，但座位无人数语义）。 */
    private fun validateSeatLocally(seat: IcSpaceJson.Seat, date: LocalDate, beginTime: String, endTime: String) {
        val begin = parseTime(beginTime) ?: throw IcSpaceJson.IcSpaceException("开始时间格式应为 HH:mm")
        val end = parseTime(endTime) ?: throw IcSpaceJson.IcSpaceException("结束时间格式应为 HH:mm")
        if (end <= begin) throw IcSpaceJson.IcSpaceException("结束时间必须晚于开始时间")
        val openStart = parseTime(seat.openStart)
        val openEnd = parseTime(seat.openEnd)
        if (openStart != null && begin < openStart) throw IcSpaceJson.IcSpaceException("开始时间早于开放时间 ${seat.openStart}")
        if (openEnd != null && end > openEnd) throw IcSpaceJson.IcSpaceException("结束时间晚于关闭时间 ${seat.openEnd}")
        val duration = (end.toSecondOfDay() - begin.toSecondOfDay()) / 60
        if (seat.maxResvMinutes > 0 && duration > seat.maxResvMinutes) {
            throw IcSpaceJson.IcSpaceException("单次预约最长 ${seat.maxResvMinutes} 分钟")
        }
        if (seat.minResvMinutes > 0 && duration < seat.minResvMinutes) {
            throw IcSpaceJson.IcSpaceException("预约时长不足 ${seat.minResvMinutes} 分钟")
        }
        if (seat.timeIntervalMinutes > 1) {
            val step = seat.timeIntervalMinutes
            if (begin.minute % step != 0 || end.minute % step != 0) {
                throw IcSpaceJson.IcSpaceException("时间需按 ${step} 分钟对齐")
            }
        }
        val dateText = date.format(API_DAY)
        if (seat.conflicts(dateText, beginTime, endTime)) {
            throw IcSpaceJson.IcSpaceException("该座位在所选时段已被占用，请换一个座位或时段")
        }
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
        check(root.optString("repCode") == "0000") { IcSpaceJson.IcSpaceException("验证码获取失败").message ?: "验证码获取失败" }
        val data = root.optJSONObject("repData") ?: JSONObject()
        return Captcha(
            secretKey = data.optString("secretKey"),
            token = data.optString("token"),
            backgroundImageBase64 = data.optString("originalImageBase64"),
            pieceImageBase64 = data.optString("jigsawImageBase64"),
        )
    }

    /**
     * 校验滑块位置并返回预约所需的 captchaVerification。
     * [gapX] 为拼图缺口在 310px 基准底图上的左上角 x 坐标。
     */
    suspend fun verifyCaptcha(view: WebView, captcha: Captcha, gapX: Int): String {
        val pointJson = JSONObject().put("x", gapX).put("y", 5).toString()
        val encrypted = aesEcb(pointJson, captcha.secretKey)
        val body = JSONObject()
            .put("captchaType", "blockPuzzle")
            .put("pointJson", encrypted)
            .put("token", captcha.token)
        val raw = postJson(view, "captcha/check", body)
        val root = JSONObject(raw)
        if (root.optString("repCode") != "0000") {
            throw IcSpaceJson.IcSpaceException(root.optString("repMsg").ifBlank { "滑块验证失败，请重试" })
        }
        return aesEcb("${captcha.token}---$pointJson", captcha.secretKey)
    }

    /**
     * 提交预约。房间人数不符、时间被占、未开放等情况会在结果里逐条给出 errorMsg。
     * 返回全部成功或抛出第一条业务错误。
     *
     * 提交前先做与官方页面一致的本地校验（开放时段/最短最长时长/时间粒度/
     * 占用冲突/人数范围），把服务端必然拒绝的请求拦在本地，节省一次
     * 验证码消耗（验证码一次获取只能校验一次，失败需换图重来）。
     */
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
    ): IcSpaceJson.BookOutcome {
        validateLocally(room, date, beginTime, endTime)
        val item = JSONObject()
            .put("sysKind", SYS_KIND)
            .put("appAccNo", accNo)
            .put("memberKind", 1)
            .put("resvMember", JSONArray().put(accNo))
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
        val payload = JSONObject().put("reserveInfoList", JSONArray().put(item))
        val outcomes = IcSpaceJson.parseBookOutcomes(postJson(view, "reserve/bulkAdd", payload))
        val first = outcomes.firstOrNull() ?: throw IcSpaceJson.IcSpaceException("预约提交没有返回结果")
        if (!first.success) {
            throw IcSpaceJson.IcSpaceException(first.error ?: "预约失败")
        }
        return first
    }

    /** 与官方页面同一套规则检查；任何一条不满足直接抛错，不消耗验证码。 */
    private fun validateLocally(room: IcSpaceJson.Room, date: LocalDate, beginTime: String, endTime: String) {
        val begin = parseTime(beginTime) ?: throw IcSpaceJson.IcSpaceException("开始时间格式应为 HH:mm")
        val end = parseTime(endTime) ?: throw IcSpaceJson.IcSpaceException("结束时间格式应为 HH:mm")
        if (end <= begin) throw IcSpaceJson.IcSpaceException("结束时间必须晚于开始时间")
        val openStart = parseTime(room.openStart)
        val openEnd = parseTime(room.openEnd)
        if (openStart != null && begin < openStart) {
            throw IcSpaceJson.IcSpaceException("开始时间早于开放时间 ${room.openStart}")
        }
        if (openEnd != null && end > openEnd) {
            throw IcSpaceJson.IcSpaceException("结束时间晚于关闭时间 ${room.openEnd}")
        }
        val duration = (end.toSecondOfDay() - begin.toSecondOfDay()) / 60
        if (duration < room.minResvMinutes) {
            throw IcSpaceJson.IcSpaceException("预约时长不足 ${room.minResvMinutes} 分钟")
        }
        if (duration > room.maxResvMinutes) {
            throw IcSpaceJson.IcSpaceException("单次预约最长 ${room.maxResvMinutes} 分钟")
        }
        if (room.timeIntervalMinutes > 1) {
            val step = room.timeIntervalMinutes
            if (begin.minute % step != 0 || end.minute % step != 0) {
                throw IcSpaceJson.IcSpaceException("时间需按 ${step} 分钟对齐（如 09:00、09:${step}）")
            }
        }
        val dateText = date.format(API_DAY)
        room.busySlots.firstOrNull { it.overlaps(dateText, beginTime, endTime) }?.let {
            throw IcSpaceJson.IcSpaceException(
                "与已有预约冲突：${it.start.take(16)}~${it.end.take(16)}" + (it.title?.let { t -> "（$t）" } ?: "")
            )
        }
    }

    private fun parseTime(text: String): LocalTime? = runCatching {
        LocalTime.parse(text, DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrNull()

    /** 取消预约。 */
    suspend fun cancel(view: WebView, reservation: IcSpaceJson.Reservation): String =
        IcSpaceJson.parseCancel(
            postJson(
                view, "reserve/delete",
                JSONObject().put("uuid", reservation.uuid).put("resvId", reservation.resvId)
            )
        )

    /** 从页面 Vuex 拿当前登录人的 accNo。 */
    suspend fun accNo(view: WebView): Long? = withContext(Dispatchers.Main) {
        val raw = evaluate(
            view,
            """
            (()=>{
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
    fun isReady(url: String?): Boolean = runCatching {
        val uri = java.net.URI(url.orEmpty())
        uri.scheme == "https" && uri.port in listOf(-1, 443) && uri.userInfo == null &&
            (uri.host == "ic.nwpu.edu.cn" ||
                // 学校 WebVPN 对 ic 的包裹域名：校外/移动网络下经 WebVPN 代理访问
                (uri.host.endsWith(".webvpn.nwpu.edu.cn") && uri.host.startsWith("https-ic-nwpu-edu-cn")))
    }.getOrDefault(false)

    /** 当前 WebView 的 ic 接口 origin：直连域名或 WebVPN 包裹域名（相对路径 fetch 的基准）。 */
    private suspend fun icOrigin(view: WebView): String = withContext(Dispatchers.Main) {
        val url = view.url.orEmpty()
        if (url.contains(".webvpn.nwpu.edu.cn")) {
            // WebVPN 包裹域名：https-ic-nwpu-edu-cn-443.webvpn.nwpu.edu.cn
            "https://" + java.net.URI(url).host
        } else {
            "https://ic.nwpu.edu.cn"
        }
    }

    private suspend fun headers(view: WebView): JSONObject {
        val h = JSONObject().put("X-Requested-With", "XMLHttpRequest")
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
              var slot=window['$key']={result:null};
              var timer=setTimeout(function(){if(!slot.result)slot.result={status:0,timeout:true};},20000);
              fetch('$origin/ic-web/$path${if (query.isBlank()) "" else "?$query"}',{method:'GET',credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head})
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
              var slot=window['$key']={result:null};
              var timer=setTimeout(function(){if(!slot.result)slot.result={status:0,timeout:true};},20000);
              fetch('$origin/ic-web/$path',{method:'POST',credentials:'same-origin',mode:'same-origin',redirect:'error',headers:$head,body:${JSONObject.quote(body.toString())}})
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
            return withTimeout(12_000) {
                while (true) {
                    // ES5：老版本 WebView（Chrome<80）不支持可选链，脚本会语法错误导致永久静默
                    val result = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null)||null)")
                    if (result != "null" && result.isNotBlank()) {
                        val reply = JSONObject(result)
                        val status = reply.getInt("status")
                        check(status != 412) { "$what 需要安全验证，请在应用内打开该页面后重试" }
                        check(status == 200) {
                            when (status) {
                                0 -> "$what 没有响应：可能登录已过期或网络中断，请点「重试」；多次失败请退出校园账号后重新登录"
                                401, 403 -> "$what 登录已过期，请退出校园账号后重新登录"
                                else -> "$what 暂时无法响应（状态 $status），请稍后重试"
                            }
                        }
                        return@withTimeout reply.getString("raw")
                    }
                    delay(120)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IcSpaceJson.IcSpaceException("$what 响应超时，请检查网络后重试")
        } finally {
            view.evaluateJavascript("delete window['$key'];", null)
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

        /**
         * 自动检测缺口左上角 x（310 基准坐标），返回按对比度降序的候选（最多 3 个）。
         * 算法（已对线上验证码实测通过 captcha/check）：缺口阴影矩形(47 列宽)的列亮度
         * 显著低于两侧背景，在拼图块内容所在的 y 条带里取"窗内均值 vs 窗外均值"对比度
         * 最大的窗口；次优候选用于首次校验失败后的自动重试。
         */
        fun detectGapCandidates(): List<Int> {
            val bg = decodeBackground()
            val w = bg.width
            val h = bg.height
            val colMean = FloatArray(w)
            val pixels = IntArray(w * h)
            bg.getPixels(pixels, 0, w, 0, 0, w, h)
            bg.recycle()
            for (x in 0 until w) {
                var sum = 0f
                var n = 0
                for (y in 25 until 65 step 2) {
                    val p = pixels[y * w + x]
                    sum += 0.299f * (p shr 16 and 0xFF) + 0.587f * (p shr 8 and 0xFF) + 0.114f * (p and 0xFF)
                    n++
                }
                colMean[x] = sum / n
            }
            data class Cand(val x: Int, val contrast: Float)
            val cands = mutableListOf<Cand>()
            for (x0 in 5..(w - 47 - 5)) {
                var inSum = 0f
                var outSum = 0f
                var outN = 0
                for (x in x0 until x0 + 47) inSum += colMean[x]
                for (x in maxOf(0, x0 - 40) until x0) { outSum += colMean[x]; outN++ }
                for (x in x0 + 47 until minOf(w, x0 + 87)) { outSum += colMean[x]; outN++ }
                cands.add(Cand(x0, outSum / outN - inSum / 47))
            }
            // 非极大值抑制：相邻窗口高度重叠时只留对比度最高者
            val picked = mutableListOf<Cand>()
            for (c in cands.sortedByDescending { it.contrast }) {
                if (picked.none { p -> Math.abs(p.x - c.x) < 40 }) picked.add(c)
                if (picked.size >= 3) break
            }
            return picked.map { it.x }
        }

        /** 最优缺口候选。 */
        fun detectGapX(): Int = detectGapCandidates().firstOrNull() ?: 155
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
