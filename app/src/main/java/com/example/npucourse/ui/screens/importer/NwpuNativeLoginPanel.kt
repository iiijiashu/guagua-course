package com.example.npucourse.ui.screens.importer

import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.NwpuCredentialStore
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSmsFormBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONObject

@Composable
fun NwpuNativeLoginPanel(
    browser: WebView?,
    loading: Boolean,
    onSubmitted: () -> Unit,
    onError: (String) -> Unit,
    network: Boolean = false,
    onLoginStarted: () -> Unit = {},
    onVerificationRequested: (() -> Unit)? = null,
    onSmsRequested: (() -> Unit)? = null,
    visible: Boolean = true,
    smsRequestGeneration: Int = 0,
    passwordRequestGeneration: Int = 0,
    scrollState: ScrollState? = null
) {
    val context = LocalContext.current
    val store = remember(context, network) { NwpuCredentialStore(context, if (network) "network" else "cas") }
    var username by remember(store) { mutableStateOf("") }
    var password by remember(store) { mutableStateOf("") }
    var showPassword by remember(store, visible) { mutableStateOf(false) }
    var rememberPassword by remember(store) { mutableStateOf(store.rememberEnabled) }
    var loaded by remember(store) { mutableStateOf(false) }
    var readyUrl by remember(browser) { mutableStateOf<String?>(null) }
    var guardFailed by remember(browser) { mutableStateOf(false) }
    var submitting by remember(store) { mutableStateOf(false) }
    var awaitingVerification by remember(store) { mutableStateOf(false) }
    var smsMode by remember(store) { mutableStateOf(false) }
    LaunchedEffect(smsMode, visible, scrollState) {
        if (visible) scrollState?.scrollTo(0)
    }
    var handledSmsRequest by remember(store) { mutableIntStateOf(0) }
    var handledPasswordRequest by remember(store) { mutableIntStateOf(0) }
    val currentBrowser by rememberUpdatedState(browser)
    val currentStore by rememberUpdatedState(store)
    val reportError by rememberUpdatedState(onError)
    val reportSubmission by rememberUpdatedState(onSubmitted)
    var attached by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { attached = false } }
    LaunchedEffect(visible, smsRequestGeneration, passwordRequestGeneration, network) {
        if (!visible) smsMode = false
        else if (!network && passwordRequestGeneration > handledPasswordRequest && passwordRequestGeneration > smsRequestGeneration) {
            handledPasswordRequest = passwordRequestGeneration
            handledSmsRequest = smsRequestGeneration
            smsMode = false
            browser?.let { view ->
                if (NwpuAuthPolicy.isCasPasswordPage(view.url.orEmpty())) {
                    view.evaluateJavascript(NwpuSmsFormBridge.passwordModeScript(), null)
                }
            }
        }
        else if (!network && smsRequestGeneration > handledSmsRequest) {
            handledSmsRequest = smsRequestGeneration
            handledPasswordRequest = passwordRequestGeneration
            smsMode = true
        }
    }
    LaunchedEffect(store, visible) {
        if (visible && !loaded) {
            loaded = true
            store.load()?.let {
                username = it.username
                password = it.password
            }
        }
    }
    LaunchedEffect(awaitingVerification, loading, visible) {
        if (!awaitingVerification || loading) return@LaunchedEffect
        delay(15_000)
        awaitingVerification = false
        if (visible) reportError("学校尚未确认登录。请核对账号密码，或打开学校验证查看提示。")
    }
    LaunchedEffect(browser, loading, visible, network, smsMode) {
        readyUrl = null
        guardFailed = false
        if (browser == null || loading || !visible || smsMode) return@LaunchedEffect
        val loginUrl = browser.url.orEmpty()
        val isLogin = if (network) NwpuAuthPolicy.isNetworkPasswordPage(loginUrl) else NwpuAuthPolicy.isCasPasswordPage(loginUrl)
        if (!isLogin) return@LaunchedEffect
        val probe = if (network) {
            """!!(document.getElementById('login-form') && (document.getElementById('public') || {}).value &&
                document.getElementById('public').value.indexOf('BEGIN PUBLIC KEY') >= 0 &&
                window.JSEncrypt && window.jQuery && document.querySelector('script[src="/js/login-security.js"]'))"""
        } else {
            "(window.__npucourseLoginGuard || {}).state || ''"
        }
        val result = withTimeoutOrNull(8_000) {
            while (attached && currentBrowser === browser && browser.url == loginUrl) {
                val response = suspendCancellableCoroutine<String?> { continuation ->
                    browser.evaluateJavascript(probe) {
                        if (continuation.isActive) continuation.resume(it)
                    }
                }
                if (response == "true" || response == "\"ready\"" || response == "\"failed\"") return@withTimeoutOrNull response
                delay(350)
            }
            null
        }
        if (attached && currentBrowser === browser && browser.url == loginUrl) {
            readyUrl = if (result == "true" || result == "\"ready\"") loginUrl else null
            guardFailed = readyUrl == null
        }
    }
    if (!visible) return
    val currentUrl = browser?.url.orEmpty()
    val nativePage = if (network) NwpuAuthPolicy.isNetworkPasswordPage(currentUrl) else NwpuAuthPolicy.isCasPasswordPage(currentUrl)
    val openVerification = onVerificationRequested
    if (!loading && openVerification != null && !nativePage && NwpuAuthPolicy.isOfficialPage(currentUrl)) {
        NwpuAuthPanelCard {
            Text("学校要求继续验证", style = MaterialTheme.typography.titleMedium)
            Text("请在学校页面按提示完成登录或安全验证。")
            Button(onClick = openVerification, modifier = Modifier.fillMaxWidth()) { Text("打开学校验证页") }
        }
        return
    }
    if (smsMode && !network) {
        val openOfficialSms = onSmsRequested ?: onVerificationRequested
        NwpuSmsLoginPanel(
            browser = browser,
            loading = loading,
            onSubmitted = onSubmitted,
            onError = onError,
            onLoginStarted = onLoginStarted,
            onPasswordRequested = {
                browser?.let { view ->
                    if (NwpuAuthPolicy.isCasPasswordPage(view.url.orEmpty())) {
                        view.evaluateJavascript(NwpuSmsFormBridge.passwordModeScript(), null)
                    }
                }
                smsMode = false
            },
            // Existing callers' SMS callback opens the original school form only on this explicit fallback.
            onVerificationRequested = openOfficialSms?.let { open ->
                { browser?.let(::fitCasVerificationViewport); open() }
            }
        )
        return
    }

    val focusManager = LocalFocusManager.current
    val isReady = !loading && readyUrl != null && readyUrl == browser?.url
    val inProgress = submitting || awaitingVerification
    val canSubmit = isReady && !inProgress && username.isNotBlank() && password.isNotEmpty()
    fun submit() {
        if (!canSubmit) return
        val view = browser ?: return
        val url = view.url.orEmpty()
        val isPasswordPage = if (network) NwpuAuthPolicy.isNetworkPasswordPage(url) else NwpuAuthPolicy.isCasPasswordPage(url)
        if (!isPasswordPage || readyUrl != url) {
            reportError("请先打开学校登录页")
            return
        }
        focusManager.clearFocus()
        submitting = true
        onLoginStarted()
        val submittedUsername = username.trim()
        val submittedPassword = password
        // No Android JS interface. Values go only into the verified official HTTPS form;
        // clicking its button preserves school's RSA, MFA and submission guard handlers.
        val script = if (network) """
            (()=>{
              if(location.origin!=='https://zizhu.nwpu.edu.cn'||location.pathname!=='/login')return 'blocked';
              const form=document.getElementById('login-form');if(!form||new URL(form.action,location.href).origin!==location.origin)return 'blocked';
              const u=document.getElementById('loginform-username'),p=document.getElementById('loginform-password-plain'),b=document.getElementById('loginBtn');
              if(!u||!p||!b||!window.JSEncrypt||!window.jQuery)return 'unavailable';
              u.value=${JSONObject.quote(submittedUsername)};p.value=${JSONObject.quote(submittedPassword)};
              window.jQuery(p).trigger('input');b.click();return 'submitted';
            })()
        """.trimIndent() else """
            (() => {
              if(location.origin!=='https://uis.nwpu.edu.cn'||location.pathname!=='/cas/login'||(window.__npucourseLoginGuard||{}).state!=='ready')return 'blocked';
              const form=document.getElementById('fm1');
              if(!form || new URL(form.action,location.href).origin!==location.origin)return 'blocked';
              const u=form.querySelector('[name="username"]'), p=form.querySelector('[name="password"]'), b=form.querySelector('[name="button"]');
              if(!u||!p||!b)return 'unavailable';
              const root=document.getElementById('vue_main'), vm=root && root.__vue__;
              if(vm && typeof vm.changeMenu==='function' && String(vm.currentMenu)!=='1')vm.changeMenu('1');
              u.value=${JSONObject.quote(submittedUsername)};p.value=${JSONObject.quote(submittedPassword)};
              for(const field of [u,p]){field.dispatchEvent(new Event('input',{bubbles:true}));field.dispatchEvent(new Event('change',{bubbles:true}));}
              b.click();return 'submitted';
            })()
        """.trimIndent()
        view.evaluateJavascript(script) { result ->
            if (!attached || currentBrowser !== view || currentStore !== store) return@evaluateJavascript
            submitting = false
            if (result == "\"submitted\"") {
                awaitingVerification = true
                reportSubmission()
                if (rememberPassword) runCatching { store.save(submittedUsername, submittedPassword) }
                    .onFailure { reportError("登录已提交，但本机密码保存失败") }
                else store.clear()
            } else if (view.url == url) {
                reportError("学校登录参数尚未就绪，密码未提交。请重新打开登录页。")
            }
        }
    }

    NwpuAuthPanelCard {
        NwpuAuthPanelHeader(
            Icons.Outlined.Lock,
            if (network) "校园网账号登录" else "账号密码登录",
            if (network) "校园网账户可能使用独立密码。" else "使用西工大统一身份认证账号。"
        )
        OutlinedTextField(
            username, { username = it }, label = { Text(if (network) "校园网账号" else "学号 / 工号 / 账号") }, singleLine = true,
            enabled = !inProgress,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })
        )
        OutlinedTextField(
            password, { password = it }, label = { Text("密码") }, singleLine = true,
            enabled = !inProgress,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }, enabled = !inProgress) {
                    Icon(
                        if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showPassword) "隐藏密码" else "显示密码"
                    )
                }
            }
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = rememberPassword,
                enabled = !inProgress,
                role = Role.Checkbox,
                onValueChange = { enabled ->
                runCatching { store.rememberEnabled = enabled }
                    .onSuccess { rememberPassword = enabled }
                    .onFailure { reportError("无法保存本机密码记忆设置") }
                }
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(rememberPassword, onCheckedChange = null, enabled = !inProgress)
            Spacer(Modifier.width(12.dp))
            Text("在本机加密记住密码", style = MaterialTheme.typography.bodyMedium)
        }
        val status = when {
            inProgress -> "已提交，正在等待学校确认。如需二次验证，请打开学校验证页。"
            guardFailed -> if (!network) "学校加密参数加载失败，可重开登录页，或使用短信验证码登录。"
                else "学校加密参数加载失败，请重开登录页。"
            !isReady -> "正在准备学校安全登录…"
            else -> "登录信息通过学校的安全表单提交。"
        }
        NwpuAuthStatus(status, busy = inProgress || (!isReady && !guardFailed), error = guardFailed)
        Button(
            onClick = { submit() }, enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium
        ) { Text(if (inProgress) "等待学校确认…" else "登录") }
        if (!network) {
            OutlinedButton(
                onClick = { focusManager.clearFocus(); awaitingVerification = false; smsMode = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium
            ) {
                Text("用短信验证码登录")
            }
        }
        if (onVerificationRequested != null) {
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    browser?.let(::fitCasVerificationViewport)
                    onVerificationRequested()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("学校验证与其他登录方式")
            }
        }
        if (rememberPassword) {
            TextButton(
                onClick = {
                    runCatching { store.clear(); password = "" }
                        .onFailure { reportError("无法清除本机保存的密码") }
                },
                enabled = !inProgress,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("清除本机保存的密码") }
        }
    }
}

@Composable
internal fun NwpuAuthPanelCard(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.TopCenter) {
        OutlinedCard(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
internal fun NwpuAuthPanelHeader(icon: ImageVector, title: String, description: String) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun NwpuAuthStatus(message: String, busy: Boolean = false, error: Boolean = false) {
    Surface(
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}
