package cn.edu.cqupt.better.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucideIcon

internal enum class Tab(val label: String, val iconName: String) {
    Curriculum("课表", "calendar-days"),
    Messages("消息", "message-circle"),
    Me("我的", "user"),
}

internal fun campusTabItems(pendingRequests: Int): ImmutableList<MochiTabItem> = persistentListOf(
    MochiTabItem(
        label = Tab.Curriculum.label,
        selectedIcon = { tint -> MochiLucideIcon(Tab.Curriculum.iconName, style = MochiIconStyle.Filled, tint = tint) },
    ) { tint -> MochiLucideIcon(Tab.Curriculum.iconName, tint = tint) },
    MochiTabItem(
        label = Tab.Messages.label,
        selectedIcon = { tint -> MochiLucideIcon(Tab.Messages.iconName, style = MochiIconStyle.Filled, tint = tint) },
        badge = pendingRequests.takeIf { it > 0 }?.toString(),
    ) { tint -> MochiLucideIcon(Tab.Messages.iconName, tint = tint) },
    MochiTabItem(
        label = Tab.Me.label,
        selectedIcon = { tint -> MochiLucideIcon(Tab.Me.iconName, style = MochiIconStyle.Filled, tint = tint) },
    ) { tint -> MochiLucideIcon(Tab.Me.iconName, tint = tint) },
)

internal fun performSubtleTabHaptic(context: Context, view: View) {
    try {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator != null && vibrator.hasVibrator()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(10L, 64))
                return
            }
        }
    } catch (_: Throwable) {
        // Fall back to view haptic feedback if vibrator service is unavailable.
    }
    view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        },
    )
}
