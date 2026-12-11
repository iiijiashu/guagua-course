# 架构与导航图（2026-11-14 升级后）

## 模块架构

```mermaid
flowchart LR
    subgraph UI["UI 层（Compose）"]
        Today["今天 TodayScreen"]
        Timetable["课表 TimetableScreen"]
        Mine["我的 MineScreen（新）"]
        ParcelCenter["包裹中心 ParcelCenterScreen（新）"]
        ParcelScan["扫码 ParcelScanScreen（新）"]
        CampusSvcs["校园服务 NpuServiceScreen"]
        Booking["预约屏（校车/研修间/座位）"]
        Life["校园生活 CampusLifeScreen / 充值"]
        Import["导入 EduImportScreen + 登录对话框"]
        CainiaoLegacy["菜鸟包裹（旧直连屏，保留）"]
    end

    subgraph Domain["领域层"]
        Agg["ParcelAggregationRepository（新）"]
        CampusRefresh["CampusChannelRefresh（10 渠道并发探测）"]
        Sched["RollingAlarmEngine / 提醒协调"]
        Extractors["课表提取器（NWPU/WDU/GMU/矩阵）"]
    end

    subgraph Data["数据层"]
        Room[("AppDatabase v11\nparcels / parcel_events\n+ 原有 9 张表")]
        Cainiao["CainiaoMtop（H5 网关\nmd5 签名）"]
        Prefs["SharedPreferences\nCampusLifeStore / 凭据（Keystore）"]
        MLKit["ML Kit Barcode（bundled 离线）"]
    end

    Mine --> CampusRefresh
    Mine --> Prefs
    ParcelCenter --> Agg
    ParcelScan --> MLKit
    Agg --> Room
    Agg --> Cainiao
    CampusSvcs --> Booking
    Booking --> Room
    Life --> Prefs
    Import --> Extractors
    Today --> Sched
    Timetable --> Room
```

## 页面导航图

```mermaid
flowchart TD
    Boot[启动] --> Today1["底部 Tab：今天"]
    Today1 --- TT["底部 Tab：课表"]
    Today1 --- Mine1["底部 Tab：我的（新）"]
    TT -->|菜单| Services["校园服务聚合页"]
    TT -->|菜单| Import1["导入课表"]
    TT -->|菜单| Exam["考试安排"]
    TT -->|菜单| Group["共同空闲"]
    TT -->|菜单| Settings["设置"]
    Services --> BusS["校车时刻"]
    Services --> BusB["校车预约"]
    Services --> ICS["研修间预约"]
    Services --> ICSeat["座位预约"]
    Services --> Cls["空教室"]
    Services --> Exam2["考试安排"]
    Services --> Life1["校园生活"]
    Services --> PC["包裹中心（新）"]
    Mine1 --> PC
    Mine1 --> BusS & BusB & ICS & ICSeat & Exam2 & Life1
    Mine1 --> Settings
    PC --> Scan["扫码录入（新，相机权限）"]
    PC --> Manual["手动录入对话框（新）"]
    Settings --> CainiaoBind["菜鸟绑定（淘宝 WebView 登录）"]
    CainiaoBind --> CainiaoLegacy
```

## 包裹数据流

```mermaid
flowchart LR
    A["菜鸟 mtop\nquerypacklist"] -->| parcelsWithReport | B["ParcelAggregationRepository"]
    B -->|"upsert/updateStatus\n按运单号去重"| C[("parcels 表")]
    D["扫码（ML Kit）"] -->|parseScanResult| B
    E["手动录入"] -->|recordManual| B
    F["柜机件（丰巢等）"] -.->|不在菜鸟返回| D
    B -->|logisticsEvents 轨迹| G[("parcel_events 表")]
    C --> H["包裹中心 UI\n待取件置顶"]
    B -->|"SyncReport\n丢弃诊断"| H
```

## 数据库迁移与回滚

- v9 → v10 只**新增** `parcels`（`trackingNumber` 唯一索引）与 `parcel_events` 两张表，不触碰旧表。
- v10 → v11 **重建** `parcels` 表：`trackingNumber` 改为可空（手动/扫码录入的柜机件无运单号），并新增 `lockerNumber`、`compartmentNumber`、`pickupObservedAtMillis` 三列（`DatabaseMigrations.kt` 的 `MIGRATION_10_11`）。`parcel_events` 不变。
- 回滚承诺只对 v9 → v10 成立：卸载更新前 `DROP TABLE parcels; DROP TABLE parcel_events;` 并把 schema 版本还原为 9，用户课表/学期/预约数据不受影响。回到 v11 后若再降回 v9，需自行处理 v11 新增的三列与可空 `trackingNumber`（v9 应用按旧列读取，不能直接套用）。
- 菜鸟同步只 upsert/updateStatus，**永不删除**本地录入的包裹行。

## 漏件根因结论（问题 2「有包裹但不显示」）

1. **数据源覆盖**：原实现只查菜鸟驿站体系（`querypacklist`）。丰巢等第三方柜与未入库扫描的件根本不在返回里 → 已由「扫码 + 手动录入」兜底。
2. **解析静默丢弃**：缺 `mailNo` 的条目被 `mapNotNull` 丢掉且无日志 → 已改为 `parseWithReport` 返回丢弃清单，UI 显示诊断卡。
3. **状态判定**：`pickedUp = SIGN || gotDate` 之外的中间态全部归"待取"，派送中/运输中的件此前与驿站件混在一个列表 → 已引入 7 态状态机（`ParcelStatuses`），首页红点口径 = 已到站 + 派送中。
4. **手机号/账号绑定**：驿站入库按面单手机号归属；绑定的淘宝账号与面单号不一致时接口无数据——这是账号侧问题，UI 文案已引导检查。
