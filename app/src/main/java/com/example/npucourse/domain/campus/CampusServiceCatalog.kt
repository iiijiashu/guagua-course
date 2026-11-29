package com.example.npucourse.domain.campus

import kotlinx.serialization.Serializable

@Serializable
data class CampusServiceEntry(
    val name: String,
    val clickNum: Long = 0,
    val url: String = "",
    val category: String = "",
    val nativeRoutes: List<String> = emptyList(),
    val subsystem: String? = null,
    val keywords: List<String> = emptyList(),
)

/** Public portal directory entries in published popularity order, followed by app shortcuts. */
object CampusServiceCatalog {
    private const val ACADEMIC = "学业教务"
    private const val LIFE = "校园生活"
    private const val OFFICE = "办事与审批"
    private const val FACILITIES = "后勤与预约"
    private const val RESEARCH = "科研与其它"

    val services = listOf(
        CampusServiceEntry("翱翔教务", 10_811_267, "https://jwxt.nwpu.edu.cn/student/sso-login", ACADEMIC,
            nativeRoutes = listOf("grades", "exams"), keywords = listOf("考试时间", "考场", "课表")),
        CampusServiceEntry("校车预约", 8_671_139, "https://hq-bus.nwpu.edu.cn/bs", FACILITIES,
            nativeRoutes = listOf("bus"), keywords = listOf("乘车码", "校车码")),
        CampusServiceEntry("邮件", 6_171_087, "https://mail.nwpu.edu.cn/cmcuapi/sso/oauth2", LIFE, subsystem = "mail"),
        CampusServiceEntry("财务系统", 5_735_494, NwpuServiceDirectory.SERVICE_CENTER_URL, OFFICE, keywords = listOf("财务", "报销")),
        CampusServiceEntry("学生请销假管理", 4_197_979, "https://xsgl.nwpu.edu.cn/sso/login.jsp", OFFICE, subsystem = "leave"),
        CampusServiceEntry("学生管理", 3_287_044, "https://xgpt.nwpu.edu.cn", OFFICE),
        CampusServiceEntry("网络自助", 2_579_584, "https://zizhu.nwpu.edu.cn:8900/sso/ids/index", LIFE, nativeRoutes = listOf("network")),
        CampusServiceEntry("研修间座位预约", 2_206_064, "https://ic.nwpu.edu.cn/", FACILITIES, nativeRoutes = listOf("ic_rooms", "ic_seats")),
        CampusServiceEntry("预约中心", 1_553_864, "https://art-reservation.nwpu.edu.cn/reservation-back-stage", FACILITIES, subsystem = "reservation"),
        CampusServiceEntry("校车查询", 1_322_249, "https://it.nwpu.edu.cn/xbgydxxl_xc_gjcskb.htm", FACILITIES, nativeRoutes = listOf("bus")),
        CampusServiceEntry("空闲教室查询", 1_169_298, "https://idle-classroom.nwpu.edu.cn/ui/", ACADEMIC, nativeRoutes = listOf("classrooms")),
        CampusServiceEntry("教师主页", 1_006_174, "https://teacher.nwpu.edu.cn/sso/login.jsp", ACADEMIC),
        CampusServiceEntry("二手市场", 924_747, "https://secondhand-market.nwpu.edu.cn/ui/", LIFE, subsystem = "market"),
        CampusServiceEntry("统一报修", 762_225, "https://baoxiu.nwpu.edu.cn/sso/login.jsp", FACILITIES, subsystem = "repair"),
        CampusServiceEntry("校园交通", 707_025, "https://tczxt.nwpu.edu.cn/App/NWPU_CLMIS/login", FACILITIES),
        CampusServiceEntry("知识产权", 520_607, "https://zscq.nwpu.edu.cn", RESEARCH),
        CampusServiceEntry("财务共享中心", 443_857, NwpuServiceDirectory.SERVICE_CENTER_URL, OFFICE, keywords = listOf("财务", "报销", "发票")),
        CampusServiceEntry("自助打印", 315_152, "https://print.nwpu.edu.cn/casLogin", FACILITIES),
        CampusServiceEntry("组织工作管理", 273_562, "https://zzgz.nwpu.edu.cn/page/login.jsp", OFFICE),
        CampusServiceEntry("智慧党建", 267_314, "https://zhdj.nwpu.edu.cn/admin-api/system/auth/caslogin", OFFICE),
        CampusServiceEntry("我的图书馆", 247_024, "https://opac.nwpu.edu.cn/space/reader/readerHome", LIFE, nativeRoutes = listOf("portal_books")),
        CampusServiceEntry("统一支付平台", 240_726, "https://wszf.nwpu.edu.cn/caslogin_zf.aspx", OFFICE, nativeRoutes = listOf("electricity", "card")),
        CampusServiceEntry("网上办事大厅", 228_704, NwpuServiceDirectory.SERVICE_CENTER_URL, OFFICE, nativeRoutes = listOf("portal_announcements", "portal_calendar")),
        CampusServiceEntry("WPS注册", 218_289, "https://wps.nwpu.edu.cn/", LIFE),
        CampusServiceEntry("分析测试中心大型仪器共享", 214_575, "https://fcdy.nwpu.edu.cn/cf/main/", RESEARCH),
        CampusServiceEntry("迎新系统", 213_254, "https://yxxt.nwpu.edu.cn", OFFICE),
        CampusServiceEntry("翱翔学堂", 193_411, NwpuServiceDirectory.SERVICE_CENTER_URL, ACADEMIC, keywords = listOf("在线课程", "网课")),
        CampusServiceEntry("翱翔挚友AI", 186_271, "https://ai.nwpu.edu.cn/", RESEARCH),
        CampusServiceEntry("外事系统", 182_393, "https://zsws.nwpu.edu.cn/", OFFICE),
        CampusServiceEntry("任意签", 175_085, "https://electronic-signature.nwpu.edu.cn/ui/", OFFICE),
        CampusServiceEntry("离校系统（学生端）", 135_708, "https://lxpc.nwpu.edu.cn/api/newcapec-thirdpart/v1/openApi/sso/login", OFFICE),
        CampusServiceEntry("PURE学术成果", 101_002, "https://pure.nwpu.edu.cn/", RESEARCH),
        CampusServiceEntry("留言板", 100_439, "https://message-board.nwpu.edu.cn/service/cas", LIFE),
        CampusServiceEntry("教学质量保障", 96_998, "https://tingke.nwpu.edu.cn:443/cas/toUrl", ACADEMIC),
        CampusServiceEntry("上网套餐变更预约", 93_201, "https://zizhu.nwpu.edu.cn:8900/", LIFE, nativeRoutes = listOf("network")),
        CampusServiceEntry("安全教育培训", 89_405, "https://aqkszr.nwpu.edu.cn/lab-study-front/home", ACADEMIC),
        CampusServiceEntry("失物招领", 84_232, "https://lost-found.nwpu.edu.cn/lost-found-pc/", LIFE, subsystem = "lost"),
        CampusServiceEntry("智慧树", 74_029, NwpuServiceDirectory.SERVICE_CENTER_URL, ACADEMIC, keywords = listOf("在线课程", "网课")),
        CampusServiceEntry("学术科研", 71_263, "https://tushuguan.nwpu.edu.cn/research", RESEARCH),
        CampusServiceEntry("档案管理系统", 64_842, NwpuServiceDirectory.SERVICE_CENTER_URL, OFFICE, keywords = listOf("档案")),
        CampusServiceEntry("知识管理系统", 58_042, NwpuServiceDirectory.SERVICE_CENTER_URL, RESEARCH, keywords = listOf("知识", "论文")),
        CampusServiceEntry("研教质量监测", 56_735, "https://yjsjyzl.nwpu.edu.cn/sso/login", ACADEMIC),
        CampusServiceEntry("仪器设备共享", 55_714, "https://equip.nwpu.edu.cn/home/", RESEARCH),
        CampusServiceEntry("上网账号创建", 53_937, "https://zizhu.nwpu.edu.cn:8900/sso/ids", LIFE),
        CampusServiceEntry("5G融合专网申请", 51_252, "https://apply5gpn.nwpu.edu.cn/sso/cas/index", OFFICE),
        CampusServiceEntry("打车平台", 51_072, "https://clpt.nwpu.edu.cn/car_control_back/cas/callback", FACILITIES),
        CampusServiceEntry("(新)化学品综合管理平台（二期）", 48_811, "https://hxpgl2.nwpu.edu.cn/web", RESEARCH),
        CampusServiceEntry("差旅平台", 45_382, "https://clpt.nwpu.edu.cn/grouppc/#/casLogin", OFFICE),
        CampusServiceEntry("户籍管理", 33_256, "https://huji.nwpu.edu.cn/MLogin.aspx", OFFICE),
        CampusServiceEntry("本科招生宣传管理系统", 30_650, "https://zsdata.nwpu.edu.cn/auth/zsxc/admin", OFFICE),
        CampusServiceEntry("安全生产监管平台", 9_853, "https://safe.nwpu.edu.cn", OFFICE),
        CampusServiceEntry("校企异地化信息管理系统", 4_893, "https://neie.nwpu.edu.cn/#/homepage", RESEARCH),
        CampusServiceEntry("签到系统", 4_521, NwpuServiceDirectory.SERVICE_CENTER_URL, OFFICE, keywords = listOf("签到", "考勤")),
        CampusServiceEntry("学生安全教育系统", 4_010, "https://xsgl.nwpu.edu.cn/aqjy/sso/login.jsp", ACADEMIC),
        CampusServiceEntry("安全准入系统", 3_491, "https://safe.nwpu.edu.cn/gapper/gateway/auth/cas#/login", OFFICE),
        CampusServiceEntry("工大科转", 2_926, "https://oa-zcgs.nwpu.edu.cn/prod-api//sys/casLoginV2", RESEARCH),
        CampusServiceEntry("体育场馆个人预约平台（羽毛球/乒乓球）", 0, NwpuServiceDirectory.SERVICE_CENTER_URL, FACILITIES,
            nativeRoutes = listOf("sports_venue"), keywords = listOf("羽毛球", "翱翔体育馆", "乒乓球", "网球", "长安校区", "体育场馆")),
        CampusServiceEntry("包裹中心", category = LIFE, nativeRoutes = listOf("parcels"), keywords = listOf("取件码", "快递")),
    )

    fun search(query: String, category: String? = null): List<CampusServiceEntry> {
        val words = query.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return services.filter { service ->
            (category.isNullOrBlank() || category == service.category) && words.all { word ->
                listOf(service.name, service.category, service.url, service.subsystem.orEmpty())
                    .plus(service.nativeRoutes).plus(service.keywords).any { it.contains(word, ignoreCase = true) }
            }
        }
    }
}
