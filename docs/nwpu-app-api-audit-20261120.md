# 西工大官方 App 与翱翔门户能力审计

**日期** 2026-11-20　**基线** `57dd2ad`，分支 `codex/course-completion-20260910`，含验收时工作区改动

## 证据与结论

门户目录快照包含 56 项，`useVpn` 全为字符串 `0`，`needLocalNetWork` 为 55 项 `false` 和 1 项空值。这是目录发布元数据。它无法证明各系统在手机蜂窝、代理 DNS、系统 VPN 或校园网出口均可达。热度用原始 `clickNum` 相对排序，样本未注明统计区间。

| 证据 | 用途 |
|---|---|
| `.work/chrome-cdp/svc-showall.json`、`svc-list.txt`、`svc-entries.txt` | 56 项目录、热度和服务跳转核对。去掉 URL 查询值，只记公开入口。 |
| `.work/chrome-cdp/portal-reqs.json` | 只输出 HTTP 方法、已知门户路径和查询键名。未读取 Header 值。 |
| `.work/chrome-cdp/common-api.txt`、`all-urls.txt`、`jfdt-features.txt` | 图书馆脚本路由、页面引用和缴费菜单索引。单纯路由只支持存在性判断。 |
| [既有校园服务契约](campus-service-contracts-20261104.md) | 历史页面和响应结构、现有客户端对响应的判定及历史验收边界。 |
| [认证与导入源码](../app/src/main/java/com/example/npucourse/domain)、[官方仓库实现](../app/src/main/java/com/example/npucourse/data/repository)、[浏览器与会话宿主](../app/src/main/java/com/example/npucourse/data/auth) | 判断现有 API、字段、提交前核对和页面兜底。 |

本次未读取 Cookie 或登录响应文件，也未登录校园账号、采集真实 DOM 或发送预约、报修、选课、充值等业务写请求。下文的「闭环」表示当前源码已有用户入口、读写路径及结果处理，账号和校方当前响应仍待现场验收。

## 1. 已有客户端闭环

| 能力 | 当前契约与实现 | 仍需现场复核 |
|---|---|---|
| 课表 | `NwpuJwxtExtractor` 从教务 `/student/for-std/course-table` 的 `dataId`、`allSemesters` 定位已登录课表，读取 `/semester/{semester}/print-data/{student}`，预览后导入。 | 校外 WebVPN 包裹下的 SSO 回跳和 DOM 上下文。 |
| 考试 | `NwpuExamWebExtractor` 从 `/student/for-std/exam-arrange` 读取可见考试表，识别已结束或明确空态，预览后保存。 | 不同学院、考试类型和教务版本的表格。 |
| 空教室 | `OfficialClassroomRepository` 通过教务 `room-free`、`get-buildings`、`get-unit-campus`、`get-rooms` 和 `free-list` 获取校区、楼栋、节次及逐时段证据。缓存按完整查询键匹配。 | 目录另有 `idle-classroom.nwpu.edu.cn/ui/`，适合人工浏览校方视图，其接口和两者数据是否一致未取证。教务路径需要教务会话。目录两项的 `useVpn=0` 都不能推出外网可直连。 |
| 校车 | `NpuBusSchedule` 离线时刻及 `OfficialBusBookingRepository` 的 `GetRouteByType`、`GetReserveInfoList`、`GetMyAppointment`。确认写入使用已有 `GetAppointmentOrder`、`ConfirmAppointment`、`GetPrePayOrderNo` 和 `CancelTheReservation` 契约。 | WAF、余票、预约、取消及第三方支付回执。 |
| 研修间、座位 | `OfficialIcSpaceRepository` 通过 `auth/address`、`roomMenu`、`seatMenu`、`reserve`、`reserve/resvInfo` 读取，研修间用 `bulkAdd`，自习座用 `quickResv`，已知取消走 `delete`，保留学校验证码与业务回执。 | 校外 IC 网关已见历史包裹地址。预约状态组合、签到和各馆区具体规则需复核。 |
| 校园卡 | `getMyECard` 的 `balance`、`cardStatus`、`monthBalance`、`lastExpenditure`、`lastIncome` 及 `appUrl` 均由 `ECardJson` 消费。流水行包含时间、金额、显示地点和支付类型，缓存只保留金额、限定格式时间和归类。充值由官方 SSO 和聚合支付页处理。 | 实际交易时间格式、充值后的余额与支付回跳。 |
| 宿舍电费 | `yktapp.nwpu.edu.cn/jfdt/charge/feeitem/getThirdData`，已知 `feeitemid`、`type`、`level` 及校区、楼栋、房间分级参数，绑定宿舍后可独立查询。缴费走官方网页。 | 校区差异、校园卡身份验证、余额单位和缴费结果。 |
| 网费 | `getNetworkFeeInfo`（优先读取 `accountBalance`/`userBalance`/`residueBalance`）是门户主查链路；自助回退默认走严格白名单放行的 `https://zizhu.nwpu.edu.cn:8900/sso/ids/index`，并提供公开 443 首页（`https://zizhu.nwpu.edu.cn/`）手动切换及严格人民币 DOM 提取兜底。 | 校外直连 `:8900` 与 WebVPN 包裹地址的 SSO 回跳，以及部分网关策略下切换到 443 首页后的自助页面状态。 |

