package cn.edu.cqupt.better.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.edu.cqupt.better.BuildConfig
import cn.edu.cqupt.better.R
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.leadOptions
import cn.edu.cqupt.better.notificationsAllowed
import cn.edu.cqupt.better.ui.curriculum.CurriculumModel
import cn.edu.cqupt.better.ui.login.LoginViewModel
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection

internal fun LazyListScope.accountPage(
    account: Account,
    login: LoginViewModel,
    schedule: CurriculumModel,
    onAbout: () -> Unit,
) {
    item(key = "identity") {
        var rename by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        val identity = checkNotNull(account.identity)
        MochiListSection(
            header = if (account.cloud) account.username else "校方直连",
            footer = if (account.cloud) {
                listOf("风梨通行证", account.email).filter { it.isNotEmpty() }.joinToString(" ")
            } else {
                null
            },
        ) {
            MochiListRow(
                title = "学号",
                value = identity.studentNo,
                leading = { MochiLucideIcon("id-card") },
            )
            MochiListRow(
                title = "统一认证码",
                value = identity.unifyId,
                leading = { MochiLucideIcon("key-round") },
            )
            if (account.cloud) {
                MochiListRow(
                    title = "修改用户名",
                    enabled = !login.busy,
                    chevron = true,
                    leading = { MochiLucideIcon("pencil") },
                    onClick = {
                        name = account.username
                        login.message(null)
                        rename = true
                    },
                )
            } else {
                MochiListRow(
                    title = "在本机记住账号",
                    enabled = !login.busy,
                    leading = { MochiLucideIcon("bookmark") },
                    onClick = { login.changeRemember(!login.remembered) },
                    trailing = {
                        MochiSwitch(
                            checked = login.remembered,
                            onCheckedChange = login::changeRemember,
                            enabled = !login.busy,
                        )
                    },
                )
            }
        }
        if (rename) {
            Modal(
                title = "修改用户名",
                onDismiss = {
                    rename = false
                    login.message(null)
                },
                confirm = "保存",
                onConfirm = { login.changeUsername(name) { rename = false } },
                busy = login.busy,
                enabled = name.isNotBlank(),
                error = login.error,
            ) {
                DialogField(
                    label = "用户名（1–24 字）",
                    value = name,
                    onChange = { name = it },
                    enabled = !login.busy,
                    maxLength = 24,
                    autoFocus = true,
                )
            }
        }
    }

    item(key = "reminder") { ReminderSettings(schedule) }

    item(key = "about") {
        MochiListSection {
            MochiListRow(
                title = "关于",
                value = BuildConfig.VERSION_NAME,
                subtitle = stringResource(R.string.app_name),
                chevron = true,
                leading = { MochiLucideIcon("info") },
                onClick = onAbout,
            )
        }
    }

    item(key = "logout") {
        var confirm by remember { mutableStateOf(false) }
        MochiListSection {
            MochiListButton(
                text = "退出登录 / 切换账号",
                onClick = { if (!login.busy) confirm = true },
                destructive = true,
                centered = true,
            )
        }
        if (confirm) {
            Modal(
                title = "退出登录",
                onDismiss = { confirm = false },
                confirm = "确认退出",
                onConfirm = { login.logout() },
                busy = login.busy,
                destructive = true,
            ) {
                Detail("退出将清除本机登录信息，并取消当前账号的课前提醒。")
            }
        }
    }
}

internal fun Context.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
}

@Composable
private fun ReminderSettings(model: CurriculumModel) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.notificationsAllowed()) }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted && context.notificationsAllowed()
        denied = !allowed
        if (allowed) model.changeReminder(true)
    }
    LifecycleResumeEffect(model) {
        allowed = context.notificationsAllowed()
        if (model.reminder) model.syncReminders()
        onPauseOrDispose { }
    }

    val footer = when {
        !allowed && (model.reminder || denied) -> "未获得通知权限，无法发送提醒。"
        model.reminder && allowed -> "系统限制后台服务时会改用普通通知，省电策略可能导致提醒延迟。"
        else -> null
    }

    MochiListSection(header = "课前提醒", footer = footer) {
        MochiListRow(
            title = "实时通知",
            subtitle = if (model.reminder && allowed) {
                "已排程 ${model.scheduled} 项，持续至课程结束"
            } else {
                "在锁屏和状态栏查看课程与待办进度"
            },
            leading = { MochiLucideIcon("bell") },
            onClick = {
                val enabled = !model.reminder
                when {
                    !enabled || allowed -> model.changeReminder(enabled)
                    Build.VERSION.SDK_INT >= 33 -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> denied = true
                }
            },
            trailing = {
                MochiSwitch(
                    checked = model.reminder,
                    onCheckedChange = { enabled ->
                        when {
                            !enabled || allowed -> model.changeReminder(enabled)
                            Build.VERSION.SDK_INT >= 33 -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else -> denied = true
                        }
                    },
                )
            },
        )
        if (model.reminder && allowed) {
            ChoiceRow(
                title = "提前提醒",
                options = leadOptions.map { "$it 分钟" },
                selected = leadOptions.indexOf(model.lead),
            ) {
                model.changeReminder(true, leadOptions[it])
            }
        }
        if (!allowed && (model.reminder || denied)) {
            MochiListRow(
                title = "打开通知设置",
                chevron = true,
                leading = { MochiLucideIcon("settings") },
                onClick = {
                    if (Build.VERSION.SDK_INT >= 26) {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    } else {
                        context.openAppSettings()
                    }
                },
            )
        }
    }
}
