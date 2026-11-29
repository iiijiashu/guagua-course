package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.domain.campus.PortalJson

class OfficialPortalRepository {
    private val portal = OfficialCardAccountRepository()

    suspend fun fetchColumns(view: WebView) =
        PortalJson.columns(portal.portalApi(view, "/portal-api/v1/cms/Column/getColumnList"))

    suspend fun fetchAnnouncements(view: WebView, columnId: String? = null, keyword: String = "", page: Int = 1, pageSize: Int = 20) =
        PortalJson.announcements(portal.portalApi(view, "/portal-api/v3/cms/content/getColumncontents", buildMap {
            columnId?.let { put("columnId", it) }
            put("kw", keyword)
            put("loadContent", "true")
            put("loadPicContents", "false")
            put("pageNo", page.coerceAtLeast(1).toString())
            put("pageSize", pageSize.coerceIn(1, 100).toString())
        }))

    suspend fun fetchTeachingWeek(view: WebView, today: String) = PortalJson.teachingWeek(
        portal.portalApi(view, "/portal-api/v1/calendar/share/schedule/getWeekOfTeaching", mapOf("today" to today)))

    suspend fun fetchCalendarEvents(view: WebView, startDate: String, endDate: String) = PortalJson.calendarEvents(
        portal.portalApi(view, "/portal-api/v1/calendar/share/schedule/getEvents",
            mapOf("startDate" to startDate, "endDate" to endDate, "reqType" to "DateView")))

    suspend fun fetchMyBooks(view: WebView) = PortalJson.books(portal.portalApi(view, "/portal-api/v2/personalData/getMyBooks"))

    suspend fun fetchTodos(view: WebView) = PortalJson.todos(
        portal.portalApi(view, "/portal-api/v1/search/saveTasks", mapOf("limit" to "20", "page" to "1"), "POST"))

    suspend fun fetchAllServices(view: WebView) = PortalJson.services(
        portal.portalApi(view, "/portal-api/v2/service/showAll", mapOf("type" to "0", "recommend" to "0")))

    suspend fun searchServices(view: WebView, keyword: String) = PortalJson.services(
        portal.portalApi(
            view,
            "/portal-api/v2/service/serviceShowAll",
            mapOf("keyWord" to keyword, "my" to "0", "returnType" to "1", "serviceType" to "0", "showPublic" to "1", "showType" to "0"),
            "POST",
        ),
    )
}
