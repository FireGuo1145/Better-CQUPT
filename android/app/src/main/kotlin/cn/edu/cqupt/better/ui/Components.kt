package cn.edu.cqupt.better.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.cqupt.better.data.characters
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogScrollContent
import ui.feice.mochi.basic.MochiDialogTextField
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.content.MochiBlurCrossfade
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.theme.MochiTheme

@Composable
internal fun Detail(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = MochiTheme.colorScheme.onSurfaceVariant,
        style = MochiTheme.textStyles.footnote,
    )
}

@Composable
internal fun Notice(text: String, error: Boolean = true, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) MochiTheme.colorScheme.error else MochiTheme.colorScheme.primary,
        style = MochiTheme.textStyles.footnote,
    )
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxLength: Int = 200,
    numeric: Boolean = false,
    next: Boolean = false,
    maxLines: Int = 1,
    onSubmit: (() -> Unit)? = null,
) {
    MochiTextField(
        value = value,
        onValueChange = {
            if (it.characters() <= maxLength && (!numeric || it.all { ch -> ch in '0'..'9' })) onChange(it)
        },
        placeholder = label,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = maxLines == 1,
        maxLines = maxLines,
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
internal fun DialogField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxLength: Int = 200,
    numeric: Boolean = false,
    next: Boolean = false,
    autoFocus: Boolean = false,
    onSubmit: (() -> Unit)? = null,
) {
    MochiDialogTextField(
        value = value,
        onValueChange = {
            if (enabled && it.characters() <= maxLength && (!numeric || it.all { ch -> ch in '0'..'9' })) onChange(it)
        },
        placeholder = label,
        modifier = modifier,
        autoFocus = autoFocus,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            imeAction = if (next) ImeAction.Next else ImeAction.Done,
        ),
        keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onDone = { onSubmit() }),
    )
}

@Composable
internal fun RefreshBarAction(
    busy: Boolean,
    navId: String = "campus.refresh",
    onRefresh: () -> Unit,
) {
    MochiBlurCrossfade(busy) { running ->
        if (running) {
            Box(Modifier.size(MochiButtonDefaults.BarItemSize), contentAlignment = Alignment.Center) {
                MochiActivityIndicator(size = 20.dp)
            }
        } else {
            MochiBarIconButton(
                onClick = onRefresh,
                navId = navId,
                contentKey = "refresh",
            ) {
                MochiLucideIcon("refresh-cw", size = 20.dp, contentDescription = "刷新")
            }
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
    destructive: Boolean = false,
    error: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var keepOpenAfterClick by remember { mutableStateOf(false) }
    val actions = if (onConfirm != null) {
        persistentListOf(
            MochiDialogAction(
                label = "取消",
                role = MochiDialogActionRole.Cancel,
                enabled = !busy,
                onClick = { keepOpenAfterClick = false },
            ),
            MochiDialogAction(
                label = if (busy) "处理中…" else confirm,
                role = if (destructive) MochiDialogActionRole.Destructive else MochiDialogActionRole.Primary,
                enabled = enabled && !busy,
                onClick = {
                    keepOpenAfterClick = true
                    onConfirm()
                },
            ),
        )
    } else {
        persistentListOf(
            MochiDialogAction(
                label = confirm,
                role = MochiDialogActionRole.Primary,
                enabled = enabled && !busy,
            ),
        )
    }

    MochiDialog(
        visible = true,
        onDismissRequest = {
            if (keepOpenAfterClick) {
                keepOpenAfterClick = false
            } else if (!busy) {
                onDismiss()
            }
        },
        title = title,
        dismissOnBack = !busy,
        actions = actions,
    ) {
        MochiDialogScrollContent {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
                error?.let { Notice(it) }
            }
        }
    }
}

@Composable
internal fun ErrorBannerSection(error: String, busy: Boolean = false, onRetry: (() -> Unit)? = null) {
    MochiListCard {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Notice(error)
            if (onRetry != null) {
                MochiButton(
                    onClick = onRetry,
                    enabled = !busy,
                    style = MochiButtonStyle.Tonal,
                ) {
                    Text("重新加载")
                }
            }
        }
    }
}
