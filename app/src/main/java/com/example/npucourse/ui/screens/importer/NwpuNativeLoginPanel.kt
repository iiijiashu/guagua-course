package com.example.npucourse.ui.screens.importer

import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.NwpuCredentialStore
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun NwpuNativeLoginPanel(browser: WebView?, loading: Boolean, onSubmitted: () -> Unit, onError: (String) -> Unit, network: Boolean = false, onLoginStarted: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember(context, network) { NwpuCredentialStore(context, if (network) "network" else "cas") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberPassword by remember(store) { mutableStateOf(store.rememberEnabled) }
    var ready by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    LaunchedEffect(store) { store.load()?.let { username = it.username; password = it.password } }
    LaunchedEffect(browser, loading) {
        ready = false
        if (browser == null || loading) return@LaunchedEffect
        while (if (network) NwpuAuthPolicy.isNetworkPasswordPage(browser.url.orEmpty()) else NwpuAuthPolicy.isCasPasswordPage(browser.url.orEmpty())) {
            browser.evaluateJavascript(if (network) "!!(document.getElementById('login-form') && document.getElementById('public')?.value.includes('BEGIN PUBLIC KEY') && window.JSEncrypt && window.jQuery && document.querySelector('script[src=\"/js/login-security.js\"]'))" else "window.__npucourseLoginGuard?.state === 'ready'", { ready = it == "true" })
            delay(300)
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(username, { username = it }, label = { Text("账号") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(password, { password = it }, label = { Text("密码") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
        }
        Row {
            Checkbox(rememberPassword, { rememberPassword = it; store.rememberEnabled = it })
            Text("本机加密记住密码", Modifier.padding(top = 12.dp).weight(1f))
            TextButton(onClick = { store.clear(); password = "" }) { Text("清除") }
            Button(enabled = ready && !submitting && username.isNotBlank() && password.isNotEmpty(), onClick = {
                val view = browser ?: return@Button
                if (!(if (network) NwpuAuthPolicy.isNetworkPasswordPage(view.url.orEmpty()) else NwpuAuthPolicy.isCasPasswordPage(view.url.orEmpty()))) { onError("请先打开学校登录页"); return@Button }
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
                      if(location.origin!=='https://uis.nwpu.edu.cn'||location.pathname!=='/cas/login'||window.__npucourseLoginGuard?.state!=='ready')return 'blocked';
                      const form=document.getElementById('fm1');
                      if(!form || new URL(form.action,location.href).origin!==location.origin)return 'blocked';
                      const u=form.querySelector('[name="username"]'), p=form.querySelector('[name="password"]'), b=form.querySelector('[name="button"]');
                      if(!u||!p||!b)return 'unavailable';
                      const vm=document.getElementById('vue_main')?.__vue__; if(vm?.changeMenu)vm.changeMenu('1');
                      u.value=${JSONObject.quote(submittedUsername)};p.value=${JSONObject.quote(submittedPassword)};
                      for(const field of [u,p]){field.dispatchEvent(new Event('input',{bubbles:true}));field.dispatchEvent(new Event('change',{bubbles:true}));}
                      b.click();return 'submitted';
                    })()
                """.trimIndent()
                view.evaluateJavascript(script) { result ->
                    submitting = false
                    if (result == "\"submitted\"") {
                        if (rememberPassword) runCatching { store.save(submittedUsername, submittedPassword) }
                            .onFailure { onError("登录已提交，但本机密码保存失败") }
                        else store.clear()
                        onSubmitted()
                    } else onError("学校登录参数尚未就绪，尚未提交密码，请重开登录页")
                }
            }) { Text(if (submitting) "提交中" else "登录") }
        }
        Text(if (network) "网络账户可能使用独立密码；请在下方填写学校验证码后点登录，验证成功后读取余额。" else "安全验证在下方学校页面完成，验证成功后自动读取课表。", style = MaterialTheme.typography.bodySmall)
        // 按钮为什么是灰的必须说出来：之前用户密码都打完了按钮还是灰的，只会以为 App 坏了
        if (!ready) {
            Text(
                "正在准备学校登录页…（需要图形验证码或双因素时，请打开登录页手动完成）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
