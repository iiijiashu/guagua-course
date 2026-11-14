package com.example.npucourse.ui.screens.importer

import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.school.WduLogin
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONTokener

/** Inputs are ephemeral. The school's visible fields and original button own CAS, crypto and MFA. */
@Composable
fun WduNativeLoginPanel(
    browser: WebView?,
    loading: Boolean,
    onSubmitted: () -> Unit,
    onSchoolVerification: () -> Unit,
    onError: (String) -> Unit
) {
    var username by remember(browser) { mutableStateOf("") }
    var password by remember(browser) { mutableStateOf("") }
    var captcha by remember(browser) { mutableStateOf("") }
    var showPassword by remember(browser) { mutableStateOf(false) }
    var readyUrl by remember(browser) { mutableStateOf<String?>(null) }
    var captchaRequired by remember(browser) { mutableStateOf(false) }
    var captchaImage by remember(browser) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var schoolNotice by remember(browser) { mutableStateOf("") }
    var submitting by remember(browser) { mutableStateOf(false) }
    var awaitingSchool by remember(browser) { mutableStateOf(false) }
    val currentBrowser by rememberUpdatedState(browser)
    val reportError by rememberUpdatedState(onError)
    val showVerification by rememberUpdatedState(onSchoolVerification)
    val submitted by rememberUpdatedState(onSubmitted)
    val focus = LocalFocusManager.current
    var attached by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { attached = false } }

    LaunchedEffect(browser, loading) {
        readyUrl = null
        if (browser == null || loading || !WduLogin.isCasLogin(browser.url)) return@LaunchedEffect
        val pageUrl = browser.url
        var active = true
        try {
            while (browser.url == pageUrl) {
                browser.evaluateJavascript(WduNativeLoginScripts.PROBE) { raw ->
                    if (active && attached && currentBrowser === browser && browser.url == pageUrl) {
                        val state = runCatching {
                            val value = JSONTokener(raw ?: "null").nextValue()
                            if (value is String && value.length <= 250_000) JSONObject(value) else null
                        }.getOrNull()
                        readyUrl = pageUrl.takeIf { state?.optBoolean("ready") == true }
                        val needsCaptcha = state?.optBoolean("captcha") == true
                        if (needsCaptcha && !captchaRequired) { captcha = ""; awaitingSchool = false }
                        captchaRequired = needsCaptcha
                        val data = state?.optString("image").orEmpty()
                        captchaImage = if (data.startsWith("data:image/png;base64,") && data.length <= 200_000) runCatching {
                            val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }.getOrNull() else null
                        schoolNotice = state?.optString("notice").orEmpty()
                        if (schoolNotice.isNotBlank()) awaitingSchool = false
                        if (state?.optBoolean("verification") == true) showVerification()
                    }
                }
                delay(500)
            }
        } finally { active = false }
    }
    LaunchedEffect(awaitingSchool) {
        if (awaitingSchool) {
            delay(20_000)
            awaitingSchool = false
            reportError("学校尚未确认登录。请打开学校验证页查看提示，再决定是否重试。")
        }
    }

    val canSubmit = browser != null && !loading && readyUrl == browser.url && !submitting && !awaitingSchool &&
        username.isNotBlank() && password.isNotEmpty() && (!captchaRequired || captcha.isNotBlank())
    fun submit() {
        if (!canSubmit) return
        val view = browser ?: return
        val pageUrl = view.url
        if (!WduLogin.isCasLogin(pageUrl) || readyUrl != pageUrl) return
        focus.clearFocus()
        submitting = true
        val arguments = JSONObject().put("username", username.trim()).put("password", password).put("captcha", captcha.trim())
        val script = WduNativeLoginScripts.SUBMIT.replace("__ARGUMENTS__", arguments.toString())
        view.evaluateJavascript(script) { value ->
            if (!attached || currentBrowser !== view) return@evaluateJavascript
            submitting = false
            if (value == "\"submitted\"") {
                awaitingSchool = true
                schoolNotice = ""
                submitted()
            } else if (view.url == pageUrl) {
                reportError("学校登录表单尚未就绪，账号未提交。请打开学校验证页继续。")
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("武汉东湖学院登录", style = MaterialTheme.typography.titleLarge)
            Text("使用学校统一身份账号和密码，完成后进入教务。", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(username, { username = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("学工号 / 学校账号") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
            OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), label = { Text("密码") },
                singleLine = true, visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showPassword) "隐藏密码" else "显示密码")
                } })
            if (captchaRequired) {
                Text("请填写学校验证码", style = MaterialTheme.typography.labelLarge)
                captchaImage?.let { Image(it.asImageBitmap(), contentDescription = "学校图形验证码",
                    modifier = Modifier.heightIn(min = 40.dp, max = 80.dp).fillMaxWidth()) }
                OutlinedTextField(captcha, { captcha = it }, modifier = Modifier.fillMaxWidth(), label = { Text("验证码") },
                    singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }))
                TextButton(onClick = {
                    browser?.takeIf { WduLogin.isCasLogin(it.url) }?.evaluateJavascript(WduNativeLoginScripts.REFRESH_CAPTCHA, null)
                    captcha = ""
                }) { Text("换一张验证码") }
            }
            if (schoolNotice.isNotBlank()) Text(schoolNotice, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { submit() }, enabled = canSubmit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (submitting || awaitingSchool) "等待学校确认…" else if (captchaRequired) "继续登录" else "登录")
            }
            if (loading || readyUrl == null) Text("正在加载学校登录参数…", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onSchoolVerification, modifier = Modifier.fillMaxWidth()) { Text("打开学校验证页") }
            Text("若学校要求短信或其他安全验证，请在学校验证页完成。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal object WduNativeLoginScripts {
    private const val GUARD = """
        var page=new URL(location.href);
        if(page.origin!=='https://cas.wdu.edu.cn'||page.username||page.password||page.pathname!=='/cas/login')return __BLOCKED__;
        var form=document.getElementById('fm1');
        if(!form||new URL(form.action,page.href).origin!==page.origin||!form.querySelector('[name="execution"]')||
            !form.querySelector('[name="_eventId"]')||!form.querySelector('[name="currentMenu"]'))return __BLOCKED__;
        function visible(n){if(!n||!n.getClientRects().length)return false;var s=getComputedStyle(n);return s.display!=='none'&&s.visibility!=='hidden';}
        function nodes(selector){var all=document.querySelectorAll(selector),out=[];for(var i=0;i<all.length;i++)if(visible(all[i]))out.push(all[i]);return out;}
        function passwordLoginButtons(passwords){
            var all=nodes('button.login-btn,form#fm1Input input[type="button"][name="button"]'),out=[];
            for(var i=0;i<all.length;i++){
                var button=all[i];
                if(button.tagName==='INPUT'){
                    var owner=button.form,action;
                    if(!owner||owner.id!=='fm1Input'||passwords.length!==1||passwords[0].form!==owner)continue;
                    try{action=new URL(owner.action,page.href);}catch(_){continue;}
                    if(String(owner.method||'').toLowerCase()!=='post'||action.origin!==page.origin||
                        action.pathname!=='/cas/login'||action.username||action.password||
                        !/^(登录|LOGIN)${'$'}/i.test(String(button.value||'').replace(/^\s+|\s+${'$'}/g,'')))continue;
                }
                out.push(button);
            }
            return out;
        }
    """
    val PROBE = "(function(){" + GUARD.replace("__BLOCKED__", "JSON.stringify({ready:false})") + """
        var passwords=nodes('input[type="password"]'),buttons=passwordLoginButtons(passwords),dialogs=nodes('.captcha-dialog-wrapper'),image='';
        var captcha=dialogs.length===1,notice='',verification=nodes('.mfa .el-dialog__wrapper').length>0;
        if(captcha){
            var images=dialogs[0].querySelectorAll('img');
            for(var i=0;i<images.length;i++){
                var img=images[i],url;try{url=new URL(img.src,page.href);}catch(_){continue;}
                if(!visible(img)||url.origin!==page.origin||url.pathname!=='/cas/captcha.jpg'||!img.complete||
                    !img.naturalWidth||img.naturalWidth>512||img.naturalHeight>256)continue;
                try{var canvas=document.createElement('canvas');canvas.width=img.naturalWidth;canvas.height=img.naturalHeight;
                    canvas.getContext('2d').drawImage(img,0,0);image=canvas.toDataURL('image/png');}catch(_){}
                break;
            }
        }
        var errors=nodes('.login-error,.el-message--error .el-message__content');
        if(errors.length)notice=String(errors[0].innerText||'').trim().slice(0,250);
        return JSON.stringify({ready:passwords.length===1&&buttons.length===1&&!buttons[0].disabled,captcha:captcha,image:image,notice:notice,verification:verification});
    })()
    """
    val SUBMIT = "(function(data){" + GUARD.replace("__BLOCKED__", "'blocked'") + """
        var passwords=nodes('input[type="password"]'),buttons=passwordLoginButtons(passwords);
        if(passwords.length!==1||buttons.length!==1||buttons[0].disabled)return 'unavailable';
        var password=passwords[0],root=password.closest('form,.el-form');
        if(!root)return 'unavailable';
        var inputs=root.querySelectorAll('input[type="text"],input:not([type])'),username=null;
        for(var i=0;i<inputs.length;i++)if(visible(inputs[i])){if(username)return 'ambiguous';username=inputs[i];}
        if(!username)return 'unavailable';
        function fill(input,value){var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;
            setter.call(input,value);input.dispatchEvent(new Event('input',{bubbles:true}));input.dispatchEvent(new Event('change',{bubbles:true}));}
        fill(username,data.username);fill(password,data.password);
        var dialogs=nodes('.captcha-dialog-wrapper'),button=buttons[0];
        if(dialogs.length){
            if(dialogs.length!==1)return 'ambiguous';
            var all=dialogs[0].querySelectorAll('input[type="text"],input:not([type])'),field=null;
            for(var c=0;c<all.length;c++)if(visible(all[c])){if(field)return 'ambiguous';field=all[c];}
            var candidates=dialogs[0].querySelectorAll('button'),confirm=null;
            for(var b=0;b<candidates.length;b++)if(visible(candidates[b])&&!candidates[b].disabled&&
                /^(登录|LOGIN)${'$'}/i.test(String(candidates[b].innerText||'').replace(/\s+/g,''))){if(confirm)return 'ambiguous';confirm=candidates[b];}
            if(!field||!confirm)return 'unavailable';fill(field,data.captcha);button=confirm;
        }
        // Vue propagates the official visible fields to fm1. Its original button handles
        // encryptEnabled, fail counters, execution, CAPTCHA and MFA without duplicated crypto.
        setTimeout(function(){if(location.href===page.href&&button.isConnected)button.click();},0);
        return 'submitted';
    })(__ARGUMENTS__)
    """
    val REFRESH_CAPTCHA = "(function(){" + GUARD.replace("__BLOCKED__", "'blocked'") + """
        var dialogs=nodes('.captcha-dialog-wrapper');if(dialogs.length!==1)return 'missing';
        var buttons=dialogs[0].querySelectorAll('button'),refresh=null;
        for(var i=0;i<buttons.length;i++)if(visible(buttons[i])&&/换一张|刷新|Refresh/i.test(String(buttons[i].innerText||''))){if(refresh)return 'ambiguous';refresh=buttons[i];}
        if(!refresh)return 'missing';refresh.click();return 'clicked';
    })()
    """
}
