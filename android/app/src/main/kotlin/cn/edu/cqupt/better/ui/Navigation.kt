package cn.edu.cqupt.better.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem

internal enum class Tab(val label: String, val icon: ImageVector) {
    Curriculum("课表", CampusIcons.Timetable),
    Messages("消息", CampusIcons.Messages),
    Me("我的", CampusIcons.Profile),
}

internal fun <S> AnimatedContentTransitionScope<S>.pageTransition(depth: (S) -> Int): ContentTransform {
    val from = depth(initialState)
    val to = depth(targetState)
    return when {
        to > from -> (
            slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200))
        ).togetherWith(
            slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 4 } +
                fadeOut(tween(220))
        ).apply { targetContentZIndex = to.toFloat() }

        to < from -> (
            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 4 } +
                fadeIn(tween(200))
        ).togetherWith(
            slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(220))
        ).apply { targetContentZIndex = to.toFloat() }

        else -> fadeIn(tween(180)).togetherWith(fadeOut(tween(180)))
    }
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
