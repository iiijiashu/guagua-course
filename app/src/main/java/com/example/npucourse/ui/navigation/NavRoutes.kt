package com.example.npucourse.ui.navigation

import kotlinx.serialization.Serializable

sealed interface Screen {
    @Serializable
    data object Timetable : Screen

    @Serializable
    data object Today : Screen

    @Serializable
    data object Importer : Screen

    @Serializable
    data object Settings : Screen

    @Serializable
    data object ShareExport : Screen

    @Serializable
    data object EmptyClassroom : Screen

    @Serializable
    data object Exam : Screen

    @Serializable
    data object GroupFreeTime : Screen

    @Serializable
    data object CainiaoParcels : Screen

    @Serializable
    data object ParcelCenter : Screen

    @Serializable
    data object ParcelScan : Screen

    @Serializable
    data object Mine : Screen

    @Serializable
    data object NpuService : Screen

    @Serializable
    data object Campus : Screen

    @Serializable
    data object BusSchedule : Screen

    @Serializable
    data object BusBooking : Screen

    @Serializable
    data object SportsVenue : Screen

    @Serializable
    data object IcSpaceBooking : Screen

    @Serializable
    data object IcSeatBooking : Screen

    @Serializable
    data object CardRecharge : Screen

    @Serializable
    data object ThemeStudio : Screen

    @Serializable
    data object NetworkCenter : Screen

    @Serializable
    data object Grades : Screen

    @Serializable
    data class PortalHub(val initialTab: Int = 0) : Screen

    @Serializable
    data class CampusSubSystem(val serviceId: String) : Screen

    @Serializable
    data class CourseEdit(val courseId: Long = 0, val semesterId: Long, val week: Int? = null) : Screen
}
