package cn.edu.cqupt.better.ui.login

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cn.edu.cqupt.better.ui.AppLogo
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.Notice
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

private enum class Step { Welcome, Bind, Direct }

@Suppress("MochiFullWidthButton")
@Composable
internal fun LoginScreen(model: LoginViewModel) {
    var direct by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val account = model.account
    val step = when {
        account != null -> Step.Bind
        direct -> Step.Direct
        else -> Step.Welcome
    }
    val back = {
        if (!model.busy) {
            direct = false
            model.message(null)
            if (account != null) model.logout()
        }
    }
    BackHandler(enabled = step != Step.Welcome, onBack = back)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MochiDefaults.groupedBackground())
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 36.dp),
        ) {
            Spacer(Modifier.height(16.dp))
            AppLogo()
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Better CQUPT",
                style = MochiTheme.textStyles.largeTitle,
            )
            Spacer(Modifier.height(10.dp))
            if (model.restoring) {
                Detail("正在恢复登录…")
                Spacer(Modifier.height(24.dp))
                MochiActivityIndicator(size = 28.dp)
            } else {
                AnimatedContent(step, label = "login") { current ->
                    val enabled = !model.busy && current == step
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (current) {
                            Step.Welcome -> {
                                Detail("查看课表、安排待办，和同学保持联系。")
                                Spacer(Modifier.height(8.dp))
                                MochiButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, model.api.loginUrl.toUri())
                                                    .addCategory(Intent.CATEGORY_BROWSABLE),
                                            )
                                        } catch (_: ActivityNotFoundException) {
                                            model.message("请先安装可打开登录页的浏览器")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                    style = MochiButtonStyle.Filled,
                                    minHeight = 52.dp,
                                ) {
                                    Text("使用风梨通行证登录")
                                }
                                MochiButton(
                                    onClick = {
                                        direct = true
                                        model.message(null)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                    style = MochiButtonStyle.Tonal,
                                    minHeight = 50.dp,
                                ) {
                                    Text("校方账号直连登录")
                                }
                                Detail("通行证可同步待办并使用好友消息。直连登录的待办仅保存在本机。")
                            }

                            Step.Direct, Step.Bind -> {
                                val bind = current == Step.Bind
                                var unifyId by remember { mutableStateOf("") }
                                var studentNo by remember { mutableStateOf("") }
                                var keep by remember { mutableStateOf(false) }
                                val submit = {
                                    keyboard?.hide()
                                    if (enabled) model.login(unifyId, studentNo, keep)
                                }
                                Detail(
                                    if (bind) "已登录 ${account?.username.orEmpty()}，首次使用请绑定校方账号。"
                                    else "使用统一认证码和学号直接登录校方服务。",
                                )
                                Field(
                                    label = "统一认证码（7 位）",
                                    value = unifyId,
                                    onChange = { unifyId = it; model.message(null) },
                                    enabled = enabled,
                                    numeric = true,
                                    maxLength = 7,
                                    next = true,
                                )
                                Field(
                                    label = "学号（10 位）",
                                    value = studentNo,
                                    onChange = { studentNo = it; model.message(null) },
                                    enabled = enabled,
                                    numeric = true,
                                    maxLength = 10,
                                    onSubmit = submit,
                                )
                                if (!bind) {
                                    MochiListSection {
                                        MochiListRow(
                                            title = "在本机记住账号",
                                            enabled = enabled,
                                            onClick = { keep = !keep },
                                            trailing = {
                                                MochiSwitch(
                                                    checked = keep,
                                                    onCheckedChange = { keep = it },
                                                    enabled = enabled,
                                                )
                                            },
                                        )
                                    }
                                }
                                MochiButton(
                                    onClick = submit,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                    style = MochiButtonStyle.Filled,
                                    minHeight = 52.dp,
                                ) {
                                    Text(if (model.busy) "验证中…" else if (bind) "验证并绑定" else "登录")
                                }
                                MochiButton(
                                    onClick = back,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                    style = MochiButtonStyle.Tonal,
                                    minHeight = 48.dp,
                                ) {
                                    Text(if (bind) "取消绑定" else "返回")
                                }
                            }
                        }
                        model.error?.let { Notice(it) }
                    }
                }
            }
        }
    }
}
