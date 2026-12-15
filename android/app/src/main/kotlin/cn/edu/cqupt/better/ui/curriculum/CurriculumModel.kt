package cn.edu.cqupt.better.ui.curriculum

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.Curriculum
import cn.edu.cqupt.better.data.FreeSlot
import cn.edu.cqupt.better.data.ScheduleItem
import cn.edu.cqupt.better.data.cloudTodos
import cn.edu.cqupt.better.data.createTodo
import cn.edu.cqupt.better.data.fetchCurriculum
import cn.edu.cqupt.better.data.parseCurriculum
import cn.edu.cqupt.better.data.parseTodos
import cn.edu.cqupt.better.data.userMessage
import cn.edu.cqupt.better.leadOptions
import cn.edu.cqupt.better.notificationsAllowed
import cn.edu.cqupt.better.remindersFor
import cn.edu.cqupt.better.setClassReminders
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal class CurriculumModel(
    private val context: Application, private val api: CampusApi, private val account: Account,
) : ViewModel() {
    private val preferences = context.getSharedPreferences(
        "schedule.${api.origin.hashCode()}.${account.userId}.${account.studentNo}",
        Context.MODE_PRIVATE,
    )
    var curriculum by mutableStateOf<Curriculum?>(null)
        private set
    var todos by mutableStateOf<List<ScheduleItem>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var reminder by mutableStateOf(preferences.getBoolean("enabled", false))
        private set
    var lead by mutableIntStateOf(preferences.getInt("lead", 15).takeIf { it in leadOptions } ?: 15)
        private set
    var scheduled by mutableIntStateOf(0)
        private set
    var slot by mutableStateOf<FreeSlot?>(null)
    private var todosLoaded = false

    init {
        restoreCache()
        refresh(force = false)
    }

    private fun restoreCache() {
        if (!account.cloud) return
        preferences.getString("curriculum", null)?.let { raw ->
            runCatching { parseCurriculum(JSONObject(raw), account.studentNo) }
                .onSuccess { curriculum = it }
                .onFailure { preferences.edit { remove("curriculum") } }
        }
        preferences.getString("todos", null)?.let { raw ->
            runCatching { parseTodos(JSONArray(raw)) }
                .onSuccess {
                    todos = it
                    todosLoaded = true
                }
                .onFailure { preferences.edit { remove("todos") } }
        }
    }

    fun refresh(force: Boolean = true) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val todoJob = async {
                    runCatching {
                        if (account.cloud) api.cloudTodos(account.token)
                        else parseTodos(JSONArray(preferences.getString("todos", "[]")))
                    }
                }
                val result = runCatching { api.fetchCurriculum(account, force) }
                result.onSuccess { fetched ->
                    curriculum = fetched.curriculum
                    if (account.cloud) preferences.edit { putString("curriculum", fetched.raw.toString()) }
                }.onFailure { error = it.userMessage() }
                todoJob.await().onSuccess {
                    todos = it
                    todosLoaded = true
                    if (account.cloud) preferences.edit { putString("todos", JSONArray(it.map { item -> item.todoJson() }).toString()) }
                }.onFailure { error = "待办更新失败，" + it.userMessage() }
                if (curriculum != null) syncReminders()
            } finally { busy = false }
        }
    }

    fun changeReminder(enabled: Boolean, minutes: Int = lead) {
        reminder = enabled
        lead = minutes
        preferences.edit { putBoolean("enabled", enabled); putInt("lead", minutes) }
        syncReminders()
    }

    fun syncReminders() {
        if (!reminder || !context.notificationsAllowed()) {
            scheduled = 0
            context.setClassReminders(null)
            return
        }
        val schedule = curriculum ?: return
        if (!todosLoaded) return // Preserve previously scheduled reminders on partial offline loads.
        val items = remindersFor(schedule.withTodos(todos), System.currentTimeMillis())
        context.setClassReminders(lead, items)
        scheduled = items.size
    }

    fun openSlot(target: FreeSlot) {
        if (busy || !todosLoaded) return
        error = null
        slot = target
    }

    fun editTodo(item: ScheduleItem, onDone: () -> Unit) {
        if (busy) return
        if (!item.isTodo && curriculum?.withTodos(todos)?.any(item::overlaps) == true) {
            error = "该时段已有安排，请重新选择节次"
            return
        }
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val next = if (item.isTodo) {
                    if (account.cloud) api.cloud("todos/${item.todoId}", account.token, method = "DELETE")
                    todos.filterNot { it.todoId == item.todoId }
                } else {
                    val created = if (account.cloud) api.createTodo(account.token, item)
                        else item.copy(todoId = UUID.randomUUID().toString())
                    todos + created
                }
                preferences.edit { putString("todos", JSONArray(next.map { it.todoJson() }).toString()) }
                todos = next
                syncReminders()
                onDone()
            } catch (e: Exception) { error = e.userMessage() }
            finally { busy = false }
        }
    }
}
