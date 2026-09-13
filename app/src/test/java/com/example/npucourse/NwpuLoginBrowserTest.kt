package com.example.npucourse

import com.example.npucourse.domain.importer.NwpuLoginBrowser
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class NwpuLoginBrowserTest {
    @Test fun everyLoginMethodReturnsToTheJwxtTicketConsumer() {
        for (url in listOf(NwpuLoginBrowser.LOGIN_URL, NwpuLoginBrowser.WECHAT_LOGIN_URL)) {
            val service = URI(url).rawQuery.split('&').single { it.startsWith("service=") }.substringAfter('=')
            assertEquals(NwpuLoginBrowser.SSO_ENTRY_URL, URLDecoder.decode(service, "UTF-8"))
        }
    }
    @Test fun requestsDesktopFormsWhilePreservingInstalledChromiumVersion() {
        val result = NwpuLoginBrowser.desktopUserAgent("Mozilla/5.0 (Linux; Android 16; V2329A; wv) AppleWebKit/537.36 Version/4.0 Chrome/151.0.7922.199 Mobile Safari/537.36")
        assertTrue(result.contains("Chrome/151.0.7922.199"))
        assertFalse(result.contains("Android"))
        assertFalse(result.contains("Mobile"))
        assertFalse(result.contains("Version/4.0"))
        assertFalse(result.contains("; wv"))
    }
    @Test fun doesNotInventVersionForUnknownWebView() {
        assertEquals("unknown", NwpuLoginBrowser.desktopUserAgent("unknown"))
    }
}
