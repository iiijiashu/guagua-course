package com.example.npucourse.domain.auth

import java.net.URI
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.ChannelRefreshRequest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

/** Credential submission is narrower than ordinary official-page navigation. */
object NwpuAuthPolicy {
    /** Same live JWXT dataId/allSemesters context required by NwpuJwxtExtractor. */
    const val AUTHENTICATED_COURSE_CONTEXT_SCRIPT = """
        (()=>{
          const origin=location.origin;
          if(origin!=='https://jwxt.nwpu.edu.cn'&&origin!=='https://https-jwxt-nwpu-edu-cn-443.webvpn.nwpu.edu.cn')return false;
          let page=window;
          if(location.pathname!=='/student/for-std/course-table'){
            const frame=document.querySelector('iframe[src="/student/for-std/course-table"],iframe[src^="/student/for-std/course-table?"]');
            if(!frame?.contentWindow||!frame.contentDocument)return false;
            page=frame.contentWindow;
          }
          if(page.location.origin!==origin||page.location.pathname!=='/student/for-std/course-table')return false;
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
        val uri = NwpuWebVpnRouter.httpsUri(url)
        uri?.host == "uis.nwpu.edu.cn" && uri.rawPath == "/cas/login"
    }.getOrDefault(false)

    fun isJwxtSsoReturn(url: String): Boolean = runCatching {
        val uri = URI(url)
        NwpuWebVpnRouter.host(url) == "jwxt.nwpu.edu.cn" &&
            uri.rawPath in setOf("/student", "/student/", "/student/home", "/student/sso-login")
    }.getOrDefault(false)

    fun isNetworkLoginPage(url: String?): Boolean =
        NwpuWebVpnRouter.host(url) == "zizhu.nwpu.edu.cn" && NwpuWebVpnRouter.httpsUri(url)?.rawPath == "/login"

    fun isOfficialPage(url: String): Boolean = NwpuWebVpnRouter.host(url) != null

    fun isSchoolVerificationPage(url: String?): Boolean = NwpuWebVpnRouter.isLoginHost(url)
}

/** Cookies stay in WebView; this event contains no account, token or cookie. */
object NwpuSession {
    private val generation = MutableStateFlow(0L)
    private val verified = MutableStateFlow(false)
    private val statusRefresh = MutableStateFlow<Long?>(null)
    private val accountRevision = MutableStateFlow(0L)
    private val refreshSequence = java.util.concurrent.atomic.AtomicLong()
    private val commands = Channel<ChannelRefreshRequest>(Channel.UNLIMITED)
    internal val channelRefreshRequests = commands.receiveAsFlow()
    val events = generation.asStateFlow()
    val verifiedThisRun = verified.asStateFlow()
    val statusRefreshRequests = statusRefresh.asStateFlow()
    val accountChanges = accountRevision.asStateFlow()
    fun markVerified() { verified.value = true }

    fun authenticated() {
        markVerified()
        generation.update { it + 1 }
        statusRefresh.value = null
        commands.trySend(ChannelRefreshRequest.Reset)
    }

    fun recheckChannels(force: Boolean = false) = request(ChannelRefreshRequest.All(force))

    fun recheckChannel(channel: CampusChannel) = request(ChannelRefreshRequest.One(channel))

    fun resumeChannelChecks() = request(ChannelRefreshRequest.Resume)

    private fun request(command: ChannelRefreshRequest) {
        statusRefresh.value = refreshSequence.incrementAndGet()
        commands.trySend(command)
    }

    fun pauseChannelChecks() {
        if (statusRefresh.value != null) statusRefresh.value = 0L
        commands.trySend(ChannelRefreshRequest.Pause)
    }

    fun signedOut() {
        accountSwitched()
    }

    fun accountSwitched() {
        verified.value = false
        statusRefresh.value = null
        accountRevision.update { it + 1 }
        commands.trySend(ChannelRefreshRequest.Reset)
    }

    fun networkAccountChanged() { accountRevision.update { it + 1 } }
}
