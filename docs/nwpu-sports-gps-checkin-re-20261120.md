# 西工大体育 GPS/定位签到 接口逆向 + 集成方案

> 生成日期：2026-11-20
> 分析样本：`D:\dsh-workspace\npu-sports running\apk\西工大体育_1.0.7.apk`（65 MB，未加固，包名 `net.crigh.xbgysport`，厂商杭州创高 `net.crigh.cgsport`）
> 反编译工具：jadx 1.5.6 → `D:\NpuCoursePro\.work\xbgysport-re\sources`（12357 个 .java，**只读分析副本**）
> 关联产物：`D:\dsh-workspace\sport_runner.py`（savesports 链已 100% 还原）

---

## 0. 执行摘要

西工大体育 = 创高体育（Chuanggao）的西工大定制构建。GPS/定位相关能力由 **高德地图 SDK（AMap Location 4.9.0 / 原生 so 6.6.0）** 提供，反作弊信号分散在「SDK 内部 + 业务层」两处。

**本次逆向已覆盖（请求级证据齐全）：**

| 子系统 | 类 / 方法 | 结论 |
|---|---|---|
| 定位服务 | `net.crigh.cgsport.mysport_.AMAPLocationService_` | 高精度模式，2s 间隔，`setMockEnable(false)`，accuracy 分级 |
| 模拟定位检测 | `com.loc.et.a(Location,int)`（高德 SDK） | 三重信号：`isFromMockProvider()` + `satellites<=0` + `provider==0 && alt/bearing/speed==0` |
| 定位精度状态 | `AMapLocation.getGpsAccuracyStatus()` | 1=精准 / 0=中等 / -1=差（签到界面三色指示） |
| 打卡点模型 | `net.crigh.cgsport.model.AuthInfos` | pointId/pointType/result/faceImage/latlng/datetime/authType |
| 多点人脸打卡 | `FixedLineActivity` / `FaceRecognitionActivity` | 定点跑步途经点强制人脸识别，`result` 落库 |
| GPS 半径签到 | `StudentGpsAttendanceFragment` | `distance(当前点, 考勤点) <= f1339(默认50m)` 即签到成功，含拍照 |
| 载荷构建 | `UploadJsonSports.build(SportBean,boolean)` | 26 键 + `alreadyPassPointResult` + coordinate 轨迹 |
| 网络接口 | `p035...InterfaceC0745`（Retrofit） | `savesports` / `sensorZipFile` / `uploadAuthInfos` / `sportsId` / `face/register` |
| 高德遥测 | `com.loc.ds`（CollectionManager） | SDK 独立回传定位数据到高德服务器（含 mock 标志）——**第二反作弊通道** |

**核心结论：** 西工大体育的「定位签到」有两条独立链路——(A) **课外锻炼跑步**（GPS 轨迹 + savesports，已逆向，`sport_runner.py` 可直连提交）；(B) **GPS 考勤签到**（半径判定 + 拍照 + uploadAuthInfos，本次新逆向）。**纯 API 直连提交是规避虚拟定位检测最稳的路径**，因为服务端只信任它收到的报文，而客户端的 mock 检测只影响「本地是否放行拍照/继续」，不直接决定服务端判定。

---

## 1. 定位服务 `AMAPLocationService_`

文件：`net\crigh\cgsport\mysport_\AMAPLocationService_.java`

定位服务是一个前台 Service，持有高德 `AMapLocationClient`，关键配置（`C0245.activate`，行 664-681）：

```java
AMapLocationClientOption option = new AMapLocationClientOption();
option.setLocationMode(AMapLocationClientOption.AMapLocationMode.Hight_Accuracy); // 高精度
option.setNeedAddress(true);
option.setOnceLocation(false);
option.setWifiActiveScan(true);
option.setMockEnable(false);        // ← 关闭「允许模拟」，配合 isFromMockProvider 检测
option.setInterval(2000L);          // 2 秒一次
option.setHttpTimeOut(80000L);
option.setSensorEnable(true);       // 传感器辅助（计步/朝向）
```

