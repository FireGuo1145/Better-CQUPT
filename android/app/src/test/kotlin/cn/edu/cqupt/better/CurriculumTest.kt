package cn.edu.cqupt.better

import cn.edu.cqupt.better.data.ApiError
import cn.edu.cqupt.better.data.DAY_MS
import cn.edu.cqupt.better.data.FreeSlot
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.jsonOf
import cn.edu.cqupt.better.data.parseCurriculum
import cn.edu.cqupt.better.data.parseTodos
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CurriculumTest {
    private val id = "0012345678"
    private val lesson = JSONObject("""{
        "course":"高等数学", "periods":[2,1,2], "day":1, "week":1, "week_str":"1-18周",
        "start_time":"08:00", "end_time":"09:40", "location":"教学楼", "teacher":"王老师"
    }""")
    private val data = jsonOf(
        "student_id" to id, "week_1_monday" to "2026-09-07", "instances" to JSONArray().put(lesson),
    )

    @Test fun doesNotReexpandInstancesAndCountsWeeksInShanghai() {
        data.getJSONArray("instances").put(lesson).put(JSONObject(lesson.toString()).put("week", 61))
        val schedule = parseCurriculum(data, id)
        val entry = schedule.lessons.single()
        assertEquals(listOf(1, 2), entry.periods)
        assertEquals(1, schedule.skipped)
        assertEquals(20, schedule.maxWeek)
        assertEquals("2026-09-07 08:00", entry.startMs.campusDate("yyyy-MM-dd HH:mm"))
        assertEquals(0L, entry.startMs % DAY_MS)
        assertEquals(0, schedule.currentWeek(schedule.monday - 1))
        assertEquals(1, schedule.currentWeek(schedule.monday))
        assertEquals(2, schedule.currentWeek(schedule.day(2, 1)))
        assertEquals("2026-09-13", schedule.day(1, 7).campusDate())
    }

    @Test fun validatesOwnerMondayDatesAndBoundaries() {
        assertThrows(ApiError::class.java) { parseCurriculum(data, "1234567890") }
        assertThrows(ApiError::class.java) { parseCurriculum(data.put("week_1_monday", "2026-09-08"), id) }
        data.put("week_1_monday", "2026-09-07")
        lesson.put("periods", JSONArray("[16]")).put("week", 60)
        assertEquals(60, parseCurriculum(data, id).maxWeek)
        lesson.put("date", "2026-02-30")
        assertThrows(ApiError::class.java) { parseCurriculum(data, id) }
        lesson.put("date", "2026-09-08").put("end_time", "08:00")
        assertThrows(ApiError::class.java) { parseCurriculum(data, id) }
    }

    @Test fun todoSpansOnlyFreeConsecutivePeriodsAndRoundTripsUnicode() {
        val course = parseCurriculum(data, id).lessons.single()
        val slot = FreeSlot(course.dateMs, 1, 1, 3, listOf(3, 4, 5, 6, 7, 9, 10, 12))
        assertEquals(listOf(3, 4, 5, 6), slot.spans(3))
        assertEquals(listOf(9, 10), slot.spans(9))
        assertEquals(listOf(12), slot.spans(12))
        assertEquals("21:45–22:30", slot.todo(12, 12, "晚自习", "").timeRange)
        assertThrows(IllegalArgumentException::class.java) { slot.todo(7, 9, "无效", "") }
        assertThrows(IllegalArgumentException::class.java) { slot.todo(3, 7, "无效", "") }
        val todo = slot.todo(3, 4, "📚".repeat(40), "图书馆").copy(todoId = "local")
        assertEquals("10:15–11:55", todo.timeRange)
        assertEquals(todo, parseTodos(JSONArray().put(todo.todoJson())).single())
        assertFalse(course.overlaps(todo))
        assertTrue(course.overlaps(course.copy(title = "重叠课程")))
    }

    @Test fun reminderTransitionsAndScheduleLimits() {
        val course = parseCurriculum(data, id).lessons.single()
        val lead = 15
        val start = course.startMs
        val end = course.endMs
        val before = start - lead * 60_000L
        val item = remindersFor(listOf(course), before).single()
        val items = listOf(item)
        assertEquals(ReminderState(null, before), reminderState(items, before - 1, lead))
        assertEquals(ReminderState(item, start), reminderState(items, before, lead))
        assertEquals(ReminderState(item, end), reminderState(items, start, lead))
        assertEquals(ReminderState(null, null), reminderState(items, end, lead))
        assertTrue(remindersFor(listOf(course), start - 14 * DAY_MS - 1).isEmpty())
        assertEquals(80, remindersFor((1..90).map { course.copy(title = "$it") }, start).size)
    }

    @Test fun sameWeekFromADifferentTermDoesNotOccupyTheSlotOrScheduleAnAlarm() {
        val term = parseCurriculum(data, id)
        val slot = FreeSlot(term.monday, 1, 1, 3, listOf(3))
        val current = slot.todo(3, 3, "复习", "").copy(todoId = "current")
        val prior = current.copy(todoId = "prior", dateMs = current.dateMs - 140 * DAY_MS)
        val saved = listOf(prior, current)
        assertEquals(listOf(term.lessons.single(), current), term.withTodos(saved))
        assertEquals(listOf(prior, current), saved)
    }
}
