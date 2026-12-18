package com.pixelkarma.pkfiles

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID

internal fun mimeType(name: String): String {
    if (name.startsWith('.') && name.count { it == '.' } == 1) return "application/octet-stream"
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
        ?: "application/octet-stream"
}

/** Exposes read-only, individually granted URIs for files explicitly opened or shared from the browser. */
class OpenFileProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only URI.")
        val file = lookup(uri)
        if (file.path.toRealPath() != file.path || !Files.isRegularFile(file.path)) {
            throw FileNotFoundException("File is unavailable.")
        }
        return ParcelFileDescriptor.open(file.path.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = mimeType(lookup(uri).name)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = lookup(uri)
        val columns = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns.toTypedArray(), 1).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> runCatching { Files.size(file.path) }.getOrNull()
                    else -> null
                }
            })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
        throw UnsupportedOperationException()

    private fun lookup(uri: Uri): SharedFile = synchronized(grants) {
        val token = uri.pathSegments.firstOrNull()
        grants[token] ?: throw FileNotFoundException("File grant expired. Open it again from Files.")
    }

    private data class SharedFile(val path: Path, val name: String)

    companion object {
        private val grants = linkedMapOf<String, SharedFile>()

        internal fun uriFor(context: Context, path: Path): Uri {
            val real = path.toRealPath()
            val name = path.fileName.toString()
            require(Files.isRegularFile(real)) { "Choose a regular file." }
            val token = UUID.randomUUID().toString()
            synchronized(grants) {
                if (grants.size >= 256) grants.remove(grants.keys.first())
                grants[token] = SharedFile(real, name)
            }
            return Uri.Builder().scheme("content").authority("${context.packageName}.files")
                .appendPath(token).appendPath(name).build()
        }
    }
}
