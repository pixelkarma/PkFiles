package com.pixelkarma.pkfiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

@Composable
internal fun SettingsScreen(
    model: BrowserModel,
    requestAccess: () -> Unit,
    back: () -> Unit,
    openShortcuts: () -> Unit,
    openTint: () -> Unit,
) {
    SettingsPage("Settings", back) {
        SettingsToggle("Show hidden files", model.showHidden) { model.toggleHidden() }
        HorizontalDivider()
        SettingsToggle("Large font", model.largeFont, model::setLargeFontEnabled)
        HorizontalDivider()
        SettingsLink("Interface tint", openTint) {
            TintSwatch(model.interfaceTint.swatch)
            Text(model.interfaceTint.label, Modifier.padding(start = 8.dp, end = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        SettingsLink("Shortcuts", openShortcuts)
        HorizontalDivider()
        if (!model.hasAccess) SettingsLink("Enable all-files access", requestAccess)
    }
}

@Composable
internal fun InterfaceTintScreen(model: BrowserModel, back: () -> Unit) {
    val haptics = LocalHapticFeedback.current

    SettingsPage("Interface tint", back) {
        LazyColumn(Modifier.fillMaxSize().selectableGroup()) {
            items(InterfaceTint.entries, key = { it.name }) { tint ->
                val chosen = model.interfaceTint == tint
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 54.dp)
                        .selectable(selected = chosen, role = Role.RadioButton, onClick = {
                            if (!chosen) {
                                model.chooseTint(tint)
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        })
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TintSwatch(tint.swatch)
                    Text(tint.label, Modifier.weight(1f))
                    RadioButton(selected = chosen, onClick = null)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun TintSwatch(color: Color) {
    Box(Modifier.size(18.dp).background(color, CircleShape))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShortcutsScreen(model: BrowserModel, back: () -> Unit) {
    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var dragged by remember { mutableStateOf<String?>(null) }
    var translation by remember { mutableFloatStateOf(0f) }
    var referenceTop by remember { mutableFloatStateOf(0f) }

    fun endDrag() {
        dragged = null
        translation = 0f
        referenceTop = 0f
    }

    fun movePastNeighbor(id: String, direction: Int) {
        val visible = list.layoutInfo.visibleItemsInfo
        val item = visible.firstOrNull { it.key == id } ?: return
        val indexNow = model.shortcuts.indexOfFirst { it.id == id }
        if (item.index != indexNow) return
        val neighbor = visible.firstOrNull { it.index == indexNow + direction } ?: return
        val center = referenceTop + translation + item.size / 2
        val neighborCenter = neighbor.offset + neighbor.size / 2
        if ((center - neighborCenter) * direction > 0) {
            model.moveShortcut(id, neighbor.index)
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }

    val edge = with(LocalDensity.current) { 44.dp.toPx() }
    LaunchedEffect(dragged) {
        val id = dragged ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val layout = list.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.key == id } ?: continue
            val center = referenceTop + translation + item.size / 2
            val direction = when {
                center < layout.viewportStartOffset + edge && list.canScrollBackward -> -1
                center > layout.viewportEndOffset - edge && list.canScrollForward -> 1
                else -> 0
            }
            if (direction != 0) {
                movePastNeighbor(id, direction)
                list.scrollBy(direction * edge / 12)
            }
        }
    }

    SettingsPage("Shortcuts", back, action = { GlyphButton(Icons.Default.Add, "Add shortcut") { adding = true } }) {
        if (model.shortcuts.isEmpty()) {
            Text("No shortcuts", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(model.shortcuts, key = { _, item -> item.id }) { index, shortcut ->
                val moving = dragged == shortcut.id
                val swipe = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
                    if (value == SwipeToDismissBoxValue.EndToStart) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        model.removeShortcut(shortcut.id)
                        true
                    } else false
                })
                SwipeToDismissBox(
                    state = swipe,
                    modifier = Modifier.zIndex(if (moving) 1f else 0f).graphicsLayer {
                        if (moving) {
                            val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == shortcut.id }
                            translationY = translation + referenceTop - (row?.offset?.toFloat() ?: referenceTop)
                        }
                    },
                    enableDismissFromStartToEnd = false,
                    gesturesEnabled = dragged == null,
                    backgroundContent = {
                        Box(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(end = 14.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Icon(Icons.Default.Delete, "Delete shortcut", tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(
                            if (moving) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background
                        ).clickable { editingId = shortcut.id }.padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                            Text(shortcut.title, style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shortcut.path.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier.size(48.dp).semantics {
                                contentDescription = "Reorder ${shortcut.title}"
                                customActions = buildList {
                                    if (index > 0) add(CustomAccessibilityAction("Move up") {
                                        model.moveShortcut(shortcut.id, index - 1)
                                        true
                                    })
                                    if (index < model.shortcuts.lastIndex) add(CustomAccessibilityAction("Move down") {
                                        model.moveShortcut(shortcut.id, index + 1)
                                        true
                                    })
                                    add(CustomAccessibilityAction("Delete shortcut") {
                                        model.removeShortcut(shortcut.id)
                                        true
                                    })
                                }
                            }.pointerInput(shortcut.id) {
                                detectDragGestures(
                                    onDragStart = {
                                        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == shortcut.id }
                                        if (row != null) {
                                            referenceTop = row.offset.toFloat()
                                            translation = 0f
                                            dragged = shortcut.id
                                            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                        }
                                    },
                                    onDragEnd = ::endDrag,
                                    onDragCancel = ::endDrag,
                                ) { change, delta ->
                                    change.consume()
                                    if (dragged != shortcut.id) return@detectDragGestures
                                    translation += delta.y
                                    movePastNeighbor(shortcut.id, if (delta.y < 0) -1 else 1)
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Menu, null, Modifier.size(19.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }

    val shortcut = model.shortcuts.firstOrNull { it.id == editingId }
    if (adding || shortcut != null) key(shortcut?.id) {
        ShortcutEditor(shortcut, model.pane(model.active).directory, model.locations(), model.showHidden,
            close = { adding = false; editingId = null },
            save = { title, path ->
                model.saveShortcut(shortcut?.id, title, path)
                adding = false
                editingId = null
            })
    }
}

@Composable
private fun SettingsPage(
    title: String,
    back: () -> Unit,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = back)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 10.dp)) {
            Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = back)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                action()
            }
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun SettingsToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = change)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun SettingsLink(label: String, open: () -> Unit, detail: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button, onClick = open)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        detail()
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShortcutEditor(
    shortcut: Shortcut?,
    currentDirectory: Path,
    locations: List<Location>,
    showHidden: Boolean,
    close: () -> Unit,
    save: (String, Path) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(shortcut?.title.orEmpty()) }
    var path by rememberSaveable { mutableStateOf((shortcut?.path ?: currentDirectory).toString()) }
    var browsing by rememberSaveable { mutableStateOf(false) }
    val normalized = remember(path) {
        runCatching { Paths.get(path.trim()).takeIf { it.isAbsolute }?.normalize() }.getOrNull()
    }
    if (browsing) {
        ShortcutFolderPicker(normalized ?: currentDirectory, locations, showHidden, close = { browsing = false }) {
            path = it.toString()
            if (title.isBlank()) title = locations.firstOrNull { location -> location.path == it }?.label
                ?: it.fileName?.toString() ?: "/"
            browsing = false
        }
    } else AlertDialog(
        onDismissRequest = close,
        title = { Text(if (shortcut == null) "Add shortcut" else "Edit shortcut") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
                OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), label = { Text("Absolute path") }, singleLine = true,
                    isError = path.isNotBlank() && normalized == null)
                TextButton(onClick = { browsing = true }) { Text("Browse folders") }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank() && normalized != null,
                onClick = { normalized?.let { save(title, it) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

private data class FolderListing(val path: Path, val folders: List<Path>, val error: String? = null)

@Composable
private fun ShortcutFolderPicker(
    initial: Path,
    locations: List<Location>,
    showHidden: Boolean,
    close: () -> Unit,
    choose: (Path) -> Unit,
) {
    var pathString by rememberSaveable { mutableStateOf(initial.toString()) }
    val path = remember(pathString) { Paths.get(pathString) }
    val listing by produceState<FolderListing?>(null, path, showHidden) {
        value = withContext(Dispatchers.IO) {
            try {
                val folders = Files.newDirectoryStream(path).use { children ->
                    buildList {
                        for (child in children) {
                            ensureActive()
                            if ((showHidden || !child.fileName.toString().startsWith('.')) &&
                                Files.isDirectory(child) && Files.isReadable(child) && Files.isExecutable(child)
                            ) add(child)
                        }
                    }
                }
                FolderListing(path, folders.sortedBy { it.fileName.toString().lowercase() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                FolderListing(path, emptyList(), error.readable())
            }
        }
    }
    val current = listing?.takeIf { it.path == path }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Choose folder") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Icons.Default.KeyboardArrowUp, "Parent folder") {
                        path.parent?.let { pathString = it.toString() }
                    }
                    Text(pathString, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    current?.error?.let { error ->
                        item { Text(error, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error) }
                    }
                    items(current?.folders.orEmpty(), key = { it.toString() }) { folder ->
                        SettingsLink(folder.fileName.toString(), open = { pathString = folder.toString() })
                    }
                    item { Spacer(Modifier.height(4.dp)); HorizontalDivider() }
                    items(locations, key = { it.path.toString() }) { location ->
                        SettingsLink(location.label, open = { pathString = location.path.toString() })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { choose(path) }, enabled = current != null && current.error == null) {
                Text("Use this folder")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}
