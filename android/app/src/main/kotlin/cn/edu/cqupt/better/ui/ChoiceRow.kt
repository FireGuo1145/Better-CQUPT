package cn.edu.cqupt.better.ui

import androidx.compose.runtime.Composable
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.list.MochiListPickerRow

@Composable
internal fun ChoiceRow(
    title: String,
    options: List<String>,
    selected: Int,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    MochiListPickerRow(
        title = title,
        options = options.toImmutableList(),
        selectedIndex = selected.coerceIn(0, (options.size - 1).coerceAtLeast(0)),
        onSelect = onSelect,
        enabled = enabled && options.isNotEmpty(),
    )
}
