# 校园登录与预约界面对照

检索时间：2026-11-05。星数来自当日 GitHub 公共仓库接口，后续会变化。核对范围为官方仓库、文档及对应源文件；以下是对本项目的设计判断，学校接口仍以实际请求和 DSH 记录为准。

| 项目 | 当日 stars | 核对的原始材料 | 本项目采用的表达与交互 |
|---|---:|---|---|
| [Cal.diy](https://github.com/calcom/cal.diy) | 49,708 | [AvailableTimes](https://github.com/calcom/cal.diy/blob/2eb48eccd8aca8a0c0ffabf28cf92e298b33ecee/apps/web/modules/bookings/components/AvailableTimes.tsx)、同目录 DatePicker；原 `calcom/cal.com` 已重定向该仓库 | 日期、可用时段和最终确认分步呈现。研修间、座位先展示开放窗口及可约条件，再选时段；提交前集中显示日期、起止、时长、人数。 |
| [Calendar](https://github.com/kizitonwose/Calendar) | 5,626 | [Compose 文档中的日期选择与禁用日期](https://github.com/kizitonwose/Calendar/blob/main/docs/Compose.md) | 日期具有明确选中态，超出范围和无法预约的条件可辨认。时间优先用 `08:00–09:40`，节次放在次级说明；跨午休的时段分开表达。 |
| [Bitwarden Android](https://github.com/bitwarden/android) | 9,590 | [原生二次验证页](https://github.com/bitwarden/android/blob/5a5399fa5327de7e4702a5b86736c3b9646e6d82/app/src/main/kotlin/com/x8bit/bitwarden/ui/auth/feature/twofactorlogin/TwoFactorLoginScreen.kt) | 密码和验证码各有清楚的原生表单。验证码用数字键盘，支持 Done；发送、等待、失败与结果未知分开，用户可返回其他验证方式。学校真正确认发送后才显示已发送与冷却。 |
| [Now in Android](https://github.com/android/nowinandroid) | 22,044 | [Material 3 按钮组件](https://github.com/android/nowinandroid/blob/2982e63cb691ad49cd009aab43dc206fee6699c2/core/designsystem/src/main/kotlin/com/google/samples/apps/nowinandroid/core/designsystem/component/Button.kt)及 Compose 设计系统 | 原生登录与现有 Material 3 配色、文字层级和按钮样式一致；主操作和辅助操作有层次，表单可滚动，键盘出现后仍可操作。 |

## 针对校园场景的补充判断

- 可预约、访问受限、请求失败和确实没有记录分别显示。服务拒绝访问不等于没有预约。
- 同行人先按学号查询学校身份，展示学校返回的姓名后由用户确认；缺少 `trueName` 时保留未确认状态。
- 滑块由用户拖动。拖动中的偏移、校验中、通过、失败和失效均有反馈；本次图片、表单或会话变化后重新验证。
- 原生表单保留学校原始提交控件对加密、短信和 MFA 的处理。官方页面回退提供返回、重载和缩放入口。
- 预约结果未知时保留表单和原请求线索，先核对已有记录，避免重复提交。

## 验收依据

视觉与交互按 320dp 窄屏及 vivo V2329A 实际界面核对；账户识别、验证码发送及预约结果依赖学校回执。外部项目和星数用于设计对照，不能证明学校业务成功。本轮具体的源码、模拟器、真机与真实账号状态见 [校园服务修复与验收](campus-complete-20261105.md)。

11 月 6 日补核当前依赖的 [Compose UI 1.7.6 官方源码包](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-android/1.7.6/ui-android-1.7.6-sources.jar)：`DialogLayout.internalOnMeasure` 在 `usePlatformDefaultWidth=false` 时采用完整配置高度，导致 Android 36 实测窗口内容超出系统可见区域。网费对话框改为保留平台测量并显式设置全宽/高，使用真实可见触摸区域与软键盘验证；没有为此升级全项目依赖。最终同包结论见 [Release 验收](campus-complete-release-20261106.md)。
