package com.pixelkarma.pkfiles

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale

internal fun Path.present() = Files.exists(this, NOFOLLOW_LINKS)

internal fun Path.child(name: String): Path {
    require(name.isNotBlank() && name !in listOf(".", "..") && name.none { it in "/\\\u0000" }) {
        "Enter a valid file name."
    }
    return resolve(name)
}

internal data class RenameOptions(
    val find: String = "",
    val replacement: String = "",
    val regex: Boolean = false,
    val caseSensitive: Boolean = true,
    val prefix: String = "",
    val suffix: String = "",
    val numbering: Boolean = false,
    val start: Int = 1,
    val digits: Int = 2,
    val keepExtension: Boolean = true,
)

internal fun renamePlan(paths: List<Path>, options: RenameOptions, directories: Set<Path>): Map<Path, Path> {
    require(options.start >= 0 && options.digits in 1..9) { "Enter a valid sequence start and width." }
    val pattern = options.find.takeIf { it.isNotEmpty() }?.let {
        Regex(
            if (options.regex) it else Regex.escape(it),
            if (options.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE),
        )
    }
    val plan = paths.mapIndexed { index, path ->
        val original = path.fileName.toString()
        val dot = original.lastIndexOf('.')
        val keepExtension = options.keepExtension && dot > 0 && path !in directories
        val stem = if (keepExtension) original.substring(0, dot) else original
        val extension = if (keepExtension) original.substring(dot) else ""
        val replaced = when {
            pattern == null -> stem
            options.regex -> pattern.replace(stem, options.replacement)
            else -> pattern.replace(stem) { options.replacement }
        }
        val number = if (options.numbering) {
            "_${(options.start.toLong() + index).toString().padStart(options.digits, '0')}"
        } else ""
        path to path.parent.child(options.prefix + replaced + options.suffix + number + extension)
    }.toMap()
    return plan
}

internal class FileOperations(private val checkActive: () -> Unit = {}) {
    fun create(folder: Path, name: String, directory: Boolean) {
        val target = folder.child(name)
        if (directory) Files.createDirectory(target) else Files.createFile(target)
    }

    fun transfer(sources: List<Path>, directory: Path, move: Boolean, progress: (String) -> Unit) {
        val destination = directory.toRealPath()
        val targets = sources.associateWith { destination.child(it.fileName.toString()) }
        targets.forEach { (source, target) ->
            require(!destination.startsWith(source.toRealPath())) {
                "Choose a destination outside ${source.fileName}."
            }
            require(!Files.isSymbolicLink(source)) { "Symbolic links cannot be transferred." }
            requireVacant(target)
        }
        targets.forEach { (source, target) ->
            checkActive()
            progress(source.fileName.toString())
            val sameVolume = move && runCatching {
                Files.getFileStore(source) == Files.getFileStore(destination)
            }.getOrDefault(false)
            if (sameVolume) {
                Files.move(source, target)
                return@forEach
            }
            staged(target) { temporary ->
                walk(source) { path, attrs ->
                    val relative = source.relativize(path).toString()
                    val output = temporary.resolve(relative)
                    when {
                        attrs.isDirectory -> Files.createDirectory(output)
                        attrs.isRegularFile -> {
                            Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
                                Files.newOutputStream(output).use { copy(input, it) }
                            }
                            Files.setLastModifiedTime(output, attrs.lastModifiedTime())
                        }
                        else -> throw IOException("Unsupported file type at ${path.fileName}.")
                    }
                }
            }
            if (move) {
                try {
                    // The complete destination already exists. Finish this item before cancelling.
                    FileOperations().remove(source)
                } catch (error: IOException) {
                    throw IOException("Copied ${source.fileName}, but could not fully remove the source.", error)
                }
            }
        }
    }

    fun delete(paths: List<Path>, progress: (String) -> Unit) {
        paths.forEach {
            checkActive()
            progress(it.fileName.toString())
            FileOperations().remove(it)
        }
    }

    fun rename(plan: Map<Path, Path>) {
        val changes = plan.filter { (source, target) -> source != target }
        if (changes.isEmpty()) return
        val parent = changes.keys.first().parent
        require(changes.all { (source, target) -> source.parent == parent && target.parent == parent }) {
            "All files must be in the same folder."
        }
        require(plan.values.toSet().size == plan.size) { "Two or more items would have the same name." }
        val occupied = Files.newDirectoryStream(parent).use { it.toSet() }
        changes.forEach { (source, target) ->
            if (target !in changes.keys && target.present()) {
                val caseOnly = target !in occupied &&
                    source.fileName.toString().equals(target.fileName.toString(), ignoreCase = true) &&
                    !Files.isSymbolicLink(source) && Files.isSameFile(source, target)
                if (!caseOnly) throw FileAlreadyExistsException(target.fileName.toString())
            }
        }

        checkActive()
        val staging = Files.createTempDirectory(parent, ".files-rename-")
        val temporary = linkedMapOf<Path, Path>()
        val committed = linkedMapOf<Path, Path>()
        try {
            changes.keys.forEachIndexed { index, source ->
                temporary[source] = Files.move(source, staging.resolve(index.toString()))
            }
            changes.forEach { (source, target) ->
                committed[source] = Files.move(temporary.getValue(source), target)
            }
        } catch (failure: Exception) {
            val recoveryErrors = mutableListOf<Throwable>()
            committed.entries.toList().asReversed().forEach { (source, target) ->
                runCatching { Files.move(target, temporary.getValue(source)) }
                    .exceptionOrNull()?.let(recoveryErrors::add)
            }
            temporary.forEach { (source, file) ->
                if (file.present()) {
                    runCatching { Files.move(file, source) }.exceptionOrNull()?.let(recoveryErrors::add)
                }
            }
            if (recoveryErrors.isNotEmpty()) {
                throw IOException("Rename could not be rolled back completely. Check $staging.", failure).apply {
                    recoveryErrors.forEach(::addSuppressed)
                }
            }
            throw failure
        } finally {
            runCatching { Files.delete(staging) }
        }
    }

    fun sha256(path: Path): String {
        require(Files.isRegularFile(path)) { "Choose a regular file." }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex()
    }

    internal fun remove(path: Path) {
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                exc?.let { throw it }
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    internal fun walk(path: Path, visit: (Path, BasicFileAttributes) -> Unit) {
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkActive()
                visit(dir, attrs)
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkActive()
                visit(file, attrs)
                return FileVisitResult.CONTINUE
            }
        })
    }

    internal fun staged(target: Path, write: (Path) -> Unit) {
        requireVacant(target)
        val staging = Files.createTempDirectory(target.parent, ".files-work-")
        try {
            val temporary = staging.resolve("output")
            write(temporary)
            checkActive()
            Files.move(temporary, target)
        } catch (failure: Exception) {
            runCatching { remove(staging) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        Files.delete(staging)
    }

    internal fun checkpoint() = checkActive()

    internal fun copy(input: InputStream, output: OutputStream, limit: Long = Long.MAX_VALUE): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (total < limit) {
            checkActive()
            val size = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
            if (size < 0) break
            output.write(buffer, 0, size)
            total += size
        }
        return total
    }
}

private fun requireVacant(path: Path) {
    if (path.present()) throw FileAlreadyExistsException(path.fileName.toString())
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }

internal fun InputStream.readPrefix(limit: Int): ByteArray = ByteArrayOutputStream(limit).use { output ->
    FileOperations().copy(this, output, limit.toLong())
    output.toByteArray()
}
