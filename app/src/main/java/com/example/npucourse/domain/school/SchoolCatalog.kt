package com.example.npucourse.domain.school

import java.net.URI

enum class SchoolOnlineStatus(val label: String) {
    ONLINE_IMPLEMENTED("专用读取已实现，在线待验证"),
    DOM_UNVERIFIED("网页表格读取待验证"),
    UNVERIFIED("在线读取尚未适配")
}

enum class SchoolFileStatus(val label: String) {
    SAMPLE_AVAILABLE("已有真实样本，导入待验证"),
    SAMPLE_VERIFIED("指定样本导入已验证"),
    UNVERIFIED("文件格式待验证")
}

data class SchoolLoginMethod(val label: String, val url: String)

data class SchoolDescriptor(
    val id: String,
    val name: String,
    val officialUrl: String,
    val loginUrl: String,
    val allowedHosts: Set<String>,
    val onlineStatus: SchoolOnlineStatus,
    val fileStatus: SchoolFileStatus,
    val evidenceUrls: List<String>,
    val guidance: String,
    val externalOnly: Boolean = false,
    val authenticationHosts: Set<String> = emptySet(),
    val loginMethods: List<SchoolLoginMethod> = emptyList(),
    val loginPathPrefixes: Set<String> = emptySet(),
    val loginPaths: Set<String> = emptySet()
) {
    fun allowsNavigation(url: String?): Boolean = if (id == "wdu") WduLogin.isOfficialNavigation(url)
        else secureUri(url)?.host?.lowercase()?.let { it in allowedHosts || it in authenticationHosts } == true

    /** Menu discovery may run on a portal root, but never on a separate account host. */
    fun allowsTimetableNavigation(url: String?): Boolean = secureUri(url)?.host?.lowercase()
        ?.let { it in allowedHosts } == true

    /** GMU uses /admin for both the selection portal and the frame hosting academic pages.
     * The DOM reader must still reject login forms and selection tables before returning data.
     */
    fun allowsTimetableRead(url: String?): Boolean {
        if (id == "gmu" && ChaoxingGmuLogin.isSelectionPage(url)) return false
        if (allowsExtraction(url)) return true
        val uri = secureUri(url) ?: return false
        return id == "gmu" && uri.host?.lowercase() in allowedHosts && uri.normalize().path.trimEnd('/') == "/admin"
    }

    /** Exact HTTPS hosts only; neither suffix matches nor embedded credentials are allowed. */
    fun allowsExtraction(url: String?): Boolean {
        // WDU course access additionally requires the live portal card's per-WebView provenance.
        if (id == "wdu") return false
        val uri = secureUri(url) ?: return false
        val path = uri.normalize().path.orEmpty().lowercase()
        return uri.host?.lowercase() in allowedHosts && path.substringBefore(';').trimEnd('/') !in loginPaths && loginPathPrefixes.none { prefix ->
            path == prefix || path.startsWith("$prefix/") || path.startsWith("$prefix;")
        }
    }

    private fun secureUri(url: String?): URI? = runCatching {
        URI(url ?: return null).takeIf { uri ->
            uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port == 443) && uri.host != null
        }
    }.getOrNull()
}

