package com.pixelkarma.pkfiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.file.Path

@Composable
internal fun FolderSearchDialog(
    folder: Path,
    appliedQuery: String,
    close: () -> Unit,
    apply: (String) -> Unit,
) {
    var query by rememberSaveable(folder.toString(), appliedQuery) { mutableStateOf(appliedQuery) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Search folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    folder.toString(), maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr,
                    ),
                )
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().focusRequester(inputFocus),
                    label = { Text("File or folder name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) apply(query.trim()) }),
                )
                LaunchedEffect(inputFocus) {
                    inputFocus.requestFocus()
                    keyboard?.show()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { apply(query.trim()) }, enabled = query.isNotBlank()) { Text("Search") }
        },
        dismissButton = {
            Row {
                if (appliedQuery.isNotBlank()) {
                    TextButton(onClick = { apply("") }) { Text("Clear search") }
                }
                TextButton(onClick = close) { Text("Cancel") }
            }
        },
    )
}
