package com.pixelkarma.pkfiles

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Paths

class PaneTest {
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
}
