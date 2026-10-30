# 菜鸟令牌安全加固与当前构建验证（2026-10-30）

本轮是对 2026-10-30 深度审计的直接响应：修复审计发现的隐私缺陷，并用当前工作树重新生成构建证据。审计方式为三路并行（代码审计、外部可行性核验、发布证据核验），未发现 P0 级漏洞，本文件记录其 P1 项的修复与当前验证结果。

## 修复内容

### 1. 菜鸟令牌改为 AndroidKeyStore 加密存储（P1 隐私）

- `PrefsCainiaoTokenStore`（`app/src/main/java/com/example/npucourse/data/cainiao/CainiaoMtop.kt`）原先把 `_m_h5_tk`、`_m_h5_tk_enc` 与账号昵称/用户号明文写入 `cainiao_integration` SharedPreferences，且该文件不在备份排除名单内，会被云备份与设备迁移带走。
- 现改为与 `GroupCredentialStore` 相同的模式：AndroidKeyStore AES-GCM 密封 + `AtomicFile` 原子写入 `noBackupFilesDir`，文件名绑定 AAD。
- 首次启动自动执行一次性迁移：复制旧明文字段到加密存储，随后 `deleteSharedPreferences` 删除明文文件。`clear()` 同步清除遗留文件。
- 读取失败（密钥轮换/文件损坏）按空缓存降级处理：令牌对可从 WebView Cookie 重新引导，账号标签会从 mtop 重新拉取，不中断功能。
- 读写加 `synchronized`，消除并发读改写竞态。

### 2. 备份排除名单补齐

- `backup_rules.xml` 与 `data_extraction_rules.xml` 均新增 `cainiao_integration.xml` 排除项，作为迁移前窗口期与旧设备数据的兜底。

### 3. 测试输出打码（P1 泄露）

- `CainiaoDeviceLiveTest`（androidTest）与 `CainiaoMtopLiveTest`（JVM）原先把真实昵称、用户号、运单号、取件码、驿站名打印到测试输出。现统一改为形如 `<N chars>` 的形状掩码，断言逻辑不变。

## 当前验证证据（2026-10-30 本机重跑）

命令：`.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --max-workers=1 --no-daemon`，`BUILD SUCCESSFUL in 6m 30s`（此前失败原因是并发构建争抢 wrapper 分发锁，清理残留 `.lck` 后单实例重跑通过；无源码改动需求）。

- JVM 单测：52 个结果文件，337 项：0 失败、0 错误、8 跳过（跳过均为需外部样本的可选用例）。
- Lint：0 错误、115 警告（基线 3.3.1 为 111，新增 4 项来自本轮未提交的菜鸟功能代码，均为既有的弃用 API/冗余创建类建议，未禁用规则）。
- Debug APK：`app-debug.apk`，26,630,345 字节，SHA-256 `ED527BAE52D94671F5530765FD21B4C2230A8990282EFEBD1417D0A43513E4E6`，构建于 2026-10-30 18:56。

## 审计遗留事项（未在本轮修复，按优先级）

1. **未提交变更巨大**：当前分支有 28 个修改文件与多个未跟踪目录（菜鸟、对抗测试、后端加固、发布文档），历史文档 `release-3.3.1.md` 的证据与当前产物不匹配，必须先分模块提交形成可审计基线。
2. **全局 CookieManager 跨域共享**（P1）：西工大、淘宝/菜鸟、学习通 WebView 共用全局 Cookie 罐，登出逻辑仅清理指定域，需评估按域隔离方案。
3. **后端进程退出策略**（P1）：`service.mjs` 的 `uncaughtException/unhandledRejection` 直接 `process.exit(1)`；`TRUST_XFF=1` 的安全前提是前置代理不可伪造 XFF 头，需结合 Azure Container Apps 拓扑确认。
4. **设备/创建墓碑无过期**（P2，README 已声明），容量枯竭只能靠 `MAX_*` 环境变量缓解。
5. **真实链路验收**（P1）：本人登录后的"教务首页"点击、完整课表读取、官方网页文件导出仍未验收；付款码与学生校车预约无代码基础，不承诺。
