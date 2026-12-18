package com.pixelkarma.pkfiles

import android.app.Application
import android.os.Environment
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlin.coroutines.coroutineContext

internal enum class Side(val label: String) {
    Left("Left"), Right("Right");

    val other get() = if (this == Left) Right else Left
}

internal enum class SortBy(val label: String) { Name("Name"), Modified("Modified"), Size("Size"), Type("Type") }

internal data class FileEntry(
    val path: Path,
    val directory: Boolean,
    val regular: Boolean,
    val symbolicLink: Boolean,
    val size: Long,
    val modified: Long,
    val accessible: Boolean,
) {
    val name get() = path.fileName.toString()
    val extension get() = name.substringAfterLast('.', "").lowercase()
}

internal data class Pane(
    val directory: Path,
    val entries: List<FileEntry> = emptyList(),
    val selected: Set<Path> = emptySet(),
    val history: List<Path> = emptyList(),
    val query: String = "",
    val sort: SortBy = SortBy.Name,
    val descending: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val skipped: Int = 0,
) {
    val fileBytes: Long?
        get() = sumFileBytes()

    val selectedFileBytes: Long
        get() = sumFileBytes(selected) ?: 0L

    private fun sumFileBytes(paths: Set<Path>? = null): Long? {
        var bytes: Long? = null
        for (entry in entries) {
            if (entry.regular && !entry.symbolicLink && (paths == null || entry.path in paths)) {
                bytes = (bytes ?: 0L) + entry.size
            }
        }
        return bytes
    }

    fun togglingSelection(path: Path): Pane {
        val updated = selected.toMutableSet()
        if (!updated.add(path)) updated.remove(path)
        return copy(selected = updated)
    }

    fun navigatingTo(target: Path): Pane = copy(
        directory = target, history = (history + listOf(directory)).takeLast(80),
        entries = emptyList(), selected = emptySet(), query = "", error = null, skipped = 0, loading = true,
    )

    fun visible(showHidden: Boolean): List<FileEntry> {
        val byName = compareBy<FileEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name }
        val comparator = when (sort) {
            SortBy.Name -> byName
            SortBy.Modified -> compareBy<FileEntry> { it.modified }.then(byName)
            SortBy.Size -> compareBy<FileEntry> { it.size }.then(byName)
            SortBy.Type -> compareBy<FileEntry> { it.extension }.then(byName)
        }
        return entries.asSequence()
            .filter { showHidden || !it.name.startsWith('.') }
            .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<FileEntry> { it.directory }.then(if (descending) comparator.reversed() else comparator))
            .toList()
    }
}

internal data class Location(val label: String, val path: Path)
internal data class Shortcut(val id: String, val title: String, val path: Path)
internal data class OperationStatus(val label: String, val detail: String = "", val cancellable: Boolean = true)
internal data class Notice(val message: String, val success: Boolean)

