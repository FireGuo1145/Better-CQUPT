package cn.edu.cqupt.better.ui.curriculum

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.FreeSlot
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.ScheduleItem
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.freePeers
import cn.edu.cqupt.better.data.periodTimes
import cn.edu.cqupt.better.data.userMessage
import cn.edu.cqupt.better.data.weekNames
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.ActionRow
import cn.edu.cqupt.better.ui.ChoiceRow
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Notice
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ItemDetails(
    event: ScheduleItem, all: List<ScheduleItem>, model: CurriculumModel, dismiss: () -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        Modal(
            "删除待办", { deleting = false }, "确认删除", { model.editTodo(event, dismiss) },
            busy = model.busy, error = model.error,
        ) { Detail("删除「${event.title}」后无法恢复。") }
        return
    }
    Modal(event.title, dismiss) {
        if (!event.isTodo) {
            val credit = if (event.credit.toDoubleOrNull() != null) "${event.credit} 学分" else event.credit
            val summary = listOf(event.type, event.courseType, credit).filter(String::isNotBlank).distinct()
            if (summary.isNotEmpty()) Text(
                summary.joinToString("  ·  "), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp,
            )
        }
        ScheduleSummary(event)
        val conflicts = all.filter { it.overlaps(event) }
        if (conflicts.isNotEmpty()) Notice("与${conflicts.joinToString("、") { "「${it.title}」" }}时间冲突")
        else if (event.conflict) Notice("该课程存在时间冲突，请核对教学安排")

        if (event.isTodo) {
            if (event.location.isNotBlank()) Text(event.location, fontSize = 15.sp)
            ActionButton("删除待办", Modifier.fillMaxWidth(), danger = true) { deleting = true }
        } else {
            listOf(
                "教师" to event.teacher.ifBlank { "待公布" }, "周次" to event.weekText,
                "课程代码" to event.courseId, "教学班" to event.classId,
            ).forEach { (label, value) ->
                if (value.isNotBlank()) Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Detail(label)
                    Text(value, Modifier.weight(1f), fontSize = 15.sp, textAlign = TextAlign.End)
                }
            }
            if (event.description.isNotBlank()) Detail(event.description)
        }
    }
}

@Composable
private fun ScheduleSummary(event: ScheduleItem) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp),
        colors = CardDefaults.defaultColors(color = colors.tertiaryContainer),
    ) {
        Column(
            Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(event.timeRange, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = colors.onTertiaryContainer)
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            ) {
                Text("${event.date} ${weekNames[event.day - 1]}", color = colors.onSurfaceSecondary, fontSize = 13.sp)
                Text(
                    "第${event.week}周 · 第${event.periods.joinToString("、")}节",
                    color = colors.onSurfaceSecondary, fontSize = 13.sp,
                )
            }
            if (!event.isTodo) Text(
                event.location.ifBlank { "地点待公布" }, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center, color = colors.onSurface,
            )
        }
    }
}

private enum class SlotPage { Choose, Todo, Meet }

@Composable
internal fun SlotDialog(
    slot: FreeSlot, model: CurriculumModel, api: CampusApi, token: String,
    openChat: (Peer) -> Unit, dismiss: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(SlotPage.Choose) }
    val times = periodTimes[slot.period - 1]
    val summary = "${slot.dateMs.campusDate()}  ·  ${weekNames[slot.day - 1]}  ·  ${times.first}–${times.second}"
    when (page) {
        SlotPage.Choose -> Modal("这段时间做什么？", dismiss, "取消") {
            Detail(summary)
            ActionButton("添加待办", Modifier.fillMaxWidth(), primary = true) { page = SlotPage.Todo }
            if (token.isNotEmpty()) ActionButton("没课约 · 看看谁也没课", Modifier.fillMaxWidth()) { page = SlotPage.Meet }
            else Detail("使用风梨通行证登录后，可查看同一时间没课的同学。")
        }
        SlotPage.Todo -> TodoForm(slot, model, dismiss)
        SlotPage.Meet -> Modal("没课约", dismiss, "关闭") {
            Detail(summary)
            FreePeers(slot, api, token) { dismiss(); openChat(it) }
        }
    }
}

@Composable
private fun TodoForm(slot: FreeSlot, model: CurriculumModel, dismiss: () -> Unit) {
    var start by rememberSaveable { mutableIntStateOf(slot.period) }
    var end by rememberSaveable { mutableIntStateOf(slot.period) }
    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    Modal(
        "添加待办", dismiss, "保存",
        { model.editTodo(slot.todo(start, end, title, note), dismiss) },
        busy = model.busy, enabled = title.isNotBlank(), error = model.error,
    ) {
        Detail("${slot.dateMs.campusDate()}  ·  ${periodTimes[start - 1].first}–${periodTimes[end - 1].second}")
        ChoiceRow("开始节次", slot.available.map { "第 $it 节" }, slot.available.indexOf(start), enabled = !model.busy) {
            start = slot.available[it]
            end = start
        }
        val ends = slot.spans(start)
        if (ends.size > 1) {
            ChoiceRow("持续节次", ends.map { "${it - start + 1} 节" }, ends.indexOf(end), enabled = !model.busy) {
                end = ends[it]
            }
        }
        Field("待办内容", title, { title = it }, enabled = !model.busy, maxLength = 40, next = true)
        Field("备注或地点（选填）", note, { note = it }, enabled = !model.busy, maxLength = 80)
    }
}

@Composable
private fun ColumnScope.FreePeers(slot: FreeSlot, api: CampusApi, token: String, onChat: (Peer) -> Unit) {
    var peers by remember { mutableStateOf<List<Peer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(slot) {
        try { peers = api.freePeers(token, slot) }
        catch (e: Exception) { error = e.userMessage() }
    }
    when {
        error != null -> Notice(error.orEmpty())
        peers == null -> CircularProgressIndicator()
        peers.isNullOrEmpty() -> Detail("这段时间暂时没有其他空闲同学。")
        else -> peers.orEmpty().forEach { peer ->
            ActionRow(peer.name, if (peer.temporary) "临时会话" else "好友") { onChat(peer) }
        }
    }
}
