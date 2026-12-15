package cn.edu.cqupt.better.ui.messages

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.Member
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.ActionRow
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.Heading
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Panel
import cn.edu.cqupt.better.ui.Toggle

internal fun roleLabel(role: String) = when (role) {
    "owner" -> "群主"
    "admin" -> "管理员"
    else -> "普通成员"
}

internal fun LazyListScope.groupInfo(model: MessageModel, group: Group) {
    item {
        Panel(group.name) {
            Detail(if (group.allGroup) "默认全员群" else "普通群聊")
            Detail("群主  ${group.owner.ifEmpty { "未设置" }}  ·  我的身份  ${roleLabel(group.role)}")
            ActionRow("群成员（${group.count}）") { model.navigate(MailPage.Members) }
            Toggle(
                "全员禁言", group.muted, group.manager && !model.busy && !model.loading,
                "开启后仅群主和管理员可发言",
            ) { model.mute(group, it) }
        }
    }
    if (group.role == "owner") item {
        val admins = model.members.filter { it.role == "admin" }
        Panel("管理员（${admins.size}）") {
            admins.forEach { MemberRow(model, group, it) }
            ActionRow("从群成员中指定管理员") { model.navigate(MailPage.Members) }
        }
    }
    item {
        Panel("消息规则") {
            Detail("服务端保留 7 天，本机持久保存。每条限 200 字，每分钟最多发送 10 条。")
            Detail("普通成员可在 2 分钟内删除自己发送的消息。管理员不能删除群主的消息。")
        }
    }
    item {
        if (group.canLeave) {
            var confirm by remember { mutableStateOf(false) }
            ActionButton("退出群聊", Modifier.fillMaxWidth(), !model.busy, danger = true) { confirm = true }
            if (confirm) Modal(
                "退出群聊", { confirm = false }, "退出", { model.leave(group) { confirm = false } },
                busy = model.busy, error = model.actionError,
            ) { Detail("确定退出群聊「${group.name}」？") }
        } else Detail(if (group.allGroup) "全员群为默认群聊，不可退出" else "群主不可退出自己创建的群聊")
    }
}

internal fun LazyListScope.groupMembers(model: MessageModel, group: Group) {
    val query = model.query.trim()
    val members = model.members.filter {
        it.name.contains(query, ignoreCase = true) || it.unifyId.contains(query) || it.studentNo.contains(query)
    }
    item { Field("搜索用户名、统一认证码或学号", model.query, { model.query = it }) }
    if (members.isEmpty()) item { Detail(if (model.loading) "正在加载…" else "没有匹配的成员") }
    items(members, key = { it.id }) { member -> Panel { MemberRow(model, group, member) } }
}

@Composable
private fun MemberRow(model: MessageModel, group: Group, member: Member) {
    val name = "${member.name}  ·  ${roleLabel(member.role)}"
    val details = listOf(member.unifyId, member.studentNo).filter(String::isNotBlank).joinToString("  ")
    if (group.role == "owner" && member.role != "owner") {
        var confirm by remember { mutableStateOf(false) }
        val operation = if (member.role == "admin") "取消管理员" else "设为管理员"
        ActionRow(name, listOf(details, operation).filter(String::isNotBlank).joinToString("  ·  "), !model.busy) {
            confirm = true
        }
        if (confirm) Modal(
            operation, { confirm = false }, "确认", { model.setAdmin(group, member) { confirm = false } },
            busy = model.busy, error = model.actionError,
        ) { Detail("${member.name}  $details") }
    } else {
        Heading(name)
        if (details.isNotEmpty()) Detail(details)
    }
}