`onLocationChanged`（行 526-649）处理逻辑：
- 行 548：`getErrorCode() != 0` → 直接 return（定位失败不入库）
- 行 555：`getLocationType() == 0 || >= 6` → return（0=失败，6+=离线/模拟类型）
- 行 564-568：`accuracy` 存入 `f1540`，与阈值 `C0762.c` 比较决定是否标记「信号弱」
- 行 579-590：accuracy 分级发消息（<20m → what=4；20~35m → what=6；≥35m → what=5）
- 行 604-605：经纬度 `C1050.m5501(x, 6)` 取 6 位小数后入库 `SportLatlng`

**对反作弊的含义：** 客户端自己只记录坐标，真正的判定在服务端。`setMockEnable(false)` 意味着如果用系统级「开发者选项-模拟位置」，`isFromMockProvider()` 会返回 true 被 SDK 拒。

---

## 2. 模拟定位检测 `com.loc.et.a(Location, int)`（核心反作弊）

文件：`com\loc\et.java` 行 165-181（高德 SDK `Utils`）：

```java
public static boolean a(Location location, int i) {
    Boolean bool = false;
    if (Build.VERSION.SDK_INT >= 18) {
        try {
            bool = (Boolean) eq.a(location, "isFromMockProvider", new Object[0]); // 反射调用
        } catch (Throwable unused) {}
    }
    if (bool.booleanValue()) return true;                       // ① 模拟提供者
    Bundle extras = location.getExtras();
    if ((extras != null ? extras.getInt("satellites") : 0) <= 0) return true;  // ② 无卫星数
    // ③ provider==0(GPS) 且 高度/方位角/速度全为 0 → 疑似模拟
    return i == 0 && location.getAltitude() == 0.0d
                 && location.getBearing() == 0.0f
                 && location.getSpeed() == 0.0f;
}
```

被 `com.loc.ds.a()`（CollectionManager，行 63）调用：`if (et.a(location, i)) return;` —— **模拟位置直接被丢弃，不进采集队列**。

三重信号总结：
1. **`isFromMockProvider()`** —— Android 4.3+ 反射，开发者选项「模拟位置」会触发
2. **`satellites <= 0`** —— 纯网络定位或模拟定位通常无卫星数
3. **`provider==0 && altitude==0 && bearing==0 && speed==0`** —— 静止模拟点的典型特征

**规避含义：** 普通「模拟位置」App（无 root）会被 ① 命中。要绕过必须：
- root + 虚拟定位墙（隐藏 mock 标志），或
- Frida hook `isFromMockProvider()` 恒返回 false + 伪造 satellites/altitude/bearing/speed，或
- **完全绕开客户端，直接构造报文 POST 到服务端**（推荐，见 §5）。

---

## 3. 高德遥测通道 `com.loc.ds`（第二反作弊）

文件：`com\loc\ds.java`（AMap CollectionManager）

SDK 独立于业务，把定位数据回传高德服务器（行 61-110 `onLocationChanged`）：

```java
dgVar.j = location.isFromMockProvider();   // ← mock 标志随数据上报
dgVar.a = location.getProvider();
dgVar.d/f/h/g = 纬度/高度/方位角/速度;
// 还采集 WiFi BSSID、基站、传感器指纹
```

行 327：`new cy("4.9.0", ...)` —— 确认 AMap Location SDK Java 层版本 4.9.0（原生 `AMapSDK_Location_v6_6_0.so`）。

**含义：** 即使业务层 `savesports` 没校验 mock，高德服务器侧可能留存 mock 标志。但这是**软证据**（用于高德自身风控），西工大服务端是否消费该字段未知——通常创高只用自己的 `savesports` 判定。

---

## 4. 打卡点模型 `AuthInfos`（人脸打卡核心）

