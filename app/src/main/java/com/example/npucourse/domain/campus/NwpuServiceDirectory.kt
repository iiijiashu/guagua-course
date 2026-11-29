package com.example.npucourse.domain.campus

internal data class OfficialService(
    val id: String,
    val name: String,
    val url: String,
    val subtitle: String? = null,
    val guide: String? = null,
)

internal object NwpuServiceDirectory {
    private const val JWXT = "https://jwxt.nwpu.edu.cn/student/sso-login"
    const val SERVICE_CENTER_URL = "https://ecampus.nwpu.edu.cn/main.html#/ServiceCenter"
    val academics = listOf(
        OfficialService(
            id = "jwxt",
            name = "翱翔教务",
            url = JWXT,
            subtitle = "成绩·绩点·选课",
            guide = "登录后可在教务菜单查看成绩、绩点、培养方案与选退课。",
        ),
        OfficialService(
            id = "opac",
            name = "我的图书馆",
            url = "https://opac.nwpu.edu.cn/space/reader/readerHome",
            subtitle = "借阅与续借",
        ),
    )
    val campusLife = listOf(
        OfficialService("hall", "网上办事", SERVICE_CENTER_URL, subtitle = "审批与证明"),
        OfficialService("repair", "统一报修", "https://baoxiu.nwpu.edu.cn/sso/login.jsp", subtitle = "宿舍公共报修"),
        OfficialService("mail", "校园邮件", "https://mail.nwpu.edu.cn/cmcuapi/sso/oauth2", subtitle = "西工大邮箱"),
        OfficialService("leave", "学生请销假", "https://xsgl.nwpu.edu.cn/sso/login.jsp", subtitle = "请假与销假"),
        OfficialService("print", "自助打印", "https://print.nwpu.edu.cn/casLogin", subtitle = "上传与取件"),
        OfficialService("reservation", "预约中心", "https://art-reservation.nwpu.edu.cn/reservation-back-stage", subtitle = "场馆与活动"),
        OfficialService("market", "二手市场", "https://secondhand-market.nwpu.edu.cn/ui/", subtitle = "校内闲置交易"),
        OfficialService("lost", "失物招领", "https://lost-found.nwpu.edu.cn/lost-found-pc/", subtitle = "校园拾遗寻物"),
        OfficialService("sports_venue", "体育场馆", SERVICE_CENTER_URL, subtitle = "羽毛球与乒乓球"),
    )

    fun find(id: String): OfficialService? {
        val normalized = when (id) {
            "grades", "program", "selection" -> "jwxt"
            "sports" -> "sports_venue"
            else -> id
        }
        return (academics + campusLife).firstOrNull { it.id == normalized }
    }
}
