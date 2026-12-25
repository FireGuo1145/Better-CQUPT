package cn.edu.cqupt.better.ui.messages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.edu.cqupt.better.data.Conversation
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.preview
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.DialogField
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Notice
import cn.edu.cqupt.better.ui.RefreshBarAction
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupDropdownItem
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.content.MochiBlurCrossfade
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

internal fun LazyListScope.messagesPage(model: MessageModel, logout: () -> Unit) {
    if (!model.account.cloud) {
        item(key = "offline-messages") {
            var confirm by remember { mutableStateOf(false) }
            MochiEmptyState(
                title = "好友消息",
                message = "通过风梨通行证登录后，可收发好友消息、参与群聊和使用「没课约」。",
                icon = { MochiLucideIcon("message-circle", size = 48.dp) },
                action = {
                    MochiButton(onClick = { confirm = true }, style = MochiButtonStyle.Filled) {
                        Text("切换登录方式")
                    }
                },
            )
            if (confirm) {
                Modal(
                    title = "切换登录方式",
                    onDismiss = { confirm = false },
                    confirm = "退出登录",
                    onConfirm = logout,
                    destructive = true,
                ) {
                    Detail("将退出当前校方账号并取消已排程的提醒。")
                }
            }
        }
        return
    }

    val hasFeedback = model.pollError != null || model.cacheError != null || model.actionError != null || model.notice != null
    if (hasFeedback) {
        item(key = "feedback") { Feedback(model) }
    }

    val pending = model.contacts.incoming.size
    if (pending > 0) {
        item(key = "requests") {
            MochiListSection {
                MochiListRow(
                    title = "好友申请",
                    subtitle = "点击查看收到的申请",
                    value = "$pending",
                    chevron = true,
                    leading = { MochiLucideIcon("user-plus") },
                    onClick = { model.navigate(MailPage.Requests) },
                )
            }
        }
    }

    fun section(key: String, title: String, rows: List<Conversation>) {
        if (rows.isEmpty() && key != "friends") return
        if (rows.isEmpty()) {
            item(key = "$key-empty") {
                MochiEmptyState(
                    title = if (model.loading) "正在加载消息" else "还没有好友",
                    message = if (model.loading) null else "点击右上角「+」添加好友或查看申请。",
                    icon = { MochiLucideIcon("users", size = 44.dp) },
                )
            }
            return
        }
        mochiListSection(key = key, header = "$title（${rows.size}）") {
            rows(rows, key = { it.key }) { row ->
                val name = when (row) {
                    is Peer -> row.name.ifEmpty { "风梨用户" }
                    is Group -> row.name
                }
                val (time, preview) = row.preview(model.previews[row.key])
                val subtitleText = preview.ifEmpty {
                    when (row) {
                        is Peer -> row.studentNo.ifEmpty { "暂无消息" }
                        is Group -> "${row.count} 人"
                    }
                }.replace('\n', ' ').take(70)
                val timeLabel = time.takeIf { it > 0 }?.campusDate("MM-dd HH:mm")
                MochiListRow(
                    title = name,
                    subtitle = subtitleText,
                    value = timeLabel,
                    chevron = true,
                    status = if (row is Group && row.muted) {
                        { MochiListStatusChip("全员禁言") }
                    } else {
                        null
                    },
                    onClick = { model.open(row) },
                )
            }
        }
    }

    section("groups", "群聊", model.groups)
    section("temporary", "临时消息", model.contacts.peers.filter { it.temporary })
    section("friends", "好友", model.contacts.peers.filterNot { it.temporary })
}

@Composable
internal fun MessagesTopBarActions(model: MessageModel) {
    var invite by remember { mutableStateOf(false) }
    val pending = model.contacts.incoming.size
    val menuItems = remember(pending) {
        persistentListOf(
            MochiItem(
                label = "添加好友",
                icon = { tint -> MochiLucideIcon("user-plus", tint = tint) },
            ),
            MochiItem(
                label = if (pending > 0) "提醒列表（$pending）" else "提醒列表",
                icon = { tint -> MochiLucideIcon("bell", tint = tint) },
            ),
        )
    }

    MochiBarGroup(navId = "messages.actions") {
        MochiBarGroupDropdownItem(
            expanded = model.menu,
            onExpandedChange = { model.menu = it },
            items = menuItems,
            onItemClick = { index ->
                when (index) {
                    0 -> {
                        model.menu = false
                        model.actionError = null
                        invite = true
                    }
                    1 -> model.navigate(MailPage.Requests)
                }
            },
            navId = "messages.add",
            contentKey = "plus",
        ) {
            MochiLucideIcon("plus", size = 20.dp, contentDescription = "好友操作")
        }
        MochiBarGroupItem(
            onClick = { if (!model.loading) model.refresh() },
            enabled = !model.loading,
            navId = "campus.refresh",
            contentKey = "refresh",
        ) {
            MochiBlurCrossfade(model.loading) { running ->
                if (running) {
                    MochiActivityIndicator(size = 18.dp)
                } else {
                    MochiLucideIcon("refresh-cw", size = 20.dp, contentDescription = "刷新")
                }
            }
        }
    }

    if (invite) {
        var query by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        Modal(
            title = "添加好友",
            onDismiss = {
                invite = false
                model.actionError = null
            },
            confirm = "发送申请",
            onConfirm = { model.add(query, note) { invite = false } },
            busy = model.busy,
            enabled = query.length == 7 || query.length == 10,
            error = model.actionError,
        ) {
            DialogField(
                label = "统一认证码或学号",
                value = query,
                onChange = { query = it },
                numeric = true,
                maxLength = 10,
                next = true,
                autoFocus = true,
            )
            DialogField(
                label = "申请备注（选填）",
                value = note,
                onChange = { note = it },
                maxLength = 60,
            )
            Detail("对方在提醒列表中同意申请后，就可以开始聊天。")
        }
    }
}

