# 西工大（NWPU）接口逆向总目录

**日期** 2026-11-20　**基线** `57dd2ad`，分支 `codex/course-completion-20260910`
**取证来源** 反编译源码 `D:\NpuCoursePro\.work\xbgysport-re\sources`（创高体育 65MB 未加固样本）+ 已验收的 App 仓库实现（`app/src/main/java/com/example/npucourse`）。
**约定** 每条给出：入口 URL、请求方法/参数、响应信封、字段语义、状态位。字段序按 Gson 声明序。

---

## A. 研修间 / 自习座位（图书馆 IC 空间系统）

- **Origin**：`https://ic.nwpu.edu.cn`　WebVPN 包裹：`https://https-ic-nwpu-edu-cn-443.webvpn.nwpu.edu.cn`
- **Base path**：`/ic-web/`
- **请求头**：`X-Requested-With: XMLHttpRequest`、`lan`（取 `sessionStorage.lang.value`，默认 `1`）、`token`（取 `sessionStorage.userInfo.token`，兼容 Vuex）。
- **响应信封**：`{code, message, data}`，`code=0` 成功。
- **WAF**：`qLx64euN`，由页面内 JS 自动签名 → 所有 fetch 必须在已加载 ic 页的 WebView 内以同源 `fetch` 执行。
- **限流**：同接口短窗 2 次；第 3 次起 `code=1「请求频繁,请稍后重试」`，约 2s 恢复。只读查询退避重试（≤2 次），提交类绝不重发。
- 源码：`data/repository/OfficialIcSpaceRepository.kt`、`domain/campus/IcSpaceBooking.kt`

### A1. 只读查询

| # | 方法 路径 | 参数 | data 结构 / 关键字段 |
|---|---|---|---|
| 1 | GET `auth/address` | — | string = CAS 免密登录页 URL（登录后回跳写 ic-cookie） |
| 2 | GET `roomMenu` | — | `[{kindId, kindName}]` 研修间分类 |
| 3 | GET `reserve` | `sysKind=1&resvDates=YYYYMMDD,YYYYMMDD&kindIds=<id>` | 房间数组，见 A3 |
| 4 | GET `reserve/resvInfo` | `beginDate=yyyy-MM-dd&endDate=…&needStatus=6&page=1&pageNum=50&orderKey=gmt_create&orderModel=desc` | 我的预约数组，见 A4。`needStatus=6`=未开始\|已开始 |
| 5 | GET `seatMenu` | — | 三级树 校区→楼层→区域：`{id,name,remainCount,totalCount}` |
| 6 | GET `reserve` | `sysKind=8&resvDates=…&roomIds=<areaId>` | 座位数组（结构同房间，无人数语义） |
| 7 | GET `creditPunishRec/surPlus` | — | `{ "<kind>":n, "total<kind>":n }`；非 total 键为分项，`total*` 为汇总 |
| 8 | GET `creditRec/getOwn` | `page=1&pageNum=20` | `[{creditKindName,devName,thisUseScore,gmtCreate,memo}]` |
| 9 | GET `home/page/room/idle` | — | `[{name,idelQuantity,totalQuantity}]`（注意拼写 `idelQuantity`） |
| 10 | GET `seat/common/use` | `pastTime=7&sortEnum=RESERVE_DURATION&page=1&pageNum=20` | 常用座（data 可为数组或 `{records:[]}`） |
| 11 | GET `account/getMembers` | `key=<学号或姓名>&page=1&pageNum=10` | `[{accNo,logonName,trueName,localstatus,status}]`；`localstatus/status==2`→不可预约 |
| 12 | GET `reserve/time/expand/duration` | `resvId=<id>` | `{min,max,timeInterval}` 可续时范围 |
| 13 | GET `seatDevice/tempLeave` | `devId=<id>` | 暂离截止（按 devId 键的毫秒） |

### A2. 写操作（提交类，不自动重发）