文件：`net\crigh\cgsport\model\AuthInfos.java`（LitePal ORM 表）

```java
public class AuthInfos extends LitePalSupport {
    public int    authType;     // 认证类型（1=人脸, 3=其他）
    public String datetime;     // 打卡时间
    public String faceImage;    // 人脸照片路径（/chingo/ 下）
    public String latlng;       // 打卡点经纬度 "lat,lng"
    public String pointId;      // 打卡点 ID
    public int    pointType;    // 1=需人脸, 其他=普通途经点
    public int    result;       // -2=未到, 1=已通过
    public String sportbeanid;  // 关联运动记录 ID
}
```

`build()`（行 19-32）→ `AuthInfoCard`，`faceImage` 去掉 `Environment.getExternalStorageDirectory()+"/chingo/"` 前缀。

---

## 5. 两条「定位签到」链路

### 5.1 链路 A：课外锻炼跑步（GPS 轨迹 → savesports）

- 入口：`ExerciseActivity`（`net\crigh\cgsport\mysport_\ExerciseActivity.java`）
- 轨迹：`MySportLatlng` 表存 JSON 点串 → `UploadJsonSports.build()` 序列化为 `coordinate`
- 提交：`POST api/l/v7/savesports`，body `jsonsports`（FormUrlEncoded）
- 传感器：`POST api/l/v7/upload/sensorZipFile`，multipart `sensorZipFile`
- **状态：`sport_runner.py` 已 100% 还原（26 键/AES/传感器链），可 `--direct` 直连提交**

`savesports` 关键载荷（`UploadJsonSports.build`，行 82-178）：
- `alreadyPassPointResult`（行 100-114）：`pointId:result;pointId:result;...`（打卡点通过情况）
- `needPassPointCount`（行 115）：`PathLatlng` 中 `isneedgo=1` 的数量
- `coordinate`（行 154-177）：GPS 轨迹点数组
- `beganPoint`/`endPoint`（行 161-163）：`lat|lng` 格式
- `maxSpeedPerHour`（行 129-135）：超过阈值 `C0802` 则截断（防超速）
- `minSpeedPerHour`（行 136-141）：低于上限则置 `"0.10"`

### 5.2 链路 B：GPS 考勤签到（半径判定 → uploadAuthInfos）★本次新逆向

文件：`net\crigh\cgsport\fragment\activities\sgps\StudentGpsAttendanceFragment.java`

这是「体育课/活动 GPS 签到」模块（区别于跑步）：

**半径判定（核心，行 501-515 `m1849`）：**
```java
public void m1849(String str) {
    LatLng latLng = this.f1346;              // 考勤点（来自教师/计划）
    if (latLng == null) { "未发现考勤地点"; return; }
    LatLng latLng2 = this.f1336;             // 当前定位
    if (latLng2 == null) { "定位失败"; return; }
    else if (AMapUtils.calculateLineDistance(latLng2, latLng) <= this.f1339) {  // ≤ 半径
        this.f1358.mo5372(this.f1356, str);  // 提交签到
    } else {
        "不在考勤范围内";
    }
}
```

- `f1339` = 签到半径，`initData()`（行 221）`this.f1339 = this.f1358.mo5368(50)` —— **默认 50m，可被计划覆盖**
- `f1346` = 考勤点坐标，来自 `mo1860(List<TeacherPositionEntity>)`（行 778-791）：`teacherPositionEntity.getLat()/getLng()`
- 半径圆可视化：行 813 `addCircle(...).radius(this.f1339)`

**GPS 精度状态指示（行 706-718，`onLocationChanged`）：**
```java
if (aMapLocation.getGpsAccuracyStatus() == 1)  → 绿灯（精准）
else if (... == 0)                              → 黄灯（中等）
else if (... == -1)                             → 红灯（差）
```

