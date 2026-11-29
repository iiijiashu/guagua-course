package com.example.npucourse.domain.campus

import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.time.ZoneId

@Serializable
data class PortalColumn(val id: String = "", val name: String = "")

@Serializable
data class PortalAnnouncement(
    val id: String = "", val title: String = "", val summary: String = "", val htmlContent: String = "",
    val publishTime: String = "", val columnName: String = "", val source: String = "", val url: String = "",
)

@Serializable
data class TeachingWeekInfo(val weekNumber: Int = 1, val semesterName: String = "", val rawText: String = "",
    val startDate: String = "", val endDate: String = "")

@Serializable
data class CampusCalendarEvent(val title: String = "", val startDate: String = "", val endDate: String = "",
    val location: String = "", val type: String = "")

@Serializable
data class BorrowedBook(val title: String = "", val author: String = "", val callNo: String = "",
    val borrowDate: String = "", val dueDate: String = "", val location: String = "", val statusText: String = "",
    val isDueSoon: Boolean = false, val isOverdue: Boolean = false)

@Serializable
data class PortalTodoItem(val title: String = "", val status: String = "", val timeText: String = "", val url: String = "")

@Serializable
data class PortalHubSnapshot(
    val announcements: List<PortalAnnouncement> = emptyList(), val columns: List<PortalColumn> = emptyList(),
    val teachingWeek: TeachingWeekInfo? = null, val calendarEvents: List<CampusCalendarEvent> = emptyList(),
    val borrowedBooks: List<BorrowedBook> = emptyList(), val todos: List<PortalTodoItem> = emptyList(),
    val services: List<CampusServiceEntry> = emptyList(), val updatedAt: Long = 0L,
    val announcementsUpdatedAt: Long = 0L, val booksUpdatedAt: Long = 0L,
    val calendarUpdatedAt: Long = 0L, val todosUpdatedAt: Long = 0L,
    val hasSectionTimestamps: Boolean = false,
)

internal fun JSONObject.field(vararg keys: String): String = keys.asSequence().mapNotNull { key ->
    when (val value = opt(key)) {
        is Number, is Boolean, is String -> value.toString().trim().takeUnless { it.isEmpty() || it == "null" }
        else -> null
    }
}.firstOrNull().orEmpty()

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

object PortalJson {
    private fun payload(raw: String): Any? {
        val root = JSONTokener(raw).nextValue()
        if (root !is JSONObject) return root
        val code = root.field("code")
        check(code in setOf("", "0", "200", "20000") && root.opt("success") != false) { "门户未返回业务数据（$code）" }
        return if (root.has("data")) root.opt("data") else root
    }

    private fun rows(raw: String, vararg keys: String): List<JSONObject> {
        var data = payload(raw)
        val names = keys.toList() + listOf("records", "rows", "list", "items", "result", "data", "content", "page")
        repeat(5) {
            when (val node = data) {
                is JSONArray -> return node.objects()
                is JSONObject -> data = names.firstNotNullOfOrNull { name ->
                    node.opt(name)?.takeIf { it is JSONArray || it is JSONObject }
                } ?: return listOf(node)
                else -> return emptyList()
            }
        }
        return emptyList()
    }

    fun columns(raw: String) = rows(raw, "columns", "columnList").mapNotNull {
        val id = it.field("columnId", "id")
        val name = it.field("columnName", "name", "title")
        if (id.isBlank() || name.isBlank()) null else PortalColumn(id, name)
    }

    fun announcements(raw: String) = rows(raw, "contents", "contentList").mapNotNull {
        val title = it.field("title", "contentTitle", "name")
        if (title.isBlank()) null else PortalAnnouncement(it.field("contentId", "id"), title,
            it.field("summary", "description", "digest", "contentSummary"), it.field("htmlContent", "content", "contentText", "body"),
            it.field("publishTime", "releaseTime", "publishDate", "createTime"), it.field("columnName"),
            it.field("source", "sourceName", "department"), it.field("url", "linkUrl", "contentUrl"))
    }

