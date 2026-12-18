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
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
}

internal data class ReadyPreview(val entry: FileEntry, val content: Preview)

internal suspend fun loadPreview(entry: FileEntry): ReadyPreview? {
    if (!entry.regular || !entry.accessible) return null
    return withContext(Dispatchers.IO) {
        try {
            readPreview(entry)?.let { ReadyPreview(entry, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
internal fun PreviewDialog(preview: ReadyPreview, close: () -> Unit, open: () -> Unit, share: () -> Unit) {
    val entry = preview.entry
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(16.dp).sizeIn(maxWidth = 560.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 4.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text("${formatBytes(entry.size)}  ·  ${mimeType(entry.name)}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    when (val content = preview.content) {
                        is Preview.Picture -> {
                            Image(content.image.asImageBitmap(), entry.name,
                                Modifier.fillMaxWidth().heightIn(max = 260.dp), contentScale = ContentScale.Fit)
                            content.note?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                        }
                        is Preview.TextFile -> {
                            Text(content.text.ifEmpty { "Empty file" },
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                softWrap = false)
                            content.note?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close) { Text("Close") }
                    TextButton(onClick = share) { Text("Share") }
                    TextButton(onClick = open) { Text("Open with") }
                }
            }
        }
    }
}

private fun readPreview(entry: FileEntry): Preview? {
    val file = entry.path.toFile()
    val mime = mimeType(entry.name)
    val data = Files.newInputStream(entry.path).use { input -> input.readPrefix(32_768 + 1) }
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
    val truncated = data.size > 32_768
    val length = minOf(data.size, 32_768)
    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    val chars = java.nio.CharBuffer.allocate(length)
    val result = decoder.decode(ByteBuffer.wrap(data, 0, length), chars, !truncated)
    chars.flip()
    val text = chars.toString().removePrefix("\uFEFF")
    if (!result.isError && text.none { it.isISOControl() && it !in "\n\r\t\u000C" }) {
        return Preview.TextFile(text, if (truncated) "Showing the first 32 KiB." else null)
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
