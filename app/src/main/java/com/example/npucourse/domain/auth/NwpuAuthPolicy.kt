package com.example.npucourse.domain.auth

import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Credential submission is narrower than ordinary official-page navigation. */
object NwpuAuthPolicy {
    /** Same live JWXT dataId/allSemesters context required by NwpuJwxtExtractor. */
    const val AUTHENTICATED_COURSE_CONTEXT_SCRIPT = """
        (()=>{
          if(location.origin!=='https://jwxt.nwpu.edu.cn')return false;
          let page=window;
          if(location.pathname!=='/student/for-std/course-table'){
            const frame=document.querySelector('iframe[src="/student/for-std/course-table"],iframe[src^="/student/for-std/course-table?"]');
            if(!frame?.contentWindow||!frame.contentDocument)return false;
            page=frame.contentWindow;
          }
          if(page.location.origin!=='https://jwxt.nwpu.edu.cn'||page.location.pathname!=='/student/for-std/course-table')return false;
          const select=page.document.getElementById('allSemesters');
          return /^\d{1,20}$/.test(String(page.dataId||'')) && select?.tagName==='SELECT' &&
            select.selectedOptions.length===1 && /^\d{1,20}$/.test(String(select.value||'')) &&
            !page.document.querySelector('input[type="password"],form[action*="cas/login"]');
        })()
    """
    fun mayCompleteLogin(mainFrameFailed: Boolean, authenticatedContext: Boolean): Boolean =
        !mainFrameFailed && authenticatedContext
    fun remembersCredentials(savedChoice: Boolean?): Boolean = savedChoice != false
    fun isNetworkPasswordPage(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.host == "zizhu.nwpu.edu.cn" &&
            uri.port in listOf(-1, 443) && uri.rawUserInfo == null && uri.path == "/login"
    }.getOrDefault(false)
    fun isCasPasswordPage(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.host == "uis.nwpu.edu.cn" &&
            uri.port in listOf(-1, 443) && uri.rawUserInfo == null && uri.path == "/cas/login"
    }.getOrDefault(false)

    fun isOfficialPage(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.port in listOf(-1, 443) && uri.rawUserInfo == null &&
            (uri.host == "nwpu.edu.cn" || uri.host?.endsWith(".nwpu.edu.cn") == true)
    }.getOrDefault(false)
}

/** Cookies stay in WebView; this event contains no account, token or cookie. */
object NwpuSession {
    private val generation = MutableStateFlow(0L)
    val events = generation.asStateFlow()
    fun authenticated() { generation.value = generation.value + 1 }
}
