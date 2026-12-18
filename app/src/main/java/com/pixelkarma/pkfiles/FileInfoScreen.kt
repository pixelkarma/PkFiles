package com.pixelkarma.pkfiles

import android.content.ClipData
import android.content.ClipboardManager
import android.system.ErrnoException
import android.system.Os
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

internal data class FileInfoTarget(val side: Side, val directory: Path, val entries: List<FileEntry>, val start: Path)

internal val infoFileActions = listOf(
    FileAction.Copy, FileAction.Move, FileAction.Rename, FileAction.Delete, FileAction.Compress,
    FileAction.Extract, FileAction.Split, FileAction.Join, FileAction.Checksum,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileInfoScreen(
    target: FileInfoTarget,
    idle: Boolean,
    hasAccess: Boolean,
    requestAccess: () -> Unit,
    back: () -> Unit,
    open: (FileEntry, Boolean) -> Unit,
    openFolder: (FileEntry) -> Unit,
    request: (FileAction) -> Unit,
) {
    val entries = target.entries
    val single = entries.singleOrNull()
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val actions = remember(entries) { infoFileActions.filter { it.available(entries) } }
    val candidates = remember(entries) { entries.filter { it.regular && it.accessible } }
    var index by rememberSaveable {
        mutableIntStateOf(candidates.indexOfFirst { it.path == target.start }.coerceAtLeast(0))
    }
    val current = candidates.getOrNull(index)
    var details by remember(target, hasAccess, idle) { mutableStateOf<SelectionDetails?>(null) }
    LaunchedEffect(target, hasAccess, idle) { details = readSelectionDetails(entries) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Get Info", style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider()
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = 744.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (current != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (candidates.size > 1) {
                                IconButton(onClick = { index-- }, enabled = index > 0) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous file")
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(current.name, style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (candidates.size > 1) {
                                    Text("${index + 1} of ${candidates.size}",
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (candidates.size > 1) {
                                IconButton(onClick = { index++ }, enabled = index < candidates.lastIndex) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next file")
                                }
                            }
                        }
                        key(current.path) { FileInfoPreview(current) }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val heading = when {
                            single == null -> "${entries.size} selected items"
                            current == null -> single.name
                            else -> "General"
                        }
                        Text(heading, style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider()
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val kinds = remember(entries) { entries.groupingBy { it.kindLabel() }.eachCount() }
                                InfoField("Kind", if (single != null) single.kindLabel() else
                                    kinds.entries.joinToString(" · ") { (kind, count) -> "$count × $kind" })
                                InfoField(if (single != null) "Path" else "Location",
                                    single?.path?.toString() ?: target.directory.toString())
                                InfoField(if (single != null) "Size" else "Combined size",
                                    details?.sizeLabel() ?: "Calculating…")
                                val dates = details
                                if (dates != null) {
                                    dateRange(dates.modified)?.let { InfoField("Modified", it) }
                                    dateRange(dates.created)?.let { InfoField("Created", it) }
                                    dates.linkTarget?.let { InfoField("Link target", it) }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Permissions", style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider()
                        val permissions = details?.permissions
                        if (permissions == null) {
                            Text("Checking access…", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            InfoField("Readable by PkFiles", accessLabel(permissions.readable, entries.size))
                            InfoField("Writable by PkFiles", accessLabel(permissions.writable, entries.size))
                            InfoField(if (single?.directory == true) "Searchable by PkFiles" else "Executable by PkFiles",
                                accessLabel(permissions.executable, entries.size))
                            permissions.mode?.let { InfoField("File mode", it) }
                            permissions.owner?.let { InfoField("Owner and group", it) }
                        }
                        if (!hasAccess) TextButton(onClick = requestAccess) { Text("Enable all-files access") }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Actions", style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (single?.directory == true && single.accessible) {
                                TextButton(onClick = { openFolder(single) }) { Text("Open folder") }
                            }
                            if (single?.regular == true && single.accessible) {
                                TextButton(onClick = { open(single, false) }) { Text("Open with") }
                                TextButton(onClick = { open(single, true) }) { Text("Share") }
                            }
                            val pathLabel = if (single != null) "Copy path" else "Copy paths"
                            TextButton(onClick = {
                                clipboard.setPrimaryClip(ClipData.newPlainText(pathLabel,
                                    entries.joinToString("\n") { it.path.toString() }))
                            }) { Text(pathLabel) }
                            if (entries.any { !it.directory }) {
                                val nameLabel = if (single != null) "Copy file name" else "Copy names"
                                TextButton(onClick = {
                                    clipboard.setPrimaryClip(ClipData.newPlainText(nameLabel,
                                        entries.joinToString("\n") { it.name }))
                                }) { Text(nameLabel) }
                            }
                            actions.forEach { action ->
                                TextButton(onClick = { request(action) }, enabled = idle) { Text(action.label) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileInfoPreview(entry: FileEntry) {
    var preview by remember { mutableStateOf<Preview?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(entry) {
        preview = loadPreview(entry)
        loading = false
    }
    val content = preview
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (content) {
                is Preview.Picture -> {
                    Image(content.image.asImageBitmap(), entry.name, Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        contentScale = ContentScale.Fit)
                    content.note?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                }
                is Preview.TextFile -> {
                    Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                        Text(content.text.ifEmpty { "Empty file" },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                    content.note?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                }
                Preview.TextTooLarge -> Text("Text preview is limited to ${MAX_TEXT_PREVIEW_BYTES / 1024} KiB.",
                    style = MaterialTheme.typography.bodyMedium)
                null -> if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text("No preview available", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun InfoField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun FileEntry.kindLabel() = when {
    symbolicLink -> "Symbolic link"
    directory -> "Folder"
    regular -> mimeType(name)
    !accessible -> "Unavailable"
    else -> "Special file"
}

private data class AccessDetails(
    val readable: Int,
    val writable: Int,
    val executable: Int,
    val mode: String?,
    val owner: String?,
)

private data class SelectionDetails(
    val bytes: Long,
    val incomplete: Boolean,
    val modified: List<Long>,
    val created: List<Long>,
    val linkTarget: String?,
    val permissions: AccessDetails,
) {
    fun sizeLabel(): String {
        val size = if (bytes < 1024) formatBytes(bytes) else
            "${formatBytes(bytes)} (${NumberFormat.getIntegerInstance().format(bytes)} bytes)"
        return when {
            !incomplete -> size
            bytes == 0L -> "Unavailable"
            else -> "$size (partial)"
        }
    }
}

private suspend fun readSelectionDetails(entries: List<FileEntry>): SelectionDetails = withContext(Dispatchers.IO) {
    var bytes = 0L
    var incomplete = false
    val modified = mutableListOf<Long>()
    val created = mutableListOf<Long>()
    var readable = 0
    var writable = 0
    var executable = 0
    var linkTarget: String? = null
    val modes = mutableSetOf<String>()
    val owners = mutableSetOf<String>()
    var knownPermissions = 0
    val task = coroutineContext

    for (entry in entries) {
        task.ensureActive()
        val path = entry.path
        try {
            val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            modified += attrs.lastModifiedTime().toMillis()
            created += attrs.creationTime().toMillis()
            if (attrs.isDirectory) {
                Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        task.ensureActive()
                        return CONTINUE
                    }
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        task.ensureActive()
                        if (attrs.isRegularFile || attrs.isSymbolicLink) bytes += attrs.size()
                        return CONTINUE
                    }
                    override fun visitFileFailed(file: Path, error: IOException): FileVisitResult {
                        incomplete = true
                        return CONTINUE
                    }
                    override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                        if (error != null) incomplete = true
                        return CONTINUE
                    }
                })
            } else if (attrs.isRegularFile || attrs.isSymbolicLink) {
                bytes += attrs.size()
            }
            if (Files.isReadable(path)) readable++
            if (Files.isWritable(path)) writable++
            if (Files.isExecutable(path)) executable++
            if (entries.size == 1 && attrs.isSymbolicLink) {
                linkTarget = Files.readSymbolicLink(path).toString()
            }
            val stat = Os.lstat(path.toString())
            modes += Integer.toOctalString(stat.st_mode and 0xFFF).padStart(4, '0')
            owners += "UID ${stat.st_uid} · GID ${stat.st_gid}"
            knownPermissions++
        } catch (_: IOException) {
            incomplete = true
        } catch (_: SecurityException) {
            incomplete = true
        } catch (_: ErrnoException) {
            // Extended permissions may be unavailable even when size and dates are known.
        }
    }
    val mode = if (knownPermissions == entries.size) modes.singleOrNull() ?: "Mixed" else null
    val owner = if (knownPermissions == entries.size) owners.singleOrNull() ?: "Mixed" else null
    SelectionDetails(bytes, incomplete, modified, created, linkTarget,
        AccessDetails(readable, writable, executable, mode, owner))
}

private fun dateRange(dates: List<Long>): String? {
    val valid = dates.filter { it > 0 }
    val earliest = valid.minOrNull() ?: return null
    val latest = valid.maxOrNull() ?: return null
    val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val first = formatter.format(Date(earliest))
    val last = formatter.format(Date(latest))
    return if (first == last) first else "$first – $last"
}

private fun accessLabel(granted: Int, count: Int): String =
    if (count == 1) if (granted == 1) "Yes" else "No" else "$granted of $count items"
