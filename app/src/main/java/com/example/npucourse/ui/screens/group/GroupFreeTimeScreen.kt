package com.example.npucourse.ui.screens.group

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.npucourse.BuildConfig
import com.example.npucourse.data.group.GroupApi
import com.example.npucourse.data.group.GroupApiException
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.group.*
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class GroupFreeTimeViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository,
    private val courseOverrideRepository: CourseOverrideRepository,
    context: Context
) : ViewModel() {
    private val api = GroupApi(context,BuildConfig.GROUP_SERVICE_URL)
    val available = api.available
    var groups by mutableStateOf<List<GroupMembership>>(emptyList()); private set
    var selectedGroupId by mutableStateOf<String?>(null); private set
    var snapshot by mutableStateOf<GroupSnapshot?>(null); private set
    var invite by mutableStateOf<GroupInvite?>(null); private set
    var inviteGroupId by mutableStateOf<String?>(null); private set
    var loading by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    val selectedMembership: GroupMembership? get() = groups.firstOrNull { it.groupId == selectedGroupId }

    private fun run(action: suspend () -> Unit) {
        if (loading || !available) return
        loading = true
        message = null
        // Never leave an old roster marked available after a failed refresh or revocation.
        snapshot = null
        viewModelScope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                message = when ((error as? GroupApiException)?.code) {
                    "NOT_FOUND" -> "已无权访问该群组，请刷新群组列表"
                    "UNAUTHORIZED" -> "本机群组凭据已失效，请联系组主移除旧成员"
                    "INVALID_INVITE" -> "邀请码无效或已过期"
                    "REVISION_CONFLICT" -> "时段已更新，请再次同步"
                    "GROUP_FULL" -> "群组人数已满"
                    "CAPACITY_REACHED" -> "服务暂时已满，请稍后重试"
                    "GROUP_GONE" -> "该群组已解散"
                    "GROUP_LIMIT" -> "加入的群组已达上限"
                    "RATE_LIMITED" -> "操作过于频繁，请稍后重试"
                    "FORBIDDEN" -> "此操作仅组主可用"
                    else -> if (error is IllegalArgumentException) error.message?.take(80) ?: "课表暂时无法共享" else "同步失败，请检查网络后重试"
                }
            } finally { loading = false }
        }
    }
    private suspend fun reload(preferred: String? = selectedGroupId) {
        groups = api.groups()
        selectedGroupId = preferred?.takeIf { id -> groups.any { it.groupId==id } } ?: groups.firstOrNull()?.groupId
        val membership=selectedMembership ?: return
        val initial=api.snapshot(membership.groupId)
        val mine=initial.members.first { it.memberId==membership.memberId }
        val semester=semesterRepository.getCurrentSemesterSync()
            ?: throw IllegalArgumentException("请先设置当前学期，再同步忙碌时段")
        val upload=GroupAvailability.upload(semester,courseRepository.getCoursesBySemesterSync(semester.id),courseOverrideRepository.getOverridesBySemesterSync(semester.id),System.currentTimeMillis())
        api.upload(membership.groupId,mine.revision,upload)
        snapshot=api.snapshot(membership.groupId)
        message="已同步当前学期忙碌时段"
    }
    internal suspend fun localWeek(name: String): Pair<Semester, LocalWeekAvailability> = withContext(Dispatchers.IO) {
        val semester = requireNotNull(semesterRepository.getCurrentSemesterSync()) { "请先设置当前学期" }
        val courses = courseRepository.getCoursesBySemesterSync(semester.id)
        require(courses.isNotEmpty()) { "请先导入课表，再分享忙闲口令" }
        val overrides = courseOverrideRepository.getOverridesBySemesterSync(semester.id)
        val monday = mondayOf(LocalDate.now(GroupAvailability.zone))
        require((0..6).any { CourseOccurrenceResolver.weekFor(semester, monday.plusDays(it.toLong()), GroupAvailability.zone) != null }) {
            "当前学期不覆盖本周，请检查学期日期"
        }
        val busy = (0..6).flatMap { day ->
            val date = monday.plusDays(day.toLong())
            if (CourseOccurrenceResolver.weekFor(semester, date, GroupAvailability.zone) == null) {
                return@flatMap listOf(LocalBusyTime(day, 0, 1440))
            }
            val result = CourseOccurrenceResolver.forDate(semester, courses, overrides, date, GroupAvailability.zone)
            require(result.issues.isEmpty()) { "课表存在无效调课或节次，请先修正" }
            result.occurrences.map { occurrence ->
                val span = requireNotNull(occurrence.timeRange(semester, date)) { "课程时间无效" }
                LocalBusyTime(day, span.startMinutes, span.endMinutes)
            }
        }
        semester to LocalFreeTimeCodec.week(monday, name, busy)
    }
    fun refresh() = run { reload() }
    fun select(groupId: String) = run { invite=null;reload(groupId) }
    fun create(name: String) = run {
        require(name.trim().length in 1..40) { "请输入 1–40 字昵称" }
        val created=api.create(name.trim());invite=created.second;inviteGroupId=created.first;reload(created.first)
    }
    fun join(code: String,name: String) = run {
        require(name.trim().length in 1..40) { "请输入 1–40 字昵称" }
        require(code.trim().matches(Regex("[A-Za-z0-9_-]{43}"))) { "请粘贴完整邀请码" }
        invite=null;reload(api.join(code.trim(),name.trim()))
    }
    fun rotate() = run { val group=selectedGroupId ?: return@run;invite=api.rotate(group);inviteGroupId=group;reload(group) }
    fun remove(memberId: String) = run { val group=selectedGroupId ?: return@run;api.remove(group,memberId);invite=null;reload(group) }
    fun leaveOrDissolve() = run {
        val membership=selectedMembership ?: return@run
        if(membership.role=="owner") api.dissolve(membership.groupId) else api.leave(membership.groupId)
        invite=null;selectedGroupId=null;reload(null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupFreeTimeScreen(viewModel: GroupFreeTimeViewModel, onBack: () -> Unit, onOpenRooms: () -> Unit = {}) {
    var name by remember { mutableStateOf("同学") }
    var showJoinForm by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var confirm by remember { mutableStateOf<Pair<String,()->Unit>?>(null) }
    val clipboard=LocalClipboardManager.current
    val lifecycleOwner=LocalLifecycleOwner.current
    LaunchedEffect(viewModel) { viewModel.refresh();while(true) { delay(60000);now=System.currentTimeMillis() } }
    DisposableEffect(lifecycleOwner,viewModel) {
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_RESUME) { now=System.currentTimeMillis();viewModel.refresh() } }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val format=remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(GroupAvailability.zone) }
    fun time(value: Long) = format.format(Instant.ofEpochMilli(value))
    Scaffold(topBar={ TopAppBar(title={Text("共同空闲")},navigationIcon={IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}}) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item { LocalFreeTimePanel(viewModel, onOpenRooms) }
            item { Text("仅共享课表忙闲和昵称，学校登录信息留在本机。",style=MaterialTheme.typography.bodySmall) }
            if(!viewModel.available) {
                item { Text("群组服务暂未开放，请稍后更新应用。") }
            } else {
                item {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if (viewModel.groups.isNotEmpty()) TextButton(onClick={showJoinForm=!showJoinForm}) { Text(if(showJoinForm) "收起" else "加入或创建群组") }
                        if (viewModel.groups.isEmpty() || showJoinForm) {
                        OutlinedTextField(name,{name=it.take(40)},label={Text("昵称")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(code,{code=it.take(64)},label={Text("邀请码")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={viewModel.create(name)},enabled=!viewModel.loading&&name.isNotBlank()){Text("创建群组")}
                            OutlinedButton(onClick={viewModel.join(code,name)},enabled=!viewModel.loading&&name.isNotBlank()&&code.isNotBlank()){Text("加入群组")}
                        }
                        Text("加入后同步忙闲时段，本机身份自动保存。",style=MaterialTheme.typography.bodySmall)
                        }
                        if (viewModel.groups.isNotEmpty()) OutlinedButton(onClick={viewModel.refresh()},enabled=!viewModel.loading){Text("同步")}
                        if(viewModel.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        viewModel.message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                    }
                }
                items(viewModel.groups,key={it.groupId}) { group ->
                    FilterChip(selected=group.groupId==viewModel.selectedGroupId,onClick={viewModel.select(group.groupId)},enabled=!viewModel.loading,label={Text("${group.ownerDisplayName} 的群组 · ${if(group.role=="owner") "我是组主" else "组员"}")})
                }
                val selected=viewModel.selectedMembership
                if(selected!=null) {
                    item {
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            if(selected.role=="owner") OutlinedButton(onClick={viewModel.rotate()},enabled=!viewModel.loading){Text("重置邀请码")}
                            viewModel.invite?.takeIf { viewModel.inviteGroupId==selected.groupId }?.let { invite ->
                                Text("邀请码有效至 ${time(invite.inviteExpiresAt)}",style=MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick={clipboard.setText(AnnotatedString(invite.inviteCode))}){Text("复制邀请码")}
                            }
                            TextButton(onClick={confirm=(if(selected.role=="owner") "解散后，所有成员将退出这个群组。" else "退出后，将停止共享并无法查看这个群组。") to {viewModel.leaveOrDissolve()}},enabled=!viewModel.loading){Text(if(selected.role=="owner") "解散群组" else "退出群组")}
                        }
                    }
                }
                val snapshot=viewModel.snapshot
                if(snapshot!=null) {
                    item { Text("组员 ${snapshot.members.size} 人 · 24 小时未同步视为未知",style=MaterialTheme.typography.titleSmall) }
                    items(snapshot.members,key={it.memberId}) { member ->
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(member.displayName+if(member.role=="owner") " · 组主" else "")
                                Text(member.updatedAt?.let { "更新 ${time(it)}" } ?: "尚未同步",style=MaterialTheme.typography.bodySmall)
                                if(selected?.role=="owner"&&member.memberId!=selected.memberId) TextButton(onClick={confirm="移除 ${member.displayName}？当前邀请码也会失效。" to {viewModel.remove(member.memberId)}},enabled=!viewModel.loading){Text("移除")}
                            }
                        }
                    }
                    item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick={page--},enabled=page>0){Text("前 7 天")}
                        OutlinedButton(onClick={page++},enabled=page<51){Text("后 7 天")}
                    } }
                    val today=Instant.ofEpochMilli(now).atZone(GroupAvailability.zone).toLocalDate().plusDays(page*7L)
                    for(day in 0..6) {
                        val date=today.plusDays(day.toLong())
                        val start=date.atTime(8,0).atZone(GroupAvailability.zone).toInstant().toEpochMilli()
                        val end=date.atTime(22,0).atZone(GroupAvailability.zone).toInstant().toEpochMilli()
                        val free=GroupAvailability.commonFree(snapshot.members,start,end,now)
                        item {
                            Text("$date · 08:00–22:00",style=MaterialTheme.typography.titleSmall)
                            Text(when {
                                free==null -> "成员数据过期、尚未同步或不覆盖此日，无法判断"
                                free.isEmpty() -> "此范围内没有共同课表空闲"
                                else -> free.joinToString("\n") { "${time(it.start)}–${time(it.end)}" }
                            },style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    confirm?.let { (text,action) -> AlertDialog(onDismissRequest={confirm=null},title={Text("确认操作")},text={Text(text)},confirmButton={TextButton(onClick={confirm=null;action()}){Text("确认")}},dismissButton={TextButton(onClick={confirm=null}){Text("取消")}}) }
}
