package cn.edu.cqupt.better.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.edu.cqupt.better.BuildConfig
import cn.edu.cqupt.better.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

@Composable
internal fun AppLogo() {
    Image(
        painter = painterResource(R.mipmap.better_cqupt_foreground),
        contentDescription = null,
        modifier = Modifier
            .size(80.dp)
            .clip(MochiRoundedRectangle(22.dp))
            .background(colorResource(R.color.better_cqupt_icon_background)),
    )
}

@Composable
internal fun AboutPage(onLicenses: () -> Unit) {
    val context = LocalContext.current
    MochiCompactTitleScaffold(
        title = "关于",
        navigationIcon = { MochiBackButton() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppLogo()
            Text(
                text = stringResource(R.string.app_name),
                style = MochiTheme.textStyles.headlineSmall,
            )
            Detail("版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        }
        MochiListSection(
            header = "应用简介",
            footer = "使用风梨通行证登录后，还可以同步待办，与好友聊天。",
        ) {
            MochiListRow(
                title = "Better CQUPT",
                subtitle = "查看课表、安排待办、设置课前提醒。",
                leading = { MochiLucideIcon("graduation-cap") },
            )
        }
        MochiListSection {
            MochiListRow(
                title = "应用信息",
                subtitle = "在系统设置中管理通知、权限和存储空间",
                chevron = true,
                leading = { MochiLucideIcon("sliders-horizontal") },
                onClick = context::openAppSettings,
            )
            MochiListRow(
                title = "开源许可",
                subtitle = "Mochi Compose / Apache License 2.0",
                chevron = true,
                leading = { MochiLucideIcon("file-text") },
                onClick = onLicenses,
            )
        }
    }
}

@Composable
internal fun LicensesPage() {
    val assets = LocalContext.current.assets
    val text by produceState("", assets) {
        value = withContext(Dispatchers.IO) {
            listOf("Mochi.txt", "Apache-2.0.txt").joinToString("\n\n") { file ->
                assets.open("licenses/$file").bufferedReader().useLines { lines ->
                    lines.joinToString("\n") { it.trim() }.trim()
                }
            }
        }
    }
    MochiCompactTitleScaffold(
        title = "开源许可",
        navigationIcon = { MochiBackButton() },
    ) {
        Text(
            text = text,
            style = MochiTheme.textStyles.footnote,
            color = MochiTheme.colorScheme.onSurfaceVariant,
        )
    }
}
