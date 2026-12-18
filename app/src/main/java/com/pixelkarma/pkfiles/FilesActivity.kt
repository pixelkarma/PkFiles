package com.pixelkarma.pkfiles

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.nio.file.Path
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class FilesActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[BrowserModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val barStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(barStyle, barStyle)
        setContent {
            val largeFont = model.largeFont
            val typography = remember(largeFont) { filesTypography(largeFont) }
            val tint = model.interfaceTint
            val colors = remember(tint) { tint.colorScheme() }
            MaterialTheme(typography = typography, colorScheme = colors) {
                var screen by rememberSaveable { mutableStateOf(AppScreen.Browser) }
                val savedScreens = rememberSaveableStateHolder()
                savedScreens.SaveableStateProvider(screen.name) {
                    when (screen) {
                        AppScreen.Browser -> BrowserScreen(model, ::requestAccess) { screen = AppScreen.Settings }
                        AppScreen.Settings -> SettingsScreen(model, ::requestAccess,
                            back = { screen = AppScreen.Browser },
                            openShortcuts = { screen = AppScreen.Shortcuts },
                            openTint = { screen = AppScreen.Tint })
                        AppScreen.Tint -> InterfaceTintScreen(model) { screen = AppScreen.Settings }
                        AppScreen.Shortcuts -> ShortcutsScreen(model) { screen = AppScreen.Settings }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.resumed()
    }

    private fun requestAccess() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri())
        runCatching { startActivity(intent) }.recoverCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }.onFailure { model.message("All-files access settings are unavailable on this device.") }
    }
}

private fun filesTypography(largeFont: Boolean): Typography {
    val defaults = Typography()
    if (!largeFont) return defaults

    val largeIncrease = 3
    fun TextStyle.enlarge() = copy(
        fontSize = (fontSize.value + largeIncrease).sp,
        lineHeight = (lineHeight.value + largeIncrease).sp,
    )

    return defaults.run {
        copy(
            displayLarge = displayLarge.enlarge(),
            displayMedium = displayMedium.enlarge(),
            displaySmall = displaySmall.enlarge(),
            headlineLarge = headlineLarge.enlarge(),
            headlineMedium = headlineMedium.enlarge(),
            headlineSmall = headlineSmall.enlarge(),
            titleLarge = titleLarge.enlarge(),
            titleMedium = titleMedium.enlarge(),
            titleSmall = titleSmall.enlarge(),
            bodyLarge = bodyLarge.enlarge(),
            bodyMedium = bodyMedium.enlarge(),
            bodySmall = bodySmall.enlarge(),
            labelLarge = labelLarge.enlarge(),
            labelMedium = labelMedium.enlarge(),
            labelSmall = labelSmall.enlarge(),
        )
    }
}

private enum class AppScreen { Browser, Settings, Shortcuts, Tint }

private enum class Menu { Places, New, Browser, Tools }