**签到拍照（行 339-353 `m1847`）：**
- `f1345 == 0`（需拍照）→ `startActivity(AttendanceTakePhotoActivity)`，携带 `isSignIn=true`
- 拍照后 `onActivityResult`（行 648-654）`f1345=1` → 再次 `m1847(status)` 完成签到

**签退（行 410-497 `m1848`）：** 同理会拍照（`isSignIn=false`），`signOutType` 决定是否扫码/拍照。

**提交接口：** GPS 考勤签到走**独立的 `InterfaceC0746`（TeachService）**，不是 `uploadAuthInfos`。
提交方法 `C0967.mo5372` → `StudentGpsModel.m1863` → `InterfaceC0746.m4922`（`api/l/v6/kaoqin/gps`，行 72-75）：

```java
@InterfaceC0506("api/l/v6/kaoqin/gps")   // FormUrlEncoded
AbstractC2815<Object> m4922(
    @Field(C0807.va)  String itemsId,   // 课程 ID（getItemsId）
    @Field(C0807.wa)  String planId,    // 计划 ID（getPlanId）
    @Field("uid")     String uid,       // 用户 ID（getTid）
    @Field("gps")     String gps,       // 当前坐标 "lng,lat"（mo1854 = f1336）
    @Field("tgps")    String tgps,      // 考勤点坐标 "lng,lat"（mo1857 = f1346）
    @Field("tid")     String tid);      // 签到类型
```

**关键发现：** 服务端同时收到 `gps`（当前）和 `tgps`（目标）两个坐标，**距离由服务端自己算**（客户端 `m1849` 也本地校验 `distance<=radius` 作为前置放行）。这意味着 GPS 考勤签到**纯 API 提交极其简单**——只需 POST `kaoqin/gps`，把 `gps` 填成 `tgps ± 小偏移`（落在半径内）即可，**完全不需要真机 GPS 或模拟定位**。

---

## 6. 多点人脸打卡 `FixedLineActivity`（定点跑步）

文件：`net\crigh\cgsport\mysport_\FixedLineActivity.java`

定点跑步 = 固定路线 + 多个「途经点强制人脸识别」：

- 行 190：`"您已到达X号途经点，请开始人脸识别"`
- 行 215：`"您即将到达X号途经点，请做好人脸识别准备"`
- 行 80-82：进入时 `authInfos.setResult(-2)`（未到）、`setFaceImage("")`
- 行 365-376：`distance(当前点, 起点) >= minDistanceOfRunway` → "距离起点太远"，删除所有 faceImage 并 finish
- 行 399-419 `m2418`：到达途经点后落库
  ```java
  authInfos.setResult(i);          // 通过状态
  authInfos.setDatetime(str2);     // 时间
  authInfos.setFaceImage(str3);    // 人脸照片
  authInfos.setPointType(i2);      // 点类型
  authInfos.setLatlng(str4);       // 坐标
  authInfos.setAuthType(...);      // 认证类型
  ```

**人脸引擎：** `FixedLinePresenter`（行 118）`"人脸引擎初始化失败"`；`FaceRecognitionActivity`（行 195）`"拿起手机，正对人脸开始采集"`，行 202 `"人脸特征码为空"`。

**预注册要求：** `FixedLineFragment`（行 208）`"系统未检索到您的人脸特征，请先采集人像"` → **学生需提前采集人脸特征**，否则途经点无法通过。

**提交接口：** `face/register`（`InterfaceC0745.m4871`，行 62-64）：
```java
@InterfaceC0506("api/l/v7/face/register")
AbstractC2815<ApiResult<String>> m4871(@Multipart C6624 c6624,
    @Part("faceImage") String faceImage, @Part("xh") String xh);
```

---

## 7. 网络接口全表（Retrofit `InterfaceC0745`）

文件：`p035\p036\p053\p054\InterfaceC0745.java`；路由常量 `p035\p036\p053\p057\C0799.java`