@Suppress("DEPRECATION") // Direct paths are used with Android's all-files access grant.
internal class BrowserModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("files", 0)
    private val appFiles = application.filesDir.toPath()
    private val storage = Environment.getExternalStorageDirectory().toPath()
    private val downloads = storage.resolve(Environment.DIRECTORY_DOWNLOADS)
    private val lists = mutableMapOf<Side, Job>()
    private var operation: Job? = null

    var hasAccess by mutableStateOf(Environment.isExternalStorageManager())
        private set
    var active by mutableStateOf(Side.entries.firstOrNull { it.name == preferences.getString("active", null) } ?: Side.Left)
        private set
    var showHidden by mutableStateOf(preferences.getBoolean("hidden", true))
        private set
    var largeFont by mutableStateOf(preferences.getBoolean("largeFont", false))
        private set
    var interfaceTint by mutableStateOf(
        InterfaceTint.entries.firstOrNull { it.name == preferences.getString("interfaceTint", null) }
            ?: InterfaceTint.Mint
    )
        private set
    var shortcuts by mutableStateOf(loadShortcuts())
        private set
    var status by mutableStateOf<OperationStatus?>(null)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set
    var fileInfo by mutableStateOf<FileInfoTarget?>(null)
    var checksum by mutableStateOf<Pair<String, String>?>(null)
        private set

    private var left by mutableStateOf(restore(Side.Left, if (hasAccess) storage else appFiles))
    private var right by mutableStateOf(restore(Side.Right, if (hasAccess) downloads else appFiles))

    init {
        refresh()
    }

    fun pane(side: Side) = if (side == Side.Left) left else right

    private fun set(side: Side, pane: Pane) {
        if (side == Side.Left) left = pane else right = pane
    }

    private fun restore(side: Side, fallback: Path): Pane {
        val path = preferences.getString(side.name, null)?.let { runCatching { Paths.get(it) }.getOrNull() }
        val sort = SortBy.entries.firstOrNull { it.name == preferences.getString("${side.name}.sort", null) }
        return Pane(path ?: fallback, sort = sort ?: SortBy.Name,
            descending = preferences.getBoolean("${side.name}.descending", false))
    }

    fun focus(side: Side) {
        active = side
        preferences.edit { putString("active", side.name) }
    }

    fun go(side: Side, directory: Path) {
        focus(side)
        val current = pane(side)
        val target = directory.toAbsolutePath().normalize()
        if (current.directory == target) {
            load(side)
            return
        }
        set(side, current.navigatingTo(target))
        persistDirectory(side)
        load(side)
    }

    fun goToPath(text: String) {
        try {
            val path = Paths.get(text.trim())
            require(path.isAbsolute) { "Enter a path beginning with /." }
            go(active, path)
        } catch (error: IllegalArgumentException) {
            notice = Notice(if (error is InvalidPathException) "Invalid path." else error.message.orEmpty(), false)
        }
    }

    fun up(side: Side) {
        pane(side).directory.parent?.let { go(side, it) }
    }

    fun back(): Boolean {
        val current = pane(active)
        when {
            current.selected.isNotEmpty() -> clearSelection(active)
            current.query.isNotEmpty() -> filter(active, "")
            current.history.isNotEmpty() -> {
                set(active, current.copy(directory = current.history.last(), history = current.history.dropLast(1),
                    entries = emptyList(), error = null, skipped = 0, loading = true))
                persistDirectory(active)
                load(active)
            }
            else -> return false
        }
        return true
    }

    fun toggle(side: Side, path: Path) {
        focus(side)
        set(side, pane(side).togglingSelection(path))
    }

    fun clearSelection(side: Side) = set(side, pane(side).copy(selected = emptySet()))

    fun selectAll(side: Side) = set(side, pane(side).copy(
        selected = pane(side).visible(showHidden).mapTo(linkedSetOf()) { it.path }
    ))

    fun invert(side: Side) = set(side, pane(side).copy(
        selected = pane(side).visible(showHidden).map { it.path }.toSet() - pane(side).selected
    ))

    fun filter(side: Side, query: String) = set(side, pane(side).copy(query = query, selected = emptySet()))

    fun chooseTint(tint: InterfaceTint) {
        if (interfaceTint == tint) return
        interfaceTint = tint
        preferences.edit { putString("interfaceTint", tint.name) }
    }

    fun setLargeFontEnabled(enabled: Boolean) {
        largeFont = enabled
        preferences.edit { putBoolean("largeFont", enabled) }
    }

    fun toggleHidden() {
        showHidden = !showHidden
        Side.entries.forEach(::clearSelection)
        preferences.edit { putBoolean("hidden", showHidden) }
    }

    fun sort(side: Side, by: SortBy) {
        val current = pane(side)
        val descending = current.sort == by && !current.descending
        set(side, current.copy(sort = by, descending = descending))
        preferences.edit {
            putString("${side.name}.sort", by.name)
            putBoolean("${side.name}.descending", descending)
        }
    }

    fun refresh() = Side.entries.forEach(::load)

    fun resumed() {
        val granted = Environment.isExternalStorageManager()
        val gained = granted && !hasAccess
        hasAccess = granted
        if (gained && left.directory == appFiles && right.directory == appFiles) {
            go(Side.Left, storage)
            go(Side.Right, downloads)
            focus(Side.Left)
        } else refresh()
    }

    fun locations(): List<Location> {
        val application = getApplication<Application>()
        val additional = application.getSystemService(StorageManager::class.java).storageVolumes
            .filter { !it.isPrimary }.mapNotNull { volume ->
                volume.directory?.let { Location(volume.getDescription(application), it.toPath()) }
            }
        return listOf(
            Location("Internal storage", storage),
            Location("Downloads", downloads),
            Location("Documents", storage.resolve(Environment.DIRECTORY_DOCUMENTS)),
            Location("Pictures", storage.resolve(Environment.DIRECTORY_PICTURES)),
            Location("App files", appFiles),
            Location("Device root", Paths.get("/")),
        ) + additional
    }

    fun saveShortcut(id: String?, title: String, path: Path) {
        val shortcut = Shortcut(id ?: UUID.randomUUID().toString(), title.trim(), path)
        updateShortcuts(if (id == null) shortcuts + shortcut else shortcuts.map {
            if (it.id == id) shortcut else it
        })
    }

    fun shortcutTitle(path: Path): String =
        locations().firstOrNull { it.path == path }?.label ?: path.fileName?.toString() ?: "/"

    fun removeShortcut(id: String) = updateShortcuts(shortcuts.filterNot { it.id == id })

    fun moveShortcut(id: String, target: Int) {
        val from = shortcuts.indexOfFirst { it.id == id }
        if (from < 0 || target !in shortcuts.indices || from == target) return
        updateShortcuts(shortcuts.toMutableList().apply { add(target, removeAt(from)) })
    }

    private fun updateShortcuts(updated: List<Shortcut>) {
        shortcuts = updated
        val json = JSONArray()
        updated.forEach { shortcut ->
            json.put(JSONObject().put("id", shortcut.id).put("title", shortcut.title)
                .put("path", shortcut.path.toString()))
        }
        preferences.edit {
            putString("shortcuts", json.toString())
            remove("bookmarks")
        }
    }

    private fun loadShortcuts(): List<Shortcut> {
        val stored = preferences.getString("shortcuts", null)?.let { value ->
            runCatching {
                val json = JSONArray(value)
                List(json.length()) { index ->
                    val item = json.getJSONObject(index)
                    Shortcut(item.getString("id"), item.getString("title"), Paths.get(item.getString("path")))
                }
            }.getOrNull()
        }
        if (stored != null) return stored
        val defaults = locations().take(4).mapIndexed { index, place ->
            Shortcut("default-$index", if (index == 0) "Storage" else place.label, place.path)
        }
        val bookmarks = runCatching {
            val json = JSONArray(preferences.getString("bookmarks", "[]"))
            List(json.length()) { Paths.get(json.getString(it)) }
        }.getOrDefault(emptyList())
        return defaults + bookmarks.distinct().filter { path -> defaults.none { it.path == path } }
            .mapIndexed { index, path -> Shortcut("bookmark-$index", path.fileName?.toString() ?: "/", path) }
    }

    private fun persistDirectory(side: Side) {
        preferences.edit { putString(side.name, pane(side).directory.toString()) }
    }

    private fun load(side: Side) {
        lists[side]?.cancel()
        val current = pane(side)
        set(side, current.copy(loading = true, error = null))
        lists[side] = viewModelScope.launch {
            try {
                val (entries, skipped) = withContext(Dispatchers.IO) {
                    val entries = mutableListOf<FileEntry>()
                    var skipped = 0
                    Files.newDirectoryStream(current.directory).use { children ->
                        for (path in children) {
                            ensureActive()
                            try {
                                val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                                val directory = attrs.isDirectory || (attrs.isSymbolicLink && Files.isDirectory(path))
                                val regular = attrs.isRegularFile || (attrs.isSymbolicLink && Files.isRegularFile(path))
                                entries += FileEntry(path, directory, regular, attrs.isSymbolicLink, attrs.size(),
                                    attrs.lastModifiedTime().toMillis(),
                                    Files.isReadable(path) && (!directory || Files.isExecutable(path)))
                            } catch (_: AccessDeniedException) {
                                entries += FileEntry(path, false, false, false, 0, 0, accessible = false)
                            } catch (_: IOException) {
                                skipped++
                            }
                        }
                    }
                    entries to skipped
                }
                val latest = pane(side)
                set(side, latest.copy(entries = entries, skipped = skipped, loading = false,
                    selected = latest.selected.intersect(entries.map { it.path }.toSet())))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                set(side, pane(side).copy(entries = emptyList(), selected = emptySet(), loading = false,
                    error = failure.readable()))
            }
        }
    }

    fun dismissNotice() { notice = null }
    fun dismissChecksum() { checksum = null }
    fun cancel() { operation?.cancel() }

    fun perform(
        label: String,
        success: String,
        cancellable: Boolean = true,
        action: (FileOperations, (String) -> Unit) -> Unit,
    ) = runOperation(label, success, cancellable, action)

    fun hash(path: Path) {
        runOperation("Calculating SHA-256", null) { files, _ ->
            val value = files.sha256(path)
            viewModelScope.launch { checksum = path.fileName.toString() to value }
        }
    }

    fun message(text: String) { notice = Notice(text, false) }

    private fun runOperation(
        label: String,
        success: String?,
        cancellable: Boolean = true,
        action: (FileOperations, (String) -> Unit) -> Unit,
    ) {
        if (status != null) return
        status = OperationStatus(label, cancellable = cancellable)
        operation = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val task = coroutineContext
                    action(FileOperations { task.ensureActive() }) { detail ->
                        viewModelScope.launch { status = status?.copy(detail = detail) }
                    }
                }
                if (success != null) notice = Notice(success, true)
            } catch (_: CancellationException) {
                notice = Notice("Cancelled. Completed items were kept.", false)
            } catch (failure: Exception) {
                notice = Notice(failure.readable(), false)
            } finally {
                status = null
                refresh()
            }
        }
    }
}

internal fun Throwable.readable() = when (this) {
    is FileAlreadyExistsException -> "Already exists · ${file.orEmpty()}"
    is AccessDeniedException, is SecurityException -> "Access denied"
    else -> message ?: "File operation failed."
}
