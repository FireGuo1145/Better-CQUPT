package cn.edu.cqupt.better.ui.messages

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.edu.cqupt.better.data.Conversation
import cn.edu.cqupt.better.data.DAY_MS
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.Message
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.characters
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Modal
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiBarIconDropdown
import ui.feice.mochi.basic.MochiComposerBar
import ui.feice.mochi.basic.MochiContextMenu
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiToolbarScaffold
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.glass.rememberMochiBarBackdrop
import ui.feice.mochi.effect.mask.mochiScrollEdgeBlur
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiScrollEdgeDefaults
import ui.feice.mochi.navigation.MochiTitleBar
import ui.feice.mochi.navigation.MochiTitleBarDefaults
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

private enum class PeerAction { Menu, Remove, Block }

@Composable
internal fun PeerMenu(model: MessageModel, peer: Peer) {
    var action by remember { mutableStateOf<PeerAction?>(null) }
    val dismiss = { action = null }
    val items = remember(peer.temporary) {
        if (peer.temporary) {
            persistentListOf(
                MochiItem("添加该用户", icon = { tint -> MochiLucideIcon("user-plus", tint = tint) }),
                MochiItem("屏蔽该用户", destructive = true, divider = true, icon = { tint -> MochiLucideIcon("ban", tint = tint) }),
            )
        } else {
            persistentListOf(
                MochiItem("删除好友", destructive = true, icon = { tint -> MochiLucideIcon("user-minus", tint = tint) }),
                MochiItem("屏蔽该用户", destructive = true, divider = true, icon = { tint -> MochiLucideIcon("ban", tint = tint) }),
            )
        }
    }

    MochiBarIconDropdown(
        expanded = action == PeerAction.Menu,
        onExpandedChange = { action = if (it) PeerAction.Menu else null },
        items = items,
        onItemClick = { index ->
            when {
                peer.temporary && index == 0 -> {
                    dismiss()
                    model.add("", "来自没课约临时会话", peer.id) {}
                }
                !peer.temporary && index == 0 -> action = PeerAction.Remove
                index == 1 -> action = PeerAction.Block
            }
        },
        enabled = !model.busy,
        navId = "chat.more",
        contentKey = "more",
    ) {
        MochiLucideIcon("ellipsis", size = 20.dp, contentDescription = "会话操作")
    }

    when (action) {
        PeerAction.Remove -> Modal(
            title = "删除好友",
            onDismiss = dismiss,
            confirm = "删除",
            onConfirm = { model.remove(peer, dismiss) },
            busy = model.busy,
            destructive = true,
            error = model.actionError,
        ) {
            Detail("确定删除好友「${peer.name}」？本机历史消息仍会保留。")
        }

        PeerAction.Block -> BlockConfirmation(model, peer.name, peer.id, dismiss)
        else -> Unit
    }
}