@Composable
private fun BrowserScreen(model: BrowserModel, requestAccess: () -> Unit, openSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val keyboardFocus = remember { FocusRequester() }
    val snackbars = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf<Menu?>(null) }
    var request by remember { mutableStateOf<Request?>(null) }
    val info = model.fileInfo
    val browserState = rememberSaveableStateHolder()
    var shortcutFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var searchSide by rememberSaveable { mutableStateOf<Side?>(null) }
    val active = model.active
    val pane = model.pane(active)
    val locations = remember(model.hasAccess) { model.locations() }
    fun folderName(path: Path) = locations.firstOrNull { it.path == path }?.label ?: (path.fileName?.toString() ?: "/")
    val visible = remember(pane.entries, pane.query, pane.sort, pane.descending, model.showHidden) {
        pane.visible(model.showHidden)
    }
    val selected = visible.filter { it.path in pane.selected }
    val idle = model.status == null
    val other = model.pane(active.other).directory

    fun feedback() = haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    fun openFolder(side: Side, entry: FileEntry) {
        feedback()
        if (entry.accessible && entry.directory) model.go(side, entry.path)
    }

    fun openRequest(action: FileAction) {
        if (!idle || !action.available(selected)) return
        feedback()
        request = Request(action, pane.directory, other, selected)
    }

    fun open(entry: FileEntry, share: Boolean) {
        runCatching { launchExternal(context, entry.path, share) }.onFailure {
            model.message(it.readable())
        }
    }

    BackHandler(info == null && (pane.selected.isNotEmpty() || pane.query.isNotEmpty() || pane.history.isNotEmpty())) {
        model.back()
    }
    val notice = model.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            if (notice.success) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            snackbars.showSnackbar(notice.message, withDismissAction = true)
            model.dismissNotice()
        }
    }

    if (info != null) {
        val close = { model.fileInfo = null }
        BackHandler(onBack = close)
        Box(Modifier.fillMaxSize()) {
            FileInfoScreen(
                target = info, idle = idle, hasAccess = model.hasAccess,
                requestAccess = requestAccess, back = close, open = ::open,
                openFolder = { entry -> close(); openFolder(info.side, entry) },
                request = { action ->
                    feedback()
                    request = Request(action, info.directory, model.pane(info.side.other).directory, info.entries)
                    close()
                },
            )
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing))
        }
        return
    }

    browserState.SaveableStateProvider("Browser panes") {
        LaunchedEffect(searchSide) {
            if (searchSide == null) keyboardFocus.requestFocus()
        }
        BoxWithConstraints(
            Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || request != null || searchSide != null) {
                        return@onPreviewKeyEvent false
                    }
                    when {
                        event.key == Key.Tab -> { feedback(); model.focus(active.other) }
                        event.key == Key.F2 -> openRequest(FileAction.Rename)
                        event.key == Key.F5 -> openRequest(FileAction.Copy)
                        event.key == Key.F6 -> openRequest(FileAction.Move)
                        event.key == Key.F7 -> openRequest(FileAction.NewFolder)
                        event.key == Key.F8 -> openRequest(FileAction.Delete)
                        event.key == Key.F3 && selected.isNotEmpty() -> model.fileInfo = FileInfoTarget(active, pane.directory, selected, selected.first().path)
                        event.isCtrlPressed && event.key == Key.L -> openRequest(FileAction.GoTo)
                        event.isCtrlPressed && event.key == Key.R -> model.refresh()
                        event.isCtrlPressed && event.key == Key.F -> searchSide = active
                        event.isCtrlPressed && event.key == Key.A -> model.selectAll(active)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }.focusRequester(keyboardFocus).focusable(),
        ) {
            val dual = maxWidth >= 760.dp || (landscape && maxWidth >= 460.dp)
            val compactBar = maxWidth < 460.dp
            val inlineLocations = dual && maxWidth >= 700.dp
            val shortcuts = model.shortcuts
            val openShortcut: (Shortcut) -> Unit = { shortcut ->
                feedback()
                if (pane.directory != shortcut.path) model.go(active, shortcut.path)
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth().height(if (dual) 46.dp else 50.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        GlyphButton(Icons.Default.Home, "Locations") { menu = Menu.Places }
                        DropdownMenu(menu == Menu.Places, { menu = null }) {
                            model.locations().forEach { place ->
                                DropdownMenuItem(text = { Text(place.label) }, onClick = {
                                    menu = null
                                    feedback()
                                    model.go(active, place.path)
                                })
                            }
                        }
                    }
                    if (inlineLocations && shortcuts.isNotEmpty()) {
                        ShortcutButtons(shortcuts, openShortcut, Modifier.weight(1f).padding(horizontal = 9.dp))
                    } else Spacer(Modifier.weight(1f))
                    if (!model.hasAccess) GlyphButton(Icons.Default.Lock, "Enable all-files access", onClick = requestAccess)
                    GlyphButton(
                        Icons.Default.Search,
                        if (pane.query.isBlank()) "Search this folder" else "Search this folder, filter active",
                        tint = if (pane.query.isBlank()) colors.onSurfaceVariant else colors.primary,
                    ) { searchSide = active }
                    Box {
                        GlyphButton(Icons.Default.Add, "Create") { menu = Menu.New }
                        DropdownMenu(menu == Menu.New, { menu = null }) {
                            ActionItem(FileAction.NewFolder) { menu = null; openRequest(it) }
                            ActionItem(FileAction.NewFile) { menu = null; openRequest(it) }
                        }
                    }
                    Box {
                        GlyphButton(Icons.Default.MoreVert, "View options") { menu = Menu.Browser }
                        DropdownMenu(menu == Menu.Browser, { menu = null }) {
                            ActionItem(FileAction.GoTo) { menu = null; openRequest(it) }
                            DropdownMenuItem(text = { Text("Refresh") }, onClick = { menu = null; model.refresh() })
                            DropdownMenuItem(text = { Text("Add folder to Shortcuts") },
                                enabled = shortcuts.none { it.path == pane.directory },
                                onClick = {
                                    menu = null
                                    shortcutFolder = pane.directory.toString()
                                    feedback()
                                })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Select all visible") }, onClick = { menu = null; model.selectAll(active); feedback() })
                            DropdownMenuItem(text = { Text("Invert selection") }, onClick = { menu = null; model.invert(active); feedback() })
                            DropdownMenuItem(text = { Text("Clear selection") }, enabled = selected.isNotEmpty(),
                                onClick = { menu = null; model.clearSelection(active); feedback() })
                        }
                    }
                    GlyphButton(Icons.Default.Settings, "Settings", onClick = openSettings)
                }

                if (!inlineLocations && shortcuts.isNotEmpty()) {
                    ShortcutButtons(shortcuts, openShortcut, Modifier.fillMaxWidth())
                }

                if (!dual) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Side.entries.forEach { side ->
                            val path = model.pane(side).directory
                            NavigationButton(
                                label = folderName(path),
                                onClick = { feedback(); model.focus(side) },
                                modifier = Modifier.weight(1f),
                                selected = side == active,
                            )
                        }
                    }
                }

                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    val sides = if (dual) Side.entries else listOf(active)
                    for (side in sides) key(side) {
                        val current = model.pane(side)
                        FilePane(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            side = side, active = active == side, pane = current, hidden = model.showHidden, dense = dual,
                            focus = { model.focus(side) }, up = { feedback(); model.up(side) },
                            path = {
                                model.focus(side)
                                if (idle) request = Request(FileAction.GoTo, current.directory, model.pane(side.other).directory)
                            },
                            sort = { feedback(); model.sort(side, it) },
                            toggle = { feedback(); model.toggle(side, it.path) },
                            openFolder = { openFolder(side, it) },
                            getInfo = { entries, start ->
                                model.fileInfo = FileInfoTarget(side, current.directory, entries, start.path)
                            },
                        )
                    }
                }

                model.status?.let { status ->
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(listOf(status.label, status.detail).filter { it.isNotEmpty() }.joinToString(" · "),
                            Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium)
                        if (status.cancellable) TextButton(onClick = model::cancel) { Text("Cancel") }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().height(if (dual) 45.dp else 49.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(1.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!compactBar) {
                        Text(folderName(pane.directory),
                            Modifier.widthIn(max = 120.dp).padding(start = 4.dp, end = 5.dp),
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (selected.isNotEmpty()) GlyphButton(Icons.Default.Close, "Clear selection") {
                            model.clearSelection(active)
                        }
                    }
                    listOf(FileAction.Copy, FileAction.Move, FileAction.Rename, FileAction.Delete).forEach { action ->
                        TextButton(onClick = { openRequest(action) }, enabled = idle && action.available(selected),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                            Text(action.label, maxLines = 1)
                        }
                    }
                    Box {
                        TextButton(onClick = { menu = Menu.Tools }, enabled = idle && selected.isNotEmpty(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text("Tools") }
                        DropdownMenu(menu == Menu.Tools, { menu = null }) {
                            FileMenuItems(selected, idle, { menu = null }, getInfo = {
                                model.fileInfo = FileInfoTarget(active, pane.directory, selected, selected.first().path)
                            },
                                open = ::open, folder = { openFolder(active, it) }, request = ::openRequest)
                        }
                    }
                }
            }
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
        }
    }

    searchSide?.let { side ->
        val folder = model.pane(side)
        FolderSearchDialog(folder.directory, folder.query, close = { searchSide = null }) { query ->
            model.filter(side, query)
            searchSide = null
        }
    }

    shortcutFolder?.let { folder ->
        val path = java.nio.file.Paths.get(folder)
        NameDialog(
            title = "Add folder to Shortcuts",
            confirm = "Add",
            label = "Title",
            initial = model.shortcutTitle(path),
            close = { shortcutFolder = null },
            supportingText = folder,
        ) { title -> model.saveShortcut(null, title, path) }
    }

    request?.let { operation ->
        OperationDialog(operation, model, onClose = { request = null })
    }
    model.checksum?.let { (name, sum) -> ChecksumDialog(name, sum, model::dismissChecksum) }
}

