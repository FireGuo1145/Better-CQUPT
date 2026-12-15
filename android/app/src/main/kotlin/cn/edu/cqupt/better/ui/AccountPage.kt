package cn.edu.cqupt.better.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

internal fun LazyListScope.accountPage(
    account: Account, login: LoginViewModel, schedule: CurriculumModel, onAbout: () -> Unit,
) {
    item(key = "identity") {
        var rename by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        Panel(if (account.cloud) account.username else "校方直连") {
            val identity = checkNotNull(account.identity)
            Detail("学号 ${identity.studentNo}  ·  统一认证码 ${identity.unifyId}")
            if (account.cloud) {
                Detail(listOf("风梨通行证", account.email).filter { it.isNotEmpty() }.joinToString("  ·  "))
                ActionRow("修改用户名", enabled = !login.busy) {
                    name = account.username
                    login.message(null)
                    rename = true
                }
            } else Toggle("在本机记住账号", login.remembered, !login.busy, onChange = login::changeRemember)
        }
        if (rename) Modal(
            "修改用户名", onDismiss = { rename = false; login.message(null) },
            confirm = "保存", onConfirm = { login.changeUsername(name) { rename = false } },
            busy = login.busy, enabled = name.isNotBlank(), error = login.error,
        ) { Field("用户名（1–24 字）", name, { name = it }, enabled = !login.busy, maxLength = 24) }
    }
    item(key = "reminder") { ReminderSettings(schedule) }
    item(key = "about") {
        Panel {
            ActionRow("关于", "${stringResource(R.string.app_name)}  ·  ${BuildConfig.VERSION_NAME}", onClick = onAbout)
        }
    }
    item(key = "logout") {
        var confirm by remember { mutableStateOf(false) }
        ActionButton("退出登录 / 切换账号", Modifier.fillMaxWidth(), !login.busy, danger = true) { confirm = true }
        if (confirm) Modal("退出登录", { confirm = false }, "确认退出", { login.logout() }, busy = login.busy) {
            Detail("退出将清除本机登录信息，并取消当前账号的课前提醒。")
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
    Panel("课前提醒") {
        Toggle(
            "实时通知", model.reminder,
            summary = if (model.reminder && allowed) "已排程 ${model.scheduled} 项，持续至课程结束"
                else "在锁屏和状态栏查看课程与待办进度",
        ) { enabled ->
            when {
                !enabled || allowed -> model.changeReminder(enabled)
                Build.VERSION.SDK_INT >= 33 -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else -> denied = true
            }
        }
        if (model.reminder && allowed) {
            ChoiceRow("提前提醒", leadOptions.map { "$it 分钟" }, leadOptions.indexOf(model.lead)) {
                model.changeReminder(true, leadOptions[it])
            }
            Detail("系统限制后台服务时会改用普通通知，省电策略可能导致提醒延迟。")
        }
        if (!allowed && (model.reminder || denied)) {
            Notice("未获得通知权限，无法发送提醒")
            ActionRow("打开通知设置") {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                } else {
                    context.openAppSettings()
                }
            }
        }
    }
}
