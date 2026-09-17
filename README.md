# 瓜瓜课程表

Android 课程表应用，支持多课表管理、文件导入、周次与自定义作息、课程提醒、桌面组件和课表恢复。

## 功能

- Excel / CSV / ICS 导入，先预览核对再保存；支持若干学校的特定导出格式。
- 华北电力大学保定校区个人课表：大节与时刻、多课程单元格、非连续周次和待安排课程。
- 多课表切换，替换和删除前保存恢复档案，保留 30 天。
- 自定义上课时刻、考试、课程调课、ICS 导出和桌面组件。
- 部分学校提供教务网页入口、空教室及校园服务。支持范围以应用内说明为准。
- `codebase-city/` 提供本地 Git 代码结构与历史的交互展示。

使用说明见 [docs/usage.md](docs/usage.md)，示例工作簿见 [docs/timetable-import-example.xlsx](docs/timetable-import-example.xlsx)。

## 构建和验证

需要 JDK 17、Android SDK 36。在 `local.properties` 设置本机 `sdk.dir`，然后运行：

```text
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon --max-workers=1
node --test scripts/tests/*.test.cjs
node scripts/test-school-web-extractor.cjs
```

Debug 包名为 `com.example.npucourse.debug`。Release 签名通过本机 Gradle 属性或环境变量提供；签名文件和口令不在仓库内。

学校原始课表不随源码发布。合成用例默认运行；原件回归可通过 `NPUCOURSE_NWPU_CLASS_XLS`、`NPUCOURSE_NCEPU_PERSONAL_XLS` 和测试中声明的其他样本环境变量启用。没有原件时，相应用例会明确跳过。

## 数据与支持边界

课表、考试和恢复档案保存在本机。目前数据库不参与 Android 云备份或设备迁移，更换设备前请自行导出需要的课表。覆盖安装相同签名的应用可以保留数据；卸载应用会删除其本地数据。

学校支持只对应已经实现和验证的具体格式；不同校区、院系和版本的导出可能不同。遇到无法完整识别的内容，应用会保留问题记录，请在预览中核对后再保存。

公开仓库采用筛选后的代码快照，不包含开发期间的私人课表、手机截图、账号页面、设备数据库及旧诊断历史。
