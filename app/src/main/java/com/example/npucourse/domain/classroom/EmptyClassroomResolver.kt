package com.example.npucourse.domain.classroom

import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course

data class ClassroomStatus(
    val building: String,
    val roomNumber: String,
    val isFree: Boolean,
    val occupiedBy: String? = null,
    val occupiedSections: String? = null
)

object EmptyClassroomResolver {

    // 西工大长安校区主要教学楼与教室列表
    val changAnClassrooms = mapOf(
        "教学东楼A座" to listOf("A-101", "A-102", "A-103", "A-201", "A-202", "A-203", "A-301", "A-302", "A-401"),
        "教学东楼B座" to listOf("B-101", "B-102", "B-201", "B-202", "B-301", "B-302", "B-401", "B-402"),
        "教学东楼C座" to listOf("C-101", "C-102", "C-201", "C-202", "C-301", "C-302"),
        "教学西楼A座" to listOf("西A-101", "西A-102", "西A-201", "西A-202", "西A-301", "西A-401"),
        "教学西楼B座" to listOf("西B-101", "西B-102", "西B-201", "西B-202", "西B-301", "西B-302"),
        "玛丽女王学院楼 (QM)" to listOf("玛院-101", "玛院-102", "玛院-201", "玛院-202", "玛院-301", "玛院-302", "玛院-401"),
        "学院楼区" to listOf("机电楼101", "动力楼203", "航宇楼305", "自动化楼201", "计算机楼102")
    )

    // 友谊校区教学楼与教室
    val youYiClassrooms = mapOf(
        "公字楼" to listOf("公-101", "公-102", "公-201", "公-202", "公-301", "公-302"),
        "毅字楼" to listOf("毅-101", "毅-102", "毅-201", "毅-202", "毅-301"),
        "诚字楼" to listOf("诚-101", "诚-102", "诚-201", "诚-202"),
        "阶梯教室" to listOf("阶一", "阶二", "阶三", "阶四", "阶五", "阶六")
    )

    /**
     * 计算指定周次、星期与节次范围内的空闲教室
     */
    fun queryFreeClassrooms(
        campus: CampusType,
        selectedBuilding: String?,
        week: Int,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
        allCourses: List<Course>
    ): List<ClassroomStatus> {
        val inventory = if (campus == CampusType.YOU_YI) youYiClassrooms else changAnClassrooms
        val targetBuildings = if (selectedBuilding != null) {
            inventory.filterKeys { it == selectedBuilding }
        } else inventory

        // 筛选出在该周次、星期有课的课程
        val activeCourses = allCourses.filter {
            it.weekday == dayOfWeek && it.isActiveInWeek(week)
        }

        val result = mutableListOf<ClassroomStatus>()

        for ((building, rooms) in targetBuildings) {
            for (room in rooms) {
                // 检查该教室是否被占用
                val occupier = activeCourses.firstOrNull { c ->
                    // 模糊匹配教室号或包含
                    val isRoomMatch = c.room.contains(room) || room.contains(c.room)
                    val isTimeOverlap = maxOf(startSection, c.startSection) <= minOf(endSection, c.endSection)
                    isRoomMatch && isTimeOverlap
                }

                if (occupier != null) {
                    result.add(
                        ClassroomStatus(
                            building = building,
                            roomNumber = room,
                            isFree = false,
                            occupiedBy = occupier.name,
                            occupiedSections = "第${occupier.startSection}-${occupier.endSection}节"
                        )
                    )
                } else {
                    result.add(
                        ClassroomStatus(
                            building = building,
                            roomNumber = room,
                            isFree = true
                        )
                    )
                }
            }
        }

        // 优先展示空闲教室
        return result.sortedWith(compareBy({ !it.isFree }, { it.building }, { it.roomNumber }))
    }
}