@Composable
private fun ShortcutButtons(shortcuts: List<Shortcut>, open: (Shortcut) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shortcuts.forEach { shortcut ->
            NavigationButton(shortcut.title, onClick = { open(shortcut) })
        }
    }
}

@Composable
private fun NavigationButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.semantics {
            role = if (selected == null) Role.Button else Role.Tab
            if (selected != null) this.selected = selected
        },
        color = if (selected == true) colors.primaryContainer else colors.surfaceVariant,
        contentColor = if (selected == true) colors.primary else colors.onSurfaceVariant,
        shape = RoundedCornerShape(7.dp),
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun FileMenuItems(
    entries: List<FileEntry>,
    idle: Boolean,
    close: () -> Unit,
    getInfo: () -> Unit,
    open: (FileEntry, Boolean) -> Unit,
    folder: (FileEntry) -> Unit,
    request: (FileAction) -> Unit,
) {
    val single = entries.singleOrNull()
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    DropdownMenuItem(text = { Text("Get Info") }, onClick = { close(); getInfo() })
    if (single?.directory == true && single.accessible) {
        DropdownMenuItem(text = { Text("Open folder") }, onClick = { close(); folder(single) })
    }
    if (single?.regular == true && single.accessible) {
        DropdownMenuItem(text = { Text("Open with") }, onClick = { close(); open(single, false) })
        DropdownMenuItem(text = { Text("Share") }, onClick = { close(); open(single, true) })
    }
    val plural = entries.size > 1
    val pathLabel = if (plural) "Copy paths" else "Copy path"
    DropdownMenuItem(text = { Text(pathLabel) }, onClick = {
        clipboard.setPrimaryClip(ClipData.newPlainText(pathLabel, entries.joinToString("\n") { it.path.toString() }))
        close()
    })
    if (entries.any { !it.directory }) {
        val nameLabel = if (plural) "Copy names" else "Copy file name"
        DropdownMenuItem(text = { Text(nameLabel) }, onClick = {
            clipboard.setPrimaryClip(ClipData.newPlainText(nameLabel, entries.joinToString("\n") { it.name }))
            close()
        })
    }
    HorizontalDivider()
    infoFileActions.filter { it.available(entries) }.forEach { action ->
        DropdownMenuItem(text = { Text(action.label) }, enabled = idle, onClick = { close(); request(action) })
    }
}