| # | 方法 路径 | body / 传参方式 | 说明 |
|---|---|---|---|
| 14 | POST `captcha/get` | JSON `{captchaType:"blockPuzzle",clientUid,ts}` | AJ-Captcha 滑块。`repCode=="0000"`；`repData{secretKey,token,originalImageBase64,jigsawImageBase64}` |
| 15 | POST `captcha/check` | JSON `{captchaType,pointJson,token}` | `pointJson=AES-ECB(JSON{x,y},secretKey)`；见 A6 |
| 16 | POST `reserve/bulkAdd` | JSON `{reserveInfoList:[{sysKind:1,appAccNo,memberKind,resvMember[],resvBeginTime,resvEndTime,testName,resvKind:2,resvProperty:0,appUrl,resvDev[],memo,captcha,addServices:[]}]}` | 研修间预约。逐项判 `successfullyInserted`；外层 code=0 仍可能 false |
| 17 | POST `reserve/quickResv?<query>` | **参数走 query string**：`sysKind=32&appAccNo&memberKind&resvMember&resvBeginTime&resvEndTime&testName&captcha&resvProperty=32&resvDev&memo` | 座位预约（与官方 H5 一致，参数在 URL 上） |
| 18 | POST `reserve/time/expand` | JSON `{resvId,duration}` | 续时 |
| 19 | POST `seatOperation/tempLeave` | JSON `{resvId}` | 登记暂离 |
| 20 | POST `reserve/endAhaed`（旧，`{uuid}`）/ `reserve/endReserve`（新，`{resvId}`） | JSON | 提前结束；保留旧拼写 `endAhaed` |
| 21 | POST `reserve/delete` | JSON `{uuid,resvId}` | 取消预约 |

### A3. 房间对象字段（`GET /reserve?sysKind=1` 每项）

```
devId(设备/房间id)  devName(如"研修间1(南501)")  kindId  kindName  labName(楼层/馆区)
minUser  maxUser  onlyView(bool)
openTimes[]: {openStartTime"HH:mm", openEndTime"HH:mm", openLimit(int; bit2=固定整段)}
resvRule: {minResvTime, maxResvTime, earliestResvTime(最远提前分钟), latestResvTime, cancelTime, timeInterval(粒度分钟)}
resvInfo[]: {startTime"yyyy-MM-dd HH:mm:ss", endTime, title}  已占用/停开时段
```
人数规则缺失（无 minUser/maxUser）→ `rulesKnown=false`，UI 拦下防违约。

### A4. 我的预约字段 + resvStatus 位掩码

```
uuid(取消用)  resvId  testName(主题)  resvBeginTime/resvEndTime(epoch ms)
resvDevInfoList[0]{devId,devName,sysKind}  resvMemberInfoList[]{accNo}  resvKind
```
| 位 | 值 | 含义 |
|---|---|---|
| 2 | 未开始 | 仅此位可取消 |
| 4 | 已开始 | 进行中 |
| 16 | 违约 | 记入信用分，界面须显式提示 |
| 128 | 已结束 | |

### A5. sysKind / resvKind 常量

| 常量 | 值 | 用途 |
|---|---|---|
| SYS_KIND | 1 | 研修间查询 |
| SEAT_QUERY_KIND | 8 | 座位查询 |
| SEAT_SUBMIT_KIND | 32 | 座位提交（quickResv 的 sysKind=resvProperty） |
| RESV_KIND_ROOM | 2 | bulkAdd 房间预约 resvKind |

### A6. AJ-Captcha 滑块 AES

- `AES/ECB/PKCS5Padding`，密钥 = `secretKey` 的 UTF-8 字节（128 位），输出 Base64。
- `pointJson = AES(JSON{"x":<310基准x>,"y":5})`；x 由拖动位移按 `310×位移/渲染宽` 换算，y 恒 5。
- `captchaVerification = AES(token + "---" + pointJson明文)`，作为 bulkAdd/quickResv 的 `captcha` 字段。

---

## B. 绩点 / 成绩（翱翔教务成绩单）

- **Origin**：`https://jwxt.nwpu.edu.cn`　WebVPN 包裹：`https://https-jwxt-nwpu-edu-cn-443.webvpn.nwpu.edu.cn`
- **页面**：`/student/for-std/grade/sheet`（SSO 经 `/student/sso-login` 回跳）
- **JSON 路由**：`/student/for-std/grade/sheet/info/{studentToken}`（同域 `fetch`，`credentials:same-origin`；另有 `semester-index`、`index` 变体）
- **studentToken 提取**：路径 `/grade/sheet/(info|semester-index|index)/([A-Za-z0-9_-]{3,64})`，或 DOM 中「学号/Student ID」。
- **信封**：`{code∈{"",0,200}, success, data}`；`data` 可为行数组，或对象含 `semesterId2studentGrades:{term:[rows]}` / `items|grades|records|studentGrades|rows|list`。
- 源码：`data/repository/OfficialGradeRepository.kt`、`domain/academic/GradeModels.kt`、`domain/academic/NwpuGradeCalculator.kt`

### B1. 成绩行字段（多别名，取首个非空）

