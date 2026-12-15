package cn.edu.cqupt.better.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.BuildConfig
import cn.edu.cqupt.better.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun AppLogo() {
    Image(
        painterResource(R.mipmap.better_cqupt_foreground), contentDescription = null,
        modifier = Modifier.size(80.dp).clip(RoundedCornerShape(22.dp))
            .background(colorResource(R.color.better_cqupt_icon_background)),
    )
}

@Composable
internal fun AboutPage(onBack: () -> Unit, active: Boolean = true) {
    val context = LocalContext.current
    var licenses by rememberSaveable { mutableStateOf(false) }
    val back: () -> Unit = { if (licenses) licenses = false else onBack() }
    BackHandler(enabled = active, onBack = back)
    AnimatedContent(
        targetState = licenses,
        transitionSpec = { pageTransition { if (it) 1 else 0 } },
        label = "about",
    ) { showLicenses ->
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                SmallTopAppBar(
                    title = if (showLicenses) "开源许可" else "关于",
                    navigationIcon = { IconAction(CampusIcons.Back, "返回", onClick = back) },
                )
            },
        ) { insets ->
            val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
            if (showLicenses) {
                LicenseText(body)
            } else {
                Column(
                    body.verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        Modifier.padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppLogo()
                        Text(stringResource(R.string.app_name), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Detail("版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    }
                    Panel("应用简介") {
                        Detail("查看课表、安排待办、设置课前提醒。使用风梨通行证登录后，还可以同步待办，与好友聊天。")
                    }
                    Panel {
                        ActionRow("应用信息", "在系统设置中管理通知、权限和存储空间", onClick = context::openAppSettings)
                        ActionRow("开源许可", "Miuix  ·  Apache License 2.0") { licenses = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseText(modifier: Modifier) {
    val assets = LocalContext.current.assets
    val text by produceState("", assets) {
        value = withContext(Dispatchers.IO) {
            listOf("Miuix.txt", "Apache-2.0.txt").joinToString("\n\n") { file ->
                assets.open("licenses/$file").bufferedReader().useLines { lines ->
                    lines.joinToString("\n") { it.trim() }.trim()
                }
            }
        }
    }
    Text(text, modifier.verticalScroll(rememberScrollState()).padding(16.dp), fontSize = 14.sp)
}
