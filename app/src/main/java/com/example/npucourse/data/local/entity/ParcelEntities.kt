package com.example.npucourse.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 统一包裹模型：多来源（菜鸟 mtop / 手动录入 / 扫码 / 通知解析）聚合到一张表。
 *
 * 已知运单号时用唯一索引归并；取件通知没有单号时保留本地记录 ID。
 * `source` 记录首次入库来源，`lastSource` 记录最近一次更新来源。
 * 电商订单号（拼多多/淘宝）允许为空——柜机件与扫码件可能只有运单号。
 */
@Entity(
    tableName = "parcels",
    indices = [Index(value = ["trackingNumber"], unique = true)]
)
data class ParcelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 快递运单号；菜鸟件的 mailNo，扫码/手动录入的面单号。 */
    val trackingNumber: String?,
    /** 承运商代码：SF/ZTO/YTO/YUNDA/STO/POSTA/UNKNOWN，字符串不硬编码进 DB enum。 */
    val carrierCode: String = "UNKNOWN",
    /** 承运商显示名（韵达快递…），未识别时为空。 */
    val carrierName: String = "",
    /** 关联电商订单号（可空）。 */
    val orderNumber: String? = null,
    /** 首次入库来源：CAINIAO / MANUAL / SCAN / NOTIFICATION。 */
    val source: String,
    /** 最近一次更新来源。 */
    val lastSource: String,
    /** 当前状态：见 [ParcelStatuses]。 */
    val status: String,
    /** 取件码（驿站/柜机），如 48-1-1006。 */
    val pickupCode: String? = null,
    /** 驿站/柜机位置描述。 */
    val stationName: String? = null,
    val stationId: String? = null,
    val lockerNumber: String? = null,
    val compartmentNumber: String? = null,
    val pickupObservedAtMillis: Long? = null,
    /** 入柜/到站时间（epoch millis），0 表示未知。 */
    val arrivedAtMillis: Long = 0,
    /** 取件时间（epoch millis），0 表示未取。 */
    val pickedAtMillis: Long = 0,
    /** 最近一次同步时间（epoch millis）。 */
    val updatedAtMillis: Long,
    /** 物品备注，初次同步时可用物流摘要填充。 */
    val latestRemark: String? = null,
    /** 已取件/异常件归档后不再在待取列表显示，但保留历史。 */
    val isArchived: Boolean = false,
)

/** 单条物流轨迹。 */
@Entity(
    tableName = "parcel_events",
    indices = [Index(value = ["trackingNumber", "happenedAtMillis"])]
)
data class ParcelEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackingNumber: String,
    /** 轨迹发生时间（epoch millis）。 */
    val happenedAtMillis: Long,
    /** 状态描述原文（来自承运商/菜鸟）。 */
    val remark: String,
    /** 该轨迹由哪个来源写入。 */
    val source: String,
)

/** 包裹状态机（字符串常量入库，避免 Room enum 硬绑定；映射自快递鸟 10 态 + 驿站扩展）。 */
object ParcelStatuses {
    const val PRE_TRANSIT = "待发货"
    const val IN_TRANSIT = "运输中"
    const val DELIVERING = "派送中"
    const val IN_STATION = "已到站" // 驿站/柜机入库、待取件
    const val PICKED = "已取件"
    const val PROBLEM = "异常"
    const val UNKNOWN = "未知"

    val ALL = listOf(PRE_TRANSIT, IN_TRANSIT, DELIVERING, IN_STATION, PICKED, PROBLEM, UNKNOWN)

    /** 待取集合（首页红点与提醒的口径）。 */
    val ACTIONABLE = setOf(IN_STATION)

    fun isValid(value: String): Boolean = value in ALL
}

/** 包裹来源标识。 */
object ParcelSources {
    const val CAINIAO = "CAINIAO"
    const val MANUAL = "MANUAL"
    const val SCAN = "SCAN"
    const val NOTIFICATION = "NOTIFICATION"
    const val IMPORT = "IMPORT"
}
