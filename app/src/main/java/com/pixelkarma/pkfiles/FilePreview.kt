package com.pixelkarma.pkfiles

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

internal sealed interface Preview {
    data class Picture(val image: Bitmap, val note: String? = null) : Preview
    data class TextFile(val text: String, val note: String? = null) : Preview
    data object TextTooLarge : Preview
}

internal const val MAX_TEXT_PREVIEW_BYTES = 32 * 1024

internal suspend fun loadPreview(entry: FileEntry): Preview? {
    if (!entry.regular || !entry.accessible) return null
    return withContext(Dispatchers.IO) {
        try {
            readPreview(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

private fun readPreview(entry: FileEntry): Preview? {
    val file = entry.path.toFile()
    val mime = mimeType(entry.name)
    if (!Files.isRegularFile(entry.path)) return null
    val size = Files.size(entry.path)
    val knownText = mime.startsWith("text/") || mime in setOf("application/json", "application/xml")
    if (size > MAX_TEXT_PREVIEW_BYTES && knownText) return Preview.TextTooLarge

    // Large files only need a signature check for formats with specialized previews.
    val limit = if (size > MAX_TEXT_PREVIEW_BYTES) 12 else MAX_TEXT_PREVIEW_BYTES + 1
    val data = Files.newInputStream(entry.path).use { input -> input.readPrefix(limit) }
    val header = data.take(12).map { it.toInt() and 0xff }
    val imageHeader = header.take(3) == listOf(255, 216, 255) ||
        header.take(4) == listOf(137, 80, 78, 71) || data.hasPrefix("GIF8") ||
        (data.hasPrefix("RIFF") && header.drop(8) == listOf(87, 69, 66, 80))
    if (mime.startsWith("image/") || imageHeader) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var factor = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / factor > 1600) factor *= 2
        val image = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = factor })
        if (image != null) return Preview.Picture(image)
    }
    if (mime.startsWith("video/")) return Preview.Picture(ThumbnailUtils.createVideoThumbnail(file, Size(960, 540), null))
    if (mime == "application/pdf" || data.hasPrefix("%PDF-")) {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        renderer.use { pdf ->
            if (pdf.pageCount > 0) pdf.openPage(0).use { page ->
                val scale = 1200f / maxOf(page.width, page.height)
                val image = createBitmap(maxOf(1, (page.width * scale).toInt()),
                    maxOf(1, (page.height * scale).toInt()))
                image.eraseColor(android.graphics.Color.WHITE)
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return Preview.Picture(image, "Page 1 of ${pdf.pageCount}")
            }
        }
    }

    if (entry.extension == "zip" || header.take(4) in listOf(listOf(80, 75, 3, 4), listOf(80, 75, 5, 6))) {
        ZipFile(file).use { zip ->
            val listing = zip.entries().asSequence().take(80).joinToString("\n") { item ->
                val name = item.name.take(240)
                if (item.isDirectory) name else "${formatBytes(item.size)}  $name"
            }
            return Preview.TextFile(listing, if (zip.size() > 80) "Showing 80 of ${zip.size()} entries." else null)
        }
    }
    if (size > MAX_TEXT_PREVIEW_BYTES || data.size > MAX_TEXT_PREVIEW_BYTES) {
        return if (knownText) Preview.TextTooLarge else null
    }
    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(data)).toString().removePrefix("\uFEFF")
    if (text.none { it.isISOControl() && it !in "\n\r\t\u000C" }) {
        return Preview.TextFile(text)
    }
    return null
}

private fun ByteArray.hasPrefix(prefix: String): Boolean =
    size >= prefix.length && prefix.indices.all { this[it] == prefix[it].code.toByte() }

internal fun launchExternal(context: Context, path: Path, share: Boolean) {
    val uri = OpenFileProvider.uriFor(context, path)
    val name = path.fileName.toString()
    val mime = mimeType(name)
    val intent = if (share) {
        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
    } else {
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    }
    intent.clipData = ClipData.newUri(context.contentResolver, name, uri)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, if (share) "Share $name" else "Open $name"))
}
