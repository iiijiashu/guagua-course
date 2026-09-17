package com.example.npucourse.domain.classroom

interface ClassroomRemoteSource {
    suspend fun refresh(request: ClassroomRefreshRequest): ClassroomRemoteResult
}

sealed interface ClassroomRemoteResult {
    data class Success(val payload: ClassroomRemotePayload) : ClassroomRemoteResult

    data class PartialSuccess(
        val payload: ClassroomRemotePayload,
        val warning: String
    ) : ClassroomRemoteResult

    data class AuthRequired(val message: String = "请先在官方翱翔教务页面登录") : ClassroomRemoteResult
    data class NetworkUnavailable(val message: String = "网络不可用") : ClassroomRemoteResult
    data class EndpointUnverified(val message: String = "空闲教室页面接口尚未验证") : ClassroomRemoteResult
    data class UnsupportedPage(val message: String) : ClassroomRemoteResult
    data class ParseFailed(val message: String) : ClassroomRemoteResult
}

/**
 * Safe default until an authenticated, read-only official page contract has been captured.
 * It intentionally performs no HTTP request and stores no cookie or credential.
 */
object EndpointUnverifiedClassroomRemoteSource : ClassroomRemoteSource {
    override suspend fun refresh(request: ClassroomRefreshRequest): ClassroomRemoteResult =
        ClassroomRemoteResult.EndpointUnverified()
}

sealed interface ClassroomRefreshOutcome {
    data class Updated(
        val roomCount: Int,
        val occupancyCount: Int,
        val source: ClassroomDataSource,
        val partial: Boolean,
        val warning: String? = null
    ) : ClassroomRefreshOutcome

    data class NotUpdated(
        val error: ClassroomSyncError,
        val message: String,
        val authState: ClassroomAuthState
    ) : ClassroomRefreshOutcome
}