| 逻辑字段 | 别名 |
|---|---|
| courseName | courseName / courseNameZh / 课程名称 / 课程名 / name / course.nameZh |
| courseCode | courseCode / 课程代码 / 课程号 / 课号 / course.code |
| term | term / semesterName / semesterNameZh / 学年学期 / 学期 / semester |
| score | score / gaGrade / grade / 成绩 / 总评成绩 / 最终成绩 |
| credits | credits / credit / 学分 |
| gradePoint | gradePoint / gp / 绩点 / 课程绩点（≤4.1） |
| courseType | courseType / courseProperty / 课程类别 / 课程性质 |
| moduleName | moduleName / courseModule / 培养方案模块 / 课程归属 |
| examType | examType / takeType / 修读类别 / 考试性质 |
| gradingScale | gradingScale / scoreType / 成绩方式 / 计分制 |
| passed | passed / isPassed / 是否通过（true/1/是/通过/合格/P；false/0/否/不通过/NP） |
| officialGpa | officialGpa / gpa / averageGradePoint / 平均绩点 / 平均学分绩点 |

`recordId`（去重键）：DOM 行 `data-grade-id|data-lesson-id|data-id`，或 JSON `recordId/id/gradeId/lessonId`。

### B2. GPA 计算（教字〔2019〕80号，2019 级起）

**百分制 → 课程绩点**（阈值降序，取首个 `分数≥阈值`）：

| 分数 | ≥95 | ≥90 | ≥85 | ≥81 | ≥78 | ≥75 | ≥72 | ≥68 | ≥64 | ≥60 | <60 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| 绩点 | 4.1 | 3.9 | 3.7 | 3.3 | 3.0 | 2.7 | 2.3 | 2.0 | 1.7 | 1.3 | 0.0 |
| 等级 | A+ | A | A- | B+ | B | B- | C+ | C | C- | D | F |

**五级制 → 绩点**：优秀=4.0 良好=3.0 中等=2.0 及格=1.3 不及格=0.0（估算用代表百分比 95/85/75/65/0）。

**特殊标记**：
- 缺考 = 0.0。
- 不计入 GPA：行政类（中期退课/退课/免修/缓考）、两级制（两级制/二级制/P/NP/通过制/合格制）。
- 加权 GPA = Σ(学分×绩点) / Σ(学分)，仅计有有效学分且可换算的课程。

**重修策略 RetakePolicy**：
- `FINAL_CAP_1`（默认）：补考/重修及格 → 绩点封顶 1.0。
- `FIRST_ATTEMPT_ONLY`：仅取首次原始成绩。
- `HIGHEST_SCORE`：取原始+重修中最高。
- 识别：examType 含「补考/重修」或课程名/成绩后缀 `（补考）/（重修）`；同名同课号按学期时序归组。

**课程筛选 GradeRulePreset**：`NWPU_2019_ALL`（全部）/ `REQUIRED_AND_LIMITED`（必修+限选）/ `EXCLUDE_PUBLIC_AND_PE`（排除公选/通识/体育）/ `CUSTOM`。

### B3. 完整性判定
`totalRows/total` > 已识别数 → 提示「仅部分记录」；分页控件存在 → `partial=true`。DOM 预览与 API 取更完整者，官方 GPA 优先于本地重算。

---

## C. 教务课表 / 考试（翱翔教务）

- **Origin**：`jwxt.nwpu.edu.cn`
- 源码：`domain/importer/NwpuJwxtExtractor.kt`、`NwpuExamWebExtractor`

| 能力 | 页面 | JSON 提取 |
|---|---|---|
| 课表 | `/student/for-std/course-table`（含 `window.dataId`、`#allSemesters` 选择项） | GET `/student/for-std/course-table/semester/{semesterId}/print-data/{dataId}`，`Accept: application/json` |
| 考试 | `/student/for-std/exam-arrange` | 页内 `#exams.exam-table` 可见表 + 未结束标记 |

- `dataId`=学号（`^\d{1,20}$`），`semesterId` 取 `#allSemesters` SELECT 选中值。
- 前缀探测：body 头 4KB 含 `type="password"` / `cas/login` / `统一身份认证` → AUTH_REQUIRED。
- 上限：Content-Length>3MB 或 body>1MB → RESPONSE_TOO_LARGE。

---

## D. 空教室（翱翔教务）

- **Origin**：`jwxt.nwpu.edu.cn`　**页面**：`/student/for-std/room-free`
- 源码：`data/repository/OfficialClassroomRepository.kt`、`OfficialClassroomWebTransport.kt`

| 方法 路径 | 参数 |
|---|---|
| GET `/student/for-std/room-free` | 校区目录（页面） |
| GET `/student/ws/room/get-buildings` | `campusId=<n>&hasDataPermission=false` |
| GET `/student/ws/room-borrow/get-unit-campus` | `campusId=<n>`（节次单位） |
| GET `/student/ws/room/get-rooms` | `buildingId=<n>&hasDataPermission=false&hasUsableDepartPermission=false` |
| POST `/student/ws/room-borrow/free-list` | 唯一带 body 的端点；返回所选节次无排课教室（交集） |