/** A researched target list, not a claim that every school's authenticated system is supported. */
object SchoolCatalog {
    val schools: List<SchoolDescriptor> = listOf(
        SchoolDescriptor(
            "nwpu", "西北工业大学", "https://jwc.nwpu.edu.cn/", "https://jwxt.nwpu.edu.cn/",
            setOf("jwxt.nwpu.edu.cn"), SchoolOnlineStatus.ONLINE_IMPLEMENTED, SchoolFileStatus.UNVERIFIED,
            listOf("https://jwc.nwpu.edu.cn/"), "使用现有翱翔教务专用入口；登录和课程读取需要本人会话验证。"
        ),
        SchoolDescriptor(
            "xust", "西安科技大学", "https://jwc.xust.edu.cn/", "http://jwsso.xust.edu.cn/frontend/center_portal/home/index.html#/",
            setOf("jwsso.xust.edu.cn", "jwportal.xust.edu.cn"),
            SchoolOnlineStatus.DOM_UNVERIFIED, SchoolFileStatus.UNVERIFIED,
            listOf("https://jwc.xust.edu.cn/", "https://jwc.xust.edu.cn/info/1051/4732.htm"),
            "官方教务入口目前链接至 HTTP，HTTPS 访问尚未验证。可在系统浏览器进入，导出课表后导入；尚未验证本人课程在线读取。",
            externalOnly = true
        ),
        SchoolDescriptor(
            "wdu", "武汉东湖学院", "https://www.wdu.edu.cn/", WduLogin.PORTAL_URL,
            emptySet(), SchoolOnlineStatus.DOM_UNVERIFIED, SchoolFileStatus.UNVERIFIED,
            listOf("https://portal.wdu.edu.cn/main.html", "https://cas.wdu.edu.cn/cas/login"),
            "使用学校统一身份账号登录，应用通过智慧校园的“教务系统”进入教务。打开本人课表明细后可读取并预览；在线课表完整性仍需本人核对。未激活账号或忘记密码时请使用学校官方入口。",
            authenticationHosts = setOf("portal.wdu.edu.cn", "cas.wdu.edu.cn", "authx-service.wdu.edu.cn"),
            loginMethods = listOf(SchoolLoginMethod("智慧校园登录", WduLogin.PORTAL_URL),
                SchoolLoginMethod("激活学校账号", WduLogin.ACTIVATION_URL),
                SchoolLoginMethod("找回学校密码", WduLogin.PASSWORD_RESET_URL))
        ),
        SchoolDescriptor(
            "gmu", "赣南医科大学", "https://www.gmu.cn/", ChaoxingAccountLogin.ENTRY_URL,
            setOf("gmu.jw.chaoxing.com"), SchoolOnlineStatus.DOM_UNVERIFIED, SchoolFileStatus.SAMPLE_AVAILABLE,
            listOf(ChaoxingAccountLogin.ENTRY_URL, "https://gmu.jw.chaoxing.com/admin/login", "https://xgxy.gmu.cn/xygk1/xyjj.htm"),
            "使用学习通手机号和学习通密码，点“打开课表”后会通过个人空间的“教务系统”自动进入学校课表。若未能自动跳转，请在个人空间点击该卡片。学校教务账号登录仅供持有另一套学校账号的用户使用。",
            authenticationHosts = setOf("passport2.chaoxing.com", "i.chaoxing.com"),
            loginMethods = listOf(SchoolLoginMethod("学习通账号登录", ChaoxingAccountLogin.ENTRY_URL),
                SchoolLoginMethod("学校教务账号登录", ChaoxingGmuLogin.ENTRY_URL),
                SchoolLoginMethod("学习通扫码进入教务", ChaoxingGmuLogin.SCAN_URL)),
            loginPathPrefixes = setOf("/admin/login", "/admin/scanlogin", "/admin/caslogin", "/admin/forgetpass", "/forgetpass"),
            loginPaths = setOf("/admin")
        ),
        sample("shupl", "上海政法学院", "https://www.shupl.edu.cn/", "https://www.shupl.edu.cn/2025/0421/c1337a139122/page.htm", "附件1：25-26学年秋季学期课表.xlsx；全校选课清单需要选择本人课程。"),
        sample("pku", "北京大学", "https://nsd.pku.edu.cn/", "https://nsd.pku.edu.cn/jxxm/bks/jxgl/zxkbjxl/bk1/539511.htm", "国家发展研究院公开本科课表 XLSX；仅覆盖该院公布的课程范围。"),
        sample("ecust", "华东理工大学", "https://jwc.ecust.edu.cn/", "https://jwc.ecust.edu.cn/2025/0922/c3938a182632/page.htm", "退改选后运行课表为 XLS，关停教学班是另一份文件，需要核对有效课程。"),
        sample("cdmc", "承德医学院", "https://jwc.cdmc.edu.cn/", "https://jwc.cdmc.edu.cn/art/2026/1/31/art_524_100456.html", "2025-2026第二学期班级课表 XLS 初稿；同一课程不同年级可能有不同周次，以正式课表为准。"),
        sample("lnu", "辽宁大学", "https://aabc.lnu.edu.cn/", "https://aabc.lnu.edu.cn/info/1242/2863.htm", "亚澳商学院分年级和周区间发布 XLSX；不能将单份区间文件当作全学期完整数据。"),
        sample("just", "江苏科技大学", "https://yjsb.just.edu.cn/", "https://yjsb.just.edu.cn/2025/0909/c7132a365909/page.htm", "研究生公共课及各学院专业课分别发布 XLS；选课后可能停开或调整，需核对本人课程。"),
        sample("ncepu", "华北电力大学", "https://mba.ncepu.edu.cn/", "https://mba.ncepu.edu.cn/xwzx/tzgg/b47cd0376d9e4f11bfae8d8c401fdd81.htm", "支持保定校区学生个人课表 XLS 和已验证的 MBA 集中班 XLSX；请核对学期、周次与作息。")
    ).map { school ->
        if (school.id in setOf("nwpu", "gmu", "shupl", "pku", "ecust", "cdmc", "lnu", "ncepu"))
            school.copy(fileStatus = SchoolFileStatus.SAMPLE_VERIFIED) else school
    }

