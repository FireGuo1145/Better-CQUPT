package cn.edu.cqupt.better.ui.curriculum

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.FreeSlot
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.ScheduleItem
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.freePeers
import cn.edu.cqupt.better.data.periodTimes
import cn.edu.cqupt.better.data.userMessage
import cn.edu.cqupt.better.data.weekNames
import cn.edu.cqupt.better.ui.ChoiceRow
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.DialogField
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Notice
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.emphasized

@Composable
internal fun ItemDetails(
    event: ScheduleItem,
    all: List<ScheduleItem>,
    model: CurriculumModel,
    dismiss: () -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        Modal(
            title = "删除待办",
            onDismiss = { deleting = false },
            confirm = "确认删除",
            onConfirm = { model.editTodo(event, dismiss) },
            busy = model.busy,
            destructive = true,
            error = model.error,
        ) {
            Detail("删除「${event.title}」后无法恢复。")
        }
        return
    }
    Modal(title = event.title, onDismiss = dismiss) {
        if (!event.isTodo) {
            val credit = if (event.credit.toDoubleOrNull() != null) "${event.credit} 学分" else event.credit
            val summary = listOf(event.type, event.courseType, credit).filter(String::isNotBlank).distinct()
            if (summary.isNotEmpty()) {
                Text(
                    text = summary.joinToString("  "),
                    modifier = Modifier.fillMaxWidth(),
                    color = MochiTheme.colorScheme.onSurfaceVariant,
                    style = MochiTheme.textStyles.footnote,
                )
            }
        }
        ScheduleSummary(event)
        val conflicts = all.filter { it.overlaps(event) }
        if (conflicts.isNotEmpty()) {
            Notice("与${conflicts.joinToString("、") { "「${it.title}」" }}时间冲突")
        } else if (event.conflict) {
            Notice("该课程存在时间冲突，请核对教学安排")
        }

        if (event.isTodo) {
            if (event.location.isNotBlank()) {
                Text(event.location, style = MochiTheme.textStyles.subhead)
            }
            MochiListCard {
                MochiListButton(
                    text = "删除待办",
                    onClick = { deleting = true },
                    destructive = true,
                    centered = true,
                )
            }
        } else {
            val rows = listOf(
                "教师" to event.teacher.ifBlank { "待公布" },
                "周次" to event.weekText,
                "课程代码" to event.courseId,
                "教学班" to event.classId,
            ).filter { it.second.isNotBlank() }
            if (rows.isNotEmpty()) {
                MochiListCard {
                    rows.forEach { (label, value) ->
                        MochiListRow(title = label, value = value)
                    }
                }
            }
            if (event.description.isNotBlank()) Detail(event.description)
        }
    }
}

@Composable
private fun ScheduleSummary(event: ScheduleItem) {
    val colors = MochiTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.secondaryContainer, MochiRoundedRectangle(20.dp))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = event.timeRange,
            style = MochiTheme.textStyles.headlineSmall.emphasized(),
            color = colors.onSecondaryContainer,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                text = "${event.date} ${weekNames[event.day - 1]}",
                color = colors.onSecondaryContainer.copy(alpha = 0.8f),
                style = MochiTheme.textStyles.footnote,
            )
            Text(
                text = "第${event.week}周 第${event.periods.joinToString("、")}节",
                color = colors.onSecondaryContainer.copy(alpha = 0.8f),
                style = MochiTheme.textStyles.footnote,
            )
        }
        if (!event.isTodo) {
            Text(
                text = event.location.ifBlank { "地点待公布" },
                style = MochiTheme.textStyles.body.emphasized(),
                color = colors.onSecondaryContainer,
            )
        }
    }
}

private enum class SlotPage { Choose, Todo, Meet }

@Composable
internal fun SlotDialog(
    slot: FreeSlot,
    model: CurriculumModel,
    api: CampusApi,
    token: String,
    openChat: (Peer) -> Unit,
    dismiss: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(SlotPage.Choose) }
    val times = periodTimes[slot.period - 1]
    val summary = "${slot.dateMs.campusDate()}  ${weekNames[slot.day - 1]}  ${times.first}–${times.second}"
    when (page) {
        SlotPage.Choose -> Modal("这段时间做什么？", dismiss, "取消") {
            Detail(summary)
            MochiListCard {
                MochiListRow(
                    title = "添加待办",
                    chevron = true,
                    leading = { MochiLucideIcon("calendar-plus") },
                    onClick = { page = SlotPage.Todo },
                )
                if (token.isNotEmpty()) {
                    MochiListRow(
                        title = "没课约",
                        subtitle = "看看谁也没课",
                        chevron = true,
                        leading = { MochiLucideIcon("users") },
                        onClick = { page = SlotPage.Meet },
                    )
                }
            }
            if (token.isEmpty()) {
                Detail("使用风梨通行证登录后，可查看同一时间没课的同学。")
            }
        }

        SlotPage.Todo -> TodoForm(slot, model, dismiss)

        SlotPage.Meet -> Modal("没课约", dismiss, "关闭") {
            Detail(summary)
            FreePeers(slot, api, token) {
                dismiss()
                openChat(it)
            }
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
        title = "添加待办",
        onDismiss = dismiss,
        confirm = "保存",
        onConfirm = { model.editTodo(slot.todo(start, end, title, note), dismiss) },
        busy = model.busy,
        enabled = title.isNotBlank(),
        error = model.error,
    ) {
        Detail("${slot.dateMs.campusDate()}  ${periodTimes[start - 1].first}–${periodTimes[end - 1].second}")
        MochiListCard {
            ChoiceRow(
                title = "开始节次",
                options = slot.available.map { "第 $it 节" },
                selected = slot.available.indexOf(start),
                enabled = !model.busy,
            ) {
                start = slot.available[it]
                end = start
            }
            val ends = slot.spans(start)
            if (ends.size > 1) {
                ChoiceRow(
                    title = "持续节次",
                    options = ends.map { "${it - start + 1} 节" },
                    selected = ends.indexOf(end),
                    enabled = !model.busy,
                ) {
                    end = ends[it]
                }
            }
        }
        DialogField(
            label = "待办内容",
            value = title,
            onChange = { title = it },
            enabled = !model.busy,
            maxLength = 40,
            next = true,
            autoFocus = true,
        )
        DialogField(
            label = "备注或地点（选填）",
            value = note,
            onChange = { note = it },
            enabled = !model.busy,
            maxLength = 80,
        )
    }
}

@Composable
private fun ColumnScope.FreePeers(slot: FreeSlot, api: CampusApi, token: String, onChat: (Peer) -> Unit) {
    var peers by remember { mutableStateOf<List<Peer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(slot) {
        try {
            peers = api.freePeers(token, slot)
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }
    when {
        error != null -> Notice(error.orEmpty())
        peers == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            MochiActivityIndicator()
        }
        peers.isNullOrEmpty() -> Detail("这段时间暂时没有其他空闲同学。")
        else -> MochiListCard {
            peers.orEmpty().forEach { peer ->
                MochiListRow(
                    title = peer.name,
                    value = if (peer.temporary) "临时会话" else "好友",
                    chevron = true,
                    onClick = { onChat(peer) },
                )
            }
        }
    }
}
