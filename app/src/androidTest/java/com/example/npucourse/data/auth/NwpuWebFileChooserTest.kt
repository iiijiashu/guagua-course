package com.example.npucourse.data.auth

import android.app.UiAutomation
import android.content.ContentValues
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NwpuWebFileChooserTest {
    @Test
    fun systemPickerReturnsCancellationAndSelectedDocument() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val loaded = CountDownLatch(1)
        val pageUrl = "https://nwpu.edu.cn/file-picker-test"
        val serviceKey = "web-file-chooser-test"
        val html = """
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              input { position:absolute; inset:0; width:100%; height:100% }
              input::file-selector-button { width:100%; height:100% }
            </style>
            <input id="file" type="file" accept=".txt">
            <script>
              window.cancellations = 0;
              window.fileContent = null;
              const input = document.querySelector('#file');
              input.addEventListener('cancel', () => window.cancellations++);
              input.addEventListener('change', async () => window.fileContent = await input.files[0].text());
            </script>
        """.trimIndent()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var browser: WebView
            scenario.onActivity { activity ->
                browser = NwpuWebViewPool.obtain(activity, serviceKey, "about:blank")
                browser.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse {
                        val content = if (request.url.toString() == pageUrl) html else ""
                        return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(content.toByteArray()))
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (url == pageUrl) loaded.countDown()
                    }
                }
                activity.addContentView(browser, ViewGroup.LayoutParams(-1, -1))
                browser.loadUrl(pageUrl)
            }
            fun openPicker() {
                val location = IntArray(2)
                scenario.onActivity {
                    browser.getLocationOnScreen(location)
                    location[0] += browser.width / 2
                    location[1] += browser.height / 2
                }
                val time = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(
                        time, SystemClock.uptimeMillis(), action,
                        location[0].toFloat(), location[1].toFloat(), 0
                    ).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                    try {
                        assertTrue(automation.injectInputEvent(event, true))
                    } finally {
                        event.recycle()
                    }
                }
                assertTrue("The system document picker did not open", await {
                    automation.rootInActiveWindow?.packageName?.toString()?.contains("documentsui") == true
                })
            }
            fun awaitJavascript(script: String, expected: String): Boolean = await {
                val answered = CountDownLatch(1)
                var value: String? = null
                instrumentation.runOnMainSync {
                    browser.evaluateJavascript(script) {
                        value = it
                        answered.countDown()
                    }
                }
                answered.await(1, TimeUnit.SECONDS) && value == expected
            }

            try {
                assertTrue("The local upload form did not load", loaded.await(10, TimeUnit.SECONDS))
                repeat(2) { attempt ->
                    openPicker()
                    val back = automation.executeShellCommand("input keyevent KEYCODE_BACK")
                    ParcelFileDescriptor.AutoCloseInputStream(back).use { it.readBytes() }
                    assertTrue(
                        "The page did not receive cancellation #${attempt + 1}",
                        awaitJavascript("window.cancellations", (attempt + 1).toString()),
                    )
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    val resolver = instrumentation.targetContext.contentResolver
                    val name = "npucourse-picker-${SystemClock.elapsedRealtime()}.txt"
                    val contents = "local picker test document"
                    val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    }))
                    try {
                        requireNotNull(resolver.openOutputStream(uri)).use { it.write(contents.toByteArray()) }
                        openPicker()
                        if (!clickText(automation, name)) {
                            assertTrue("Could not open picker locations", await { clickText(automation, "Show roots", description = true) })
                            assertTrue("Could not open Downloads", await { clickText(automation, "Downloads") })
                            assertTrue("Could not select the local document", await { clickText(automation, name) })
                        }
                        assertTrue("The page could not read the selected file", awaitJavascript("window.fileContent", "\"$contents\""))
                    } finally {
                        resolver.delete(uri, null, null)
                    }
                }
            } finally {
                instrumentation.runOnMainSync { NwpuWebViewPool.clearService(serviceKey) }
            }
        }
    }

    private fun clickText(automation: UiAutomation, text: String, description: Boolean = false): Boolean {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val label = if (description) node.contentDescription else node.text
            if (label?.toString() == text) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { find(it) }?.let { return it }
            }
            return null
        }
        var node = automation.rootInActiveWindow?.let { find(it) }
        while (node != null && !node.isClickable) node = node.parent
        return node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun await(condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return false
    }
}