    fun find(id: String): SchoolDescriptor? = schools.firstOrNull { it.id == id }

    private fun sample(id: String, name: String, official: String, evidence: String, note: String) =
        SchoolDescriptor(id, name, official, evidence, emptySet(), SchoolOnlineStatus.UNVERIFIED,
            SchoolFileStatus.SAMPLE_AVAILABLE, listOf(evidence), note)
}

/** User-specified Learning Pass entry; HTTPS return target keeps account navigation encrypted. */
object ChaoxingAccountLogin {
    const val ENTRY_URL = "https://passport2.chaoxing.com/login?fid=12&refer=https%3A%2F%2Fi.chaoxing.com%2Fbase%3Ft%3D1730551800753&space=2"

    /** First portal login returns an HTTP /base?ws=... Location. Upgrade before any request. */
    fun securePortalRedirect(url: String?): String? = runCatching {
        val uri = URI(url ?: return null)
        if (!uri.scheme.equals("http", true) || !uri.host.equals("i.chaoxing.com", true) ||
            uri.rawUserInfo != null || uri.port != -1 || uri.rawPath != "/base" || uri.rawFragment != null) return null
        val query = uri.rawQuery ?: return null
        if (query.split('&').any { it.substringBefore('=') !in setOf("ws", "t") }) return null
        "https://i.chaoxing.com/base?$query"
    }.getOrNull()
}

/** School teaching-system entries are distinct from the Learning Pass account portal. */
object ChaoxingGmuLogin {
    const val SELECTION_ENTRY_URL = "https://gmu.jw.chaoxing.com/admin?sfjrxk=1"
    // Observed in the authenticated school's 信息查询 → 我的课表 menu, 2026-09-17.
    const val TIMETABLE_URL = "https://gmu.jw.chaoxing.com/admin//xsd/pkgl/xskb/queryKbForXsd"
    const val ENTRY_URL = "https://gmu.jw.chaoxing.com/admin?loginType=1&showhead=&nohomepage=&wfwurl="
    const val SCAN_URL = "https://passport2.chaoxing.com/cloudscanlogin?pcrefer=https%3A%2F%2Fgmu.jw.chaoxing.com%2Fadmin%2FscanLogin&customurl=&mobiletip=%E6%95%99%E5%8A%A1%E7%AE%A1%E7%90%86%E7%B3%BB%E7%BB%9F"

    fun isSelectionPage(url: String?): Boolean = runCatching {
        val uri = URI(url ?: return false)
        uri.host.equals("gmu.jw.chaoxing.com", true) &&
            uri.path.orEmpty().startsWith("/frontend/views/student/xkPage/", true)
    }.getOrDefault(false)

    /** Keep the installed Chromium version; only GMU academic pages need the desktop route. */
    fun userAgentFor(url: String?, mobileUserAgent: String): String {
        if (SchoolCatalog.find("gmu")?.allowsTimetableNavigation(url) != true) return mobileUserAgent
        return mobileUserAgent.replace(Regex("\\(Linux; Android [^)]+\\)"), "(X11; Linux x86_64)")
            .replace(Regex("\\bMobile\\s*"), "")
            .replace(Regex(" Version/[\\d.]+"), "")
    }
}
