package com.example.npucourse.ui.screens.campus

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import kotlinx.coroutines.delay

@Composable
internal fun CampusConnectionActions(
    entry: String,
    loading: Boolean,
    failed: Boolean,
    onReload: (String) -> Unit,
    enabled: Boolean = true,
    alwaysShow: Boolean = false,
) {
    val context = LocalContext.current
    val environment by CampusNetwork.environment.collectAsState()
    var slow by remember(loading, entry) { mutableStateOf(false) }
    var selected by remember(environment, entry) { mutableStateOf(CampusNetwork.routes.resolve(entry)) }
    LaunchedEffect(loading, entry) {
        if (loading) {
            delay(CampusNetworkAdvisor.SLOW_MILLIS)
            slow = true
        }
    }
    if (!alwaysShow && !slow && !failed && !(loading && environment.vpn)) return
    val wrapped = NwpuWebVpnRouter.isWrapped(selected)
    val alternative = if (wrapped) NwpuWebVpnRouter.toDirect(entry) else NwpuWebVpnRouter.toWebVpn(entry)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        if (slow || (loading && environment.vpn) || (failed && environment.vpn)) {
            Text(CampusNetworkAdvisor.waiting(environment, failed), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (alternative != null) TextButton(enabled = enabled, onClick = {
                CampusNetwork.routes.prefer(entry, if (wrapped) CampusRoute.Direct else CampusRoute.WebVpn)
                selected = alternative
                onReload(alternative)
            }) { Text(if (wrapped) "切回校园网直连" else "改走学校 WebVPN") }
            if (slow || failed || environment.vpn) TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                    .recoverCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            }) { Text("VPN / 网络设置") }
        }
    }
}

internal fun campusVerificationHint(url: String?): String =
    if (NwpuWebVpnRouter.host(url) == NwpuWebVpnRouter.GATEWAY || NwpuWebVpnRouter.isWrapped(url))
        "请先登录学校 WebVPN，再返回本服务。"
    else "请在学校页面继续认证。若出现二次验证，请按页面提示完成。"