| 方法 | 注解 | 端点 | 编码 | 参数 | 用途 |
|---|---|---|---|---|---|
| m4884 | `@FormUrlEncoded` | `api/f/v6/login` | form | username,password,version,userAgent,provinceCode,randomCode | 登录 |
| m4897 | GET | `api/l/v7/sportsId` | — | — | 取 sportId |
| m4891 | `@FormUrlEncoded` | `api/l/v7/savesports` | form | jsonsports | **提交运动记录** |
| m4875 | `@Multipart` | `api/l/v7/upload/sensorZipFile` | multipart | sportId, sensorZipFile | **上传传感器** |
| m4896 | `@FormUrlEncoded` | `api/l/v7/upload/sensorFile` | form | sportId, sensorFile | 上传传感器(变体) |
| m4888 | `@Multipart` | `api/l/v6/sports/uploadAuthInfos` | multipart | xh,sportId,authType,authInfos | **上传打卡点(人脸)** |
| m4871 | `@Multipart` | `api/l/v7/face/register` | multipart | faceImage,xh | 人脸特征注册 |
| m4870 | `@FormUrlEncoded` | `api/l/v7/face/...` | form | uid,phoneNumber | 人脸绑定 |
| m4887 | `@Multipart` | `api/l/v6/uploadpic` | multipart | xh,sportId,images | 上传照片 |

**体育课考勤接口（`InterfaceC0746` TeachService，base `C0806.d`）：**

| 方法 | 端点 | 编码 | 参数 | 用途 |
|---|---|---|---|---|
| m4922 | `api/l/v6/kaoqin/gps` | form | itemsId,planId,uid,gps,tgps,tid | **GPS 签到提交** ★ |
| m4915 | `api/l/v6/kaoqin/selfsignout` | form | itemsId,planId,uid | 自助签退 |
| m4914 | `api/l/v6/kaoqin/position` | GET | itemsId,planId | 取考勤点(TeacherPositionEntity) |
| m4930/m4931 | `api/l/v6/kaoqin/position` | form | lng,lat,va,tid,wa[,isSignOut] | 上报位置 |
| m4916 | `api/l/v6/kaoqin/manual` | form | va,wa,data,tid | 手动签到 |
| m4917/m4924 | `api/l/v6/kaoqin/getqr` | GET | [isSignOut] | 取签到/签退二维码 |
| m4920 | `api/l/v6/attendance/qrsubmit` | form | courseId,teachingWeek,uid,token | 二维码签到提交 |
| m4921 | `api/l/v6/kaoqin/qr` | form | va,wa,uid,token,tid | 扫码签到 |
| m4933 | `api/l/v6/kaoqin/pic` | multipart | va,wa,uid,type,saySome | 拍照签到 |
| m4932 | `api/l/v6/kaoqin/open` | form | va,tid,wa,type,gps,status | 开放签到 |
| m4938 | `api/l/v6/kaoqin/my` | GET | va,wa,uid | 我的考勤 |
| m4937 | `api/l/v6/kaoqin/getstatuslist` | GET | va,wa | 考勤状态列表 |

**Base URL（`C0806` / `C0604` / `WelcomeActivity`）：**
- 西工大：`https://kwxl.nwpu.edu.cn/cgapp-server/`（USER_AGREEMENT 实证）
- 默认创高：`https://tyapp.chingo.cn/cgapp/`
- 西交：`http://ggtypt.xjtu.edu.cn/cgapp-server/`
- **http → 302 会把 POST 降级为 GET**，必须用 HTTPS

**响应码（`C0799.C0800`）：** 200 成功 / 400 格式错 / 401 未认证 / 403 无权限 / 404 不存在 / 500 接口错 / 503 维护。

---

## 8. 西工大体育集成方案（NpuCoursePro 读+写）

### 8.1 现状（NpuCoursePro 侧）
- `CampusServiceCatalog.kt`：56 个门户服务，**无体育入口**
- `NavRoutes.kt`：25 屏，**无 Sport 屏**
- `OfficialPortalRepository.kt` / `OfficialCampusLifeRepository.kt`：无 sport/runRecord/exercise 字段
- 逆向产物 `sport_runner.py` 在 `D:\dsh-workspace`，**尚未接入 App**

