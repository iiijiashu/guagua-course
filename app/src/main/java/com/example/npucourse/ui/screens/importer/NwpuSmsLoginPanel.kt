package com.example.npucourse.ui.screens.importer

import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSmsFormBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** App-owned presentation, backed by the original UIS form and its send/submit handlers. */
@Composable
internal fun NwpuSmsLoginPanel(
    browser: WebView?,
    loading: Boolean,
    onSubmitted: () -> Unit,
    onError: (String) -> Unit,
    onPasswordRequested: () -> Unit,
    onVerificationRequested: (() -> Unit)?,
    onLoginStarted: () -> Unit = {}
) {
    // Deliberately not rememberSaveable or persisted: SMS account/code exist only for this open panel.
    var account by remember(browser) { mutableStateOf("") }
    var code by remember(browser) { mutableStateOf("") }
    var state by remember(browser) { mutableStateOf(NwpuSmsFormBridge.State()) }
    var requestPending by remember(browser) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val codeFocus = remember { FocusRequester() }
    val currentBrowser by rememberUpdatedState(browser)
    val reportError by rememberUpdatedState(onError)
    val reportSubmitted by rememberUpdatedState(onSubmitted)

    LaunchedEffect(browser, loading) {
        val view = browser ?: return@LaunchedEffect
        if (loading || !NwpuAuthPolicy.isCasPasswordPage(view.url.orEmpty())) return@LaunchedEffect
        val url = view.url
        state = readSmsState(view, NwpuSmsFormBridge.prepareScript())
            ?: NwpuSmsFormBridge.State("unavailable")
        while (currentBrowser === view && view.url == url) {
            delay(500)
            if (!requestPending) {
                readSmsState(view, NwpuSmsFormBridge.statusScript())?.let {
                    if (!requestPending) state = it
                }
            }
        }
    }

    val inProgress = requestPending || state.phase in setOf("sending", "submitting")
    val accountReady = account.trim().isNotEmpty()
    val canSend = !loading && !inProgress && state.canSend && accountReady
    val canSubmit = !loading && !inProgress && state.canSubmit && accountReady && code.length == 6

    fun sendCode() {
        if (!canSend) return
        val view = browser ?: return
        val url = view.url
        val submittedAccount = account.trim()
        code = ""
        requestPending = true
        onLoginStarted()
        scope.launch {
            val result = readSmsState(view, NwpuSmsFormBridge.sendScript(submittedAccount))
            if (currentBrowser !== view || view.url != url) return@launch
            requestPending = false
            // A WebView callback timeout cannot prove that the official click did not dispatch.
            state = result ?: NwpuSmsFormBridge.State("unknown", 60)
            if (result == null) reportError("发送结果尚未确认，请先查看短信，或打开学校验证页。")
        }
    }

    fun submit() {
        if (!canSubmit) return
        val view = browser ?: return
        val url = view.url
        val submittedAccount = account.trim()
        val submittedCode = code
        focus.clearFocus()
        requestPending = true
        onLoginStarted()
        scope.launch {
            val result = readSmsState(view, NwpuSmsFormBridge.submitScript(submittedAccount, submittedCode))
            if (currentBrowser !== view || view.url != url) return@launch
            requestPending = false
            state = result ?: NwpuSmsFormBridge.State("verification")
            if (result?.phase == "submitting") {
                code = ""
                reportSubmitted()
            } else if (result == null || result.phase == "unavailable") {
                reportError("学校尚未确认提交，请打开学校验证页查看提示。")
            }
        }
    }

    NwpuAuthPanelCard {
        NwpuAuthPanelHeader(
            Icons.Outlined.Sms,
            "短信验证码登录",
            "使用统一身份认证绑定的手机号或账号。"
        )
        OutlinedTextField(
            value = account,
            onValueChange = { if (it.length <= 128) account = it },
            label = { Text("绑定手机号或账号") },
            singleLine = true,
            enabled = !inProgress,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { codeFocus.requestFocus() })
        )
        OutlinedButton(
            onClick = { sendCode() },
            enabled = canSend,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.medium
        ) {
            if (state.phase == "sending" || (requestPending && code.isEmpty())) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在发送…")
            } else Text(if (state.cooldownSeconds > 0) "${state.cooldownSeconds} 秒后可重新获取" else "获取短信验证码")
        }
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.filter { char -> char in '0'..'9' }.take(6) },
            label = { Text("6 位短信验证码") },
            supportingText = { Text("验证码仅用于本次登录") },
            singleLine = true,
            enabled = !inProgress,
            modifier = Modifier.fillMaxWidth().focusRequester(codeFocus),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() })
        )
        val message = when {
            loading -> "正在准备学校短信登录…"
            state.phase == "sending" -> "学校正在发送验证码，请稍候。"
            state.phase == "sent" -> "学校已确认发送，请查看短信并输入验证码。"
            state.phase == "error" -> "学校未能发送验证码，请核对绑定手机号；也可打开学校验证查看提示。"
            state.phase == "unknown" -> "发送结果尚未确认。请先查看短信，避免重复获取；也可打开学校验证。"
            state.phase == "submitting" -> "已提交，正在等待学校确认登录…"
            state.phase == "verification" -> "学校尚未确认登录。请核对验证码，或打开学校验证查看提示。"
            state.phase == "unavailable" -> "学校短信表单未就绪，请重开登录页，或使用学校验证页。"
            state.phase == "preparing" -> "正在准备学校短信登录…"
            state.cooldownSeconds > 0 || !state.canSend -> "学校页面正在限制重复发送。请查看短信，或打开学校验证确认状态。"
            else -> "先获取验证码，再输入 6 位数字完成登录。"
        }
        NwpuAuthStatus(
            message,
            busy = loading || state.phase in setOf("preparing", "sending", "submitting"),
            error = state.phase in setOf("error", "unknown", "unavailable", "verification")
        )
        Button(
            onClick = { submit() },
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.medium
        ) { Text(if (state.phase == "submitting") "等待学校确认…" else "登录") }
        OutlinedButton(
            onClick = { focus.clearFocus(); onPasswordRequested() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.medium
        ) { Text("返回账号密码登录") }
        if (onVerificationRequested != null) {
            TextButton(
                onClick = { focus.clearFocus(); onVerificationRequested() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("打开学校验证页") }
        }
    }
}

private suspend fun readSmsState(view: WebView, script: String): NwpuSmsFormBridge.State? = try {
    withTimeoutOrNull(3_000) {
        suspendCancellableCoroutine { continuation ->
            view.evaluateJavascript(script) { result ->
                if (continuation.isActive) continuation.resume(NwpuSmsFormBridge.parse(result))
            }
        }
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