## 2. 有接口证据的候选增强

### 翱翔门户

除特别说明，路径以 `https://ecampus.nwpu.edu.cn/portal-api/` 为基准。已有校园卡与网费请求在同源页面内使用门户认证头。其他路由应先验证当前会话要求及最小可用字段。

| 区域 | 请求证据 | 响应证据及建议 |
|---|---|---|
| 校园日历与教学周 | GET `v1/calendar/share/schedule/getEvents`，查询键 `startDate,endDate,reqType,random_number`。GET `getWeekOfTeaching`，查询键 `today,random_number`。 | 有请求结构，事件、教学周及补班语义待采样。适合优先验证读权限，明确日期覆盖后再用于校历。 |
| 图书馆个人卡片 | GET `v2/personalData/getMyBooks`。 | 未见借阅记录、应还时间、续借资格响应样本。优先 OPAC 网页，随后验证到期提醒的最小字段。 |
| 个人其他卡片 | GET `v2/personalData/getPropertyInfo`、`getPaper`、`getScientificResearch`。 | 仅见路由，适用人员和响应未知。优先级低，尤其避免默认跨角色展示。 |
| 通知、资讯 | GET `v1/cms/Column/getColumnList`、`v3/cms/content/getColumncontents`，内容请求键 `columnId,kw,loadContent,loadPicContents,pageNo,pageSize`。GET `v1/popup/list`。 | 未见响应结构。先验证可见范围、正文格式和分页。弹窗确认 `POST v1/popup/verify` 的语义待真机采样确认。 |
| 待办和信息搜索 | POST `v1/search/saveTasks`，URL 键 `limit,page`。POST `v1/search/saveInformations`，URL 键 `pageIndex,pageSize`。 | 仅有方法和 URL 键，名称含 `save`，需要验证请求体、读写语义与状态字段。当前用门户页面。 |
| 服务发现 | GET `v2/service/showAll`，键 `type,recommend,random_number`，本地有 56 项响应。另有 POST `v2/service/serviceShowAll` 的查询键 `keyWord,my,returnType,serviceType,showPublic,showType`，GET `v2/service/getListByIdentify`、`getServiceVisitList`、`networkCheck`。 | `showAll` 可用作目录核对。访问统计、标星同步和 networkCheck 返回语义均待验证。现有星标和最近使用仅存本地。 |
| 配置与个人角色 | GET `diversion/getUserDiversionList`（`terminal`）、`v1/role/rolesByUser`、`v1/config/getDetail`、`v1/config/system/getSystemConf`、`v2/theme/themeInfo`。 | 仅见请求。跳转、角色和配置值须服务端校验。GET `v1/personalData/systemVisitSave` 名称提示可能有副作用，待确认后再考虑。 |

### 图书馆 IC

| 能力 | 证据与成熟度 | 接入方式 |
|---|---|---|
| 信用分概况 | 客户端 GET `/ic-web/creditPunishRec/surPlus`，有 `parseCreditSummary` 和 UI。 | 沿用现有只读入口。 |
| 信用流水 | `common-api.txt` 的 `creditRec/getOwn`，源码为 GET，已用 `page=1,pageNum=20`，有 `parseCreditRecords` 和详情 UI。 | 已原生。分页上限及不同违规类型文字待账号复核。 |
| 违约规则与处罚 | `common-api.txt` 有 `reserve/punishInfo`、`checkLog/checkInfo`。预约列表源码已有状态位判断。 | 路由级证据，参数、对象类型及响应待真机采样。优先官网详情。 |
| 常用座、历史 | `all-urls.txt` 有 `seat/common/use`。`common-api.txt` 有 `reserve/own`、`reserve/endList`、`reserve/operate/rec`。 | 常用座含义、权限、方法和分页待采样。当前继续用已知 `reserve/resvInfo` 获取本人预约。 |
| 续时 | `reserve/time/expand/duration`、`reserve/time/expand`。 | 各自方法、操作令牌、约束和回执待真机采样。交给官方页面。 |
| 暂离与返回 | `seatOperation/tempLeave`、`psgLeaveRec/leave`、`cancel`、`rec`、`reserves`。 | 方法、请求体与座位/读者类型约束待真机采样。交给官方页面。 |
| 提前结束 | `reserve/endAhaed`、`reserve/endReserve`。 | 保留历史拼写。两条路由的适用类型、请求体和结果码待真机采样。交给官方页面。 |

