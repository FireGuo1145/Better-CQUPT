package cn.edu.cqupt.better.ui.login

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.AppLogo
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.Field
import cn.edu.cqupt.better.ui.Notice
import cn.edu.cqupt.better.ui.Toggle
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text

private enum class Step { Welcome, Bind, Direct }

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
    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 36.dp)) {
                Spacer(Modifier.height(16.dp))
                AppLogo()
                Spacer(Modifier.height(18.dp))
                Text("Better CQUPT", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                if (model.restoring) {
                    Detail("正在恢复登录…")
                    Spacer(Modifier.height(24.dp))
                    CircularProgressIndicator()
                } else AnimatedContent(step, label = "login") { current ->
                    val enabled = !model.busy && current == step
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when (current) {
                            Step.Welcome -> {
                                Detail("查看课表、安排待办，和同学保持联系。")
                                Spacer(Modifier.height(12.dp))
                                ActionButton("使用风梨通行证登录", Modifier.fillMaxWidth(), enabled, primary = true, height = 56.dp) {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, model.api.loginUrl.toUri())
                                            .addCategory(Intent.CATEGORY_BROWSABLE))
                                    } catch (_: ActivityNotFoundException) {
                                        model.message("请先安装可打开登录页的浏览器")
                                    }
                                }
                                ActionButton("校方账号直连登录", Modifier.fillMaxWidth(), enabled, height = 52.dp) {
                                    direct = true
                                    model.message(null)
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
                                Detail(if (bind) "已登录 ${account?.username.orEmpty()}，首次使用请绑定校方账号。"
                                    else "使用统一认证码和学号直接登录校方服务。")
                                Field("统一认证码（7 位）", unifyId, { unifyId = it; model.message(null) },
                                    enabled = enabled, numeric = true, maxLength = 7, next = true)
                                Field("学号（10 位）", studentNo, { studentNo = it; model.message(null) },
                                    enabled = enabled, numeric = true, maxLength = 10, onSubmit = submit)
                                if (!bind) Toggle("在本机记住账号", keep, enabled) { keep = it }
                                ActionButton(if (model.busy) "验证中…" else if (bind) "验证并绑定" else "登录",
                                    Modifier.fillMaxWidth(), enabled, primary = true, height = 56.dp, onClick = submit)
                                ActionButton(if (bind) "取消绑定" else "返回", Modifier.fillMaxWidth(), enabled, onClick = back)
                            }
                        }
                        model.error?.let { Notice(it) }
                    }
                }
            }
        }
    }
}