白名单为精确正则匹配（见 `OfficialClassroomWebTransport.allowedRequest`）。主查询给候选集，逐节补查相邻节次。

---

## E. 校车预约

- **Origin**：`hq-bus.nwpu.edu.cn/bs`　页面内 POST 表单到 `/api/`，沿用 Cookie。
- 源码：`data/repository/OfficialBusBookingRepository.kt`

| 命令 | 关键参数 |
|---|---|
| `GetRouteByType` | `type=<VEHICLE_TYPE>&no=<学号>` |
| `GetReserveInfoList` | 路线+日期取班次 |
| `GetMyAppointment` | `YYRGH=<学号>&YYZT=<状态>&no=<学号>`（待核验/待支付分开查） |
| `GetAppointmentOrder` | 提交前查重 |
| `ConfirmAppointment` | 返回订单号 |
| `GetPrePayOrderNo` | 支付状态 |
| `CancelTheReservation` | 取消 |

日期格式 `yyyy/M/d`。空列表 / 受限 / 失败三态区分。

---

## F. 校园卡 / 网费（翱翔门户）

- **Origin**：`https://ecampus.nwpu.edu.cn`　**Base**：`/portal-api/`（门户认证头，同源）
- 源码：`data/repository/OfficialCardAccountRepository.kt`

| 方法 路径 | 字段 |
|---|---|
| `/portal-api/v2/personalData/getMyECard` | `balance, cardStatus, monthBalance, lastExpenditure, lastIncome, appUrl`（appUrl=CAS 免密跳转链） |
| `/portal-api/v2/personalData/getNetworkFeeInfo` | 优先 `accountBalance`/`userBalance`/`residueBalance` |

---

## G. 宿舍电费

- **Origin**：`https://yktapp.nwpu.edu.cn`
- POST `/jfdt/charge/feeitem/getThirdData`，`Content-Type: application/x-www-form-urlencoded;charset=UTF-8`
- 参数：`feeitemid, type, level` + 校区/楼栋/房间分级。绑定宿舍后独立只读查询。缴费走官方网页。
- 源码：`data/repository/OfficialCampusLifeRepository.kt`

---

## H. 菜鸟包裹 / 身份码

- 淘宝登录建立会话，`querypacklist` 返回取件信息；H5 身份接口仅证身份状态，实际身份码走淘宝「我的驿站」。
- 身份码按钮定向包 `com.taobao.taobao`，失败回退淘宝主界面。
- 源码：`data/repository/ParcelAggregationRepository.kt`

---

## I. 认证与网络机制

| 项 | 说明 |
|---|---|
| 统一认证 | `/cas/login`：账号表单 `fm1`、短信表单 `fm2`、扫码模式 3；`changeMenu` 切换；部分流程 MFA。 |
| SSO 回跳 | 教务先落学生首页，再解析 `#/student/for-std/...`。 |
| WebVPN 包裹 | 校外/移动网被网关拦截时切 `https-<host>-443.webvpn.nwpu.edu.cn`；保留 path/query/fragment，仅 HTTPS/443。HTTP→302 会把 POST 降级为 GET，故强制 HTTPS。 |
| 限流 | IC 短窗 2 次，第 3 次 `code=1`；教务/门户各有轮询定时器。 |
| 状态码归类 | 401/403=认证/校方验证；412=需安全验证；429=限流；5xx=可能维护。 |
| 时间窗口（体育 savesports） | 06:00–09:00 / 16:00–22:00，解析失败 fail-closed，`--force` 可忽略。 |

---

## J. 体育（创高体育 net.crigh.xbgysport）— 见专项文档

详表见 `nwpu-sports-gps-checkin-re-20261120.md`。核心：
- `api/l/v7/savesports`（FormUrlEncoded `jsonsports`，AES-128-ECB/PKCS5+Base64，26 键序列化）
- `api/l/v7/upload/sensorZipFile`（multipart GZIP 传感器流）
- `api/l/v6/sports/uploadAuthInfos`（multipart，定点跑步人脸打卡点；`authInfos`=Gson `[AuthInfoCard]`，字段序 datetime/faceImage/latlng/pointId/pointType/result）
- `api/l/v6/kaoqin/gps`（★ GPS 考勤签到；`itemsId/planId/uid/gps/tgps/tid`，坐标 `"lng,lat"` 序）
- 分支1 请求头：`User-Agent: okhttp/3.12.1` + `cgAuthorization`（savesports/kaoqin 无需 native sign）
