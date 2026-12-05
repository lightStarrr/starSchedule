package com.star.schedule.feature.timetable.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.feature.timetable.presentation.RenameTemplateDialog
import com.star.schedule.feature.timetable.presentation.RenameTemplateError

/**
 * 模板重命名。
 *
 * 打开时全选原名：想改名直接打字，想微调也能用方向键。
 * 和保存为模板的对话框一样自动聚焦，省一次点按。
 */
@Composable
fun RenameTemplateDialog(
    state: RenameTemplateDialog,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    // 选区只在打开时全选一次。用 rememberSaveable + TextFieldValue.Saver 持有：
    // 既避免重组重复全选，也避免旋转屏幕后选区重置为全选导致下一次按键清空整串模板名。
    var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.name, TextRange(0, state.name.length)))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.label_template_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fieldValue,
                    onValueChange = { value ->
                        fieldValue = value
                        onNameChange(value.text)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    singleLine = true,
                    isError = state.error != null,
                )
                Text(
                    text = state.error?.let { stringResource(it.textRes) }
                        ?: stringResource(R.string.rename_template_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.error != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.action_save),
                onClick = onConfirm,
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

/**
 * 保存：覆盖当前模板，还是按当前名称另存为新模板。
 *
 * 三个动作都平铺出来，不用两步确认——「新建」在重名时会自动补 ` (1)`，
 * 所以选哪个都不会丢数据，留一个「返回」给误触。
 */
@Composable
fun SaveTemplateChoiceDialog(
    templateName: String,
    canOverwrite: Boolean,
    isSaving: Boolean,
    onOverwrite: () -> Unit,
    onSaveAsNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_save_template_choice)) },
        text = { Text(stringResource(R.string.text_save_template_choice, templateName)) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppTextButton(
                    text = stringResource(R.string.action_back),
                    onClick = onDismiss,
                    enabled = !isSaving,
                )
                AppTextButton(
                    text = stringResource(R.string.action_save_as_new),
                    onClick = onSaveAsNew,
                    enabled = !isSaving,
                )
                AppTextButton(
                    text = stringResource(R.string.action_overwrite),
                    onClick = onOverwrite,
                    enabled = canOverwrite && !isSaving,
                )
            }
        },
    )
}

/** 有未保存改动时返回：说清楚「返回就会丢」，两个按钮都写明后果。 */
@Composable
fun DiscardTemplateChangesDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(R.string.title_discard_changes)) },
        text = { Text(stringResource(R.string.text_discard_changes)) },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.action_discard),
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.action_keep_editing),
                onClick = onKeepEditing,
            )
        },
    )
}

private val RenameTemplateError.textRes: Int
    get() = when (this) {
        RenameTemplateError.EmptyName -> R.string.error_template_name_empty
        RenameTemplateError.NameTooLong -> R.string.error_template_name_too_long
        RenameTemplateError.NameTaken -> R.string.error_template_name_taken
    }
