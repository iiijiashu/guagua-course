# 学校兼容证据与真实样本（2026-09-15）

这是首轮 10 所学校的验证清单。学校入口、通用解析能力、真实文件验收和本人在线读取是不同证据层；增加学校条目不等于该校已兼容。下表记录最初调查状态；最终文件兼容结果请以 [集成验收报告](compatibility-implementation-report.md) 为准。

| 学校 | 在线读取 | 真实样本 | 证据与范围 |
| --- | --- | --- | --- |
| 西北工业大学 | 保留已有专用请求适配；本轮在线待验证 | 原有导入功能需回归 | [教务处](https://jwc.nwpu.edu.cn/)，现有 `NwpuJwxtExtractor` 仅针对 `jwxt.nwpu.edu.cn` |
| 西安科技大学 | 官方入口已核实；通用 DOM 明细提取已实现，但本人课表未验证 | 未取得本人导出文件 | [教务处](https://jwc.xust.edu.cn/)、[官方操作说明](https://jwc.xust.edu.cn/info/1051/4732.htm) |
| 赣南医科大学 | 尚未专用适配 | 用户提供全校 XLSX，由本机解析链验收 | [学院信息](https://xgxy.gmu.cn/xygk1/xyjj.htm)，校名由学院/专业/校区对应；源文件未在单元格中直接标注校名 |
| 上海政法学院 | 尚未专用适配 | 已获取真实 XLSX，解析待验证 | [2025 秋选课通知](https://www.shupl.edu.cn/2025/0421/c1337a139122/page.htm)，附件 1 全校课表 |
| 北京大学 | 尚未专用适配 | 已获取真实 XLSX，解析待验证 | [国发院 2025 春本科课表](https://nsd.pku.edu.cn/jxxm/bks/jxgl/zxkbjxl/bk1/539511.htm)，仅院内范围 |
| 华东理工大学 | 尚未专用适配 | 已获取真实 XLS，解析待验证 | [2025 秋退改选后运行课表](https://jwc.ecust.edu.cn/2025/0922/c3938a182632/page.htm)，关停班名单是另一份数据 |
| 承德医学院 | 尚未专用适配 | 已获取真实 XLS，解析待验证 | [2025-2026 第二学期课表初稿](https://jwc.cdmc.edu.cn/art/2026/1/31/art_524_100456.html)，班级版，初稿不等于最终课表 |
| 辽宁大学 | 尚未专用适配 | 已获取真实 XLSX，解析待验证 | [亚澳商学院 2025 秋课表](https://aabc.lnu.edu.cn/info/1242/2863.htm)，2024 级 Week 1–13，分周区间不能视为全学期 |
| 江苏科技大学 | 尚未专用适配 | 已获取真实 XLS，解析待验证 | [2025 秋研究生课表](https://yjsb.just.edu.cn/2025/0909/c7132a365909/page.htm)，公共课，专业课另表 |
| 华北电力大学 | 尚未专用适配 | 已获取真实 XLSX，解析待验证 | [MBA 2025 秋课程安排](https://mba.ncepu.edu.cn/xwzx/tzgg/b47cd0376d9e4f11bfae8d8c401fdd81.htm)，24 级集中班 |

## 西安科技大学边界

当前官方教务处的入口真实地址为 `http://jwsso.xust.edu.cn/frontend/center_portal/home/index.html#/`，另有 `http://jwportal.xust.edu.cn`。本轮两个 HTTP 入口各进行一次 20 秒 GET 均超时；`https://jwsso.xust.edu.cn/` 的 TLS 连接失败。未观察到课程页面结构、重定向后的可用 HTTPS 课程域名或已认证课程 API，因此没有编造课程请求。

目录保留真实入口和 `externalOnly=true`。可由用户在系统浏览器登录并导出文件。通用 DOM 读取仅接受精确列出的 HTTPS 主机；不禁用 TLS 检验、不修改全局明文网络配置、不读取密码或 Cookie、不发送课程请求。它只转换当前页面上同时含课程名称及时间字段的单份明细表；不支持未验证的矩阵、合并单元格、分页自动翻页、跨域 iframe 或虚拟滚动自动加载。始终显示完整性未知，并经导入预览确认。

## 文件获取清单

完整公开工作簿只保存在本机 `D:/NpuCoursePro-work/schools-20260915/docs/evidence/school-samples/` 证据目录，未作为生产资源或测试固定数据打包。`inventory.json` 保存路径、字节数、SHA-256。ZIP/OLE2 文件头已验证；这不代表业务解析成功。

| 文件 | 直接官方附件 URL | SHA-256 |
| --- | --- | --- |
| shupl-2025-autumn.xlsx | [附件](https://www.shupl.edu.cn/_upload/article/files/8f/5e/e557c65a451f8894db3b149e67f0/2d067883-5395-4474-830c-dbc924e47198.xlsx) | EAF1F3B48D24B5AE7DE150E136B63CCABEBBC563D5BBA7132DC1C40E1DA830BE |
| pku-2025-spring.xlsx | [附件](https://nsd.pku.edu.cn/docs/2025-03/20250303105354804276.xlsx) | BE76C59A31A0C85A5B2DFD8F0A0F1D02CBAA11E32F62608AC64F17E509BA4E13 |
| ecust-2025-autumn.xls | [附件](https://jwc.ecust.edu.cn/_upload/article/files/e7/3f/e439656748d2a88a0a0be74994c8/898ccf8a-f467-4862-acb7-bb2ad368dfee.xls) | AF6C84AE5912BD08E965D2B24E9DC50B5BE76F1EDB2DA859280248DE12082C3E |
| cdmc-2026-spring.xls | [附件](https://jwc.cdmc.edu.cn/module/download/downfile.jsp?classid=0&filename=47681cde98a44d8b94ed0c51a2d34d8a.xls) | 8F4C2AB71949DC5F57B470510A330066BD4AEDFA1692DA1261E49EB93DC6E26F |
| lnu-2024-year-2025-autumn.xlsx | [附件](https://aabc.lnu.edu.cn/__local/3/5E/6D/56CF71813759B11CA95400E24D1_855686CC_218F7.xlsx) | FE8CD0E6C4EAAED18F450666120B0504AF1F8C6DABAD714246A8C86A4E49984D |
| just-2025-autumn.xls | [附件](https://yjsb.just.edu.cn/_upload/article/files/cd/17/5b2650b4420c94d2ac230e4fc403/8653308d-5411-4dc6-a8d8-cf58030966cb.xls) | 73A4472A4B0F71C181F8CEC75F251D8179C2DDF097E6D7F103D4DE4F65EA0189 |
| ncepu-2025-autumn.xlsx | [附件](https://mba.ncepu.edu.cn/docs//2025-09/925c075f9298460395199508d4b14b92.xlsx) | B0A3EC3CD605D506F568F14DDB24D95D3031EA1DE999C552095AAA511B790D4E |

原候选闽南科技学院、南京财经大学、浙江中医药大学、福建卫生职业技术学院的官方附件 GET 返回验证码 HTML；已保留 `.captcha.html` 证据，不作为工作簿计数，不绕过验证码。首轮改选上述可公开取得真实工作簿的学校。

## CodeBuddy DS v4.1 对抗审查

- 使用本机 CodeBuddy 2.137.0，固定 `--model deepseek-v4.1-flash`，无模型回退、无 MCP、内置工具禁用、plan 模式、最多 8 turns，仅提供两份新代码的有界文本包。没有发送用户工作簿、账号、密码或 Cookie。
- 预检输出 `PREFLIGHT_OK`，CLI `providerData.model` 与 `requestModelId` 均为 `deepseek-v4.1-flash`。
- 对抗审查耗时 147,938 ms，CLI success，真实 model/requestModelId 同上，原始 verdict 为 **FAIL**。返回文本含拟执行 Write 的模型标记，但工具禁用，未执行该写入。
- 独立复核后修正：内部读取超时应为可显示的失败而非取消调用者；行与表头列数不一致拒绝转换；超大表明确返回上限错误。保留调用者取消传播。
- 未采纳：将“未验证”误当作禁止运行实现、拒绝合法带换行的引号 CSV、删除已核实官方 HTTP 入口。对应行为由状态标注、文件解析器和 externalOnly UI 约束，未宣称真实登录成功。
- 不将原始 FAIL 改写为外部 PASS；修复后由本机对实际生产 JavaScript 执行 13 条合成契约断言，涵盖合法转义、近似主机拒绝、HTTP/端口拒绝、矩阵/多表/合并/缺列拒绝和边界。它们不等于学校本人在线验收。完整 raw receipt、提示包哈希保留在本机 `D:/NpuCoursePro-work/schools-20260915/docs/evidence/codebuddy/`。
