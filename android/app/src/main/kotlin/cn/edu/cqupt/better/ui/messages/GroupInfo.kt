package cn.edu.cqupt.better.ui.messages

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.Member
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Modal
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows

internal fun roleLabel(role: String) = when (role) {
    "owner" -> "群主"
    "admin" -> "管理员"
    else -> "普通成员"
}

internal fun LazyListScope.groupInfo(model: MessageModel, group: Group) {
    item(key = "group-overview") {
        MochiListSection(
            header = group.name,
            footer = if (group.allGroup) "默认全员群" else "普通群聊",
        ) {
            MochiListRow(title = "群主", value = group.owner.ifEmpty { "未设置" })
            MochiListRow(title = "我的身份", value = roleLabel(group.role))
            MochiListRow(
                title = "群成员",
                value = "${group.count}",
                chevron = true,
                leading = { MochiLucideIcon("users") },
                onClick = { model.navigate(MailPage.Members) },
            )
            MochiListRow(
                title = "全员禁言",
                subtitle = "开启后仅群主和管理员可发言",
                enabled = group.manager && !model.busy && !model.loading,
                onClick = { model.mute(group, !group.muted) },
                trailing = {
                    MochiSwitch(
                        checked = group.muted,
                        onCheckedChange = { model.mute(group, it) },
                        enabled = group.manager && !model.busy && !model.loading,
                    )
                },
            )
        }
    }

    if (group.role == "owner") {
        item(key = "group-admins") {
            val admins = model.members.filter { it.role == "admin" }
            MochiListSection(header = "管理员（${admins.size}）") {
                admins.forEach { MemberRow(model, group, it) }
                MochiListRow(
                    title = "从群成员中指定管理员",
                    chevron = true,
                    leading = { MochiLucideIcon("shield") },
                    onClick = { model.navigate(MailPage.Members) },
                )
            }
        }
    }

    item(key = "group-rules") {
        MochiListSection(
            header = "消息规则",
            footer = "普通成员可在 2 分钟内删除自己发送的消息。管理员不能删除群主的消息。",
        ) {
            MochiListRow(
                title = "存储与频率限制",
                subtitle = "服务端保留 7 天，本机持久保存。每条限 200 字，每分钟最多发送 10 条。",
            )
        }
    }

    item(key = "group-leave") {
        if (group.canLeave) {
            var confirm by remember { mutableStateOf(false) }
            MochiListSection {
                MochiListButton(
                    text = "退出群聊",
                    onClick = { if (!model.busy) confirm = true },
                    destructive = true,
                    centered = true,
                )
            }
            if (confirm) {
                Modal(
                    title = "退出群聊",
                    onDismiss = { confirm = false },
                    confirm = "退出",
                    onConfirm = { model.leave(group) { confirm = false } },
                    busy = model.busy,
                    destructive = true,
                    error = model.actionError,
                ) {
                    Detail("确定退出群聊「${group.name}」？")
                }
            }
        } else {
            Detail(if (group.allGroup) "全员群为默认群聊，不可退出" else "群主不可退出自己创建的群聊")
        }
    }
}

internal fun LazyListScope.groupMembers(model: MessageModel, group: Group) {
    val query = model.query.trim()
    val members = model.members.filter {
        it.name.contains(query, ignoreCase = true) || it.unifyId.contains(query) || it.studentNo.contains(query)
    }
    if (members.isEmpty()) {
        item(key = "members-empty") {
            Detail(if (model.loading) "正在加载…" else "没有匹配的成员")
        }
        return
    }
    mochiListSection(key = "members") {
        rows(members, key = { it.id }) { member ->
            MemberRow(model, group, member)
        }
    }
}

@Composable
private fun MemberRow(model: MessageModel, group: Group, member: Member) {
    val details = listOf(member.unifyId, member.studentNo).filter(String::isNotBlank).joinToString("  ")
    if (group.role == "owner" && member.role != "owner") {
        var confirm by remember { mutableStateOf(false) }
        val operation = if (member.role == "admin") "取消管理员" else "设为管理员"
        MochiListRow(
            title = member.name,
            subtitle = details.ifEmpty { null },
            value = roleLabel(member.role),
            chevron = true,
            enabled = !model.busy,
            onClick = { confirm = true },
        )
        if (confirm) {
            Modal(
                title = operation,
                onDismiss = { confirm = false },
                confirm = "确认",
                onConfirm = { model.setAdmin(group, member) { confirm = false } },
                busy = model.busy,
                error = model.actionError,
            ) {
                Detail("${member.name}  $details".trim())
            }
        }
    } else {
        MochiListRow(
            title = member.name,
            subtitle = details.ifEmpty { null },
            value = roleLabel(member.role),
        )
    }
}
