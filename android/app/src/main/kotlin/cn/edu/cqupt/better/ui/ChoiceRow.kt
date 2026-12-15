package cn.edu.cqupt.better.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ChoiceRow(
    title: String, options: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Box {
        BasicComponent(
            insideMargin = PaddingValues(0.dp), onClickLabel = title, role = Role.DropdownList,
            enabled = enabled && options.isNotEmpty(),
            onClick = {
                focus.clearFocus()
                expanded = true
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, fontSize = 15.sp)
                Text(
                    options.getOrNull(selected) ?: "请选择", Modifier.weight(1f), fontSize = 15.sp,
                    textAlign = TextAlign.End, color = MiuixTheme.colorScheme.primary,
                )
                DropdownArrowEndAction(MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        OverlayListPopup(
            show = expanded, onDismissRequest = { expanded = false }, alignment = PopupPositionProvider.Align.End,
        ) {
            ListPopupColumn {
                val current = remember { BringIntoViewRequester() }
                LaunchedEffect(expanded) {
                    if (expanded) current.bringIntoView()
                }
                options.forEachIndexed { index, option ->
                    val active = selected == index
                    Box(
                        modifier = if (active) Modifier.bringIntoViewRequester(current) else Modifier,
                        propagateMinConstraints = true,
                    ) {
                        DropdownImpl(text = option, optionSize = options.size, index = index, isSelected = active) {
                            expanded = false
                            if (!active) onSelect(it)
                        }
                    }
                }
            }
        }
    }
}