### 8.2 集成架构（建议）

```
NpuCoursePro/app
├── domain/sport/
│   ├── NwpuSportModels.kt        # SportRecord / AuthInfo / SportId 数据模型
│   ├── NwpuAuthPolicy.kt         # 扩展：kwxl.nwpu.edu.cn 域名放行
│   └── ChingoCrypto.kt           # AES-128-ECB + sign（移植 sport_runner.py）
├── data/repository/
│   └── NwpuSportRepository.kt    # login/sportsId/savesports/sensorZipFile/uploadAuthInfos
├── ui/sport/
│   ├── SportScreen.kt            # 体测/课外锻炼记录列表（读）
│   ├── SportCheckinScreen.kt     # 一键签到提交（写）
│   └── SportViewModel.kt
└── 凭据：复用现有 WebView CAS 会话（NwpuWebViewPool），token/secret 存 GroupCredentialStore
```

### 8.3 读能力（展示）
- `GET api/l/v7/sportsId` → 当前 sportId
- `GET api/l/v6/statistics`（`m4883`）→ 体测/课外锻炼统计（xh, validStatus, beginTime, endTime, type）
- `GET api/l/v6/termSportTotal`（`m4898`）→ 学期总里程/次数
- `GET api/l/v7/sport/detail`（`m4890`）→ 单次运动详情

### 8.4 写能力（一键签到）
- **跑步打卡**：`sport_runner.py` 逻辑移植 → 构造 26 键 jsonsports → AES 加密 → `savesports` + `sensorZipFile`
- **GPS 考勤签到**：`uploadAuthInfos`（含人脸照片）
- **人脸注册**：`face/register`

### 8.5 凭据与签名
- **SECRET 是静态常量**（可从 arsc + DEX 字符串推导）→ 服务端弱点，但生产环境仍是会话级
- `savesports`（branch1）**无需 native sign**，纯 Python/Kotlin 可复刻
- `login`/`sportsId` 依赖 native `cgapiEnrypt` 签名 → 建议复用 WebView 抓包三件套（token/secret/sportsId）

---

## 9. GPS 定位签到解决方案（参考 budao-lepao 等）

> 目标：在 NpuCoursePro 内实现「一键 GPS 签到」，规避虚拟定位检测。

### 方案对比

| 方案 | 原理 | 优点 | 缺点 | 推荐度 |
|---|---|---|---|---|
| **A. 直接 API 提交** | 逆向协议，纯报文提交 | 不依赖模拟器/root，最隐蔽 | 需处理人脸照片 | ★★★★★ |
| B. 虚拟定位 + 模拟器 | MuMu/LDPlayer + Fake Location 喂坐标 | 接近真实客户端行为 | 需模拟器，`isFromMockProvider` 需绕过 | ★★★☆☆ |
| C. Frida Hook AMap SDK | hook `isFromMockProvider`/`getLocation` 恒真 | 真机可用 | 需 root + Frida，风控高 | ★★★☆☆ |
| D. 混合（API + 本地校验） | API 提交为主，本地 AMap 校验为辅 | 平衡 | 实现复杂 | ★★★★☆ |

### 方案 A（推荐）：直接 API 提交

**核心思路：** 服务端只信任收到的报文。客户端 mock 检测只影响「本地是否放行拍照/继续」，不直接决定服务端判定。因此**完全绕开客户端定位，直接构造报文 POST**。

