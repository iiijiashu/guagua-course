package com.example.npucourse.data.repository

import com.example.npucourse.data.local.dao.ClassroomAvailabilityRow
import com.example.npucourse.data.local.dao.ClassroomDao
import com.example.npucourse.data.local.entity.ClassroomInventoryEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancyEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancySnapshotEntity
import com.example.npucourse.data.local.entity.ClassroomSyncMetadataEntity
import com.example.npucourse.data.local.entity.ClassroomSnapshotRoomEntity
import com.example.npucourse.domain.classroom.ClassroomAuthState
import com.example.npucourse.domain.classroom.ClassroomAvailability
import com.example.npucourse.domain.classroom.ClassroomAvailabilitySnapshot
import com.example.npucourse.domain.classroom.ClassroomAvailabilityState
import com.example.npucourse.domain.classroom.ClassroomCoverage
import com.example.npucourse.domain.classroom.ClassroomDataSource
import com.example.npucourse.domain.classroom.ClassroomFreshness
import com.example.npucourse.domain.classroom.ClassroomOccupancyRecord
import com.example.npucourse.domain.classroom.ClassroomQuery
import com.example.npucourse.domain.classroom.ClassroomRefreshOutcome
import com.example.npucourse.domain.classroom.ClassroomRefreshRequest
import com.example.npucourse.domain.classroom.ClassroomRemotePayload
import com.example.npucourse.domain.classroom.ClassroomRemoteResult
import com.example.npucourse.domain.classroom.ClassroomRemoteSource
import com.example.npucourse.domain.classroom.ClassroomRoom
import com.example.npucourse.domain.classroom.ClassroomSectionMask
import com.example.npucourse.domain.classroom.ClassroomSyncError
import com.example.npucourse.domain.classroom.ClassroomSyncStatus
import com.example.npucourse.domain.classroom.EndpointUnverifiedClassroomRemoteSource
import com.example.npucourse.domain.classroom.OfflineClassroomCatalog
import com.example.npucourse.domain.model.CampusType
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ClassroomRepository(
    private val classroomDao: ClassroomDao,
    private val remoteSource: ClassroomRemoteSource = EndpointUnverifiedClassroomRemoteSource,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val refreshMutex = Mutex()

    fun observeAvailability(query: ClassroomQuery): Flow<ClassroomAvailabilitySnapshot> {
        require(query.semesterKey.isNotBlank()) { "semesterKey cannot be blank" }
        require(query.week in 1..MAX_WEEK) { "week must be 1..$MAX_WEEK" }
        require(query.weekday in 1..7) { "weekday must be 1..7" }
        val requestedMask = query.requestedSectionsMask
        val campus = query.campus.name
        val rooms = classroomDao.observeAvailability(
            semesterKey = query.semesterKey,
            campus = campus,
            week = query.week,
            weekday = query.weekday,
            buildingName = query.buildingName,
            limit = query.limit.coerceIn(1, MAX_QUERY_ROOMS)
        )
        val metadata = classroomDao.observeSyncMetadata(query.semesterKey, campus)
        return combine(rooms, metadata) { rows, sync ->
            rows.toSnapshot(requestedMask, sync)
        }
    }

    fun observeBuildings(campus: CampusType): Flow<List<String>> =
        classroomDao.observeBuildings(campus.name, MAX_BUILDINGS)

    suspend fun ensureOfflineCatalog(campus: CampusType) {
        if (classroomDao.countInventory(campus.name) != 0) return
        val now = nowMillis()
        val rooms = OfflineClassroomCatalog.rooms(campus).map { it.toEntity(now) }
        rooms.chunked(ClassroomDao.SQLITE_SAFE_BATCH_SIZE).forEach { batch ->
            classroomDao.upsertInventory(batch)
        }
    }

    suspend fun refresh(request: ClassroomRefreshRequest): ClassroomRefreshOutcome =
        refreshMutex.withLock {
            validateRequest(request)?.let { return@withLock safeRecordFailure(request, it) }
            val attemptAt = nowMillis()
            try {
                recordAttempt(request, attemptAt)
                when (val remote = remoteSource.refresh(request)) {
                    is ClassroomRemoteResult.Success -> storePayload(
                        request = request,
                        payload = remote.payload,
                        attemptAt = attemptAt,
                        partialWarning = null
                    )

                    is ClassroomRemoteResult.PartialSuccess -> storePayload(
                        request = request,
                        payload = remote.payload,
                        attemptAt = attemptAt,
                        partialWarning = remote.warning
                    )

                    is ClassroomRemoteResult.AuthRequired -> recordFailure(
                        request,
                        Failure(
                            ClassroomSyncError.AUTH_REQUIRED,
                            remote.message,
                            ClassroomAuthState.REQUIRED
                        ),
                        attemptAt
                    )

                    is ClassroomRemoteResult.NetworkUnavailable -> recordFailure(
                        request,
                        Failure(ClassroomSyncError.NETWORK_UNAVAILABLE, remote.message),
                        attemptAt
                    )

                    is ClassroomRemoteResult.EndpointUnverified -> recordFailure(
                        request,
                        Failure(ClassroomSyncError.ENDPOINT_UNVERIFIED, remote.message),
                        attemptAt
                    )

                    is ClassroomRemoteResult.UnsupportedPage -> recordFailure(
                        request,
                        Failure(ClassroomSyncError.UNSUPPORTED_PAGE, remote.message),
                        attemptAt
                    )

                    is ClassroomRemoteResult.ParseFailed -> recordFailure(
                        request,
                        Failure(ClassroomSyncError.PARSE_FAILED, remote.message),
                        attemptAt
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                safeRecordFailure(
                    request = request,
                    failure = Failure(ClassroomSyncError.SYNC_FAILED, "教室数据同步失败，请稍后重试"),
                    attemptAt = attemptAt
                )
            }
        }

    private suspend fun storePayload(
        request: ClassroomRefreshRequest,
        payload: ClassroomRemotePayload,
        attemptAt: Long,
        partialWarning: String?
    ): ClassroomRefreshOutcome {
        val isPartial = partialWarning != null
        validatePayload(request, payload, isPartial)?.let {
            return recordFailure(request, it, attemptAt)
        }
        val snapshotId = UUID.randomUUID().toString()
        val rooms = payload.rooms.map { it.toEntity(payload.capturedAtMillis) }
        val snapshotRooms = rooms.map {
            ClassroomSnapshotRoomEntity(snapshotId = snapshotId, roomKey = it.roomKey)
        }
        val occupancies = payload.occupancies.map { it.toEntity(snapshotId) }
        val warning = partialWarning?.boundedMessage()
        val previousMetadata = if (isPartial) {
            classroomDao.getSyncMetadata(request.semesterKey, request.campus.name)
        } else null
        val metadata = if (isPartial) {
            (previousMetadata ?: emptyMetadata(request)).copy(
                lastAttemptAtMillis = attemptAt,
                authState = ClassroomAuthState.AUTHENTICATED.name,
                lastErrorCode = ClassroomSyncError.PARTIAL_DATA.name,
                lastErrorMessage = warning
            )
        } else {
            ClassroomSyncMetadataEntity(
                semesterKey = request.semesterKey,
                campus = request.campus.name,
                lastAttemptAtMillis = attemptAt,
                lastSuccessAtMillis = payload.capturedAtMillis,
                lastSuccessfulSnapshotId = snapshotId,
                lastSourceKind = payload.source.name,
                authState = ClassroomAuthState.AUTHENTICATED.name,
                lastErrorCode = null,
                lastErrorMessage = null
            )
        }
        classroomDao.storeSuccessfulSnapshot(
            rooms = rooms,
            snapshot = ClassroomOccupancySnapshotEntity(
                snapshotId = snapshotId,
                semesterKey = payload.semesterKey,
                semesterLabel = payload.semesterLabel,
                campus = payload.campus.name,
                sourceKind = payload.source.name,
                coverageKind = payload.coverage.name,
                coverageBuilding = payload.coverageBuilding,
                isComplete = !isPartial,
                fetchedAtMillis = payload.capturedAtMillis,
                roomCount = rooms.size,
                occupancyCount = occupancies.size
            ),
            snapshotRooms = snapshotRooms,
            occupancies = occupancies,
            metadata = metadata
        )
        return ClassroomRefreshOutcome.Updated(
            roomCount = rooms.size,
            occupancyCount = occupancies.size,
            source = payload.source,
            partial = warning != null,
            warning = warning
        )
    }

    private suspend fun recordAttempt(request: ClassroomRefreshRequest, attemptAt: Long) {
        val previous = classroomDao.getSyncMetadata(request.semesterKey, request.campus.name)
        classroomDao.upsertSyncMetadata(
            (previous ?: emptyMetadata(request)).copy(lastAttemptAtMillis = attemptAt)
        )
    }

    private suspend fun recordFailure(
        request: ClassroomRefreshRequest,
        failure: Failure,
        attemptAt: Long = nowMillis()
    ): ClassroomRefreshOutcome.NotUpdated {
        val previous = classroomDao.getSyncMetadata(request.semesterKey, request.campus.name)
        val authState = failure.authState
            ?: previous?.authState.toEnumOrNull<ClassroomAuthState>()
            ?: ClassroomAuthState.UNKNOWN
        classroomDao.upsertSyncMetadata(
            (previous ?: emptyMetadata(request)).copy(
                lastAttemptAtMillis = attemptAt,
                authState = authState.name,
                lastErrorCode = failure.error.name,
                lastErrorMessage = failure.message.boundedMessage()
            )
        )
        return ClassroomRefreshOutcome.NotUpdated(
            error = failure.error,
            message = failure.message.boundedMessage(),
            authState = authState
        )
    }

    private suspend fun safeRecordFailure(
        request: ClassroomRefreshRequest,
        failure: Failure,
        attemptAt: Long = nowMillis()
    ): ClassroomRefreshOutcome.NotUpdated = try {
        recordFailure(request, failure, attemptAt)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        ClassroomRefreshOutcome.NotUpdated(
            error = failure.error,
            message = failure.message.boundedMessage(),
            authState = failure.authState ?: ClassroomAuthState.UNKNOWN
        )
    }

    private fun emptyMetadata(request: ClassroomRefreshRequest) = ClassroomSyncMetadataEntity(
        semesterKey = request.semesterKey,
        campus = request.campus.name,
        lastAttemptAtMillis = 0,
        lastSuccessAtMillis = null,
        lastSuccessfulSnapshotId = null,
        lastSourceKind = null,
        authState = ClassroomAuthState.UNKNOWN.name,
        lastErrorCode = null,
        lastErrorMessage = null
    )

    private fun validateRequest(request: ClassroomRefreshRequest): Failure? = when {
        request.semesterKey.isBlank() || request.semesterKey.length > MAX_KEY_LENGTH ->
            Failure(ClassroomSyncError.INVALID_PAYLOAD, "学期标识无效")
        request.semesterLabel.length > MAX_LABEL_LENGTH ->
            Failure(ClassroomSyncError.INVALID_PAYLOAD, "学期名称过长")
        else -> null
    }

    private fun validatePayload(
        request: ClassroomRefreshRequest,
        payload: ClassroomRemotePayload,
        isPartial: Boolean
    ): Failure? {
        if (payload.semesterKey != request.semesterKey || payload.campus != request.campus) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "返回数据与请求的学期或校区不一致")
        }
        if (payload.source != ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "联网结果必须来自已验证的官方页面捕获")
        }
        if (payload.capturedAtMillis <= 0 || payload.capturedAtMillis > nowMillis() + MAX_CLOCK_SKEW_MILLIS) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "返回数据时间无效")
        }
        if (payload.rooms.isEmpty() || payload.rooms.size > MAX_REMOTE_ROOMS) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "教室数量超出安全范围")
        }
        if (payload.occupancies.size > MAX_REMOTE_OCCUPANCIES) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "占用记录数量超出安全范围")
        }
        if (payload.coverage == ClassroomCoverage.UNKNOWN) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "联网结果缺少明确覆盖范围")
        }
        if (!isPartial && payload.coverage != ClassroomCoverage.FULL_CAMPUS) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "完整刷新必须覆盖当前校区全部教室")
        }
        if (payload.coverage == ClassroomCoverage.BUILDING_ONLY && payload.coverageBuilding.isNullOrBlank()) {
            return Failure(ClassroomSyncError.INVALID_PAYLOAD, "楼栋级结果缺少楼栋标识")
        }
        val roomKeys = HashSet<String>(payload.rooms.size)
        for (room in payload.rooms) {
            if (room.campus != request.campus || room.source != payload.source ||
                room.roomKey.isBlank() || room.roomKey.length > MAX_KEY_LENGTH ||
                room.buildingName.isBlank() || room.buildingName.length > MAX_LABEL_LENGTH ||
                room.roomCode.isBlank() || room.roomCode.length > MAX_LABEL_LENGTH ||
                !roomKeys.add(room.roomKey)
            ) {
                return Failure(ClassroomSyncError.INVALID_PAYLOAD, "教室目录包含无效或重复记录")
            }
            if (payload.coverage == ClassroomCoverage.BUILDING_ONLY &&
                room.buildingName != payload.coverageBuilding
            ) {
                return Failure(ClassroomSyncError.INVALID_PAYLOAD, "楼栋级结果包含覆盖范围外的教室")
            }
        }
        val occupancyKeys = HashSet<String>(payload.occupancies.size)
        for (occupancy in payload.occupancies) {
            val compositeKey = "${occupancy.roomKey}|${occupancy.week}|${occupancy.weekday}"
            if (occupancy.roomKey !in roomKeys || occupancy.week !in 1..MAX_WEEK ||
                occupancy.weekday !in 1..7 || occupancy.occupiedSectionsMask == 0 ||
                !ClassroomSectionMask.isValid(occupancy.occupiedSectionsMask) ||
                occupancy.detailsJson.length > MAX_DETAILS_LENGTH || !occupancyKeys.add(compositeKey)
            ) {
                return Failure(ClassroomSyncError.INVALID_PAYLOAD, "占用数据包含无效或重复记录")
            }
        }
        return null
    }

    private fun List<ClassroomAvailabilityRow>.toSnapshot(
        requestedMask: Int,
        metadata: ClassroomSyncMetadataEntity?
    ): ClassroomAvailabilitySnapshot {
        val source = metadata?.lastSourceKind.toEnumOrNull<ClassroomDataSource>()
        val first = firstOrNull()
        val coverage = first?.coverageKind.toEnumOrNull<ClassroomCoverage>() ?: ClassroomCoverage.UNKNOWN
        val fetchedAt = first?.fetchedAtMillis ?: metadata?.lastSuccessAtMillis
        return ClassroomAvailabilitySnapshot(
            rooms = map { row ->
                val rowCoverage = row.coverageKind.toEnumOrNull<ClassroomCoverage>()
                    ?: ClassroomCoverage.UNKNOWN
                val covered = row.snapshotId != null &&
                    row.observedRoomKey != null && when (rowCoverage) {
                    ClassroomCoverage.FULL_CAMPUS -> true
                    ClassroomCoverage.BUILDING_ONLY -> row.coverageBuilding == row.room.buildingName
                    ClassroomCoverage.UNKNOWN -> false
                }
                val occupiedMask = row.occupiedSectionsMask ?: 0
                val state = when {
                    ClassroomSectionMask.isOccupied(occupiedMask, requestedMask) ->
                        ClassroomAvailabilityState.OCCUPIED
                    !covered || row.snapshotIsComplete != true ->
                        ClassroomAvailabilityState.UNKNOWN
                    else -> ClassroomAvailabilityState.FREE
                }
                ClassroomAvailability(
                    room = row.room.toDomain(),
                    state = state,
                    occupiedSectionsMask = occupiedMask,
                    occupiedDetailsJson = row.occupiedDetailsJson.orEmpty()
                )
            },
            source = source,
            coverage = coverage,
            fetchedAtMillis = fetchedAt,
            syncStatus = metadata.toDomainStatus()
        )
    }

    private fun ClassroomSyncMetadataEntity?.toDomainStatus(): ClassroomSyncStatus {
        if (this == null) return ClassroomSyncStatus()
        val successAt = lastSuccessAtMillis
        val freshness = when {
            successAt == null -> ClassroomFreshness.NEVER_SYNCED
            nowMillis() - successAt <= FRESH_MILLIS -> ClassroomFreshness.FRESH
            nowMillis() - successAt <= STALE_MILLIS -> ClassroomFreshness.STALE
            else -> ClassroomFreshness.EXPIRED
        }
        return ClassroomSyncStatus(
            lastAttemptAtMillis = lastAttemptAtMillis,
            lastSuccessAtMillis = successAt,
            source = lastSourceKind.toEnumOrNull<ClassroomDataSource>(),
            authState = authState.toEnumOrNull<ClassroomAuthState>()
                ?: ClassroomAuthState.UNKNOWN,
            error = lastErrorCode.toEnumOrNull<ClassroomSyncError>(),
            errorMessage = lastErrorMessage,
            freshness = freshness
        )
    }

    private fun ClassroomRoom.toEntity(seenAt: Long) = ClassroomInventoryEntity(
        roomKey = roomKey,
        campus = campus.name,
        buildingCode = buildingCode,
        buildingName = buildingName,
        roomCode = roomCode,
        roomName = roomName,
        sourceKind = source.name,
        lastSeenAtMillis = seenAt
    )

    private fun ClassroomInventoryEntity.toDomain() = ClassroomRoom(
        roomKey = roomKey,
        campus = campus.toEnumOrNull<CampusType>() ?: CampusType.CUSTOM,
        buildingCode = buildingCode,
        buildingName = buildingName,
        roomCode = roomCode,
        roomName = roomName,
        source = sourceKind.toEnumOrNull<ClassroomDataSource>()
            ?: ClassroomDataSource.OFFLINE_STATIC_CATALOG
    )

    private fun ClassroomOccupancyRecord.toEntity(snapshotId: String) = ClassroomOccupancyEntity(
        snapshotId = snapshotId,
        roomKey = roomKey,
        week = week,
        weekday = weekday,
        occupiedSectionsMask = occupiedSectionsMask,
        occupiedDetailsJson = detailsJson
    )

    private inline fun <reified T : Enum<T>> String?.toEnumOrNull(): T? =
        this?.let { value -> enumValues<T>().firstOrNull { it.name == value } }

    private fun String.boundedMessage(): String = take(MAX_ERROR_LENGTH)

    private data class Failure(
        val error: ClassroomSyncError,
        val message: String,
        val authState: ClassroomAuthState? = null
    )

    companion object {
        const val MAX_QUERY_ROOMS = 500
        const val MAX_REMOTE_ROOMS = 1_500
        const val MAX_REMOTE_OCCUPANCIES = 50_000
        const val MAX_WEEK = 30
        private const val MAX_BUILDINGS = 100
        private const val MAX_KEY_LENGTH = 160
        private const val MAX_LABEL_LENGTH = 160
        private const val MAX_DETAILS_LENGTH = 2_000
        private const val MAX_ERROR_LENGTH = 240
        private const val MAX_CLOCK_SKEW_MILLIS = 5 * 60 * 1_000L
        private const val FRESH_MILLIS = 6 * 60 * 60 * 1_000L
        private const val STALE_MILLIS = 48 * 60 * 60 * 1_000L
    }
}