### 教务增量

成绩/GPA、培养方案/学业进度、选退课及评教先复用已证实的翱翔教务 SSO 入口与校方菜单。官方指南证明培养方案及选退课入口，公开的系统说明也明确成绩和教学质量能力。当前证据未给出这些学生菜单的真实 URL、DOM 和 GPA 的计算口径。下一次采样先在账号内识别路由、加载状态、学年及专业范围，再评估只读 DOM 提取。选退课、评教和学分认定交由官方网页。 [学校选课指南](https://npuinternationalcollege.nwpu.edu.cn/info/1171/2608.htm) · [翱翔教务上线公告](https://hangkong.nwpu.edu.cn/info/1362/6289.htm)

## 3. 优先直达

下表按目录热度对学生高频项目排序。各项的目录 `useVpn` 均为 0。默认校内直连，开放 WebVPN 切换项供校外尝试。图书馆 IC 的包裹域名来自历史证据，其余由规范地址生成，需现场核验是否已加入学校网关资源。

| 服务 | clickNum | 接入与注意事项 |
|---|---:|---|
| 翱翔教务 | 10,811,267 | `jwxt.nwpu.edu.cn/student/sso-login`，成绩、培养方案、选课与评教有菜单指引。 |
| 邮件 | 6,171,087 | `mail.nwpu.edu.cn/cmcuapi/sso/oauth2`，官方登录、附件打开和下载。 |
| 学生请销假 | 4,197,979 | `xsgl.nwpu.edu.cn/sso/login.jsp`，填报和审批留在官方网页。 |
| 网络自助 | 2,579,584 | 客户端优先经翱翔门户 `getNetworkFeeInfo` 读取网费；自助网页默认使用 `zizhu.nwpu.edu.cn:8900/sso/ids/index`（仅该主机:8900 及对应 WebVPN 包装域放行），并保留公开 `https://zizhu.nwpu.edu.cn/` 443 入口手动切换，套餐变更与开户仍由校方网页处理。 [网络自助说明](https://zizhu.nwpu.edu.cn/) |
| 预约中心 | 1,553,864 | `art-reservation.nwpu.edu.cn/reservation-back-stage`，资源和可见权限按校方账号。 |
| 二手市场 | 924,747 | `secondhand-market.nwpu.edu.cn/ui/`，浏览及发布走官方页面。 |
| 统一报修 | 762,225 | `baoxiu.nwpu.edu.cn/sso/login.jsp`，报修单和图片上传用官方表单与系统文件选择器。 |
| 自助打印 | 315,152 | `print.nwpu.edu.cn/casLogin`，文件上传和取件流程交给官网。 |
| 我的图书馆 | 247,024 | `opac.nwpu.edu.cn/space/reader/readerHome`，借阅、续借权限在官网核对。IC 是独立预约系统。 |
| 网上办事大厅 | 228,704 | `ecampus.nwpu.edu.cn/main.html#/ServiceCenter`，保留 hash 路由和官方表单。 |
| 失物招领 | 84,232 | `lost-found.nwpu.edu.cn/lost-found-pc/`，桌面 UA 可切换，图片和联系信息由校方页面处理。 |

## 4. VPN、代理与等待链

- System VPN 的默认隧道、代理规则及 DNS 会影响客户端访问校园域名。直连教学系统在校外也可能停在 DNS/TCP/TLS 等待。一次网络失败只能确认请求未得到结果，无法仅凭超时区分代理转发、校园出口和校方维护。学校公开支持在校外用 WebVPN 访问已发布资源。 [学校图书馆校外访问说明](https://xygg.nwpu.edu.cn/info/1008/25225.htm)
- 原空教室 transport 外层等待 40 秒，网页和接口另有 20 秒等待。宿舍直连原有 15 秒连接和 20 秒读取超时。校车、卡和 IC 的页面内 fetch 还有各自的轮询和脚本定时器。门户 token、CAS 回跳、WAF 页面与主框架就绪属不同阶段。直连 origin 硬比较还会拒绝 WebVPN 内同源业务页。
- Android 网络回调监听默认网络能力，诊断依据当前网络句柄和 Wi-Fi、蜂窝、VPN 能力。线路偏好只存进程内并按官方服务主机记忆，网络状态变化清空。包装域名按已知主机精确映射，保留 path、query 和 fragment，只使用 HTTPS/443。既有原生密码注入仍限直接对应的登录页，包装验证交由校方 WebView。
- 原生屏幕独立计时，约 5.5 秒显示慢网及操作提示。检测到系统 VPN 时可提前显示分流建议。可手动切换线路并打开系统设置。共享 WebView 主框架约 12 秒超时，页面内 API 轮询约 9 秒并取消已启动 fetch。电费直连连接与读取分别缩短到 5 和 7 秒。401/403/412 归到认证或校方网页验证，429 明确限流，5xx 提示可能维护。
- 网络切换仅影响后续读取或用户主动重开入口。提交、取消和支付仍遵循既有按钮与回执，没有自动重发。校园卡、校车、图书馆只保存显示摘要。上次成功数据仍可离线查看。客户端没有绕过 VPN、变更代理或放宽证书校验。
- OkHttp 的联网风险适用于进程中使用系统网络的 HTTP 客户端。上述 NWPU 服务的具体修复点是 WebView、同源 fetch 与电费的 `HttpURLConnection`。菜鸟和共同空闲后端使用独立身份与网络路径，本次没有全局重配 OkHttp。

## 5. 开源设计参考

- Sleepy 的桌面课表与离线文本交换启发了明日首课和按实际时间对齐的本周忙闲口令。瓜瓜课程表的格式仅包含星期起点、昵称及五分钟位图。 [Sleepy](https://github.com/lingion/sleepy/blob/main/README_EN.md)
- DanXi 将多校园服务收在一个稳定入口。瓜瓜课程表保留原生高频服务优先，使用官方网页承载校方表单及业务回执。 [DanXi](https://github.com/DanXi-Dev/DanXi)
- PickupCodeGrabber 将常用取件信息放在桌面。待取快递组件复用本地包裹数据库，点击复制时重新核对待取状态。 [PickupCodeGrabber](https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber)

## 附录　目录快照全部 56 项

按 `clickNum` 降序。地址省略参数值。目录里多项共用 CAS 登录路径，应用目标需通过校方入口和真实会话核对。非 HTTPS 与非标准端口作为目录证据保留。

| 服务 | clickNum | useVpn | needLocalNetWork | 入口 |
|---|---:|---:|---|---|
| 翱翔教务 | 10,811,267 | 0 | false | https://jwxt.nwpu.edu.cn/student/sso-login |
| 校车预约 | 8,671,139 | 0 | false | https://hq-bus.nwpu.edu.cn/bs |
| 邮件 | 6,171,087 | 0 | false | https://mail.nwpu.edu.cn/cmcuapi/sso/oauth2 |
| 财务系统 | 5,735,494 | 0 | false | https://uis.nwpu.edu.cn/cas/login |
| 学生请销假管理 | 4,197,979 | 0 | false | https://xsgl.nwpu.edu.cn/sso/login.jsp |
| 学生管理 | 3,287,044 | 0 | false | https://xgpt.nwpu.edu.cn |
| 网络自助 | 2,579,584 | 0 | false | https://zizhu.nwpu.edu.cn:8900/sso/ids/index |
| 研修间座位预约 | 2,206,064 | 0 | false | https://ic.nwpu.edu.cn/ |
| 预约中心 | 1,553,864 | 0 | false | https://art-reservation.nwpu.edu.cn/reservation-back-stage |
| 校车查询 | 1,322,249 | 0 | false | https://it.nwpu.edu.cn/xbgydxxl_xc_gjcskb.htm |
| 空闲教室查询 | 1,169,298 | 0 | false | https://idle-classroom.nwpu.edu.cn/ui/ |
| 教师主页 | 1,006,174 | 0 | false | https://teacher.nwpu.edu.cn/sso/login.jsp |
| 二手市场 | 924,747 | 0 | false | https://secondhand-market.nwpu.edu.cn/ui/ |
| 统一报修 | 762,225 | 0 | false | https://baoxiu.nwpu.edu.cn/sso/login.jsp |
| 校园交通 | 707,025 | 0 | false | https://tczxt.nwpu.edu.cn/App/NWPU_CLMIS/login |
| 知识产权 | 520,607 | 0 | false | https://zscq.nwpu.edu.cn |
| 财务共享中心 | 443,857 | 0 | false | https://uis.nwpu.edu.cn/cas/login |
| 自助打印 | 315,152 | 0 | false | https://print.nwpu.edu.cn/casLogin |
| 组织工作管理 | 273,562 | 0 | false | https://zzgz.nwpu.edu.cn/page/login.jsp |
| 智慧党建 | 267,314 | 0 | false | https://zhdj.nwpu.edu.cn/admin-api/system/auth/caslogin |
| 我的图书馆 | 247,024 | 0 | false | https://opac.nwpu.edu.cn/space/reader/readerHome |
| 统一支付平台 | 240,726 | 0 | false | https://wszf.nwpu.edu.cn/caslogin_zf.aspx |
| 网上办事大厅 | 228,704 | 0 | false | https://ecampus.nwpu.edu.cn/main.html#/ServiceCenter |
| WPS注册 | 218,289 | 0 | false | https://wps.nwpu.edu.cn/ |
| 分析测试中心大型仪器共享 | 214,575 | 0 | false | https://fcdy.nwpu.edu.cn/cf/main/ |
| 迎新系统 | 213,254 | 0 | false | https://yxxt.nwpu.edu.cn |
| 翱翔学堂 | 193,411 | 0 | false | https://uis.nwpu.edu.cn/cas/login |
| 翱翔挚友AI | 186,271 | 0 | false | https://ai.nwpu.edu.cn/ |
| 外事系统 | 182,393 | 0 | false | https://zsws.nwpu.edu.cn/ |
| 任意签 | 175,085 | 0 | false | https://electronic-signature.nwpu.edu.cn/ui/ |
| 离校系统（学生端） | 135,708 | 0 | false | https://lxpc.nwpu.edu.cn/api/newcapec-thirdpart/v1/openApi/sso/login |
| PURE学术成果 | 101,002 | 0 | false | https://pure.nwpu.edu.cn/ |
| 留言板 | 100,439 | 0 | false | https://message-board.nwpu.edu.cn/service/cas |
| 教学质量保障 | 96,998 | 0 | false | https://tingke.nwpu.edu.cn:443/cas/toUrl |
| 上网套餐变更预约 | 93,201 | 0 | false | https://zizhu.nwpu.edu.cn:8900/ |
| 安全教育培训 | 89,405 | 0 | false | https://aqkszr.nwpu.edu.cn/lab-study-front/home |
| 失物招领 | 84,232 | 0 | false | https://lost-found.nwpu.edu.cn/lost-found-pc/ |
| 智慧树 | 74,029 | 0 | 空 | https://uis.nwpu.edu.cn/cas/login |
| 学术科研 | 71,263 | 0 | false | https://tushuguan.nwpu.edu.cn/research |
| 档案管理系统 | 64,842 | 0 | false | https://daxt.nwpu.edu.cn:443/cas/login |
| 知识管理系统 | 58,042 | 0 | false | http://ir.nwpu.edu.cn/cascallback/cascallback |
| 研教质量监测 | 56,735 | 0 | false | https://yjsjyzl.nwpu.edu.cn/sso/login |
| 仪器设备共享 | 55,714 | 0 | false | https://equip.nwpu.edu.cn/home/ |
| 上网账号创建 | 53,937 | 0 | false | https://zizhu.nwpu.edu.cn:8900/sso/ids |
| 5G融合专网申请 | 51,252 | 0 | false | https://apply5gpn.nwpu.edu.cn/sso/cas/index |
| 打车平台 | 51,072 | 0 | false | https://clpt.nwpu.edu.cn/car_control_back/cas/callback |
| (新)化学品综合管理平台（二期） | 48,811 | 0 | false | https://hxpgl2.nwpu.edu.cn/web |
| 差旅平台 | 45,382 | 0 | false | https://clpt.nwpu.edu.cn/grouppc/#/casLogin |
| 户籍管理 | 33,256 | 0 | false | https://huji.nwpu.edu.cn/MLogin.aspx |
| 本科招生宣传管理系统 | 30,650 | 0 | false | https://zsdata.nwpu.edu.cn/auth/zsxc/admin |
| 安全生产监管平台 | 9,853 | 0 | false | https://safe.nwpu.edu.cn |
| 校企异地化信息管理系统 | 4,893 | 0 | false | https://neie.nwpu.edu.cn/#/homepage |
| 签到系统 | 4,521 | 0 | false | https://uis.nwpu.edu.cn/cas/login |
| 学生安全教育系统 | 4,010 | 0 | false | https://xsgl.nwpu.edu.cn/aqjy/sso/login.jsp |
| 安全准入系统 | 3,491 | 0 | false | https://safe.nwpu.edu.cn/gapper/gateway/auth/cas#/login |
| 工大科转 | 2,926 | 0 | false | https://oa-zcgs.nwpu.edu.cn/prod-api//sys/casLoginV2 |
