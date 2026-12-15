package cn.edu.cqupt.better.ui.messages

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.data.Conversation
import cn.edu.cqupt.better.data.DAY_MS
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.Message
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.characters
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.ActionMenu
import cn.edu.cqupt.better.ui.ActionRow
import cn.edu.cqupt.better.ui.CampusIcons
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.IconAction
import cn.edu.cqupt.better.ui.Modal
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class PeerAction { Menu, Remove, Block }

@Composable
internal fun PeerMenu(model: MessageModel, peer: Peer) {
    var action by remember { mutableStateOf<PeerAction?>(null) }
    val dismiss = { action = null }
    Box {
        IconAction(CampusIcons.More, "会话操作", !model.busy) { action = PeerAction.Menu }
        ActionMenu(action == PeerAction.Menu, dismiss) {
            if (peer.temporary) ActionRow("添加该用户") {
                dismiss()
                model.add("", "来自没课约临时会话", peer.id) {}
            } else ActionRow("删除好友", danger = true) { action = PeerAction.Remove }
            ActionRow("屏蔽该用户", danger = true) { action = PeerAction.Block }
        }
        when (action) {
            PeerAction.Remove -> Modal(
                "删除好友", dismiss, "删除", { model.remove(peer, dismiss) }, model.busy, error = model.actionError,
            ) { Detail("确定删除好友「${peer.name}」？本机历史消息仍会保留。") }
            PeerAction.Block -> BlockConfirmation(model, peer.name, peer.id, dismiss)
            else -> Unit
        }
    }
}

@Composable
internal fun Chat(model: MessageModel, thread: Conversation, modifier: Modifier, active: Boolean = true) {
    val group = thread as? Group
    val account = model.account.userId
    var displayedRows by remember(thread.key) { mutableStateOf(model.history.rows) }
    if (active && model.thread?.key == thread.key) displayedRows = model.history.rows
    val rows = displayedRows
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rows, thread) {
        now = System.currentTimeMillis()
        val deadlines = when {
            group != null && !group.manager -> rows.filter { it.sender == account }.map { it.time + 120_001L }
            thread is Peer && thread.temporary -> rows.map { it.time + 7 * DAY_MS }
            else -> emptyList()
        }
        for (target in deadlines.sorted()) {
            if (target <= now) continue
            delay(target - now)
            now = System.currentTimeMillis()
        }
    }
    val waiting = thread is Peer && thread.temporary && model.history.waitingForReply(account, now)
    val locked = waiting || group?.canSend == false
    val description = when {
        thread is Group -> "${thread.count} 人  ·  ${roleLabel(thread.role)}" + if (thread.muted) "  ·  全员禁言" else ""
        thread is Peer && thread.system -> "官方系统提醒  ·  本机持久保存"
        thread is Peer && thread.temporary -> "临时消息  ·  对方回复前只能发送 1 条"
        else -> "好友会话  ·  服务端保留 7 天，本机持久保存"
    }
    val list = rememberLazyListState()
    val latest = rows.lastOrNull()
    LaunchedEffect(latest?.id) {
        if (latest != null && (list.firstVisibleItemIndex <= 1 || latest.sender == account)) list.scrollToItem(0)
    }
    var menuMessage by remember { mutableStateOf<Message?>(null) }
    var selected by remember { mutableStateOf<Message?>(null) }
    Column(modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Detail(description)
        LazyColumn(
            reverseLayout = true, state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        ) {
            items(rows.asReversed(), key = { it.id }) { message ->
                val mine = message.sender == account
                val deletable = group != null && message.canDelete(account, group, now)
                Column(
                    Modifier.fillMaxWidth().padding(start = if (mine) 42.dp else 0.dp, end = if (mine) 0.dp else 42.dp),
                    horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (group != null) {
                        val name = message.name.ifBlank { if (mine) "我" else "风梨用户" }
                        Detail(if (message.role in listOf("owner", "admin")) "$name  ·  ${roleLabel(message.role)}" else name)
                    }
                    Box {
                        Bubble(message.content, mine) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuMessage = message
                        }
                        ActionMenu(
                            show = menuMessage?.id == message.id,
                            onDismiss = { menuMessage = null },
                            alignment = if (mine) PopupPositionProvider.Align.End else PopupPositionProvider.Align.Start,
                        ) {
                            ActionRow("复制") {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("message", message.content))
                                menuMessage = null
                            }
                            if (deletable) {
                                ActionRow("删除", enabled = !model.busy, danger = true) {
                                    menuMessage = null
                                    selected = message
                                }
                            }
                        }
                    }
                    Text(
                        message.time.campusDate("MM-dd HH:mm"), fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            if (rows.isEmpty()) item { Detail(if (model.loading) "正在加载…" else "暂无消息") }
        }
        Feedback(model)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(
                if (locked) { if (waiting) "等待对方回复" else "已开启全员禁言" } else "输入消息",
                model.draft, { model.draft = it; model.actionError = null }, modifier = Modifier.weight(1f),
                enabled = !locked && !model.busy, maxLines = 4,
            )
            ActionButton("发送", enabled = model.ready && !locked && !model.busy && model.draft.isNotBlank(), primary = true, onClick = model::send)
        }
        Detail("${model.draft.characters()}/200  ·  每分钟最多发送 10 条")
    }
    selected?.let { message ->
        if (group != null) Modal(
            "删除群消息", { selected = null }, "删除",
            { model.delete(group, message) { selected = null } }, model.busy,
            enabled = message in rows && message.canDelete(account, group, now), error = model.actionError,
        ) { Detail(message.content) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(text: String, mine: Boolean, onLongClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).combinedClickable(
            onClick = {},
            onLongClick = onLongClick,
            onLongClickLabel = "消息操作",
        ),
        cornerRadius = 18.dp, insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        colors = CardDefaults.defaultColors(color = if (mine) colors.primary else colors.surfaceContainer),
    ) {
        Text(text, color = if (mine) colors.onPrimary else colors.onSurface)
    }
}
