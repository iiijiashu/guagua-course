package com.example.npucourse.ui.screens.cainiao

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.data.auth.NwpuWebViewPool
import kotlinx.coroutines.delay

/**
 * In-app 淘宝 login. 菜鸟's parcel APIs are authorised by ordinary taobao.com cookies, so a
 * normal login is all that is needed; afterwards the cookie jar is polled for `unb`
 * (the taobao user id) and the dialog closes itself.
 *
 * Two entrances are offered because they render differently by user agent:
 *  - 短信登录 (default): mobile UA -> `login.m.taobao.com` shows the phone/SMS form and also
 *    offers 账号密码登录. This is the one that works when the app runs on the same phone
 *    the 淘宝 App lives on.
 *  - 扫码登录: desktop UA -> `login.taobao.com` shows a QR code, to be scanned from a
 *    *different* device (a phone cannot scan its own screen).
 */
@Composable
fun TaobaoLoginDialog(onDismiss: () -> Unit, onLoggedIn: () -> Unit) {
    val finish by rememberUpdatedState(onLoggedIn)
    var loading by remember { mutableStateOf(true) }
    var mode by remember { mutableIntStateOf(MODE_SMS) }
    var generation by remember { mutableIntStateOf(0) }
    var manualHint by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("登录淘宝", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (mode == MODE_QR) "用另一台设备上的淘宝扫一扫" else "手机号验证码登录，也可切账号密码登录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mode == MODE_SMS,
                        onClick = { if (mode != MODE_SMS) { mode = MODE_SMS; generation++ } },
                        label = { Text("短信登录") }
                    )
                    FilterChip(
                        selected = mode == MODE_QR,
                        onClick = { if (mode != MODE_QR) { mode = MODE_QR; generation++ } },
                        label = { Text("扫码登录") }
                    )
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                TaobaoLoginWebView(
                    mode = mode,
                    generation = generation,
                    modifier = Modifier.weight(1f),
                    onLoading = { loading = it },
                    onRendererGone = { manualHint = "淘宝登录网页已停止，请重新完成登录。" },
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "登录成功后会自动继续",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (manualHint != null) {
                            Text(
                                manualHint.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = { generation++; loading = true; manualHint = null }) { Text("重新打开") }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = {
                        CookieManager.getInstance().flush()
                        if (currentUnb() != null) finish()
                        else manualHint = "还没检测到淘宝登录，请完成登录后再点"
                    }) { Text("我已登录") }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(LOGIN_POLL_ATTEMPTS) {
            delay(LOGIN_POLL_INTERVAL_MS)
            if (currentUnb() != null) {
                CookieManager.getInstance().flush()
                finish()
                return@LaunchedEffect
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TaobaoLoginWebView(
    mode: Int,
    generation: Int,
    modifier: Modifier,
    onLoading: (Boolean) -> Unit,
    onRendererGone: () -> Unit,
) {
    var rendererGeneration by remember(mode, generation) { mutableIntStateOf(0) }
    var rendererExits by remember(mode, generation) { mutableIntStateOf(0) }
    key(mode, generation, rendererGeneration) {
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.userAgentString = if (mode == MODE_QR) DESKTOP_UA else settings.userAgentString?.replace("; wv", "")
                CookieManager.getInstance().setAcceptCookie(true)
                // 淘宝 login and 菜鸟's API host are different sites; WebView allows this by default.
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : NwpuWebViewClient(onRendererGone = {
                    onLoading(false)
                    onRendererGone()
                    rendererExits++
                    rendererGeneration++
                }) {
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        if (NwpuWebViewPool.isDiscarded(view)) return
                        onLoading(true)
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (NwpuWebViewPool.isDiscarded(view)) return
                        onLoading(false)
                        CookieManager.getInstance().flush()
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val scheme = request.url.scheme?.lowercase()
                        // Keep app-launch schemes (taobao://, alipays://, cainiao://) out of the WebView.
                        return scheme != "http" && scheme != "https"
                    }
                }
                if (rendererExits <= 1) loadUrl(if (mode == MODE_QR) DESKTOP_LOGIN_URL else MOBILE_LOGIN_URL)
            }
        },
        update = { },
        onRelease = { view ->
            NwpuWebViewPool.discard(view)
        }
    )
    }
}

private fun currentUnb(): String? {
    val manager = CookieManager.getInstance()
    for (host in UNB_HOSTS) {
        val cookies = manager.getCookie(host) ?: continue
        UNB.find(cookies)?.let { return it.groupValues[1] }
    }
    return null
}

private const val MODE_QR = 0
private const val MODE_SMS = 1

private const val REDIRECT =
    "https%3A%2F%2Fpage.cainiao.com%2Fxiniao-web%2Fxn-h5-gg-tab-closed-takeParcel"
private const val DESKTOP_LOGIN_URL = "https://login.taobao.com/member/login.jhtml?redirectURL=$REDIRECT"
private const val MOBILE_LOGIN_URL =
    "https://login.m.taobao.com/havanaone/login/login.htm?bizEntrance=taobao_h5&bizName=taobao&redirectURL=$REDIRECT"
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

/** Any of these surfaces the `.taobao.com` login cookies; the API host comes first. */
private val UNB_HOSTS = listOf(
    "https://acs.m.taobao.com/",
    "https://page.cainiao.com/",
    "https://www.taobao.com/",
    "https://login.taobao.com/"
)
private val UNB = Regex("(?:^|;)\\s*unb=([0-9]+)")
private const val LOGIN_POLL_INTERVAL_MS = 1_000L
private const val LOGIN_POLL_ATTEMPTS = 600
