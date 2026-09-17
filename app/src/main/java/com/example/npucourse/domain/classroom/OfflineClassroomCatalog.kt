package com.example.npucourse.domain.classroom

import com.example.npucourse.domain.model.CampusType

/**
 * A small navigation aid, not a claim that the listed rooms are exhaustive or vacant.
 * Without a successful official snapshot every entry must remain UNKNOWN.
 */
object OfflineClassroomCatalog {
    fun rooms(campus: CampusType): List<ClassroomRoom> = when (campus) {
        CampusType.CHANG_AN -> fromBuildings(
            campus,
            mapOf(
                "教学东楼A座" to listOf("A-101", "A-102", "A-201", "A-202", "A-301"),
                "教学东楼B座" to listOf("B-101", "B-102", "B-201", "B-202", "B-301"),
                "教学东楼C座" to listOf("C-101", "C-102", "C-201", "C-202", "C-301"),
                "教学西楼A座" to listOf("西A-101", "西A-102", "西A-201", "西A-202"),
                "教学西楼B座" to listOf("西B-101", "西B-102", "西B-201", "西B-202"),
                "玛丽女王学院楼 (QM)" to listOf("玛院-101", "玛院-102", "玛院-201", "玛院-202")
            )
        )

        CampusType.YOU_YI -> fromBuildings(
            campus,
            mapOf(
                "公字楼" to listOf("公-101", "公-102", "公-201", "公-202"),
                "毅字楼" to listOf("毅-101", "毅-102", "毅-201", "毅-202"),
                "诚字楼" to listOf("诚-101", "诚-102", "诚-201", "诚-202"),
                "阶梯教室" to listOf("阶一", "阶二", "阶三", "阶四")
            )
        )

        CampusType.TAI_CANG, CampusType.CUSTOM -> emptyList()
    }

    private fun fromBuildings(
        campus: CampusType,
        buildings: Map<String, List<String>>
    ): List<ClassroomRoom> = buildings.flatMap { (building, roomCodes) ->
        roomCodes.map { roomCode ->
            ClassroomRoom(
                roomKey = "${campus.name}|$building|$roomCode",
                campus = campus,
                buildingName = building,
                roomCode = roomCode,
                source = ClassroomDataSource.OFFLINE_STATIC_CATALOG
            )
        }
    }
}
