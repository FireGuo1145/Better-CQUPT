package cn.edu.cqupt.better.ui.messages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.ActionMenu
import cn.edu.cqupt.better.ui.ActionRow
import cn.edu.cqupt.better.ui.CampusIcons
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.Heading
import cn.edu.cqupt.better.ui.IconAction
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Notice
import cn.edu.cqupt.better.ui.Panel
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

internal fun LazyListScope.messagesPage(model: MessageModel, logout: () -> Unit) {
    if (!model.account.cloud) {
        item {
            var confirm by remember { mutableStateOf(false) }
            Panel("好友消息") {
                Detail("通过风梨通行证登录后，可收发好友消息、参与群聊和使用「没课约」。")
                ActionButton("切换登录方式", Modifier.fillMaxWidth(), primary = true) { confirm = true }
            }
            if (confirm) Modal("切换登录方式", { confirm = false }, "退出登录", logout) {
                Detail("将退出当前校方账号并取消已排程的提醒。")
            }
        }
        return
    }
    item { Feedback(model) }
    val pending = model.contacts.incoming.size
    if (pending > 0) item {
        Panel { ActionRow("好友申请 · $pending", "点击查看收到的申请") { model.navigate(MailPage.Requests) } }
    }
    fun section(title: String, rows: List<Conversation>) {
        if (rows.isEmpty() && title != "好友") return
        item(key = title) { Heading("$title（${rows.size}）") }
        if (rows.isEmpty()) item {
            Panel { Detail(if (model.loading) "正在加载…" else "还没有好友，点击右上角「+」添加好友或查看申请。") }
        }
        items(rows, key = { it.key }) { row ->
            val name = when (row) {
                is Peer -> row.name.ifEmpty { "风梨用户" }
                is Group -> "${row.name} · ${row.count} 人" + if (row.muted) " · 全员禁言" else ""
            }
            val (time, preview) = row.preview(model.previews[row.key])
            val summary = listOfNotNull(
                time.takeIf { it > 0 }?.campusDate("MM-dd HH:mm"),
                preview.ifEmpty {
                    if (row is Peer && row.studentNo.isNotEmpty()) row.studentNo else "暂无消息"
                }.replace('\n', ' ').take(70),
            ).joinToString("  ")
            Panel { ActionRow(name, summary) { model.open(row) } }
        }
    }
    section("群聊", model.groups)
    section("临时消息", model.contacts.peers.filter { it.temporary })
    section("好友", model.contacts.peers.filterNot { it.temporary })
}

@Composable
internal fun FriendMenu(model: MessageModel) {
    var invite by remember { mutableStateOf(false) }
    Box(Modifier.padding(end = 8.dp)) {
        IconAction(CampusIcons.Plus, "好友操作") { model.menu = true }
        if (!model.menu && model.contacts.incoming.isNotEmpty()) Badge(modifier = Modifier.align(Alignment.TopEnd))
        ActionMenu(model.menu, { model.menu = false }) {
            ActionRow("添加好友") {
                model.menu = false
                model.actionError = null
                invite = true
            }
            ActionRow("提醒列表（${model.contacts.incoming.size}）") { model.navigate(MailPage.Requests) }
        }
        if (invite) {
            var query by remember { mutableStateOf("") }
            var note by remember { mutableStateOf("") }
            Modal(
                "添加好友", { invite = false; model.actionError = null }, "发送申请",
                { model.add(query, note) { invite = false } }, model.busy,
                enabled = query.length == 7 || query.length == 10, error = model.actionError,
            ) {
                Field("统一认证码或学号", query, { query = it }, numeric = true, maxLength = 10, next = true)
                Field("申请备注（选填）", note, { note = it }, maxLength = 60)
                Detail("对方在提醒列表中同意申请后，就可以开始聊天。")
            }
        }
    }
}

@Composable
internal fun Feedback(model: MessageModel) {
    model.pollError?.let { Notice(it) }
    model.cacheError?.let { Notice(it) }
    model.actionError?.let { Notice(it) }
    model.notice?.let { Notice(it, error = false) }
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
    BackHandler(enabled = active) { model.back() }
    val title = when (page) {
        MailPage.Requests -> "提醒列表"
        MailPage.Chat -> thread?.name.orEmpty()
        MailPage.GroupInfo -> "群聊信息"
        MailPage.Members -> "群成员（${model.members.size}）"
        MailPage.Inbox -> return
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        topBar = {
            SmallTopAppBar(
                title = title,
                navigationIcon = { IconAction(CampusIcons.Back, "返回", !model.busy, onClick = model::back) },
                actions = {
                    when {
                        page != MailPage.Chat -> IconAction(CampusIcons.Refresh, "刷新", !model.loading, onClick = model::refresh)
                        thread is Group -> IconAction(CampusIcons.More, "群聊信息") { model.navigate(MailPage.GroupInfo) }
                        thread is Peer && !thread.system -> PeerMenu(model, thread)
                    }
                },
            )
        },
    ) { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).padding(horizontal = 16.dp)
        if (page == MailPage.Chat && thread != null) Chat(model, thread, body, active = active)
        else LazyColumn(
            modifier = body, contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Feedback(model) }
            when (page) {
                MailPage.Requests -> requests(model)
                MailPage.GroupInfo -> if (thread is Group) groupInfo(model, thread)
                MailPage.Members -> if (thread is Group) groupMembers(model, thread)
                else -> Unit
            }
        }
    }
}

private fun LazyListScope.requests(model: MessageModel) {
    val received = model.contacts.incoming
    item { Heading("收到的好友申请（${received.size}）") }
    if (received.isEmpty()) item { Panel { Detail("暂无新的好友申请") } }
    items(received, key = { it.id }) { request ->
        var block by remember { mutableStateOf(false) }
        Panel("${request.name}  ${request.studentNo}") {
            if (request.note.isNotEmpty()) Detail(request.note)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("同意", Modifier.weight(1f), !model.busy, primary = true) { model.respond(request, true) }
                ActionButton("拒绝", Modifier.weight(1f), !model.busy) { model.respond(request, false) }
                ActionButton("屏蔽", Modifier.weight(1f), !model.busy, danger = true) { block = true }
            }
        }
        if (block) BlockConfirmation(model, request.name, request.userId) { block = false }
    }
    val sent = model.contacts.outgoing
    item { Heading("发出的好友申请（${sent.size}）") }
    if (sent.isEmpty()) item { Panel { Detail("暂无发出的申请") } }
    items(sent, key = { it.id }) { request ->
        Panel("${request.name}  ${request.studentNo}") {
            Detail(when (request.status) {
                "accepted" -> "已通过"
                "rejected" -> "已拒绝"
                else -> "等待对方同意"
            })
            if (request.note.isNotEmpty()) Detail(request.note)
        }
    }
}

@Composable
internal fun BlockConfirmation(model: MessageModel, name: String, id: String, dismiss: () -> Unit) {
    Modal("屏蔽用户", dismiss, "屏蔽", { model.block(id, dismiss) }, model.busy, error = model.actionError) {
        Detail("屏蔽「$name」后，双方无法互发消息或好友申请，也不会再在「没课约」中看到对方。")
    }
}