@Composable
internal fun Chat(model: MessageModel, thread: Conversation, active: Boolean = true) {
    val group = thread as? Group
    val account = model.account.userId
    var displayedRows by remember(thread.key) { mutableStateOf(model.history.rows) }
    if (active && model.thread?.key == thread.key) displayedRows = model.history.rows
    val rows = displayedRows
    val context = LocalContext.current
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
    val subtitle = when {
        thread is Group -> "${thread.count} 人 ${roleLabel(thread.role)}" + if (thread.muted) " 全员禁言" else ""
        thread is Peer && thread.system -> "官方系统提醒"
        thread is Peer && thread.temporary -> "临时会话，对方回复前限发 1 条"
        else -> "好友会话"
    }
    val list = rememberLazyListState()
    val latest = rows.lastOrNull()
    LaunchedEffect(latest?.id) {
        if (latest != null && (list.firstVisibleItemIndex <= 1 || latest.sender == account)) list.scrollToItem(0)
    }

    var selected by remember { mutableStateOf<Message?>(null) }
    val background = MochiDefaults.groupedBackground()
    val topBackdrop = rememberMochiBarBackdrop(background)
    val edgeProgress = MochiScrollEdgeDefaults.progress(list)
    val barBottom = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + MochiTitleBarDefaults.Height

    MochiToolbarScaffold(
        modifier = Modifier.fillMaxSize(),
        background = background,
        toolbar = {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val hasFeedback = model.pollError != null || model.cacheError != null || model.actionError != null || model.notice != null
                if (hasFeedback) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Feedback(model)
                    }
                }
                MochiComposerBar(
                    value = model.draft,
                    onValueChange = {
                        if (it.characters() <= 200) {
                            model.draft = it
                            model.actionError = null
                        }
                    },
                    onSend = model::send,
                    enabled = !locked && !model.busy,
                    canSend = model.ready && !locked && !model.busy && model.draft.isNotBlank(),
                    placeholder = when {
                        waiting -> "等待对方回复"
                        group?.canSend == false -> "已开启全员禁言"
                        else -> "输入消息（${model.draft.characters()}/200）"
                    },
                    maxLines = 4,
                )
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(background)) {
            LazyColumn(
                reverseLayout = true,
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .mochiBackdropSource(topBackdrop)
                    .mochiScrollEdgeBlur(barBottom, alpha = edgeProgress),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = barBottom + 12.dp,
                    bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            ) {
                items(rows.asReversed(), key = { it.id }) { message ->
                    val mine = message.sender == account
                    val deletable = group != null && message.canDelete(account, group, now)
                    val menuItems = remember(message.id, deletable) {
                        if (deletable) {
                            persistentListOf(
                                MochiItem(
                                    label = "复制",
                                    icon = { tint -> MochiLucideIcon("copy", tint = tint) },
                                ),
                                MochiItem(
                                    label = "删除",
                                    destructive = true,
                                    divider = true,
                                    icon = { tint -> MochiLucideIcon("trash-2", tint = tint) },
                                ),
                            )
                        } else {
                            persistentListOf(
                                MochiItem(
                                    label = "复制",
                                    icon = { tint -> MochiLucideIcon("copy", tint = tint) },
                                ),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = if (mine) 42.dp else 0.dp, end = if (mine) 0.dp else 42.dp),
                        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (group != null) {
                            val name = message.name.ifBlank { if (mine) "我" else "风梨用户" }
                            val label = if (message.role in listOf("owner", "admin")) "$name (${roleLabel(message.role)})" else name
                            Detail(label)
                        }
                        MochiContextMenu(
                            items = menuItems,
                            onItemClick = { index ->
                                when (index) {
                                    0 -> context.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("message", message.content))
                                    1 -> if (deletable && !model.busy) selected = message
                                }
                            },
                            shape = MochiRoundedRectangle(18.dp),
                            cornerRadius = 18.dp,
                        ) {
                            Bubble(message.content, mine)
                        }
                        Text(
                            text = message.time.campusDate("MM-dd HH:mm"),
                            style = MochiTheme.textStyles.labelSmall,
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (rows.isEmpty()) {
                    item(key = "empty-chat") {
                        Detail(if (model.loading) "正在加载…" else "暂无消息")
                    }
                }
            }

            MochiTitleBar(
                title = thread.name,
                subtitle = subtitle,
                navigationIcon = { MochiBackButton() },
                actions = {
                    when {
                        thread is Group -> MochiBarIconButton(
                            onClick = { model.navigate(MailPage.GroupInfo) },
                            navId = "chat.more",
                            contentKey = "more",
                        ) {
                            MochiLucideIcon("ellipsis", size = 20.dp, contentDescription = "群聊信息")
                        }
                        thread is Peer && !thread.system -> PeerMenu(model, thread)
                    }
                },
                background = background,
                backgroundProgress = edgeProgress,
                backdrop = topBackdrop,
            )
        }
    }

    selected?.let { message ->
        if (group != null) {
            Modal(
                title = "删除群消息",
                onDismiss = { selected = null },
                confirm = "删除",
                onConfirm = { model.delete(group, message) { selected = null } },
                busy = model.busy,
                enabled = message in rows && message.canDelete(account, group, now),
                destructive = true,
                error = model.actionError,
            ) {
                Detail(message.content)
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    val colors = MochiTheme.colorScheme
    val shape = MochiRoundedRectangle(18.dp)
    Box(
        modifier = Modifier
            .background(if (mine) colors.primary else colors.surfaceContainerLowest, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            color = if (mine) colors.onPrimary else colors.onSurface,
            style = MochiTheme.textStyles.subhead,
        )
    }
}