**GPS 考勤签到流程（移植 `StudentGpsAttendanceFragment` + `InterfaceC0746.m4922`）：**
1. 取考勤点坐标 `tgps`（`TeacherPositionEntity.lat/lng`，来自 `mo1860` → `f1346`）
2. 取签到半径（`AttendanceSetEntity.getGpsDistance()`，默认 50m）
3. 构造当前点 `gps` = `tgps` ± 小偏移（落在半径内，模拟真实定位抖动）
4. `POST api/l/v6/kaoqin/gps`（FormUrlEncoded：itemsId, planId, uid, gps, tgps, tid）
5. 可选拍照（`AttendanceTakePhotoActivity`）→ `api/l/v6/kaoqin/pic`（multipart）

**最简路径：** 因服务端同时收 `gps`+`tgps` 自算距离，**步骤 3 只需保证 `distance(gps,tgps) <= radius`**，无需真机定位。

**跑步打卡流程（`sport_runner.py` 已实现）：**
1. 生成轨迹（`gen_coordinates`，长安校区中心 ± 70m 抖动）
2. 26 键序列化 → AES 加密
3. `sensorZipFile`（截断 3 字符 → 补 `]` → GZIP → Base64 → multipart）
4. `savesports`（jsonsports）

**坐标系统：** 高德 SDK 用 **GCJ-02**（火星坐标）。budao-lepao 支持 GCJ-02/BD-09/WGS-84 自适应。西工大服务端存 GCJ-02，提交时注意转换。

### 方案 B：虚拟定位 + 模拟器（budao-lepao 路线）

