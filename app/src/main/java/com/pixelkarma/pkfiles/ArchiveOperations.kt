package com.pixelkarma.pkfiles

import java.io.BufferedInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal enum class ArchiveFormat(val label: String, val suffix: String) {
    Zip("ZIP", ".zip"),
    Gzip("GZIP", ".gz"),
}

internal class ArchiveOperations(private val files: FileOperations) {
    fun compress(sources: List<Path>, target: Path, format: ArchiveFormat) {
        require(sources.isNotEmpty()) { "Select files to compress." }
        val parent = target.parent.toRealPath()
        sources.forEach { source ->
            require(!parent.startsWith(source.toRealPath())) {
                "Choose an archive location outside ${source.fileName}."
            }
        }
        files.staged(target) { output ->
            when (format) {
                ArchiveFormat.Zip -> ZipOutputStream(Files.newOutputStream(output).buffered()).use { zip ->
                    sources.forEach { source ->
                        files.walk(source) { path, attrs ->
                            require(attrs.isDirectory || attrs.isRegularFile) {
                                "Unsupported archive entry ${path.fileName}."
                            }
                            val relative = source.parent.relativize(path).joinToString("/")
                            val name = relative + if (attrs.isDirectory) "/" else ""
                            zip.putNextEntry(ZipEntry(name).apply { time = attrs.lastModifiedTime().toMillis() })
                            if (attrs.isRegularFile) {
                                Files.newInputStream(path, NOFOLLOW_LINKS).use { files.copy(it, zip) }
                            }
                            zip.closeEntry()
                        }
                    }
                }
                ArchiveFormat.Gzip -> {
                    val source = sources.singleOrNull()
                    require(source != null && Files.isRegularFile(source, NOFOLLOW_LINKS)) {
                        "GZIP requires one regular file."
                    }
                    GZIPOutputStream(Files.newOutputStream(output).buffered()).use { gzip ->
                        Files.newInputStream(source, NOFOLLOW_LINKS).use { files.copy(it, gzip) }
                    }
                }
            }
        }
    }

    fun extract(source: Path, target: Path, format: ArchiveFormat) {
        require(Files.isRegularFile(source)) { "Choose a regular archive file." }
        files.staged(target) { temporary ->
            when (format) {
                ArchiveFormat.Zip -> unzip(source, temporary)
                ArchiveFormat.Gzip -> GZIPInputStream(Files.newInputStream(source).buffered()).use { gzip ->
                    Files.newOutputStream(temporary).use { files.copy(gzip, it) }
                }
            }
        }
    }

    private fun unzip(source: Path, destination: Path) {
        Files.createDirectory(destination)
        ZipFile(source.toFile()).use { zip ->
            val written = hashSetOf<Path>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                files.checkpoint()
                val entry = entries.nextElement()
                val components = entry.name.trimEnd('/').split('/')
                val target = components.fold(destination) { path, name -> path.child(name) }
                require(written.add(target)) { "Duplicate archive entry ${entry.name}." }
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    val crc = CRC32()
                    val size = zip.getInputStream(entry).use { input ->
                        CheckedOutputStream(Files.newOutputStream(target), crc).use { output ->
                            files.copy(input, output)
                        }
                    }
                    if (entry.crc != crc.value || entry.size != size) {
                        throw IOException("Checksum or size mismatch for ${entry.name}.")
                    }
                }
            }
        }
    }

    fun split(source: Path, target: Path, bytesPerPart: Long) {
        require(Files.isRegularFile(source, NOFOLLOW_LINKS)) { "Choose one regular file." }
        require(bytesPerPart > 0) { "Part size must be greater than zero." }
        val size = Files.size(source)
        val count = if (size == 0L) 0L else 1 + (size - 1) / bytesPerPart
        require(count <= 999_999) { "Choose a larger part size." }
        files.staged(target) { directory ->
            Files.createDirectory(directory)
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(BufferedInputStream(Files.newInputStream(source, NOFOLLOW_LINKS)), digest).use { input ->
                for (index in 1..count.toInt()) {
                    val expected = minOf(bytesPerPart, size - (index - 1L) * bytesPerPart)
                    Files.newOutputStream(directory.resolve(partName(index))).use { output ->
                        check(files.copy(input, output, expected) == expected) { "Source size changed during split." }
                    }
                }
                check(input.read() == -1) { "Source size changed during split." }
            }
            Files.write(
                directory.resolve("manifest.txt"),
                listOf("PkFiles parts v1", count.toString(), size.toString(), digest.digest().hex()),
            )
        }
    }

    fun join(directory: Path, target: Path) {
        val manifest = directory.resolve("manifest.txt")
        require(Files.isRegularFile(manifest, NOFOLLOW_LINKS)) { "Missing parts manifest." }
        val data = Files.newInputStream(manifest, NOFOLLOW_LINKS).use { it.readPrefix(256) }
        require(data.size in 1..255) { "Invalid parts manifest." }
        val lines = data.toString(Charsets.UTF_8).trimEnd('\n', '\r').lines()
        val count = lines.getOrNull(1)?.toIntOrNull()
        val size = lines.getOrNull(2)?.toLongOrNull()
        val checksum = lines.getOrNull(3)
        require(lines.size == 4 && lines[0] == "PkFiles parts v1" &&
            count != null && count in 0..999_999 && size != null && size >= 0 &&
            checksum != null && checksum.matches(Regex("[0-9a-f]{64}"))
        ) { "Invalid parts manifest." }
        files.staged(target) { output ->
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            DigestOutputStream(Files.newOutputStream(output).buffered(), digest).use { stream ->
                for (index in 1..count) {
                    files.checkpoint()
                    val part = directory.resolve(partName(index))
                    if (!Files.isRegularFile(part, NOFOLLOW_LINKS)) throw IOException("Missing ${part.fileName}.")
                    Files.newInputStream(part, NOFOLLOW_LINKS).use { written += files.copy(it, stream, (size - written).coerceAtMost(Long.MAX_VALUE - 1) + 1) }
                    if (written > size) throw IOException("Parts exceed the expected file size.")
                }
            }
            require(written == size && digest.digest().hex() == checksum) { "Part size or checksum mismatch." }
        }
    }

    private fun partName(index: Int) = "%06d.part".format(Locale.ROOT, index)
}
