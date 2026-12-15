package cn.edu.cqupt.better.data

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject

internal const val DAY_MS = 86_400_000L
internal val weekNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
internal val periodTimes = listOf(
    "08:00" to "08:45", "08:55" to "09:40", "10:15" to "11:00", "11:10" to "11:55",
    "14:00" to "14:45", "14:55" to "15:40", "16:15" to "17:00", "17:10" to "17:55",
    "19:00" to "19:45", "19:55" to "20:40", "20:50" to "21:35", "21:45" to "22:30",
)
private val campusZone = TimeZone.getTimeZone("Asia/Shanghai")

private fun campusFormat(pattern: String) = SimpleDateFormat(pattern, Locale.ROOT).apply {
    timeZone = campusZone
    isLenient = false
}

internal fun Long.campusDate(pattern: String = "yyyy-MM-dd"): String = campusFormat(pattern).format(Date(this))

private fun String.dateMillis(): Long? {
    if (length != 10) return null
    val position = ParsePosition(0)
    return campusFormat("yyyy-MM-dd").parse(this, position)?.time?.takeIf { position.index == length }
}

private fun String.minuteOfDay(): Int? {
    if (length != 5 || get(2) != ':') return null
    val hour = take(2).toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val minute = takeLast(2).toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return hour * 60 + minute
}

internal data class Curriculum(
    val monday: Long,
    val lessons: List<ScheduleItem>,
    val year: String = "",
    val semester: String = "",
    val updatedAt: String = "",
    val skipped: Int = 0,
) {
    val maxWeek = maxOf(20, lessons.maxOfOrNull { it.week } ?: 1)
    fun day(week: Int, day: Int) = monday + (7 * (week - 1) + day - 1) * DAY_MS
    fun currentWeek(now: Long) = ((now - monday).floorDiv(7 * DAY_MS) + 1).toInt()
    fun withTodos(todos: List<ScheduleItem>) =
        (lessons + todos.filter { it.week <= maxWeek && it.dateMs == day(it.week, it.day) }).sortedBy { it.startMs }
}

internal data class ScheduleItem(
    val title: String,
    val week: Int,
    val day: Int,
    val periods: List<Int>,
    val dateMs: Long,
    val start: String,
    val end: String,
    val location: String,
    val todoId: String = "",
    val teacher: String = "",
    val type: String = "",
    val courseId: String = "",
    val classId: String = "",
    val courseType: String = "",
    val credit: String = "",
    val weekText: String = "",
    val description: String = "",
    val conflict: Boolean = false,
) {
    val isTodo get() = todoId.isNotEmpty()
    val date get() = dateMs.campusDate()
    val startMs = dateMs + requireNotNull(start.minuteOfDay()) * 60_000L
    val endMs = dateMs + requireNotNull(end.minuteOfDay()) * 60_000L
    val timeRange get() = "$start–$end"

    fun overlaps(other: ScheduleItem) = this != other && startMs < other.endMs && other.startMs < endMs

    fun todoJson() = jsonOf(
        "week" to week, "day" to day, "periods" to JSONArray(periods), "date" to date,
        "startTime" to start, "endTime" to end, "title" to title, "note" to location,
    ).apply { if (isTodo) put("id", todoId) }
}

private fun JSONObject.parseItem(monday: Long? = null): ScheduleItem? {
    val todo = monday == null
    val title = text(if (todo) "title" else "course")
    val week = optInt("week")
    val day = optInt("day")
    val periods = optJSONArray("periods")?.let { list ->
        (0 until list.length()).map { list.optInt(it) }.filter { it in 1..16 }.distinct().sorted()
    }.orEmpty()
    if (title.isBlank() || week !in 1..60 || day !in 1..7 || periods.isEmpty()) return null
    if (todo && text("id").isEmpty()) return null
    val date = text("date")
    val millis = if (date.isEmpty() && monday != null) monday + (7 * (week - 1) + day - 1) * DAY_MS
        else date.dateMillis() ?: return null
    val start = text(if (todo) "startTime" else "start_time")
    val end = text(if (todo) "endTime" else "end_time")
    if ((start.minuteOfDay() ?: return null) >= (end.minuteOfDay() ?: return null)) return null
    return ScheduleItem(
        title, week, day, periods, millis, start, end, text(if (todo) "note" else "location"),
        todoId = if (todo) text("id") else "",
        teacher = text("teacher"), type = text("type"), courseId = text("course_id"),
        classId = text("class_id"), courseType = text("course_type"), credit = text("credit"),
        weekText = text("week_str"), description = text("description"),
        conflict = text("conflicts") !in listOf("", "false", "0", "[]", "{}"),
    )
}

internal fun parseCurriculum(data: JSONObject, studentNo: String): Curriculum {
    val returnedId = data.text("student_id")
    if (returnedId.isNotEmpty() && returnedId != studentNo) throw ApiError(0, "返回课表与当前登录学号不一致")
    val monday = data.text("week_1_monday").take(10).dateMillis()
    if (monday == null || Calendar.getInstance(campusZone).apply { timeInMillis = monday }.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
        throw ApiError(0, "课表缺少有效的第一周周一日期")
    }
    // Each instance already describes one occurrence, including exceptions to week_str.
    val rows = data.getJSONArray("instances")
    val parsed = rows.objects().mapNotNull { it.parseItem(monday) }
    if (rows.length() > 0 && parsed.isEmpty()) throw ApiError(0, "课表没有可识别的课程")
    return Curriculum(
        monday, parsed.distinct().sortedBy { it.startMs }, data.text("academic_year"),
        data.text("semester"), data.text("updated_at"), rows.length() - parsed.size,
    )
}

internal fun parseTodos(rows: JSONArray) = rows.objects().mapNotNull { it.parseItem() }.distinctBy { it.todoId }

internal data class FreeSlot(
    val dateMs: Long, val week: Int, val day: Int, val period: Int, val available: List<Int>,
) {
    fun spans(from: Int) = (from..minOf(from + 3, periodTimes.size)).takeWhile { it in available }

    fun todo(start: Int, end: Int, title: String, note: String): ScheduleItem {
        require(start >= 1 && end in spans(start) && title.isNotBlank() && title.characters() <= 40 && note.characters() <= 80)
        return ScheduleItem(
            title.trim(), week, day, (start..end).toList(), dateMs,
            periodTimes[start - 1].first, periodTimes[end - 1].second, note.trim(),
        )
    }
}

internal data class FetchedCurriculum(val curriculum: Curriculum, val raw: JSONObject)

internal suspend fun CampusApi.fetchCurriculum(account: Account, refresh: Boolean): FetchedCurriculum {
    val response = if (account.cloud) cloud(
        "curriculum", account.token, query = if (refresh) mapOf("refresh" to "1") else emptyMap(),
    ) else directCurriculum(checkNotNull(account.identity))
    return FetchedCurriculum(parseCurriculum(response, account.studentNo), response)
}

internal suspend fun CampusApi.curriculum(account: Account, refresh: Boolean): Curriculum =
    fetchCurriculum(account, refresh).curriculum

internal suspend fun CampusApi.cloudTodos(token: String) = parseTodos(cloud("todos", token).getJSONArray("todos"))

internal suspend fun CampusApi.createTodo(token: String, event: ScheduleItem): ScheduleItem =
    requireNotNull(cloud("todos", token, event.todoJson()).getJSONObject("todo").parseItem())
