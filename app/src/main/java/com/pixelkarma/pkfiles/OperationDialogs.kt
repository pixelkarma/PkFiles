package com.pixelkarma.pkfiles

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.file.Path
import java.text.DateFormat
import java.util.Date

internal enum class FileAction(val label: String) {
    GoTo("Go to path"),
    NewFolder("New folder"),
    NewFile("New file"),
    Copy("Copy"),
    Move("Move"),
    Rename("Rename"),
    Delete("Delete"),
    Compress("Compress"),
    Extract("Extract"),
    Split("Split file"),
    Join("Join parts"),
    Details("Properties"),
    Checksum("SHA-256");

    fun available(selection: List<FileEntry>): Boolean {
        val item = selection.singleOrNull()
        return when (this) {
            GoTo, NewFolder, NewFile -> true
            Copy, Move, Compress -> selection.isNotEmpty() && selection.none { !it.accessible || it.symbolicLink || (!it.directory && !it.regular) }
            Rename, Delete -> selection.isNotEmpty()
            Details -> item != null
            Extract -> item?.regular == true && item.accessible && archiveFormat(item.name) != null
            Split -> item?.regular == true && item.accessible && !item.symbolicLink
            Join -> item?.directory == true && item.accessible && !item.symbolicLink && item.name.endsWith(".parts")
            Checksum -> item?.regular == true && item.accessible
        }
    }
}

internal data class Request(
    val action: FileAction,
    val directory: Path,
    val other: Path,
    val entries: List<FileEntry> = emptyList(),
)

private fun archiveFormat(name: String) = ArchiveFormat.entries.firstOrNull { name.endsWith(it.suffix, ignoreCase = true) }

@Composable
internal fun OperationDialog(request: Request, model: BrowserModel, onClose: () -> Unit) {
    val action = request.action
    val entry = request.entries.firstOrNull()
    val paths = remember(request) { request.entries.map { it.path } }
    fun run(
        description: String,
        finished: String,
        cancellable: Boolean = true,
        perform: (FileOperations, (String) -> Unit) -> Unit,
    ) {
        onClose()
        model.perform(description, finished, cancellable, perform)
    }

    when (action) {
        FileAction.GoTo -> NameDialog(action.label, "Open", "Absolute path", request.directory.toString(), onClose) {
            model.goToPath(it)
        }
        FileAction.NewFolder, FileAction.NewFile -> {
            val directory = action == FileAction.NewFolder
            NameDialog(action.label, "Create", "Name", "", onClose) { name ->
                run("Creating item", if (directory) "Folder created." else "File created.") { files, _ ->
                    files.create(request.directory, name, directory)
                }
            }
        }
        FileAction.Copy, FileAction.Move -> {
            val move = action == FileAction.Move
            Confirm(
                title = "${action.label} ${itemCount(paths.size)}",
                message = "Destination\n${request.other}",
                confirm = action.label,
                close = onClose,
            ) {
                run(if (move) "Moving" else "Copying", "${itemCount(paths.size)} ${if (move) "moved" else "copied"}.") { files, progress ->
                    files.transfer(paths, request.other, move, progress)
                }
            }
        }
        FileAction.Delete -> Confirm(
            "Delete ${itemCount(paths.size)}?",
            "This permanently deletes the selection, including any folder contents.",
            "Delete",
            onClose,
            destructive = true,
        ) {
            run("Deleting", "${itemCount(paths.size)} deleted.") { files, progress -> files.delete(paths, progress) }
        }
        FileAction.Rename -> {
            val first = requireNotNull(entry)
            if (paths.size == 1) NameDialog("Rename", "Rename", "Name", first.name, onClose) { name ->
                run("Renaming", "Item renamed.", false) { files, _ ->
                    files.rename(mapOf(first.path to request.directory.child(name)))
                }
            } else BatchRenameDialog(request.entries, onClose) { plan ->
                run("Renaming", "${itemCount(plan.count { (source, target) -> source != target })} renamed.", false) { files, _ ->
                    files.rename(plan)
                }
            }
        }
        FileAction.Compress -> CompressDialog(request, onClose) { name, format ->
            run("Compressing", "Archive created.") { files, _ ->
                val filename = if (name.endsWith(format.suffix, ignoreCase = true)) name else name + format.suffix
                ArchiveOperations(files).compress(paths, request.directory.child(filename), format)
            }
        }
        FileAction.Extract -> {
            val archive = requireNotNull(entry)
            val format = requireNotNull(archiveFormat(archive.name))
            val name = archive.name.dropLast(format.suffix.length).ifBlank { "extracted" }
            NameDialog("Extract archive", "Extract",
                if (format == ArchiveFormat.Zip) "Destination folder name" else "Output file name", name, onClose) { output ->
                run("Extracting", "Archive extracted.") { files, _ ->
                    ArchiveOperations(files).extract(archive.path, request.directory.child(output), format)
                }
            }
        }
        FileAction.Split -> {
            val source = requireNotNull(entry)
            NameDialog("Split file", "Split", "Part size in MiB", "64", onClose, numeric = true,
                supportingText = "Output folder  ·  ${source.name}.parts") { value ->
                run("Splitting", "Parts created.") { files, _ ->
                    val size = value.toLongOrNull()
                    require(size != null && size in 1..1_048_576) { "Enter a part size between 1 and 1,048,576 MiB." }
                    ArchiveOperations(files).split(source.path, request.directory.child("${source.name}.parts"), size * 1_048_576)
                }
            }
        }
        FileAction.Join -> {
            val source = requireNotNull(entry)
            NameDialog("Join parts", "Join", "Output file name", source.name.removeSuffix(".parts"), onClose) { name ->
                run("Joining parts", "File joined and checksum verified.") { files, _ ->
                    ArchiveOperations(files).join(source.path, request.directory.child(name))
                }
            }
        }
        FileAction.Details -> PropertiesDialog(requireNotNull(entry), onClose)
        FileAction.Checksum -> {
            val file = requireNotNull(entry)
            LaunchedHash(model, file.path, onClose)
        }
    }
}

