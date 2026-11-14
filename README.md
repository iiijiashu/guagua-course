# 瓜瓜课程表

Android 课程表与西工大校园服务应用，支持多课表管理、文件导入、自定义作息、课程提醒、桌面组件和课表恢复。

## 功能

- Excel / CSV / ICS 导入，先预览核对再保存；支持若干学校的特定导出格式。
- 华北电力大学保定校区个人课表：大节与时刻、多课程单元格、非连续周次和待安排课程。
- 多课表切换，替换和删除前保存恢复档案，保留 30 天。
- 自定义上课时刻、考试、课程调课、ICS 导出和桌面组件。
- 部分学校提供教务网页入口、空教室及校园服务。支持范围以应用内说明为准。
- 西工大登录后后台核验校园渠道；原生密码 / 短信表单、同行人确认、人工滑块与预约时间摘要。
- 武汉东湖学院统一身份登录与个人课表专用接口适配，保留预览确认。当前真实链路与门户访问限制见下方验收记录。
- 从课表菜单进入「共同空闲」，通过邀请加入小组并比对成员的忙闲时段。
- `codebase-city/` 提供本地 Git 代码结构与历史的交互展示。

使用说明见 [docs/usage.md](docs/usage.md)，示例工作簿见 [docs/timetable-import-example.xlsx](docs/timetable-import-example.xlsx)。

本轮签名 Release 的产物身份、三项缺陷回归、真机与学校账号的分层结果见 [2026-11-06 验收记录](docs/campus-complete-release-20261106.md)，界面参考见 [项目对照](docs/campus-ui-references-20261105.md)。

## 构建和验证

需要 JDK 17、Android SDK 36 和 Node.js 24.13。在 `local.properties` 设置本机 `sdk.dir` 后，可从仓库根目录运行以下检查。

```text
gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --max-workers=1
node --test scripts/tests/*.test.cjs
node scripts/test-school-web-extractor.cjs
cd server/group-service
node --test
```

Debug 包名为 `com.example.npucourse.debug`。Release 签名通过本机 Gradle 属性或环境变量提供；签名文件和口令不在仓库内。

[GitHub Actions](.github/workflows/verify.yml) 在推送和 PR 时运行这些检查。设备测试需要单独运行 `connectedDebugAndroidTest`。

默认检查使用仓库测试样本。需额外提供的课表原件可通过 `NPUCOURSE_NWPU_CLASS_XLS`、`NPUCOURSE_NCEPU_PERSONAL_XLS` 等测试环境变量启用。缺少样本时，相应用例会明确跳过。

## 数据与支持边界

课表、考试和恢复档案保存在本机。目前数据库不参与 Android 云备份或设备迁移，更换设备前请自行导出需要的课表。覆盖安装相同签名的应用可以保留数据；卸载应用会删除其本地数据。

学校支持只对应已经实现和验证的具体格式；不同校区、院系和版本的导出可能不同。遇到无法完整识别的内容，应用会保留问题记录，请在预览中核对后再保存。

共同空闲仅同步组内昵称与忙闲时段。服务端使用方式见 [group-service README](server/group-service/README.md)。
