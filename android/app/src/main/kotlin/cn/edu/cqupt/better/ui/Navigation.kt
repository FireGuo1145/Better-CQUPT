package cn.edu.cqupt.better.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem

internal enum class Tab(val label: String, val icon: ImageVector) {
    Curriculum("课表", CampusIcons.Timetable),
    Messages("消息", CampusIcons.Messages),
    Me("我的", CampusIcons.Profile),
}

@Composable
internal fun CampusNavigation(selected: Int, onSelect: (Int) -> Unit) {
    NavigationBar {
        Tab.entries.forEachIndexed { index, tab ->
            NavigationBarItem(
                selected = index == selected, icon = tab.icon, label = tab.label,
                onClick = { onSelect(index) },
            )
        }
    }
}
