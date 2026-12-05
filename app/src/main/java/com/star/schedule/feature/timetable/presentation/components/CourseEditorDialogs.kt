package com.star.schedule.feature.timetable.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.star.schedule.feature.timetable.domain.CourseRules.CourseNameError

@Composable
fun DiscardCourseChangesDialog(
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

@Composable
fun DeleteCourseConfirmDialog(
    courseName: String,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        title = { Text(stringResource(R.string.course_delete_title)) },
        text = { Text(stringResource(R.string.course_delete_message, courseName)) },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.action_delete),
                onClick = onConfirm,
                enabled = !isDeleting,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                enabled = !isDeleting,
            )
        },
    )
}

@Composable
fun DeleteWholeCourseConfirmDialog(
    courseName: String,
    sessionCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.course_delete_whole_title, courseName)) },
        text = {
            Text(
                text = if (sessionCount > 0) {
                    stringResource(R.string.course_delete_whole_message, courseName, sessionCount)
                } else {
                    stringResource(R.string.course_delete_whole_empty_message, courseName)
                },
            )
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.action_delete),
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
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

@Composable
fun RenameCourseDialog(
    initialName: String,
    error: CourseNameError?,
    isSaving: Boolean,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length)))
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.course_rename_title)) },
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
                    isError = error != null,
                    enabled = !isSaving,
                )
                Text(
                    text = error?.let { stringResource(it.textRes) }
                        ?: stringResource(R.string.course_rename_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null) {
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
                enabled = !isSaving,
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                enabled = !isSaving,
            )
        },
    )
}

private val CourseNameError.textRes: Int
    get() = when (this) {
        CourseNameError.Empty -> R.string.error_course_name_required
        CourseNameError.TooLong -> R.string.error_course_name_too_long
        CourseNameError.Duplicate -> R.string.error_course_name_duplicate
    }
