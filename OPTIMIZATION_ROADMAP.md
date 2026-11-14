# 瓜瓜课程表 优化清单 (v3.3.1+)

当前优先级根据 [2026-11-03 审计](docs/audit-20261103.md) 和后续源码复核确定。下方 P1–P3 的设计草案保留作候选项。

2026-11-06 本轮已打入 C11 签名 Release：网费验证、退出余额、WebView 重建与读取、原生短信窄屏与系统边界、同行人和预约表达、东湖接口适配。最终模拟器回归通过；C11 真机复验因 ADB 断开待完成，东湖 App 完整预览受门户必要脚本 403 阻塞。具体通过项、跳过项与产物身份见 [最终验收记录](docs/campus-complete-release-20261106.md)。

---

## 本轮审计修复

| 事项 | 当前范围 | 验收边界 |
|---|---|---|
| 校园网页文件选择 | 主 Activity 接入系统文档选择器，验证结果授权并向发起页面回传 | 页面可选择文件，取消后可再次打开。具体门户上传需在可用的学校会话中验证。 |
| 导入失败恢复 | 西工大教务失败提示提供重开登录和改用文件导入 | 在断网或登录失败时可直接打开文件导入面板。 |
| 自动化门禁 | PR 和推送运行 Android 单测、Lint、Debug APK 与设备测试 APK 构建、Web 脚本测试、服务端测试 | GitHub 首次运行通过后，由仓库维护者将两个检查设为合并所需。 |
| 组队服务限流 | 信任入口追加的最后一个有效地址，分离限流桶，仅为已验证的凭据创建计数 | 回环 HTTP 回归覆盖伪造前缀和伪造凭据耗尽。线上验收与部署单独处理。 |
| 调试产物与说明 | 根目录调试捕获退出 Git 索引，保留本地文件。README 补齐共同空闲与验证命令 | 用 `git ls-files` 核对索引，原有提交历史保留。 |

2026-11-04 本地验收使用 3.3.1 Debug（`com.example.npucourse.debug`，versionCode 8）与 Android API 36 模拟器。合成上传页面连续两次收到取消事件，第三次选择本地文本文件后读到预期内容。断网时从西工大在线导入错误提示进入文件导入面板。Android 单测 370 项通过、8 项跳过，Lint 0 错误，Web 脚本 35 项、组队服务 33 项通过。GitHub Actions 工作流已通过 actionlint，托管执行和校方链路待独立验收。

后续已修复校园网页受保护下载，并完成本机签名 Release 的安装、启动、文件选择与合成下载验证。原发行证书升级兼容性及学校账号链路的状态见 [Release 验收记录](docs/release-acceptance-20261104.md)。

校园登录、考试和预约的客户端行为已结合 DSH 历史请求重新核对。接口字段、失败分支及本轮 Debug 验收见 [校园服务接口复核与验收](docs/campus-service-contracts-20261104.md)。

后续已接通登录后的应用级渠道核验。状态页、签名包验收和复核发现见 [校园渠道刷新 Release 验收](docs/campus-channel-refresh-release-20261104.md)。

## 开源项目对照

星标为 2026-11-04 查询的 GitHub 元数据。对照范围为公开源码和官方说明。

