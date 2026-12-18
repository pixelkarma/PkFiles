package com.pixelkarma.pkfiles

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileOperationsTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root.toPath()
    private val files = FileOperations()
    private val archives = ArchiveOperations(files)

    @Test fun recursiveCopyAndMoveKeepContentAndRefuseOverwrite() {
        val source = Files.createDirectory(root.resolve("project"))
        Files.write(source.resolve(".env"), "MODE=local".toByteArray())
        Files.createDirectory(source.resolve("empty"))
        val output = Files.createDirectory(root.resolve("output"))
        files.transfer(listOf(source), output, move = false) {}
        val copied = output.resolve("project")
        assertEquals("MODE=local", Files.readAllBytes(copied.resolve(".env")).decodeToString())
        assertTrue(Files.isDirectory(copied.resolve("empty")))
        assertThrows(FileAlreadyExistsException::class.java) {
            files.transfer(listOf(source), output, move = true) {}
        }
        assertTrue(source.present())
        val moved = Files.createDirectory(root.resolve("moved"))
        files.transfer(listOf(source), moved, move = true) {}
        assertFalse(source.present())
        assertEquals("MODE=local", Files.readAllBytes(moved.resolve("project/.env")).decodeToString())
    }

    @Test fun transferCannotRecursivelyCopyIntoItselfThroughAnAlias() {
        val source = Files.createDirectory(root.resolve("source"))
        val alias = root.resolve("alias")
        Files.createSymbolicLink(alias, source)
        assertThrows(IllegalArgumentException::class.java) {
            files.transfer(listOf(source), alias, move = false) {}
        }
        assertEquals(0, Files.list(source).use { it.count() })
    }

    @Test fun cancelledCopyLeavesNoTemporaryFilesOrPartialDestination() {
        val source = write("source.dat", ByteArray(140_000) { (it % 127).toByte() })
        val destination = Files.createDirectory(root.resolve("destination"))
        var checks = 0
        val cancelled = FileOperations { if (++checks == 6) throw CancellationException() }
        assertThrows(CancellationException::class.java) {
            cancelled.transfer(listOf(source), destination, move = false) {}
        }
        assertTrue(source.present())
        assertEquals(0, Files.list(destination).use { it.count() })
    }

    @Test fun deletingDirectoryDoesNotFollowLinks() {
        val outside = write("outside.txt", byteArrayOf(12))
        val directory = Files.createDirectory(root.resolve("directory"))
        Files.createSymbolicLink(directory.resolve("link"), outside)
        files.delete(listOf(directory)) {}
        assertFalse(directory.present())
        assertArrayEquals(byteArrayOf(12), Files.readAllBytes(outside))
    }

    @Test fun renameSupportsSwapsAndRejectsCollisionsBeforeChanges() {
        val first = write("first.txt", byteArrayOf(1))
        val second = write("second.txt", byteArrayOf(2))
        val occupied = write("keep.txt", byteArrayOf(3))
        assertThrows(FileAlreadyExistsException::class.java) {
            files.rename(linkedMapOf(first to second, second to occupied))
        }
        files.rename(linkedMapOf(first to second, second to first))
        assertArrayEquals(byteArrayOf(2), Files.readAllBytes(first))
        assertArrayEquals(byteArrayOf(1), Files.readAllBytes(second))
        assertArrayEquals(byteArrayOf(3), Files.readAllBytes(occupied))
    }

    @Test fun batchRenameProducesOrderedNumbersAndPreservesExtensions() {
        val entries = listOf(root.resolve("draft-03.txt"), root.resolve("draft-07.txt"), root.resolve("draft-09.src"))
        val options = RenameOptions(find = "draft-(\\d+)", replacement = "spec\$1", regex = true,
            prefix = "pk-", suffix = "-en", numbering = true, start = 8, digits = 3)
        val plan = renamePlan(entries, options, setOf(entries.last()))
        assertEquals(listOf("pk-spec03-en_008.txt", "pk-spec07-en_009.txt", "pk-spec09.src-en_010"),
            plan.values.map { it.fileName.toString() })
    }

    @Test fun zipAndGzipRoundTrip() {
        val source = Files.createDirectory(root.resolve("src"))
        val example = Files.write(source.resolve("example.kt"), "fun main() = Unit".toByteArray())
        Files.createDirectory(source.resolve("empty"))
        val zipped = root.resolve("source.zip")
        val extracted = root.resolve("source-extracted")
        archives.compress(listOf(source), zipped, ArchiveFormat.Zip)
        archives.extract(zipped, extracted, ArchiveFormat.Zip)
        assertEquals("fun main() = Unit", Files.readAllBytes(extracted.resolve("src/example.kt")).decodeToString())
        assertTrue(Files.isDirectory(extracted.resolve("src/empty")))
        val gzipped = root.resolve("example.kt.gz")
        val gunzipped = root.resolve("restored.kt")
        archives.compress(listOf(example), gzipped, ArchiveFormat.Gzip)
        archives.extract(gzipped, gunzipped, ArchiveFormat.Gzip)
        assertArrayEquals(Files.readAllBytes(example), Files.readAllBytes(gunzipped))
    }

    @Test fun zipExtractionRejectsTraversalAndCleansIncompleteOutputs() {
        val zip = root.resolve("escape.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { output ->
            listOf("valid.txt", "../escaped.txt").forEach {
                output.putNextEntry(ZipEntry(it))
                output.write(byteArrayOf(42))
                output.closeEntry()
            }
        }
        val extracted = root.resolve("extracted")
        assertThrows(IllegalArgumentException::class.java) { archives.extract(zip, extracted, ArchiveFormat.Zip) }
        assertFalse(extracted.present())
        assertFalse(root.resolve("escaped.txt").present())
        assertEquals(1, Files.list(root).use { it.count() })
    }

    @Test fun splitJoinVerifiesBytesAndRejectsCorruption() {
        val data = ByteArray(31_327) { (it % 173).toByte() }
        val input = write("data.bin", data)
        val parts = root.resolve("data.bin.parts")
        archives.split(input, parts, 4096)
        val result = root.resolve("joined.bin")
        assertEquals(4096, Files.size(parts.resolve("000001.part")))
        assertEquals(2655, Files.size(parts.resolve("000008.part")))
        archives.join(parts, result)
        assertArrayEquals(data, Files.readAllBytes(result))
        val modified = parts.resolve("000002.part")
        Files.write(modified, ByteArray(4096))
        val corrupt = root.resolve("corrupt.bin")
        assertThrows(IllegalArgumentException::class.java) { archives.join(parts, corrupt) }
        assertFalse(corrupt.present())
        assertEquals(3, Files.list(root).use { it.count() })
    }

    @Test fun splitJoinHandlesAnEmptyFile() {
        val empty = write("empty.txt", byteArrayOf())
        val parts = root.resolve("empty.parts")
        val result = root.resolve("restored.txt")
        archives.split(empty, parts, 1024)
        assertEquals(1, Files.list(parts).use { it.count() })
        archives.join(parts, result)
        assertEquals(0, Files.size(result))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", files.sha256(result))
    }

    private fun write(name: String, bytes: ByteArray): Path = Files.write(root.resolve(name), bytes)
}