    fun teachingWeek(raw: String): TeachingWeekInfo? {
        val data = payload(raw)
        val obj = data as? JSONObject ?: JSONObject()
        val value = if (data is Number || data is String) data.toString() else
            obj.field("weekNumber", "teachingWeek", "weekOfTeaching", "weekNum", "week", "rawText")
        val week = Regex("""(?:第\s*)?(\d{1,2})\s*周""").find(value)?.groupValues?.get(1)?.toIntOrNull() ?: value.toIntOrNull()
        return week?.takeIf { it > 0 }?.let { TeachingWeekInfo(it, obj.field("semesterName", "semester", "termName"),
            obj.field("rawText", "weekText").ifBlank { value }, obj.field("startDate"), obj.field("endDate")) }
    }

    fun calendarEvents(raw: String) = rows(raw, "events", "schedules").mapNotNull {
        val title = it.field("title", "name", "eventName", "scheduleName")
        if (title.isBlank()) null else CampusCalendarEvent(title, it.field("startDate", "start", "startTime"),
            it.field("endDate", "end", "endTime"), it.field("location", "place"), it.field("type", "category"))
    }

    fun books(raw: String, today: LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))) =
        rows(raw, "books", "bookList", "borrowList").mapNotNull {
            val title = it.field("title", "bookName", "bookTitle", "name")
            val due = it.field("dueDate", "returnDate", "shouldReturnDate", "expireDate")
            val date = runCatching { LocalDate.parse(due.take(10)) }.getOrNull()
            val overdue = it.optBoolean("isOverdue") || date?.isBefore(today) == true
            if (title.isBlank()) null else BorrowedBook(title, it.field("author"), it.field("callNo", "callNumber"),
                it.field("borrowDate", "loanDate"), due, it.field("location", "libraryName"), it.field("statusText", "status"),
                !overdue && (it.optBoolean("isDueSoon") || (date != null && !date.isAfter(today.plusDays(7)))), overdue)
        }

    fun todos(raw: String) = rows(raw, "tasks", "taskList").mapNotNull {
        val title = it.field("title", "taskName", "name", "taskTitle")
        if (title.isBlank()) null else PortalTodoItem(title, it.field("status", "statusName"), it.field("timeText", "createTime", "time"),
            it.field("url", "taskUrl", "linkUrl"))
    }

    fun services(raw: String) = rows(raw, "services", "serviceList", "serviceShowAll", "showAll").mapNotNull {
        val name = it.field("serviceName", "name", "title")
        if (name.isBlank()) return@mapNotNull null
        val local = CampusServiceCatalog.services.find { entry -> entry.name == name }
        val officialUrls = listOf("serviceUrl", "url", "pcUrl", "mobileUrl", "appUrl", "linkUrl", "href", "link")
            .map { key -> it.field(key) }
            .filter(NwpuAuthPolicy::isOfficialPage)
        val url = officialUrls.firstOrNull { url ->
            !isPortalDirectoryLanding(url) && !NwpuAuthPolicy.isSchoolVerificationPage(url)
        } ?: officialUrls.firstOrNull().orEmpty()
        CampusServiceEntry(
            name = name,
            clickNum = it.field("clickNum", "clickCount", "visitCount", "visitNum").toLongOrNull() ?: 0,
            url = url,
            category = it.field("categoryName", "serviceTypeName", "serviceCategoryName", "typeName", "category")
                .ifBlank { local?.category.orEmpty() },
            nativeRoutes = local?.nativeRoutes.orEmpty(),
            subsystem = local?.subsystem,
            keywords = local?.keywords.orEmpty(),
        )
    }.sortedByDescending { it.clickNum }
}

private val sportsVenueKeywords = listOf("体育", "场馆", "羽毛球", "乒乓球", "网球")

internal fun isPortalDirectoryLanding(url: String): Boolean =
    NwpuWebVpnRouter.host(url) == "ecampus.nwpu.edu.cn" &&
        NwpuWebVpnRouter.httpsUri(url)?.let { uri ->
            uri.path.orEmpty().ifEmpty { "/" } in listOf("/", "/main.html") &&
                uri.fragment?.substringBefore('?') in listOf(null, "", "/ServiceCenter", "/Index")
        } == true

fun filterSportsVenueServices(services: List<CampusServiceEntry>): List<CampusServiceEntry> =
    services.filter { service ->
        NwpuAuthPolicy.isOfficialPage(service.url) &&
            (listOf(service.name, service.category) + service.keywords).any { text ->
                sportsVenueKeywords.any(text::contains)
            }
    }