| 项目 | 对瓜瓜课程表的取舍 | 依据 |
|---|---|---|
| 拾光课程表 · 1,034 星 | 将签名构建与发布分开，并绑定产物的构建记录。学校适配继续沿用本项目的目录和解析器，先补关键页面样本。 | [签名构建](https://github.com/ShiGuangSchedule/shiguangschedule/blob/feabb68f75c4058319b449287980b5f645eb8d61/.github/workflows/ci-build.yml#L126-L143) · [发布流程](https://github.com/ShiGuangSchedule/shiguangschedule/blob/feabb68f75c4058319b449287980b5f645eb8d61/.github/workflows/release.yml#L1-L18) · [学校适配目录](https://github.com/ShiGuangSchedule/shiguangschedule/blob/feabb68f75c4058319b449287980b5f645eb8d61/shared/src/commonMain/kotlin/com/xingheyuzhuan/shiguangschedule/data/repository/SchoolRepository.kt#L56-L115) |
| HFUT-Schedule · 171 星 | 按服务收敛登录入口与页面状态。先从预约和充值逐屏迁移，并分别验证会话恢复。 | [CAS 仓库](https://github.com/Chiu-xaH/HFUT-Schedule/blob/107a9155504968b8ec7de3e109b6201a792ce607/app/src/main/java/com/hfut/schedule/logic/network/repo/CasLoginRepository.kt#L23-L61) · [页面状态](https://github.com/Chiu-xaH/HFUT-Schedule/blob/107a9155504968b8ec7de3e109b6201a792ce607/common-logic/src/main/java/com/xah/common/logic/state/NetworkUiState.kt#L3-L8) |
| Sleepy · 85 星 | 先把 Android 和导入脚本回归放进 PR 门禁，后续补 Room schema 漂移检查。 | [CI 源码](https://github.com/lingion/sleepy/blob/58614c442d09de192f616547095b5f2024015e8e/.github/workflows/ci.yml#L71-L141) |
| WakeUp 课程表 · 现行产品文档 | 沿用导入预览与回到本周，优先缩短从教务失败切到文件导入的路径。 | [导入方式](https://www.wakeup.fun/doc/import_schedule.html) · [课表操作](https://www.wakeup.fun/doc/main_interface.html) |

## 后续验收顺序

1. 用有效学校会话验证真实上传、受保护下载，以及预约和充值页面的可见失败与恢复。赣南教务按 [已有课表读取记录](docs/gmu-selection-fix-20260917.md) 和 [首次登录记录](docs/gmu-account-bridge-20260917.md) 核对具体入口后复验。
2. 使用原发行证书签名后，验证旧版覆盖安装和数据保留。
3. 按服务验证登录态与退出边界。WebViewClient 实例与 Cookie 存储隔离分别验收。为组队服务补请求标识和耗时，保留致命异常退出并由运行平台重启的机制。

---

## 🟠 P1 优先级 - 核心流程优化（实施周期 2-4周）

### 导入优化 (6项)

#### 1.1 智能学期检测 ⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/domain/importer/CourseImportPlanner.kt`
**当前**: 需要用户手动选择学期
**优化**: 分析导入文件内容自动推荐学期

```kotlin
// 新增方法
object CourseImportAnalyzer {
    fun detectSemester(courses: List<Course>, existingSemesters: List<Semester>): Semester? {
        // 1. 分析课程日期范围
        val courseWeeks = courses.map { it.weeks }.flatten()
        val dateRange = courseWeeks.mapNotNull { inferDateFromWeek(it) }
        
        // 2. 匹配现有学期
        return existingSemesters.firstOrNull { semester ->
            val semesterRange = semester.startDate..semester.endDate
            dateRange.all { it in semesterRange }
        }
    }
    
    private fun inferDateFromWeek(week: Int): LocalDate? {
        // 从课程周次反推可能的学期
        // 需要结合导入记录的历史学期
        return null
    }
}
```

**验收标准**:
- [ ] 正确识别 50+ 所学校的格式并推断学期
- [ ] 如无法确定，提示用户而非随意选择
- [ ] 用户可以手动覆盖推荐

---

#### 1.2 增量导入模式 ⭐⭐
**位置**: `CourseImportPlanner.kt` + UI 层
**当前**: 仅支持"整表替换"（本轮新增、移除、修改统一应用）
**优化**: 提供"合并导入"选项，新课程追加而非替换

```kotlin
enum class ImportMode {
    REPLACE_ALL,        // 现状：整表替换
    MERGE,              // 新增：合并模式
    UPDATE_ONLY         // 仅更新现有课程
}

data class CourseImportDiff {
    // ... 现有字段
    val importMode: ImportMode = ImportMode.REPLACE_ALL
}
```

**UI 改动**:
- 预览页面显示导入模式选择
- "合并导入" 模式下不显示"移除课程"
- 历史记录区分 replace/merge 操作

**测试用例**:
- [ ] 已有 10 门课，导入 5 门 → 合并后共 15 门
- [ ] 导入课程与现有课程冲突 → 提示冲突决议

---

#### 1.3 导入模板库 ⭐⭐
**位置**: `app/src/main/res/` + 新增资源
**优化**: 应用内置常见学校的示例文件，用户可试用导入流程

**实施内容**:
```
app/src/main/res/raw/
├── sample-nwpu.xlsx          // 西工大示例
├── sample-lnu.xlsx           // 辽宁大学示例
├── sample-gmu.xlsx           // 赣南医科大学示例
└── sample-generic.csv        // 通用 CSV 示例

FileImportPanel.kt 改动：
- 新增 "查看示例课表" 按钮
- 点击后提示选择学校，导入相应示例
- 预览后可选"导入示例"或"选择真实文件"
```

**用户收益**: 降低首次使用门槛，减少"导入失败"反馈

---

#### 1.4 冲突决议 UI 优化 ⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/importer/`
**当前**: `CourseManualImportConflict` 只在文字列表中展示
**优化**: 可视化冲突对比，逐个决议

```kotlin
@Composable
fun ConflictResolutionScreen(conflicts: List<CourseManualImportConflict>) {
    LazyColumn {
        items(conflicts) { conflict ->
            ConflictCard(
                local = conflict.localCourse,
                incoming = conflict.incomingCourse,
                onKeepLocal = { /* 保留本地 */ },
                onUseRemote = { /* 使用导入版本 */ }
            )
        }
    }
}

@Composable
private fun ConflictCard(local: Course, incoming: Course?, onKeepLocal: () -> Unit, onUseRemote: () -> Unit) {
    Column {
        Text("冲突课程: ${local.name}")
        Row {
            // 左: 本地版本
            CourseComparisonView(local, "本地版本")
            // 右: 导入版本
            if (incoming != null) CourseComparisonView(incoming, "导入版本")
        }
        Row {
            Button(onClick = onKeepLocal) { Text("保留本地") }
            Button(onClick = onUseRemote) { Text("使用导入") }
        }
    }
}
```

**验收标准**:
- [ ] 显示课程名、教室、周次、颜色对比
- [ ] 支持批量决议（"保留所有本地"）
- [ ] 记录用户选择用于下次提示

---

#### 1.5 导入错误提示优化 ⭐
**位置**: `app/src/main/java/com/example/npucourse/domain/importer/` 异常处理
**当前**: 一般只提示"格式错误"或"未找到课表"
**优化**: 结构化错误码 + 用户友好消息

```kotlin
sealed class ImportError {
    data class InvalidFormat(
        val line: Int?, 
        val column: Int?, 
        val expected: String
    ) : ImportError()
    
    data class NoTableFound(
        val fileName: String,
        val hint: String = "未找到符合'课程'、'时间'等关键字的表格"
    ) : ImportError()
    
    data class EncodingError(val actual: String) : ImportError()
    
    data class UnsupportedSchool(val school: String) : ImportError()
}

// UI 层
fun importErrorToMessage(error: ImportError): String = when(error) {
    is ImportError.InvalidFormat -> {
        val pos = if (error.line != null) " (第 ${error.line} 行${error.column?.let { ", 第 $it 列" } ?: ""})" else ""
        "格式错误$pos：${error.expected}\n\n💡 建议：参考文件导入说明中的示例"
    }
    is ImportError.NoTableFound -> {
        "未找到课表。${error.hint}\n\n💡 建议：${error.fileName} 中应该有标明'课程''周次'等的表格"
    }
    // ...
}
```

**UI 改动**:
- 错误详情可展开查看技术细节
- 提供"我需要帮助"链接指向 FAQ
- 支持错误上报（匿名）

---

#### 1.6 Webhook 式后处理 Hook ⭐⭐
**位置**: `CourseImportPlanner.kt` 架构层
**优化**: 提供钩子让学校适配器对导入后的课程做后处理

```kotlin
interface PostImportProcessor {
    fun processAfterImport(courses: List<Course>, context: ImportContext): List<Course>
}

// 示例：某校要求课程名统一大小写
class NorthwesternUniversityProcessor : PostImportProcessor {
    override fun processAfterImport(courses: List<Course>, context: ImportContext): List<Course> {
        return courses.map { course ->
            course.copy(name = course.name.uppercase())
        }
    }
}

// 在导入规划器中调用
val processors = getProcessorsForSchool(schoolId)
val processed = processors.fold(reconciledCourses) { acc, processor ->
    processor.processAfterImport(acc, context)
}
```

**应用场景**:
- 某校要求课程名前缀（如 "2024H-" 代号）
- 特定学院的课程需要添加备注
- 自动分类或标签

---

### 通知与提醒优化 (4项)

#### 2.1 测试通知功能 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/settings/ReminderStatusCard.kt`
**当前**: 设置提醒后，用户无法立即验证
**优化**: 在通知设置页面添加"发送测试通知"按钮

```kotlin
@Composable
fun ReminderStatusCard(/* ... */, onTestNotification: () -> Unit) {
    Column {
        // 现有内容
        Text("已安排提醒: ${remindersCount} 个", style = MaterialTheme.typography.bodySmall)
        
        // 新增测试按钮
        Button(onClick = onTestNotification, enabled = !isTesting) {
            Text(if (isTesting) "发送中..." else "发送测试通知")
        }
        Text("可以验证通知声音、振动和权限配置是否正确", style = MaterialTheme.typography.bodySmall)
    }
}

// ViewModel 中
fun sendTestNotification(context: Context) {
    val builder = NotificationCompat.Builder(context, CHANNEL_REMINDER)
        .setContentTitle("瓜瓜课程表 - 测试通知")
        .setContentText("这是一条测试提醒，验证通知设置是否正确。")
        .setSmallIcon(R.drawable.ic_notification)
        .setSound(getReminderSound())
        .setVibrate(intArrayOf(0, 100, 0, 100)) // 如果启用振动
    
    NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, builder.build())
}
```

**验收标准**:
- [ ] 测试通知立即发送，不需要等待实际课程
- [ ] 使用用户当前设置的声音和振动
- [ ] 不计入"已安排提醒"数量

---

#### 2.2 vivo 品牌后台限制引导 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/settings/`
**问题**: 文档提到 vivo 首次测试时提醒迟到
**优化**: 品牌专属设置指导

```kotlin
// 新增品牌检测工具
object BrandSpecificGuides {
    fun getReminderOptimization(brand: String): ReminderOptimization? = when(brand.lowercase()) {
        "vivo" -> ReminderOptimization(
            requiredSettings = listOf(
                "允许后台运行" to "Settings > Battery > Background Power Management > 瓜瓜课程表 > 允许后台运行",
                "允许精确闹钟" to "Settings > Apps > 瓜瓜课程表 > Permissions > Set alarms exactly",
                "不启用省流量模式" to "Settings > Network & Internet > Data Saver"
            ),
            testMethod = "导入明天的测试课程，10分钟内应该收到提醒"
        )
        "xiaomi" -> ReminderOptimization(/* ... */)
        // ...
        else -> null
    }
}

// UI 显示
@Composable
fun BrandSpecificReminderGuide(brand: String) {
    val guide = BrandSpecificGuides.getReminderOptimization(brand)
    if (guide != null) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.warningContainer)) {
            Column(Modifier.padding(16.dp)) {
                Text("⚠️ ${brand} 系统通知优化", style = MaterialTheme.typography.titleSmall)
                guide.requiredSettings.forEach { (setting, path) ->
                    Text("• $setting\n  $path", style = MaterialTheme.typography.bodySmall)
                }
                Text("验证: ${guide.testMethod}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
```

**维护成本**: 需要定期更新品牌规则（每年 2-4 次）

---

#### 2.3 分课程通知权限设置 ⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/courseedit/`
**优化**: 支持为单个课程启用/禁用通知

```kotlin
data class Course(
    // ... 现有字段
    val notificationEnabled: Boolean = true,  // 新增字段
    val notificationMinutes: Int? = null       // 新增：覆盖全局设置（null = 使用全局）
)

// UI 改动：编辑课程时显示
@Composable
fun CourseEditForm(course: Course, onUpdate: (Course) -> Unit) {
    // ... 现有字段
    
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(course.notificationEnabled, { onUpdate(course.copy(notificationEnabled = it)) })
        Text("接收此课程的提醒")
    }
    
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("提前")
        TextField(
            value = course.notificationMinutes?.toString() ?: "(全局设置: ${globalMinutes}分钟)",
            onValueChange = { value ->
                val minutes = value.toIntOrNull()
                onUpdate(course.copy(notificationMinutes = minutes))
            },
            modifier = Modifier.width(60.dp)
        )
        Text("分钟提醒")
    }
}
```

**数据库迁移**:
```sql
ALTER TABLE courses ADD COLUMN notification_enabled BOOLEAN DEFAULT 1;
ALTER TABLE courses ADD COLUMN notification_minutes_override INTEGER;
```

**验收标准**:
- [ ] 关闭某课程提醒后，不再产生该课程的闹钟
- [ ] 支持个别课程延迟 5 分钟、某课程不提醒等自定义
- [ ] 新导入课程继承全局设置

---

#### 2.4 当前/下节课智能通知胶囊 UX 优化 ⭐
**位置**: `app/src/main/java/com/example/npucourse/notification/LiveCourseNotifier.kt`
**当前**: 胶囊显示简单的课程名和时间
**优化**: 增加位置/教师信息快捷操作

```kotlin
// 通知构建器改动
val notificationContent = when {
    minutesUntilStart < 5 -> {
        "即将上课: $courseName (${classroom})"
    }
    minutesUntilStart < 15 -> {
        "15分钟后: $courseName\n📍 $classroom"
    }
    else -> null
}

// 添加快速操作（Android 13+）
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    builder.addAction(
        Icon.createWithResource(context, R.drawable.ic_map),
        "导航",
        createNavigationIntent(classroom)
    )
}
```

**改进点**:
- [ ] 胶囊显示教室信息
- [ ] 长按胶囊弹出"导航"选项
- [ ] 如果有教师信息，显示"咨询教师"

---

### 课表视图优化 (2项)

#### 3.1 课程时间进度条 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/timetable/`
**优化**: 正在上课的课程卡片显示进度条

```kotlin
@Composable
fun CourseCard(
    course: Course,
    isCurrentlyTaking: Boolean,
    progress: Float? = null,  // 0f-1f 表示课程进度
    modifier: Modifier = Modifier
) {
    OutlinedCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row {
                Box(Modifier.width(3.dp).height(32.dp).background(course.colorHex.toColor()))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(course.name, style = MaterialTheme.typography.titleMedium)
                    Text(course.classroom, style = MaterialTheme.typography.bodySmall)
                }
            }
            
            // 进度条：仅在正在上课时显示
            if (isCurrentlyTaking && progress != null && progress > 0f) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = course.colorHex.toColor(),
                    trackColor = course.colorHex.toColor().copy(alpha = 0.2f)
                )
                Text(
                    "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}
```

**计算进度**:
```kotlin
fun calculateCourseProgress(now: LocalTime, startTime: LocalTime, endTime: LocalTime): Float? {
    return if (now in startTime..endTime) {
        val totalMinutes = (startTime.until(endTime, ChronoUnit.MINUTES)).toFloat()
        val elapsedMinutes = startTime.until(now, ChronoUnit.MINUTES).toFloat()
        (elapsedMinutes / totalMinutes).coerceIn(0f, 1f)
    } else {
        null
    }
}
```

**验收标准**:
- [ ] 仅在当前时间内课程显示进度
- [ ] 进度条长度精确反映 (当前时刻 - 开始) / (结束 - 开始)
- [ ] 不影响课表整体布局

---

#### 3.2 重叠课程优化布局 ⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/timetable/TimetableOverlapLayout.kt`
**当前**: 重叠课程上下排列（已有 `groupTimetableConflicts` 算法）
**优化**: 支持水平并排显示（仅在空间充足时）

```kotlin
data class TimetableConflictLayout(
    val mode: LayoutMode,  // VERTICAL or HORIZONTAL
    val columns: Int       // 如果 HORIZONTAL，需要多少列
)

enum class LayoutMode {
    VERTICAL,      // 上下堆叠
    HORIZONTAL     // 左右并排
}

// 布局决策逻辑
fun decideTimetableLayout(conflicts: List<TimetableConflictGroup>, availableWidth: Dp): TimetableConflictLayout {
    return when {
        availableWidth >= 400.dp && conflicts.any { it.indices.size > 2 } -> {
            // 大屏幕且有 3+ 个重叠课程：尝试水平显示
            TimetableConflictLayout(LayoutMode.HORIZONTAL, 3)
        }
        availableWidth >= 300.dp && conflicts.any { it.indices.size >= 2 } -> {
            // 中等屏幕且有 2 个重叠课程：水平显示两列
            TimetableConflictLayout(LayoutMode.HORIZONTAL, 2)
        }
        else -> {
            // 默认：上下堆叠
            TimetableConflictLayout(LayoutMode.VERTICAL, 1)
        }
    }
}

// UI 层调整课程卡片宽度
@Composable
fun OverlapCourseRow(courses: List<Course>, layout: TimetableConflictLayout) {
    Row(Modifier.fillMaxWidth()) {
        courses.forEach { course ->
            CourseCard(
                course = course,
                modifier = Modifier
                    .weight(1f / layout.columns)
                    .padding(2.dp)
            )
        }
    }
}
```

**验收标准**:
- [ ] 平板（≥400dp）上自动使用水平布局
- [ ] 手机（<300dp）保持上下堆叠
- [ ] 用户设置中可以强制某种布局

---

## 🟡 P2 优先级 - 使用体验增强（实施周期 3-6周）

### 周次管理优化 (4项)

#### 4.1 周次快速跳转菜单 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/timetable/SemesterSwitcher.kt`
**当前**: 单周或按钮翻页
**优化**: 周次热图选择器

```kotlin
@Composable
fun WeekCalendarPicker(
    totalWeeks: Int,
    selectedWeek: Int,
    weekCourseCount: Map<Int, Int>,  // 每周课程数
    onSelectWeek: (Int) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(7),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(totalWeeks) { week ->
            val courseCount = weekCourseCount[week + 1] ?: 0
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = when {
                            week + 1 == selectedWeek -> MaterialTheme.colorScheme.primary
                            courseCount > 0 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.3f + 0.4f * (courseCount / 10f))
                            else -> MaterialTheme.colorScheme.surface
                        },
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clickable { onSelectWeek(week + 1) },
                contentAlignment = Alignment.Center
            ) {
                Text("${week + 1}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
```

**功能特性**:
- [ ] 深色表示课程多的周次
- [ ] 浅色表示课程少的周次
- [ ] 灰色表示无课程周次
- [ ] 点击快速跳转
- [ ] 支持 "今天" 按钮回到当前周

---

#### 4.2 学期对比视图 ⭐⭐⭐
**位置**: 新增 `TimetableComparisonScreen`
**功能**: 并排显示两个学期的课表

```kotlin
@Composable
fun TimetableComparisonScreen(
    semester1: Semester,
    semester2: Semester,
    courses1: List<Course>,
    courses2: List<Course>
) {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            Text(semester1.name, style = MaterialTheme.typography.titleSmall)
            TimetableWeekView(semester1, courses1, week = 1)
        }
        Divider(Modifier.width(1.dp))
        Column(Modifier.weight(1f)) {
            Text(semester2.name, style = MaterialTheme.typography.titleSmall)
            TimetableWeekView(semester2, courses2, week = 1)
        }
    }
}
```

**用户场景**: 规划选课、对比教师安排变化

---

#### 4.3 学期自动归档建议 ⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/data/repository/SemesterRepository.kt`
**优化**: 检测过期学期，提示用户归档

```kotlin
class SemesterRepository(/* ... */) {
    
    fun observeArchiveablesSemesters(): Flow<List<Semester>> = 
        allSemesters.map { semesters ->
            val now = System.currentTimeMillis()
            semesters.filter { semester ->
                val endTime = semester.startMillis + (semester.totalWeeks * 7 * 24 * 60 * 60 * 1000L)
                now > endTime + 90_000_000  // 学期结束 + 90 天
            }
        }
    
    suspend fun archiveSemester(semesterId: Long) {
        val courses = courseRepository.getCoursesBySemester(semesterId).firstOrNull() ?: emptyList()
        val archive = SemesterArchive(
            originalSemesterId = semesterId,
            timestamp = System.currentTimeMillis(),
            courseSnapshot = courses
        )
        archiveDatabase.insertArchive(archive)
    }
}
```

**UI 改动**:
- 主屏幕底部显示"可归档学期"通知
- 长按学期时提供"归档"选项

---

#### 4.4 周视图（日程表）支持 ⭐⭐⭐
**位置**: 新增 `TimetableWeekView` 组件
**功能**: 显示整周日程（周一到周日竖向排列）

```kotlin
@Composable
fun TimetableWeekView(
    semester: Semester,
    courses: List<Course>,
    week: Int,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        // 顶栏：周次选择和日期显示
        WeekNavigationBar(week, semester, onPreviousWeek = {}, onNextWeek = {})
        
        // 日程表
        LazyColumn {
            items(7) { dayOfWeek ->
                DayScheduleCard(
                    dayOfWeek = dayOfWeek,
                    coursesForDay = getCoursesByDayOfWeek(courses, dayOfWeek),
                    semester = semester
                )
            }
        }
    }
}

@Composable
private fun DayScheduleCard(dayOfWeek: Int, coursesForDay: List<Course>, semester: Semester) {
    Card(Modifier.fillMaxWidth().padding(8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                getDayName(dayOfWeek),
                style = MaterialTheme.typography.titleMedium
            )
            coursesForDay.forEach { course ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(course.startTime, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(40.dp))
                    CourseCard(course, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
```

**优势**:
- 便于浏览本周完整日程
- 适合每日计划查看
- 与 Google Calendar 等工具心智一致

---

### 课程管理优化 (3项)

#### 5.1 课程撤销/恢复快捷操作 ⭐
**位置**: `app/src/main/java/com/example/npucourse/data/repository/CourseRepository.kt`
**功能**: 类似 Gmail 的"撤销发送"机制

```kotlin
interface UndoableAction {
    val id: String
    val description: String
    val timestamp: Long
    suspend fun undo()
    suspend fun redo()
}

sealed class CourseAction : UndoableAction {
    data class DeleteCourse(val courseId: Long, val course: Course) : CourseAction() {
        override val description = "删除课程: ${course.name}"
        override suspend fun undo() { /* 恢复 */ }
        override suspend fun redo() { /* 删除 */ }
    }
    
    data class UpdateCourse(val oldCourse: Course, val newCourse: Course) : CourseAction() {
        override val description = "编辑课程: ${newCourse.name}"
        // ...
    }
}

class CourseRepository(/* ... */) {
    private val undoStack = Stack<CourseAction>()
    private val redoStack = Stack<CourseAction>()
    
    suspend fun deleteCourse(courseId: Long) {
        val course = getCourse(courseId) ?: return
        deleteCourseInternal(courseId)
        undoStack.push(CourseAction.DeleteCourse(courseId, course))
        redoStack.clear()
    }
    
    suspend fun undo(): CourseAction? {
        val action = undoStack.pop() ?: return null
        action.undo()
        redoStack.push(action)
        return action
    }
}
```

**UI 改动**:
```kotlin
// 底部撤销按钮条
@Composable
fun UndoSnackbar(lastAction: CourseAction?, onUndo: () -> Unit, onRedo: () -> Unit) {
    if (lastAction != null) {
        Snackbar(
            action = {
                TextButton(onClick = onUndo) { Text("撤销") }
            }
        ) {
            Text("${lastAction.description}，可在 5 秒内撤销")
        }
    }
}
```

**限制**:
- 仅保存最近 20 个操作
- 5 秒后自动确认

---

#### 5.2 课程批量编辑 ⭐⭐
**位置**: 新增 `BulkCourseEditScreen`
**功能**: 同时修改多门课程的颜色、分类等

```kotlin
@Composable
fun BulkCourseEditDialog(
    selectedCourses: List<Course>,
    onApply: (Map<Long, CourseUpdate>) -> Unit,
    onCancel: () -> Unit
) {
    val colorPicker by remember { mutableStateOf<String?>(null) }
    val tagToAdd by remember { mutableStateOf<String?>(null) }
    
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("批量编辑 ${selectedCourses.size} 门课程") },
        text = {
            Column {
                // 颜色选择
                Text("修改颜色为:", style = MaterialTheme.typography.titleSmall)
                ColorPaletteGrid(selectedColor = colorPicker, onSelectColor = { colorPicker = it })
                
                // 标签
                Text("添加标签:", style = MaterialTheme.typography.titleSmall)
                TagInputField(value = tagToAdd, onValueChange = { tagToAdd = it })
            }
        },
        confirmButton = {
            Button(onClick = {
                val updates = selectedCourses.associate { course ->
                    course.id to CourseUpdate(
                        colorHex = colorPicker ?: course.colorHex,
                        tags = (course.tags + (tagToAdd ?: "")).filter { it.isNotBlank() }
                    )
                }
                onApply(updates)
            }) { Text("应用") }
        }
    )
}
```

**支持操作**:
- [ ] 批量修改颜色
- [ ] 批量添加标签（分类）
- [ ] 批量删除

---

#### 5.3 课程标签分类系统 ⭐⭐
**位置**: 数据模型和 UI
**功能**: 为课程添加标签（如 "必修"、"选修"、"线上"）

```kotlin
data class Course(
    // ... 现有字段
    val tags: Set<String> = emptySet()  // 新增：标签集合
)

// 预定义标签（可扩展）
object PredefinedTags {
    const val REQUIRED = "必修"
    const val ELECTIVE = "选修"
    const val ONLINE = "线上"
    const val EXAM = "有考试"
    const val NO_EXAM = "无考试"
    const val IMPORTANT = "重要"
    const val CUSTOM = "custom:"  // 前缀用于自定义标签
}

// UI 过滤
@Composable
fun TimetableWithTagFilter(courses: List<Course>) {
    var selectedTags by remember { mutableStateOf(setOf<String>()) }
    
    val filteredCourses = if (selectedTags.isEmpty()) {
        courses
    } else {
        courses.filter { it.tags.intersect(selectedTags).isNotEmpty() }
    }
    
    Column {
        // 标签过滤条
        TagFilterBar(
            availableTags = courses.flatMap { it.tags }.toSet(),
            selectedTags = selectedTags,
            onToggleTag = { tag ->
                selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
            }
        )
        
        // 课表显示
        TimetableView(filteredCourses)
    }
}
```

**迁移策略**:
- 已有课程 tags 为空集
- 用户可手动添加或导入时自动分配

---

### 校园工具优化 (2项)

#### 6.1 空教室查询结果可视化地图 ⭐⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/classroom/`
**功能**: 如果有教学楼平面图，显示空教室分布

```kotlin
@Composable
fun ClassroomMapView(
    results: List<ClassroomResult>,
    selectedFloor: Int,
    onSelectClassroom: (ClassroomResult) -> Unit
) {
    // 需要学校提供教学楼平面图 SVG/图片
    val floorplanImage = remember { loadFloorplan(selectedFloor) }
    
    Box {
        if (floorplanImage != null) {
            Image(floorplanImage, contentDescription = null, modifier = Modifier.fillMaxSize())
            
            // 叠加空教室热点
            results
                .filter { it.floor == selectedFloor }
                .forEach { classroom ->
                    Button(
                        onClick = { onSelectClassroom(classroom) },
                        modifier = Modifier
                            .offset(
                                x = (classroom.mapX ?: 0f).dp,
                                y = (classroom.mapY ?: 0f).dp
                            )
                            .size(40.dp)
                            .background(
                                color = if (classroom.isEmpty) Color.Green else Color.Red,
                                shape = RoundedCornerShape(50)
                            ),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent)
                    ) {
                        Text(classroom.name, style = MaterialTheme.typography.labelSmall)
                    }
                }
        } else {
            // Fallback: 列表视图
            ClassroomListView(results)
        }
    }
}
```

**实施难点**:
- 需要学校提供教学楼平面图及教室坐标
- 坐标需要规范化（0-1 相对位置）

---

#### 6.2 电费/网费支付快捷入口 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/campuslife/`
**功能**: 在低电费提醒中添加"立即充值"按钮

```kotlin
@Composable
fun LowElectricityAlert(balance: CampusBalance, threshold: BigDecimal) {
    if (balance.value < threshold) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("⚠️ 电费余额不足", style = MaterialTheme.typography.titleSmall)
                    Text("当前: ${balance.amount} ${balance.unit.label}", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { openPaymentApp() }) {
                    Text("充值")
                }
            }
        }
    }
}

private fun openPaymentApp() {
    // 调起支付宝/学校自助充值平台
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("alipay://payment?..."))
    context.startActivity(intent)
}
```

**需要的信息**:
- 学校充值链接或支付宝账号
- 钱包 ID

---

## 🟢 P3 优先级 - 高级特性（实施周期 4-8周）

### 数据分析与统计 (3项)

#### 7.1 课表统计仪表板 ⭐⭐
**位置**: 新增 `TimetableStatsScreen`
**功能**: 展示学期课程统计

```kotlin
data class TimetableStats(
    val totalCourses: Int,
    val totalHours: Int,
    val averageHoursPerDay: Float,
    val busyDays: Int,
    val freeDays: Int,
    val coursesByDay: Map<Int, Int>,  // 周一-周日课程数
    val coursesByTime: Map<String, Int>,  // 早/中/晚课程数
    val topTeachers: List<Pair<String, Int>>,  // 教师授课次数排名
    val topLocations: List<Pair<String, Int>>  // 上课地点频率
)

@Composable
fun TimetableStatsScreen(stats: TimetableStats) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        // 概览卡片
        StatsOverviewCard(stats)
        
        // 柱状图：每天课程数
        BarChart(
            data = stats.coursesByDay.toList(),
            xLabels = listOf("一", "二", "三", "四", "五", "六", "日")
        )
        
        // 时间段分布
        PieChart(
            data = stats.coursesByTime.toList(),
            labels = listOf("早课", "午课", "晚课")
        )
        
        // 高频教师
        Text("最常见的教师", style = MaterialTheme.typography.titleSmall)
        stats.topTeachers.forEach { (teacher, count) ->
            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                Text(teacher, Modifier.weight(1f))
                Text("$count 次", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
```

**数据来源**: 从 `CourseRepository` 实时计算

---

#### 7.2 课表热力图 ⭐⭐
**位置**: `TimetableStatsScreen` 的一部分
**功能**: 显示每周每个时段的课程密度

```kotlin
@Composable
fun TimetableHeatmap(semester: Semester, courses: List<Course>) {
    // 构建矩阵：行=周次，列=周一-周五各节次，值=课程数/密度
    val matrix = Array(semester.totalWeeks) { week ->
        Array(5 * 10) { slot ->  // 5天 * 10节
            val dayOfWeek = slot / 10
            val section = slot % 10
            courses.count { course ->
                course.weeks.contains(week + 1) &&
                course.weekday == dayOfWeek &&
                course.startSection <= section && course.endSection > section
            }
        }
    }
    
    // 渲染热力图
    LazyColumn {
        items(matrix.size) { weekIndex ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                (0..49).forEach { slot ->
                    val intensity = matrix[weekIndex][slot]
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .background(
                                color = when(intensity) {
                                    0 -> Color.White
                                    1 -> Color.Yellow.copy(alpha = 0.3f)
                                    2 -> Color.Orange.copy(alpha = 0.6f)
                                    else -> Color.Red.copy(alpha = 0.8f)
                                }
                            )
                            .border(1.dp, Color.LightGray)
                    )
                }
            }
        }
    }
}
```

**交互**:
- 鼠标悬停显示该格的详细信息
- 点击进入该周的课表

---

#### 7.3 学期对标与建议 ⭐⭐⭐
**位置**: `TimetableStatsScreen` 的一部分
**功能**: 根据课表生成学习建议

```kotlin
object TimetableAdvisor {
    fun generateAdvice(stats: TimetableStats): List<String> {
        val advice = mutableListOf<String>()
        
        if (stats.averageHoursPerDay > 10) {
            advice += "⚠️ 平均每天上课 ${stats.averageHoursPerDay.toInt()} 小时，建议注意课程间休息"
        }
        
        if (stats.coursesByTime["晚课"] ?: 0 > stats.totalCourses / 2) {
            advice += "💡 晚课较多，建议调整生物钟避免疲劳"
        }
        
        if (stats.freeDays > stats.busyDays * 2) {
            advice += "✅ 课程分布合理，每周有充足的自由时间"
        }
        
        return advice
    }
}
```

---

### 协作与分享优化 (4项)

#### 8.1 课表分享二维码 ⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/share/ShareExportScreen.kt`
**功能**: 生成包含课表数据的二维码

```kotlin
fun generateTimetableQrCode(timetable: Semester, courses: List<Course>): Bitmap {
    val data = buildJsonObject {
        put("version", "1.0")
        put("semester", timetable.name)
        put("courses", buildJsonArray {
            courses.forEach { course ->
                add(buildJsonObject {
                    put("name", course.name)
                    put("room", course.classroom)
                    put("weeks", course.weeks.joinToString(","))
                    put("time", "${course.startSection}-${course.endSection}")
                })
            }
        })
    }
    
    val qrCodeWriter = QRCodeWriter()
    val bitMatrix = qrCodeWriter.encode(data.toString(), BarcodeFormat.QR_CODE, 512, 512)
    return createBitmapFromBitMatrix(bitMatrix)
}
```

**用途**:
- 同学快速扫描导入课表
- 课程交流时分享

---

#### 8.2 课程评论/笔记 (本地) ⭐⭐
**位置**: 新增 `CourseNote` 数据模型
**功能**: 为每门课程添加本地笔记（不上传）

```kotlin
data class CourseNote(
    val courseId: Long,
    val content: String,
    val createdAt: Long,
    val tags: Set<String> = emptySet()
)

data class Course(
    // ... 现有字段
    val notes: List<CourseNote> = emptyList()  // 新增
)

// UI 改动：编辑课程时显示笔记输入
@Composable
fun CourseEditForm(course: Course, onUpdate: (Course) -> Unit) {
    // ... 现有字段
    
    TextField(
        value = course.notes.firstOrNull()?.content ?: "",
        onValueChange = { noteText ->
            val updatedCourse = course.copy(
                notes = listOf(CourseNote(course.id, noteText, System.currentTimeMillis()))
            )
            onUpdate(updatedCourse)
        },
        label = { Text("课程笔记") },
        maxLines = 5,
        modifier = Modifier.fillMaxWidth()
    )
}
```

**特点**:
- 完全本地存储，不涉及隐私
- 支持每门课程多条笔记（按时间排序）

---

#### 8.3 共同空闲日历可视化 ⭐⭐⭐
**位置**: `app/src/main/java/com/example/npucourse/ui/screens/group/GroupFreeTimeScreen.kt`
**功能**: 热力图显示团队共同空闲时段

```kotlin
@Composable
fun GroupFreeTimeCalendar(
    members: List<SharedMember>,
    weekStart: LocalDate
) {
    val layout = rememberLazyListState()
    
    LazyColumn(state = layout) {
        items(7) { dayOfWeek ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 24).forEach { hour ->
                    val interval = (weekStart.atStartOfDay() + hour.hours).toInstant().toEpochMilli()
                    val freeMembers = members.count { member ->
                        member.busy.none { it.start <= interval && it.end > interval }
                    }
                    
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .background(
                                color = when(freeMembers) {
                                    0 -> Color.Red.copy(alpha = 0.7f)
                                    members.size -> Color.Green.copy(alpha = 0.7f)
                                    else -> Color.Yellow.copy(alpha = 0.7f * (freeMembers / members.size.toFloat()))
                                }
                            )
                            .border(0.5.dp, Color.LightGray)
                            .clickable { /* 显示详情 */ }
                    ) {
                        Text("$hour", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
```

**交互**:
- 点击某个时段，显示该时段谁空闲
- 支持导出为 `.ics` 文件

---

#### 8.4 共享课表订阅 (高级) ⭐⭐⭐
**位置**: 新增 `SharedTimetableSubscription`
**功能**: 订阅朋友的课表（只读，用于获取他人课程信息）

```kotlin
data class SharedTimetableSubscription(
    val subscriptionId: String,
    val subscriberName: String,
    val courseSharedUrl: String,  // 只读只读 URL
    val courses: List<SharedCourse> = emptyList(),  // 朋友的课程（去隐私化）
    val lastUpdated: Long
)

data class SharedCourse(
    val name: String,
    val classroom: String,
    val weeks: Set<Int>,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    // 不包含：教师名字、成绩、备注等隐私信息
)

// UI：在课表中显示朋友的课程（半透明背景）
@Composable
fun TimetableWithSharedCourses(
    myTimetable: Semester,
    myCourses: List<Course>,
    subscriptions: List<SharedTimetableSubscription>
) {
    // ... 绘制自己的课程
    // ... 用半透明颜色叠加绘制订阅的课程
}
```

**隐私保护**:
- 只分享课程基本信息（名字、教室、周次、时间）
- 不分享教师、成绩、评分等
- 可随时取消订阅

---

### 智能推荐与自动化 (3项)

#### 9.1 选课建议引擎 ⭐⭐⭐
**位置**: 新增 `CourseRecommender`
**功能**: 根据已选课程推荐合适的其他课程

```kotlin
object CourseRecommender {
    fun recommendCourses(
        selectedCourses: List<Course>,
        allAvailableCourses: List<Course>,
        constraints: CourseConstraints
    ): List<CourseRecommendation> {
        val recommendations = mutableListOf<CourseRecommendation>()
        
        // 策略 1: 避免课程冲突
        allAvailableCourses.forEach { candidate ->
            val conflicts = selectedCourses.count { it.conflictsWith(candidate) }
            if (conflicts == 0) {
                recommendations += CourseRecommendation(
                    course = candidate,
                    reason = "与已选课程无冲突",
                    score = 0.8f
                )
            }
        }
        
        // 策略 2: 平衡课程分布
        val busiestDay = selectedCourses.groupingBy { it.weekday }.eachCount().maxByOrNull { it.value }
        allAvailableCourses.forEach { candidate ->
            if (candidate.weekday != busiestDay?.key) {
                recommendations += CourseRecommendation(
                    course = candidate,
                    reason = "避免 ${getDayName(busiestDay?.key ?: 0)} 课程过多",
                    score = 0.7f
                )
            }
        }
        
        // 策略 3: 推荐高相关课程（基于课程名相似度）
        // ...
        
        return recommendations.sortedByDescending { it.score }
    }
}

data class CourseRecommendation(
    val course: Course,
    val reason: String,
    val score: Float  // 0-1 相关度分数
)
```

---

#### 9.2 自动提醒微调 ⭐⭐
**位置**: `RollingAlarmPlanner.kt` + 机器学习层
**功能**: 根据用户习惯自动调整提醒时间

```kotlin
object AdaptiveReminderOptimizer {
    data class ReminderPattern(
        val baseMinutes: Int,
        val observedLatencies: List<Int>,  // 用户实际到达时间 vs 提醒时间
        val adjustmentTrend: Float  // -1 (早了) to 1 (晚了)
    )
    
    fun suggestOptimalReminder(pattern: ReminderPattern): Int {
        val avgLatency = pattern.observedLatencies.average().toInt()
        return (pattern.baseMinutes + avgLatency).coerceIn(0, 60)
    }
}

// 追踪用户是否按时到达（可选）
class ReminderEffectiveness(
    val courseId: Long,
    val remindedAt: Long,
    val userArrivedAt: Long?,  // 通过蓝牙/WiFi 感应
    val wasOnTime: Boolean
)
```

**隐私考量**:
- 仅在本机记录，不上传服务器
- 用户可随时禁用学习功能

---

#### 9.3 课表冲突自动检测与修复建议 ⭐⭐
**位置**: `TimetableOverlapLayout.kt` + 优化器
**功能**: 检测课程冲突并提供重新安排建议

```kotlin
object ConflictResolutionAdvisor {
    fun suggestResolutions(
        conflicts: List<TimetableConflictGroup>,
        courses: List<Course>,
        allAvailableCourses: List<Course>
    ): List<ConflictResolution> {
        return conflicts.mapNotNull { conflictGroup ->
            val conflictingCourses = courses.filterIndexed { idx, _ -> idx in conflictGroup.indices }
            
            // 尝试找替代课程
            val alternatives = allAvailableCourses.filter { candidate ->
                conflictingCourses.all { !it.conflictsWith(candidate) }
            }
            
            if (alternatives.isNotEmpty()) {
                ConflictResolution(
                    conflicts = conflictingCourses,
                    suggestions = alternatives.take(3),
                    reason = "可替换为没有冲突的课程"
                )
            } else {
                null
            }
        }
    }
}

data class ConflictResolution(
    val conflicts: List<Course>,
    val suggestions: List<Course>,
    val reason: String
)
```

---

## 📋 实施优先级矩阵

```
              易实施 ⭐⭐    中等 ⭐⭐⭐    复杂 ⭐⭐⭐⭐
高价值 ████    1.1, 2.1      4.1, 5.3      8.3, 9.1
              2.4, 4.3      5.1, 5.2      7.2, 9.2
中价值 ██      1.3, 3.2      6.1, 6.2      8.1, 8.4
              2.2, 2.3      7.1, 7.3      9.3
低价值 ██      1.2, 3.1      4.2, 8.2      
```

本矩阵用于比较候选功能。实施顺序以本文开头的审计修复与后续验收为准。

---

## 质量验收

以测试报告、构建产物和设备实测记录作为依据。导入成功率、留存率、崩溃率暂缺可核验的采集基线。

---

## 🔗 相关文件

- 源码: `app/src/main/java/com/example/npucourse/`
- 文档: `docs/*.md`
- 测试: `app/src/test/java/` 和 `app/src/androidTest/java/`
- 后端: `server/` (Node.js group-service)
