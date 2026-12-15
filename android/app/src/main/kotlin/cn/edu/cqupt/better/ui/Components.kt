package cn.edu.cqupt.better.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.data.characters
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Panel(
    title: String? = null,
    padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(padding)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Heading(title)
            content()
        }
    }
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Detail(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
}

@Composable
internal fun Notice(text: String, error: Boolean = true) {
    Text(
        text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
        fontSize = 14.sp,
    )
}

@Composable
internal fun ActionRow(
    title: String, summary: String? = null, enabled: Boolean = true, danger: Boolean = false,
    onClick: () -> Unit,
) {
    BasicComponent(
        insideMargin = PaddingValues(0.dp),
        onClick = onClick, onClickLabel = title, enabled = enabled,
        endActions = {
            Icon(CampusIcons.Forward, null, Modifier.size(16.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        },
    ) {
        Text(title, fontSize = 15.sp, color = if (danger) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurface)
        if (!summary.isNullOrBlank()) Detail(summary)
    }
}

@Composable
internal fun Toggle(
    title: String, checked: Boolean, enabled: Boolean = true, summary: String? = null,
    onChange: (Boolean) -> Unit,
) {
    BasicComponent(
        insideMargin = PaddingValues(0.dp), onClick = { onChange(!checked) }, enabled = enabled,
        endActions = { Switch(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = title }) },
    ) {
        Text(title, fontSize = 15.sp)
        if (summary != null) Detail(summary)
    }
}

@Composable
internal fun ActionButton(
    text: String, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false,
    danger: Boolean = false, height: Dp = 48.dp, onClick: () -> Unit,
) {
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled, minHeight = height, minWidth = 44.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
        colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
    ) {
        if (danger) Text(text, color = MiuixTheme.colorScheme.error) else Text(text)
    }
}

@Composable
internal fun IconAction(
    icon: ImageVector, description: String, enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, minHeight = 44.dp, minWidth = 44.dp) {
        Icon(icon, description, Modifier.size(22.dp))
    }
}

@Composable
internal fun Field(
    label: String, value: String, onChange: (String) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, maxLength: Int = 200,
    numeric: Boolean = false, next: Boolean = false, maxLines: Int = 1, onSubmit: (() -> Unit)? = null,
) {
    TextField(
        value = value,
        onValueChange = {
            if (it.characters() <= maxLength && (!numeric || it.all { ch -> ch in '0'..'9' })) onChange(it)
        },
        label = label, useLabelAsPlaceholder = true,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled, singleLine = maxLines == 1, maxLines = maxLines,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            imeAction = when {
                next -> ImeAction.Next
                maxLines > 1 -> ImeAction.Default
                else -> ImeAction.Done
            },
        ),
        keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onDone = { onSubmit() }),
    )
}

@Composable
internal fun ActionMenu(
    show: Boolean, onDismiss: () -> Unit,
    alignment: PopupPositionProvider.Align = PopupPositionProvider.Align.End,
    content: @Composable ColumnScope.() -> Unit,
) {
    OverlayListPopup(
        show = show, onDismissRequest = onDismiss, minWidth = 204.dp, alignment = alignment,
    ) {
        Card(insideMargin = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
            Column(content = content)
        }
    }
}

@Composable
internal fun Modal(
    title: String,
    onDismiss: () -> Unit,
    confirm: String = "知道了",
    onConfirm: (() -> Unit)? = null,
    busy: Boolean = false,
    enabled: Boolean = true,
    error: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    OverlayDialog(
        show = true, title = title,
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        Column(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
            )
            error?.let { Notice(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onConfirm != null) ActionButton("取消", Modifier.weight(1f), !busy, onClick = onDismiss)
                ActionButton(
                    if (busy) "处理中…" else confirm, Modifier.weight(1f), enabled && !busy, primary = true,
                    onClick = onConfirm ?: onDismiss,
                )
            }
        }
    }
}
