package com.example.npucourse

import com.example.npucourse.domain.classroom.ClassroomAvailabilityState
import com.example.npucourse.domain.classroom.ClassroomRefreshRequest
import com.example.npucourse.domain.classroom.ClassroomRemoteResult
import com.example.npucourse.domain.classroom.ClassroomSectionMask
import com.example.npucourse.domain.classroom.EmptyClassroomResolver
import com.example.npucourse.domain.classroom.EndpointUnverifiedClassroomRemoteSource
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassroomOfflineSafetyTest {
    @Test
    fun sectionMaskUsesOnlyTheThirteenSupportedBits() {
        val mask = ClassroomSectionMask.fromRange(1, 13)

        assertEquals((1 shl 13) - 1, mask)
        assertTrue(ClassroomSectionMask.isOccupied(mask, ClassroomSectionMask.fromRange(12, 13)))
        assertFalse(ClassroomSectionMask.isOccupied(
            ClassroomSectionMask.fromRange(1, 2),
            ClassroomSectionMask.fromRange(3, 4)
        ))
        assertTrue(ClassroomSectionMask.isValid(mask))
        assertFalse(ClassroomSectionMask.isValid(1 shl 13))
    }

    @Test
    fun unverifiedRemoteSourceNeverAttemptsOrClaimsARefresh() = runBlocking {
        val result = EndpointUnverifiedClassroomRemoteSource.refresh(
            ClassroomRefreshRequest("2026-autumn", "2026 秋", CampusType.CHANG_AN)
        )

        assertTrue(result is ClassroomRemoteResult.EndpointUnverified)
    }

    @Test
    fun personalTimetableCannotTurnStaticCatalogIntoCampusAvailability() {
        val ownCourse = Course(
            semesterId = 1,
            name = "高等数学",
            room = "A-101",
            teacher = "教师",
            weekday = 1,
            startSection = 1,
            endSection = 2
        )

        val result = EmptyClassroomResolver.queryFreeClassrooms(
            campus = CampusType.CHANG_AN,
            selectedBuilding = "教学东楼A座",
            week = 1,
            dayOfWeek = 1,
            startSection = 1,
            endSection = 2,
            allCourses = listOf(ownCourse)
        )

        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.availability == ClassroomAvailabilityState.UNKNOWN })
        assertTrue(result.none { it.isFree })
    }
}
