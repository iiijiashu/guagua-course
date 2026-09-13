package com.example.npucourse.domain.importer

import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.NpuCourseApp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, read-only acceptance using a session the owner has already authorized. */
@RunWith(AndroidJUnit4::class)
class NwpuAuthenticatedSessionTest {
    @Test fun authorizedSessionOpensAndParsesTheSelectedOfficialTimetable() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runAuthenticatedNwpu") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val loaded = CountDownLatch(1)
        var browser: WebView? = null
        var currentPath = ""
        instrumentation.runOnMainSync {
            browser = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(settings.userAgentString)
                CookieManager.getInstance().setAcceptCookie(true)
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        val uri = android.net.Uri.parse(url)
                        currentPath = uri.path.orEmpty()
                        if (uri.host == "jwxt.nwpu.edu.cn" && currentPath == "/student/home") {
                            view.loadUrl(NwpuLoginBrowser.COURSE_TABLE_URL)
                        } else if (uri.host == "jwxt.nwpu.edu.cn" && currentPath == "/student/for-std/course-table") {
                            CookieManager.getInstance().flush()
                            loaded.countDown()
                        }
                    }
                }
                loadUrl(NwpuLoginBrowser.LOGIN_URL)
            }
        }
        try {
            assertTrue("Authorized SSO did not reach course page; last path=$currentPath", loaded.await(45, TimeUnit.SECONDS))
            val app = context.applicationContext as NpuCourseApp
            val parsed = runBlocking {
                val semester = requireNotNull(app.semesterRepository.getCurrentSemesterSync())
                NwpuJwxtExtractor.extractFromWebView(
                    requireNotNull(browser), semester.id, semester.startMillis,
                    semester.totalWeeks, semester.scheduleProfile
                )
            }
            assertTrue("Authenticated response contained no importable meetings", parsed.courses.isNotEmpty())
            assertTrue("Official meetings were skipped: ${parsed.issues.size}", parsed.issues.isEmpty())
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "NWPU_AUTH_ACCEPTANCE courses=${parsed.courses.size} issues=${parsed.issues.size}; local timetable unchanged\n")
            })
        } finally {
            instrumentation.runOnMainSync {
                browser?.stopLoading()
                browser?.destroy()
            }
        }
    }
}