@Composable
internal fun Feedback(model: MessageModel) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        model.pollError?.let { Notice(it) }
        model.cacheError?.let { Notice(it) }
        model.actionError?.let { Notice(it) }
        model.notice?.let { Notice(it, error = false) }
    }
}

@Composable
internal fun MessageObserver(model: MessageModel, active: Boolean) {
    val owner = LocalLifecycleOwner.current
    val page = model.page
    val thread = model.thread
    val secondary = page != MailPage.Inbox
    LaunchedEffect(owner, page, thread?.key, active, model.generation, model.busy) {
        if (model.account.cloud && !model.busy && (active || secondary)) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observe() }
        }
    }
}

@Composable
internal fun MessageSubpage(model: MessageModel, page: MailPage, active: Boolean) {
    var displayedThread by remember { mutableStateOf(model.thread) }
    if (model.thread != null) displayedThread = model.thread
    val thread = model.thread ?: displayedThread

    if (page == MailPage.Chat && thread != null) {
        Chat(model = model, thread = thread, active = active)
        return
    }

    val title = when (page) {
        MailPage.Requests -> "提醒列表"
        MailPage.GroupInfo -> "群聊信息"
        MailPage.Members -> "群成员（${model.members.size}）"
        else -> return
    }

    MochiLazyCompactTitleScaffold(
        title = title,
        navigationIcon = { MochiBackButton() },
        actions = {
            RefreshBarAction(busy = model.loading, navId = "campus.refresh") {
                model.refresh()
            }
        },
        searchBar = if (page == MailPage.Members) {
            {
                MochiSearchBar(
                    query = model.query,
                    onQueryChange = { model.query = it },
                    placeholder = "搜索用户名、统一认证码或学号",
                )
            }
        } else {
            null
        },
    ) {
        val hasFeedback = model.pollError != null || model.cacheError != null || model.actionError != null || model.notice != null
        if (hasFeedback) {
            item(key = "feedback") { Feedback(model) }
        }
        when (page) {
            MailPage.Requests -> requests(model)
            MailPage.GroupInfo -> if (thread is Group) groupInfo(model, thread)
            MailPage.Members -> if (thread is Group) groupMembers(model, thread)
            else -> Unit
        }
    }
}

private fun LazyListScope.requests(model: MessageModel) {
    val received = model.contacts.incoming
    item(key = "received-header") {
        if (received.isEmpty()) {
            MochiListSection(header = "收到的好友申请") {
                MochiListRow(title = "暂无新的好友申请", enabled = false)
            }
        } else {
            MochiListSection(header = "收到的好友申请（${received.size}）") {
                received.forEach { request ->
                    var block by remember(request.id) { mutableStateOf(false) }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(request.name, style = MochiTheme.textStyles.body)
                            Detail(request.studentNo)
                            if (request.note.isNotEmpty()) Detail(request.note)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MochiButton(
                                onClick = { model.respond(request, true) },
                                enabled = !model.busy,
                                style = MochiButtonStyle.Filled,
                                minHeight = 40.dp,
                            ) {
                                Text("同意")
                            }
                            MochiButton(
                                onClick = { model.respond(request, false) },
                                enabled = !model.busy,
                                style = MochiButtonStyle.Tonal,
                                minHeight = 40.dp,
                            ) {
                                Text("拒绝")
                            }
                            MochiButton(
                                onClick = { block = true },
                                enabled = !model.busy,
                                style = MochiButtonStyle.Text,
                                minHeight = 40.dp,
                            ) {
                                Text("屏蔽", color = MochiTheme.colorScheme.error)
                            }
                        }
                    }
                    if (block) {
                        BlockConfirmation(model, request.name, request.userId) { block = false }
                    }
                }
            }
        }
    }

    val sent = model.contacts.outgoing
    if (sent.isEmpty()) {
        item(key = "sent-empty") {
            MochiListSection(header = "发出的好友申请") {
                MochiListRow(title = "暂无发出的申请", enabled = false)
            }
        }
    } else {
        mochiListSection(key = "sent", header = "发出的好友申请（${sent.size}）") {
            rows(sent, key = { it.id }) { request ->
                val statusLabel = when (request.status) {
                    "accepted" -> "已通过"
                    "rejected" -> "已拒绝"
                    else -> "等待同意"
                }
                MochiListRow(
                    title = request.name,
                    subtitle = request.note.ifEmpty { request.studentNo },
                    value = statusLabel,
                )
            }
        }
    }
}

@Composable
internal fun BlockConfirmation(model: MessageModel, name: String, id: String, dismiss: () -> Unit) {
    Modal(
        title = "屏蔽用户",
        onDismiss = dismiss,
        confirm = "屏蔽",
        onConfirm = { model.block(id, dismiss) },
        busy = model.busy,
        destructive = true,
        error = model.actionError,
    ) {
        Detail("屏蔽「$name」后，双方无法互发消息或好友申请，也不会再在「没课约」中看到对方。")
    }
}
