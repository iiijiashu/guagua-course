package com.example.npucourse.data.repository

import com.example.npucourse.data.local.dao.ClassroomAvailabilityRow
import com.example.npucourse.data.local.dao.ClassroomDao
import com.example.npucourse.data.local.entity.ClassroomInventoryEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancyEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancySnapshotEntity
import com.example.npucourse.data.local.entity.ClassroomSyncMetadataEntity
import com.example.npucourse.data.local.entity.ClassroomSnapshotRoomEntity
import com.example.npucourse.domain.classroom.ClassroomAuthState
import com.example.npucourse.domain.classroom.ClassroomAvailabilityState
import com.example.npucourse.domain.classroom.ClassroomCoverage
import com.example.npucourse.domain.classroom.ClassroomDataSource
import com.example.npucourse.domain.classroom.ClassroomQuery
import com.example.npucourse.domain.classroom.ClassroomRefreshOutcome
import com.example.npucourse.domain.classroom.ClassroomRefreshRequest
import com.example.npucourse.domain.classroom.ClassroomRemotePayload
import com.example.npucourse.domain.classroom.ClassroomRemoteResult
import com.example.npucourse.domain.classroom.ClassroomRemoteSource
import com.example.npucourse.domain.classroom.ClassroomRoom
import com.example.npucourse.domain.classroom.ClassroomSyncError
import com.example.npucourse.domain.model.CampusType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassroomRepositoryTest {
    @Test
    fun failedRefreshKeepsLastSuccessfulSnapshotAndTimestamp() = runBlocking {
        val original = successfulMetadata()
        val dao = FakeClassroomDao(original)
        val repository = ClassroomRepository(dao, nowMillis = { 2_000 })

        val outcome = repository.refresh(
            ClassroomRefreshRequest("2026-autumn", "2026 秋", CampusType.CHANG_AN)
        )

        assertTrue(outcome is ClassroomRefreshOutcome.NotUpdated)
        outcome as ClassroomRefreshOutcome.NotUpdated
        assertEquals(ClassroomSyncError.ENDPOINT_UNVERIFIED, outcome.error)
        assertEquals(ClassroomAuthState.AUTHENTICATED, outcome.authState)
        assertEquals("snapshot-good", dao.metadata.value?.lastSuccessfulSnapshotId)
        assertEquals(900L, dao.metadata.value?.lastSuccessAtMillis)
        assertEquals(2_000L, dao.metadata.value?.lastAttemptAtMillis)
    }

    @Test
    fun remoteExceptionIsVisibleAndKeepsLastSuccessfulSnapshot() = runBlocking {
        val dao = FakeClassroomDao(successfulMetadata())
        val throwingRemote = object : ClassroomRemoteSource {
            override suspend fun refresh(request: ClassroomRefreshRequest): ClassroomRemoteResult {
                error("remote failed")
            }
        }
        val repository = ClassroomRepository(dao, throwingRemote, nowMillis = { 2_000 })

        val outcome = repository.refresh(defaultRequest())

        assertTrue(outcome is ClassroomRefreshOutcome.NotUpdated)
        outcome as ClassroomRefreshOutcome.NotUpdated
        assertEquals(ClassroomSyncError.SYNC_FAILED, outcome.error)
        assertEquals("snapshot-good", dao.metadata.value?.lastSuccessfulSnapshotId)
        assertEquals(900L, dao.metadata.value?.lastSuccessAtMillis)
    }

    @Test
    fun daoExceptionIsVisibleAndKeepsLastSuccessfulMetadata() = runBlocking {
        val dao = FakeClassroomDao(successfulMetadata(), failMetadataWrites = true)
        val repository = ClassroomRepository(dao, nowMillis = { 2_000 })

        val outcome = repository.refresh(defaultRequest())

        assertTrue(outcome is ClassroomRefreshOutcome.NotUpdated)
        outcome as ClassroomRefreshOutcome.NotUpdated
        assertEquals(ClassroomSyncError.SYNC_FAILED, outcome.error)
        assertEquals("snapshot-good", dao.metadata.value?.lastSuccessfulSnapshotId)
        assertEquals(900L, dao.metadata.value?.lastSuccessAtMillis)
    }

    @Test
    fun completeBuildingOnlyResultCannotReplaceCampusSnapshot() = runBlocking {
        val dao = FakeClassroomDao(successfulMetadata())
        val buildingOnlyRemote = object : ClassroomRemoteSource {
            override suspend fun refresh(request: ClassroomRefreshRequest) =
                ClassroomRemoteResult.Success(
                    ClassroomRemotePayload(
                        semesterKey = request.semesterKey,
                        semesterLabel = request.semesterLabel,
                        campus = request.campus,
                        source = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE,
                        coverage = ClassroomCoverage.BUILDING_ONLY,
                        coverageBuilding = "教学东楼A座",
                        capturedAtMillis = 1_500,
                        rooms = listOf(officialRoom("room-a", "A-101")),
                        occupancies = emptyList()
                    )
                )
        }
        val repository = ClassroomRepository(dao, buildingOnlyRemote, nowMillis = { 2_000 })

        val outcome = repository.refresh(defaultRequest())

        assertTrue(outcome is ClassroomRefreshOutcome.NotUpdated)
        outcome as ClassroomRefreshOutcome.NotUpdated
        assertEquals(ClassroomSyncError.INVALID_PAYLOAD, outcome.error)
        assertEquals("snapshot-good", dao.metadata.value?.lastSuccessfulSnapshotId)
    }

    @Test
    fun partialRefreshesNeverReplaceTheLastCompleteSnapshot() = runBlocking {
        val dao = FakeClassroomDao(successfulMetadata())
        val partialRemote = object : ClassroomRemoteSource {
            override suspend fun refresh(request: ClassroomRefreshRequest) =
                ClassroomRemoteResult.PartialSuccess(
                    payload = ClassroomRemotePayload(
                        semesterKey = request.semesterKey,
                        semesterLabel = request.semesterLabel,
                        campus = request.campus,
                        source = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE,
                        coverage = ClassroomCoverage.FULL_CAMPUS,
                        coverageBuilding = null,
                        capturedAtMillis = 1_500,
                        rooms = listOf(officialRoom("room-a", "A-101")),
                        occupancies = emptyList()
                    ),
                    warning = "页面只返回了部分记录"
                )
        }
        val repository = ClassroomRepository(dao, partialRemote, nowMillis = { 2_000 })

        repeat(2) { repository.refresh(defaultRequest()) }

        assertEquals("snapshot-good", dao.metadata.value?.lastSuccessfulSnapshotId)
        assertEquals(900L, dao.metadata.value?.lastSuccessAtMillis)
        assertEquals(ClassroomSyncError.PARTIAL_DATA.name, dao.metadata.value?.lastErrorCode)
    }

    @Test
    fun partialSnapshotShowsExplicitOccupancyButNeverInfersFree() = runBlocking {
        val occupiedRoom = inventory("room-a", "A-101")
        val missingRoom = inventory("room-b", "A-102")
        val rows = listOf(
            availabilityRow(
                room = occupiedRoom,
                occupiedMask = 1,
                observedRoomKey = null,
                isComplete = false
            ),
            availabilityRow(
                room = missingRoom,
                occupiedMask = null,
                observedRoomKey = "room-b",
                isComplete = false
            )
        )
        val dao = FakeClassroomDao(successfulMetadata(), rows)
        val repository = ClassroomRepository(dao, nowMillis = { 2_000 })

        val snapshot = repository.observeAvailability(
            ClassroomQuery(
                semesterKey = "2026-autumn",
                campus = CampusType.CHANG_AN,
                week = 1,
                weekday = 1,
                startSection = 1,
                endSection = 2
            )
        ).first()

        assertEquals(ClassroomAvailabilityState.OCCUPIED, snapshot.rooms[0].state)
        assertEquals(ClassroomAvailabilityState.UNKNOWN, snapshot.rooms[1].state)
    }

    private fun successfulMetadata() = ClassroomSyncMetadataEntity(
        semesterKey = "2026-autumn",
        campus = CampusType.CHANG_AN.name,
        lastAttemptAtMillis = 1_000,
        lastSuccessAtMillis = 900,
        lastSuccessfulSnapshotId = "snapshot-good",
        lastSourceKind = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE.name,
        authState = ClassroomAuthState.AUTHENTICATED.name,
        lastErrorCode = null,
        lastErrorMessage = null
    )

    private fun defaultRequest() =
        ClassroomRefreshRequest("2026-autumn", "2026 秋", CampusType.CHANG_AN)

    private fun officialRoom(roomKey: String, roomCode: String) = ClassroomRoom(
        roomKey = roomKey,
        campus = CampusType.CHANG_AN,
        buildingName = "教学东楼A座",
        roomCode = roomCode,
        source = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE
    )

    private fun inventory(roomKey: String, roomCode: String) = ClassroomInventoryEntity(
        roomKey = roomKey,
        campus = CampusType.CHANG_AN.name,
        buildingCode = "A",
        buildingName = "教学东楼A座",
        roomCode = roomCode,
        roomName = roomCode,
        sourceKind = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE.name,
        lastSeenAtMillis = 900
    )

    private fun availabilityRow(
        room: ClassroomInventoryEntity,
        occupiedMask: Int?,
        observedRoomKey: String?,
        isComplete: Boolean
    ) = ClassroomAvailabilityRow(
        room = room,
        occupiedSectionsMask = occupiedMask,
        occupiedDetailsJson = null,
        snapshotId = "snapshot-good",
        snapshotSourceKind = ClassroomDataSource.NPU_OFFICIAL_PAGE_CAPTURE.name,
        coverageKind = ClassroomCoverage.FULL_CAMPUS.name,
        coverageBuilding = null,
        snapshotIsComplete = isComplete,
        fetchedAtMillis = 900,
        observedRoomKey = observedRoomKey
    )

    private class FakeClassroomDao(
        initial: ClassroomSyncMetadataEntity?,
        private val rows: List<ClassroomAvailabilityRow> = emptyList(),
        private val failMetadataWrites: Boolean = false
    ) : ClassroomDao {
        val metadata = MutableStateFlow(initial)

        override fun observeAvailability(
            semesterKey: String,
            campus: String,
            week: Int,
            weekday: Int,
            buildingName: String?,
            limit: Int
        ): Flow<List<ClassroomAvailabilityRow>> = flowOf(rows)

        override fun observeSyncMetadata(
            semesterKey: String,
            campus: String
        ): Flow<ClassroomSyncMetadataEntity?> = metadata

        override suspend fun getSyncMetadata(
            semesterKey: String,
            campus: String
        ): ClassroomSyncMetadataEntity? = metadata.value

        override fun observeBuildings(campus: String, limit: Int): Flow<List<String>> =
            flowOf(emptyList())

        override suspend fun countInventory(campus: String): Int = 0

        override suspend fun upsertInventory(rooms: List<ClassroomInventoryEntity>) = Unit

        override suspend fun upsertSyncMetadata(metadata: ClassroomSyncMetadataEntity) {
            if (failMetadataWrites) error("database unavailable")
            this.metadata.value = metadata
        }

        override suspend fun insertSnapshot(snapshot: ClassroomOccupancySnapshotEntity) = Unit

        override suspend fun insertOccupancies(occupancies: List<ClassroomOccupancyEntity>) = Unit

        override suspend fun insertSnapshotRooms(rooms: List<ClassroomSnapshotRoomEntity>) = Unit

        override suspend fun pruneOldSnapshots(
            semesterKey: String,
            campus: String,
            keepCount: Int
        ) = Unit
    }
}