@Composable
private fun LaunchedHash(model: BrowserModel, path: Path, close: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(path) { close(); model.hash(path) }
}

@Composable
private fun Confirm(
    title: String, message: String, confirm: String, close: () -> Unit,
    destructive: Boolean = false, execute: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { execute() }) {
            Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
internal fun NameDialog(
    title: String,
    confirm: String,
    label: String,
    initial: String,
    close: () -> Unit,
    numeric: Boolean = false,
    supportingText: String? = null,
    accept: (String) -> Unit,
) {
    var value by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            supportingText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Input(value, { value = it }, label, numeric = numeric)
        } },
        confirmButton = { TextButton(onClick = { close(); accept(value) }, enabled = value.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun CompressDialog(request: Request, close: () -> Unit, accept: (String, ArchiveFormat) -> Unit) {
    val single = request.entries.singleOrNull()
    var format by remember { mutableStateOf(ArchiveFormat.Zip) }
    var name by remember { mutableStateOf(single?.name ?: "Archive") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Compress ${itemCount(request.entries.size)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArchiveFormat.entries.forEach { choice ->
                        FilterChip(selected = choice == format, onClick = { format = choice },
                            label = { Text(choice.label) }, enabled = choice != ArchiveFormat.Gzip || single?.regular == true)
                    }
                }
                Input(name, { name = it }, "Archive name")
                Text("Output suffix  ·  ${format.suffix}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { accept(name, format) }, enabled = name.isNotBlank()) { Text("Compress") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun BatchRenameDialog(entries: List<FileEntry>, close: () -> Unit, apply: (Map<Path, Path>) -> Unit) {
    var options by remember { mutableStateOf(RenameOptions()) }
    var start by remember { mutableStateOf("1") }
    var digits by remember { mutableStateOf("2") }
    val paths = remember(entries) { entries.map { it.path } }
    val directories = remember(entries) { entries.filter { it.directory }.map { it.path }.toSet() }
    val evaluation = remember(options, paths, start, digits) {
        runCatching {
            val actual = options.copy(
                start = if (options.numbering) start.toIntOrNull() ?: -1 else 1,
                digits = if (options.numbering) digits.toIntOrNull() ?: 0 else 2,
            )
            renamePlan(paths, actual, directories).also { plan ->
                require(plan.values.toSet().size == plan.size) { "Two or more items would have the same name." }
            }
        }
    }
    val plan = evaluation.getOrNull()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Batch rename · ${entries.size} items") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Input(options.find, { options = options.copy(find = it) }, "Find")
                Input(options.replacement, { options = options.copy(replacement = it) }, "Replace with")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Toggle("Regex", options.regex) { options = options.copy(regex = !options.regex) }
                    Toggle("Match case", options.caseSensitive) { options = options.copy(caseSensitive = !options.caseSensitive) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Input(options.prefix, { options = options.copy(prefix = it) }, "Prefix", modifier = Modifier.weight(1f))
                    Input(options.suffix, { options = options.copy(suffix = it) }, "Suffix", modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Toggle("Number", options.numbering) { options = options.copy(numbering = !options.numbering) }
                    Toggle("Keep extension", options.keepExtension) { options = options.copy(keepExtension = !options.keepExtension) }
                }
                if (options.numbering) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Input(start, { start = it }, "Start", Modifier.weight(1f), numeric = true)
                    Input(digits, { digits = it }, "Digits", Modifier.weight(1f), numeric = true)
                }
                HorizontalDivider()
                if (plan == null) {
                    Text(evaluation.exceptionOrNull()?.message ?: "Invalid rename options.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else {
                    plan.entries.take(8).forEach { (source, target) ->
                        Text("${source.fileName} → ${target.fileName}", maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                    if (plan.size > 8) Text("+ ${plan.size - 8} items", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { plan?.let(apply) },
            enabled = plan?.any { (source, target) -> source != target } == true) { Text("Rename") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun Toggle(label: String, on: Boolean, click: () -> Unit) {
    FilterChip(selected = on, onClick = click, label = { Text(label, maxLines = 1) })
}

@Composable
private fun Input(
    value: String, change: (String) -> Unit, label: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
) {
    OutlinedTextField(value, change, modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text))
}

@Composable
private fun PropertiesDialog(entry: FileEntry, close: () -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.path.toString(), fontFamily = FontFamily.Monospace)
                Text(when {
                    entry.symbolicLink -> "Symbolic link"
                    entry.directory -> "Folder"
                    entry.regular -> "${mimeType(entry.name)}  ·  ${entry.size} bytes"
                    else -> "Special file"
                })
                Text("Modified  ·  ${DateFormat.getDateTimeInstance().format(Date(entry.modified))}")
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
        dismissButton = { TextButton(onClick = {
            clipboard.setPrimaryClip(ClipData.newPlainText("File path", entry.path.toString()))
        }) { Text("Copy path") } },
    )
}

@Composable
internal fun ChecksumDialog(name: String, checksum: String, close: () -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("SHA-256") },
        text = { Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(checksum, fontFamily = FontFamily.Monospace)
        } },
        confirmButton = { TextButton(onClick = {
            clipboard.setPrimaryClip(ClipData.newPlainText("SHA-256", checksum))
            close()
        }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = close) { Text("Done") } },
    )
}

private fun itemCount(size: Int) = if (size == 1) "1 item" else "$size items"
