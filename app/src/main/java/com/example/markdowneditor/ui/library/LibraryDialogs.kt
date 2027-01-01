package com.example.markdowneditor.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.markdowneditor.R
import com.example.markdowneditor.data.library.LibraryNamePolicy

@Composable
internal fun LibraryNameDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    testTag: String,
    onConfirm: (String) -> Unit,
    file: Boolean = false,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var value by rememberSaveable(initialValue, stateSaver = TextFieldValue.Saver) {
        val stem = initialValue.lastIndexOf('.').takeIf { file && it > 0 } ?: initialValue.length
        mutableStateOf(TextFieldValue(initialValue, TextRange(0, stem)))
    }
    val normalized = value.text.trim()
    val problem = remember(normalized) {
        if (normalized.isEmpty()) null
        else runCatching { LibraryNamePolicy.requireValidName(normalized) }.exceptionOrNull()?.message
    }
    val enabled = normalized.isNotEmpty() && problem == null && normalized != initialValue
    fun confirm() { if (enabled) onConfirm(normalized) }

    AlertDialog(
        modifier = Modifier.testTag(testTag),
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LaunchedEffect(focus) { focus.requestFocus() }
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag("library_name_input"),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { confirm() }),
                isError = problem != null,
                supportingText = problem?.let { message -> { Text(message) } },
                label = { Text(stringResource(R.string.library_name_label)) },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                onClick = ::confirm,
                enabled = enabled,
                modifier = Modifier.testTag("library_name_confirm"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("library_name_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun DeleteChoiceDialog(
    itemName: String,
    onMoveToTrash: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag("library_delete_choice_dialog"),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_delete_title, itemName)) },
        text = { Text(stringResource(R.string.library_delete_message)) },
        confirmButton = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Button(
                    onClick = onMoveToTrash,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_move_to_trash"),
                ) {
                    Text(stringResource(R.string.library_move_to_trash))
                }
                TextButton(
                    onClick = onRequestPermanentDelete,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_request_permanent_delete"),
                ) {
                    Text(stringResource(R.string.library_delete_permanently))
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_delete_cancel"),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
internal fun PermanentDeleteDialog(
    itemName: String,
    testTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag(testTag),
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.library_permanent_delete_title, itemName))
        },
        text = { Text(stringResource(R.string.library_permanent_delete_message)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.testTag("library_permanent_delete_confirm"),
            ) {
                Text(stringResource(R.string.library_delete_permanently))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("library_permanent_delete_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun EmptyTrashDialog(
    itemCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag("library_empty_trash_dialog"),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_empty_trash_title)) },
        text = {
            Text(stringResource(R.string.library_empty_trash_message, itemCount))
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.testTag("library_empty_trash_confirm"),
            ) {
                Text(stringResource(R.string.library_empty_trash))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("library_empty_trash_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