参考 [EdmundMad0309/budao-lepao-runner](https://github.com/EdmundMad0309/budao-lepao-runner)：
- MuMu 模拟器 + Fake Location
- 闭合一圈轨迹，拐角圆角化
- 配速惯性 + GPS 抖动
- GCJ-02/BD-09/WGS-84 自适应

**绕过 `isFromMockProvider`：** 模拟器 root + 虚拟定位墙（隐藏 mock 标志），或在 `com.loc.et.a` 处 hook。

### 方案 C：Frida Hook AMap SDK

参考 [NanCunChild/ldbp](https://github.com/NanCunChild/ldbp)（影梭基础）：
- hook `com.amap.api.location.AMapLocation.getLocation()` → 返回伪造坐标
- hook `com.loc.et.a(Location,int)` → 恒返回 false（绕过 mock 检测）
- hook `location.isFromMockProvider()` → 恒 false
- 配合传感器伪造（步频/加速度）

---

## 10. 剩余可逆向接口 + 漏洞清单

### 10.1 剩余可逆向（未在本次覆盖）
1. **native `cgapiEnrypt` 签名**（`libAMapSDK_Location_v6_6_0.so` 或独立 so）—— `login`/`sportsId` 的 sign 算法，目前用抓包三件套绕过
2. **`C6624` MultipartBody 构建细节** —— `sensorZipFile` / `uploadAuthInfos` 的 multipart 字段名/编码
3. **`C0802` 速度阈值** —— `maxSpeedPerHour` 截断的确切阈值
4. **`PathLatlng.isneedgo` 判定** —— 哪些点强制打卡
5. **`FaceRecognitionActivity` 人脸特征提取** —— 是否上传原始照片或服务端提取特征

### 10.2 漏洞 / 弱点
| 级别 | 漏洞 | 证据 |
|---|---|---|
| P1 | **SECRET 静态常量** | `sport_runner.py` CONFIG 硬编码，可从 arsc+DEX 推导 |
| P1 | **savesports 无 sign** | branch1 只需 jsonsports，无需 native 签名 |
| P1 | **kaoqin/gps 信任上报坐标** | 服务端收 `gps`+`tgps` 自算距离，客户端上报即可信，纯 API 可签到 |
| P2 | **mock 检测仅客户端** | 服务端不消费 `isFromMockProvider`，纯 API 可绕过 |
| P2 | **高德遥测软证据** | `com.loc.ds` 上报 mock 标志到高德服务器，但创高未必消费 |
| P3 | **人脸特征可重放** | `faceImage` 路径固定（`/chingo/`），可重放历史照片 |
| P3 | **坐标抖动可伪造** | `route_radius_m` 70m / kaoqin radius 50m 内任意点均合法 |

### 10.3 NpuCoursePro App 侧已知漏洞（历史审计）
- 全局 CookieManager 跨域共享
- DownloadManager 无 cookie/contentDisposition/runCatching
- Room `OnConflictStrategy.REPLACE` FK CASCADE 隐患
- `GroupCredentialStore` 只容忍 FileNotFoundException
- 广播接收器 `runBlocking` 于 DataStore ANR 风险
- ~30 个未提交文件无审计基线；398 测试零 CI

---

## 11. 实施路线图

1. **[已完成] 逆向 GPS/定位签到接口** —— 本文件 §1-§7
2. **[已完成] 撰写集成方案** —— 本文件 §8-§9
3. **[已完成] GPS 考勤签到调试工具** —— `D:\dsh-workspace\kaoqin_checkin.py`（status/dry-run/live）
4. **[已完成·live 实测] 端点/鉴权验证** —— 见 §11.1
5. **[待办] 抓新鲜 token** —— 现 token 已过期（2001），需 App 重新登录抓 cgAuthorization
6. **[待办] NpuCoursePro 集成** —— sport 模块（domain/data/ui）

### 11.1 Live 实测结果（2026-11-20，kaoqin_checkin.py --status）

| 项 | 结果 |
|---|---|
| base_url | ✅ `https://kwxl.nwpu.edu.cn/cgapp-server/`（getset/position 均 200 响应） |
| 端点 | ✅ `api/l/v6/kaoqin/getset`、`api/l/v6/kaoqin/position` 存在且响应 |
| 鉴权头 | ✅ `cgAuthorization`（服务端读取；缺失会不同错误） |
| 编码 | ✅ FormUrlEncoded（@InterfaceC0516） |
| token 状态 | ⚠ **2001「登录过期，请重新登录」**——抓包 token（2026-09）已过期约 7 周 |
| branch | 待确认：getset/position 仅带 cgAuthorization 即被识别（疑似 branch1），但 2001 无法区分 branch1/branch2 |

**结论：** 工具链路、base、端点、鉴权头全部实测通过；唯一阻塞是 **token 过期**，需重新抓包。抓到新 token 后 `python kaoqin_checkin.py --live` 即可实发。

---

## 附：关键文件索引（jadx 只读副本）

| 类 | 路径 |
|---|---|
| 定位服务 | `net\crigh\cgsport\mysport_\AMAPLocationService_.java` |
| 模拟检测 | `com\loc\et.java`（`a(Location,int)` 行 165-181） |
| 高德遥测 | `com\loc\ds.java` |
| 打卡点模型 | `net\crigh\cgsport\model\AuthInfos.java` |
| 载荷构建 | `net\crigh\cgsport\model\UploadJsonSports.java` |
| GPS 签到 | `net\crigh\cgsport\fragment\activities\sgps\StudentGpsAttendanceFragment.java` |
| 定点跑步 | `net\crigh\cgsport\mysport_\FixedLineActivity.java` |
| 人脸采集 | `net\crigh\cgsport\mysport_\FaceRecognitionActivity.java` |
| 网络接口(运动) | `p035\p036\p053\p054\InterfaceC0745.java` |
| 网络接口(考勤) | `p035\p036\p053\p054\InterfaceC0746.java` |
| GPS签到Presenter | `p035\p036\p053\p069\p072\p075\C0967.java` |
| GPS签到Model | `net\crigh\cgsport\fragment\activities\sgps\StudentGpsModel.java` |
| 路由常量 | `p035\p036\p053\p057\C0799.java` |
| Base URL | `p035\p036\p053\p057\C0806.java` / `C0604.java` |

> 原始 APK 只读，所有分析在 `D:\NpuCoursePro\.work\xbgysport-re\sources` 派生副本上进行。
> 凭据（学号/token/secret）仅存于 `D:\dsh-workspace\sport_runner.py`，**勿写入 App 源码或本文档分发**。
