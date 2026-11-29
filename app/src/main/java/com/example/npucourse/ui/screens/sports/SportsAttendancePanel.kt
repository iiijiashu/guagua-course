package com.example.npucourse.ui.screens.sports

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.npucourse.domain.sports.*
import java.util.Locale
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect

@Composable
fun SportsAttendancePanel(vm: SportsAttendanceViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val official = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refresh() }
    var feedback by remember { mutableStateOf<String?>(null) }
    fun openOfficial() {
        val intent = context.packageManager.getLaunchIntentForPackage("net.crigh.xbgysport")
        if (intent == null) feedback = "未安装西工大体育，请先安装官方 App"
        else try { official.launch(intent) } catch (_: android.content.ActivityNotFoundException) {
            feedback = "无法打开西工大体育"
        }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("体育考勤", style = MaterialTheme.typography.titleMedium)
        val occurrence = state.occurrence ?: return@Column
        Text("${occurrence.course.name} · ${state.date} · 第 ${occurrence.startSection}–${occurrence.endSection} 节")
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.message?.let { Text(it) }
        if (state.loginRequired) {
            SportsLoginForm(state.busy, vm::login)
        } else {
            if (state.terms.size > 1) {
                Text("选择体育学期")
                state.terms.forEach { term ->
                    TextButton(onClick = { vm.selectTerm(term) }, enabled = !state.busy) { Text(term.name) }
                }
            }
            if (state.courses.size > 1 || (state.courses.isNotEmpty() && state.course == null)) {
                Text("选择本次体育课")
                state.courses.forEach { course ->
                    TextButton(onClick = { vm.selectCourse(course) }, enabled = !state.busy) {
                        Text("${course.name} · ${course.teacher} · 班次 ${course.planId}")
                    }
                }
            }
            state.course?.let { Text("当前班次：${it.name} · ${it.teacher} · ${it.planId}") }
            state.settings?.let { settings ->
                listOf("签到" to settings.signType, "签退" to settings.signOutType).forEach { (action, mode) ->
                    if (mode in setOf("拍照", "扫码", "二维码")) Text("$action 需要$mode，请打开官方 App")
                }
                if (state.positions.isEmpty()) Text("本次课程暂无考勤点")
                else DistancePanel(vm, settings, state.positions, lifecycle)
            }
            state.records?.let { records ->
                Text(if (records.isEmpty()) "暂无考勤记录" else "我的考勤记录")
                records.forEach { Text(listOf(it.time, it.status).filter(String::isNotBlank).joinToString(" · ")) }
            }
        }
        Button(onClick = ::openOfficial) { Text("打开西工大体育签到 / 签退") }
        Text("拍照、扫码也在官方 App 完成。")
        feedback?.let { Text(it) }
        TextButton(onClick = vm::refresh, enabled = !state.busy) { Text("刷新考勤") }
        if (!state.loginRequired && !state.busy) {
            TextButton(onClick = vm::switchSportsAccount) { Text("切换体育账号") }
        }
    }
}

@Composable
private fun SportsLoginForm(busy: Boolean, login: (String, String, String, String) -> Unit) {
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var province by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    OutlinedTextField(user, { user = it }, label = { Text("体育账号") }, singleLine = true)
    OutlinedTextField(password, { password = it }, label = { Text("体育密码") },
        visualTransformation = PasswordVisualTransformation(), singleLine = true)
    OutlinedTextField(province, { province = it }, label = { Text("省份代码（按学校要求）") }, singleLine = true)
    OutlinedTextField(code, { code = it }, label = { Text("验证码（如有）") }, singleLine = true)
    Button(onClick = { login(user.trim(), password, province.trim(), code.trim()); password = "" },
        enabled = !busy && user.isNotBlank() && password.isNotEmpty()) { Text("登录并保存本机体育会话") }
}

@Composable
private fun DistancePanel(vm: SportsAttendanceViewModel, settings: SportsSettings,
                          positions: List<AttendancePosition>, lifecycle: Lifecycle) {
    val context = LocalContext.current
    var requested by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var fix by remember { mutableStateOf<AttendanceFix?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        requested = it[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (!requested) message = "需要精确定位才能显示实时距离"
    }
    LaunchedEffect(vm, lifecycle, requested) {
        if (requested) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                vm.location.fixes().catch { message = it.message ?: "无法定位" }.collect {
                    fix = it
                    message = if (it == null) "等待新鲜的 GPS 定位" else null
                }
            } finally { fix = null }
        }
    }
    if (!requested) {
        TextButton(onClick = {
            message = null
            if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
                requested = true
            else request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }) { Text("查看实时距离") }
    }
    val current = fix
    if (requested && current == null && message == null) Text("正在等待 GPS 定位…")
    if (current != null) {
        val nearest = positions.minBy { AttendanceGeo.distanceMeters(current.point, it.point) }
        val distance = AttendanceGeo.distanceMeters(current.point, nearest.point)
        val inside = AttendanceGeo.withinRadius(distance, settings.radiusMeters)
        Text(String.format(Locale.CHINA, "距最近考勤点 %.1f 米 · 范围 %.1f 米 · %s", distance,
            settings.radiusMeters, if (inside) "范围内" else "范围外"))
        val (label, color) = when (AttendanceGeo.accuracyLevel(current.accuracyMeters)) {
            1 -> "精准" to Color(0xff207247)
            0 -> "中等" to Color(0xff936700)
            else -> "较差" to MaterialTheme.colorScheme.error
        }
        Text(String.format(Locale.CHINA, "● %s · 精度约 ±%.1f 米", label, current.accuracyMeters), color = color)
    }
    message?.let { Text(it) }
}