@Composable
internal fun GlyphButton(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(42.dp)) {
        Icon(icon, label, Modifier.size(19.dp), tint = tint)
    }
}

@Composable
private fun ActionItem(action: FileAction, onClick: (FileAction) -> Unit) {
    DropdownMenuItem(text = { Text(action.label) }, onClick = { onClick(action) })
}

@Composable
private fun FilePane(
    modifier: Modifier,
    side: Side,
    active: Boolean,
    pane: Pane,
    hidden: Boolean,
    dense: Boolean,
    focus: () -> Unit,
    up: () -> Unit,
    path: () -> Unit,
    sort: (SortBy) -> Unit,
    toggle: (FileEntry) -> Unit,
    openFolder: (FileEntry) -> Unit,
    getInfo: (List<FileEntry>, FileEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val visible = remember(pane.entries, pane.query, pane.sort, pane.descending, hidden) { pane.visible(hidden) }
    val selectedPaths by rememberUpdatedState(pane.selected)
    val fileBytes = remember(pane.entries) { pane.fileBytes }
    val selectedBytes = remember(pane.entries, pane.selected) { pane.selectedFileBytes }
    var sorting by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Surface(modifier.border(1.dp, if (active) colors.primary.copy(alpha = .58f) else colors.outlineVariant, shape),
        color = colors.surface, shape = shape) {
        Column {
            Row(Modifier.fillMaxWidth().background(colors.surfaceVariant).height(if (dense) 44.dp else 49.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Icons.Default.KeyboardArrowUp, "Parent folder of ${pane.directory}", onClick = up)
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "Go to path", onClick = path),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        pane.directory.toString(),
                        color = if (active) colors.primary else colors.onSurface,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            textDirection = TextDirection.Ltr,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.StartEllipsis,
                    )
                }
                Box {
                    GlyphButton(Icons.AutoMirrored.Filled.List, "Sort ${pane.directory}") { focus(); sorting = true }
                    DropdownMenu(sorting, { sorting = false }) {
                        SortBy.entries.forEach { value ->
                            val order = if (value == pane.sort) if (pane.descending) " ↓" else " ↑" else ""
                            DropdownMenuItem(text = { Text(value.label + order) },
                                onClick = { sorting = false; sort(value) })
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(if (dense) 22.dp else 25.dp).clickable(role = Role.Button) { focus(); sorting = true }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val order = if (pane.descending) "↓" else "↑"
                Text("${pane.sort.label.uppercase()} $order", Modifier.weight(1f), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
                Text(if (pane.sort == SortBy.Modified) "MODIFIED" else "SIZE", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider(color = colors.outlineVariant)
            if (pane.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (visible.isEmpty() && !pane.loading) {
                    Column(Modifier.align(Alignment.Center).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FileMark(directory = true, color = colors.outlineVariant, modifier = Modifier.size(34.dp))
                        Text(pane.error ?: if (pane.query.isNotEmpty()) "No matching files" else "Empty folder",
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                key(pane.directory) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(visible, key = { _, entry -> entry.path.toString() }) { index, entry ->
                            EntryRow(entry, entry.path in selectedPaths, pane.sort == SortBy.Modified, dense,
                                striped = index % 2 == 1,
                                openFolder = { openFolder(entry) }, toggle = { toggle(entry) },
                                getInfo = {
                                    val entries = if (entry.path in selectedPaths) {
                                        visible.filter { it.path in selectedPaths }
                                    } else listOf(entry)
                                    getInfo(entries, entry)
                                })
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            val skipped = if (pane.skipped == 0) "" else " · ${pane.skipped} unavailable"
            val itemLabel = if (pane.query.isBlank()) "items" else "matches"
            val hasSelection = pane.selected.isNotEmpty()
            val summary = if (hasSelection) "${pane.selected.size} / ${visible.size}"
                else "${visible.size} $itemLabel$skipped"
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceVariant).clickable(onClick = focus)
                    .padding(horizontal = 10.dp, vertical = if (dense) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(summary, Modifier.weight(1f).semantics {
                    if (hasSelection) contentDescription = "${pane.selected.size} of ${visible.size} selected"
                }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (hasSelection) colors.primary else colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                if (pane.error == null && fileBytes != null) {
                    val total = formatBytes(fileBytes)
                    val selectedSize = formatBytes(selectedBytes)
                    val sizes = if (hasSelection) "$selectedSize / $total" else total
                    Text(sizes, color = colors.onSurface, maxLines = 1,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(start = 8.dp)
                            .semantics {
                                contentDescription = if (hasSelection) "$selectedSize selected of $total in this folder"
                                    else "Folder file total $total"
                            })
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: FileEntry, selected: Boolean, byDate: Boolean, dense: Boolean, striped: Boolean,
    openFolder: () -> Unit, toggle: () -> Unit, getInfo: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val color = when {
        entry.directory -> colors.primary
        entry.extension in setOf("zip", "gz", "7z", "rar", "tar", "xz") -> Color(0xffe5be83)
        entry.extension in setOf("png", "jpg", "jpeg", "webp", "gif", "pdf", "mp4") -> Color(0xffa5c9ef)
        else -> colors.onSurfaceVariant
    }
    val rowHeight = if (dense) 36.dp else 40.dp
    val background = when {
        selected -> colors.primaryContainer
        striped -> colors.onSurface.copy(alpha = .035f)
        else -> Color.Transparent
    }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = rowHeight)
                .background(background)
                .semantics {
                    this.selected = selected
                    toggleableState = ToggleableState(selected)
                }
                .combinedClickable(
                    onClick = toggle,
                    onClickLabel = if (selected) "Clear selection" else "Select",
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        getInfo()
                    },
                    onLongClickLabel = "Get Info",
                    role = Role.Checkbox,
                )
                .padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(rowHeight), contentAlignment = Alignment.Center) {
                if (selected) {
                    Box(Modifier.size(19.dp).background(colors.primary, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = colors.onPrimary)
                    }
                } else FileMark(entry.directory, color, Modifier.size(17.dp))
            }
            Text(if (entry.symbolicLink) "${entry.name} ↗" else entry.name, Modifier.weight(1f),
                color = if (selected) colors.onPrimaryContainer else colors.onSurface, style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(6.dp))
            val metadata = remember(entry, byDate) {
                when {
                    byDate && entry.modified != 0L -> DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.modified))
                    !byDate && entry.regular -> formatBytes(entry.size)
                    else -> null
                }
            }
            if (metadata != null) {
                Text(metadata, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), maxLines = 1)
            }
            when {
                !entry.accessible -> Box(Modifier.size(rowHeight), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Lock, "Access restricted", Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                }
                entry.directory -> IconButton(openFolder, Modifier.size(rowHeight)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open ${entry.name}", Modifier.size(20.dp), tint = colors.primary)
                }
                else -> Spacer(Modifier.width(rowHeight))
            }
        }
    }
}

@Composable
private fun FileMark(directory: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val unit = size.width / 20
        val rounded = CornerRadius(unit * 2)
        if (directory) {
            drawRoundRect(color.copy(alpha = .25f), Offset(unit, unit * 4), Size(unit * 9, unit * 7), rounded)
            drawRoundRect(color.copy(alpha = .25f), Offset(unit, unit * 7), Size(unit * 18, unit * 10), rounded)
            drawRoundRect(color, Offset(unit, unit * 7), Size(unit * 18, unit * 10), rounded, style = Stroke(unit))
            drawLine(color, Offset(unit, unit * 7), Offset(unit, unit * 4), unit)
            drawLine(color, Offset(unit, unit * 4), Offset(unit * 8, unit * 4), unit)
            drawLine(color, Offset(unit * 8, unit * 4), Offset(unit * 11, unit * 7), unit)
        } else {
            drawRoundRect(color, Offset(unit * 4, unit * 2), Size(unit * 12, unit * 16), rounded, style = Stroke(unit))
            drawLine(color, Offset(unit * 7, unit * 9), Offset(unit * 13, unit * 9), unit)
            drawLine(color, Offset(unit * 7, unit * 13), Offset(unit * 13, unit * 13), unit)
        }
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    var amount = bytes / 1024.0
    var index = 0
    while (amount >= 1024 && index < units.lastIndex) {
        amount /= 1024
        index++
    }
    return String.format(Locale.getDefault(), "%.1f %s", amount, units[index])
}
