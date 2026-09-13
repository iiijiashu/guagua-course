package com.example.npucourse.domain.classroom

import com.example.npucourse.domain.model.CampusType

enum class ClassroomDataSource {
    NPU_OFFICIAL_PAGE_CAPTURE,
    OFFLINE_STATIC_CATALOG
}

enum class ClassroomCoverage {
    FULL_CAMPUS,
    BUILDING_ONLY,
    UNKNOWN
}

enum class ClassroomAuthState {
    AUTHENTICATED,
    REQUIRED,
    UNKNOWN
}

enum class ClassroomFreshness {
    FRESH,
    STALE,
    EXPIRED,
    NEVER_SYNCED
}

enum class ClassroomAvailabilityState {
    FREE,
    OCCUPIED,
    UNKNOWN
}

enum class ClassroomSyncError {
    AUTH_REQUIRED,
    NETWORK_UNAVAILABLE,
    ENDPOINT_UNVERIFIED,
    UNSUPPORTED_PAGE,
    PARSE_FAILED,
    SYNC_FAILED,
    INVALID_PAYLOAD,
    PARTIAL_DATA
}

data class ClassroomRoom(
    val roomKey: String,
    val campus: CampusType,
    val buildingCode: String = "",
    val buildingName: String,
    val roomCode: String,
    val roomName: String = roomCode,
    val source: ClassroomDataSource
)

data class ClassroomOccupancyRecord(
    val roomKey: String,
    val week: Int,
    val weekday: Int,
    val occupiedSectionsMask: Int,
    val detailsJson: String = ""
)

data class ClassroomRemotePayload(
    val semesterKey: String,
    val semesterLabel: String,
    val campus: CampusType,
    val source: ClassroomDataSource,
    val coverage: ClassroomCoverage,
    val coverageBuilding: String? = null,
    val capturedAtMillis: Long,
    val rooms: List<ClassroomRoom>,
    val occupancies: List<ClassroomOccupancyRecord>
)

data class ClassroomRefreshRequest(
    val semesterKey: String,
    val semesterLabel: String,
    val campus: CampusType
)

data class ClassroomQuery(
    val semesterKey: String,
    val campus: CampusType,
    val week: Int,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val buildingName: String? = null,
    val limit: Int = 300
) {
    val requestedSectionsMask: Int
        get() = ClassroomSectionMask.fromRange(startSection, endSection)
}

data class ClassroomAvailability(
    val room: ClassroomRoom,
    val state: ClassroomAvailabilityState,
    val occupiedSectionsMask: Int = 0,
    val occupiedDetailsJson: String = ""
)

data class ClassroomSyncStatus(
    val lastAttemptAtMillis: Long? = null,
    val lastSuccessAtMillis: Long? = null,
    val source: ClassroomDataSource? = null,
    val authState: ClassroomAuthState = ClassroomAuthState.UNKNOWN,
    val error: ClassroomSyncError? = null,
    val errorMessage: String? = null,
    val freshness: ClassroomFreshness = ClassroomFreshness.NEVER_SYNCED
)

data class ClassroomAvailabilitySnapshot(
    val rooms: List<ClassroomAvailability>,
    val source: ClassroomDataSource?,
    val coverage: ClassroomCoverage,
    val fetchedAtMillis: Long?,
    val syncStatus: ClassroomSyncStatus
)

object ClassroomSectionMask {
    const val MIN_SECTION = 1
    const val MAX_SECTION = 13

    fun fromRange(startSection: Int, endSection: Int): Int {
        require(startSection in MIN_SECTION..MAX_SECTION) { "startSection must be 1..13" }
        require(endSection in startSection..MAX_SECTION) { "endSection must be startSection..13" }
        var result = 0
        for (section in startSection..endSection) {
            result = result or (1 shl (section - 1))
        }
        return result
    }

    fun isOccupied(mask: Int, requestedMask: Int): Boolean = mask and requestedMask != 0

    fun isValid(mask: Int): Boolean = mask >= 0 && mask and VALID_MASK.inv() == 0

    private val VALID_MASK: Int = (1 shl MAX_SECTION) - 1
}
