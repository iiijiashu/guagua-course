package com.example.npucourse.domain.importer

object NwpuLoginBrowser {
    const val COURSE_TABLE_URL = "https://jwxt.nwpu.edu.cn/student/for-std/course-table"
    const val SSO_ENTRY_URL = "https://jwxt.nwpu.edu.cn/student/sso-login"
    const val LOGIN_URL = "https://uis.nwpu.edu.cn/cas/login?service=https%3A%2F%2Fjwxt.nwpu.edu.cn%2Fstudent%2Fsso-login"
    const val WECHAT_LOGIN_URL = "https://uis.nwpu.edu.cn/cas/federatedRedirect?service=https%3A%2F%2Fjwxt.nwpu.edu.cn%2Fstudent%2Fsso-login&federatedName=openweixin"

    /** UIS serves only fm1 to Android; its desktop page supplies fm1, fm2 and fm3. */
    fun desktopUserAgent(webViewUserAgent: String): String {
        val engine = Regex("Chrome/[0-9.]+").find(webViewUserAgent)?.value
            ?: return webViewUserAgent
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $engine Safari/537.36"
    }
}
