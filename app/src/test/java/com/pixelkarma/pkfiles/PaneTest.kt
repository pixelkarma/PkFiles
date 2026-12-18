package com.pixelkarma.pkfiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Path
import java.nio.file.Paths

class PaneTest {
    @Test fun tappingRowsTogglesExactlyOneFullPathAtATime() {
        val folder = Paths.get("/storage/emulated/0/Download")
        val first = folder.resolve("first.txt")
        val second = folder.resolve("second.txt")
        val pane = Pane(directory = folder)

        val firstSelected = pane.togglingSelection(first)
        assertEquals(setOf(first), firstSelected.selected)
        val bothSelected = firstSelected.togglingSelection(second)
        assertEquals(setOf(first, second), bothSelected.selected)
        val secondSelected = bothSelected.togglingSelection(first)
        assertEquals(setOf(second), secondSelected.selected)
        assertEquals(emptySet<Path>(), secondSelected.togglingSelection(second).selected)
        assertEquals(setOf(first), firstSelected.selected)
    }

    @Test fun navigatingKeepsWholeAbsolutePathsInHistory() {
        val folder = Paths.get("/storage/emulated/0/Download")
        val project = folder.resolve("project")
        val nested = project.resolve("reports")

        val pane = Pane(directory = folder).navigatingTo(project).navigatingTo(nested)
        assertEquals(nested, pane.directory)
        assertEquals(listOf(folder, project), pane.history)
    }

    @Test fun folderTotalIncludesDirectFilesRegardlessOfFilter() {
        val folder = Paths.get("/storage/fixtures")
        val pane = Pane(
            directory = folder,
            query = "report",
            entries = listOf(
                FileEntry(folder.resolve("report.txt"), false, true, false, 18, 0, true),
                FileEntry(folder.resolve(".settings"), false, true, false, 12, 0, true),
                FileEntry(folder.resolve("subfolder"), true, false, false, 2048, 0, true),
                FileEntry(folder.resolve("alias"), false, true, true, 10, 0, true),
            ),
        )

        assertEquals(listOf("report.txt"), pane.visible(showHidden = false).map { it.name })
        assertEquals(30L, pane.fileBytes)
    }

    @Test fun folderTotalDistinguishesUnknownSizeFromAZeroByteFile() {
        val folder = Paths.get("/storage/fixtures")
        val subfolder = FileEntry(folder.resolve("child"), true, false, false, 2048, 0, true)
        val emptyFile = FileEntry(folder.resolve("empty"), false, true, false, 0, 0, true)

        assertNull(Pane(directory = folder, entries = listOf(subfolder)).fileBytes)
        assertEquals(0L, Pane(directory = folder, entries = listOf(subfolder, emptyFile)).fileBytes)
    }

    @Test fun selectedBytesCountOnlySelectedDirectFiles() {
        val folder = Paths.get("/storage/fixtures")
        val first = FileEntry(folder.resolve("first.txt"), false, true, false, 18, 0, true)
        val second = FileEntry(folder.resolve(".settings"), false, true, false, 12, 0, true)
        val subfolder = FileEntry(folder.resolve("child"), true, false, false, 2048, 0, true)
        val link = FileEntry(folder.resolve("alias"), false, true, true, 5, 0, true)
        val pane = Pane(directory = folder, entries = listOf(first, second, subfolder, link),
            selected = setOf(first.path, subfolder.path, link.path))

        assertEquals(18L, pane.selectedFileBytes)
        assertEquals(30L, pane.fileBytes)
        assertEquals(0L, pane.togglingSelection(first.path).selectedFileBytes)
    }
}
