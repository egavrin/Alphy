package com.alpha.assistant.memory

import android.content.Context
import com.alpha.assistant.R
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale

internal data class MemoryDocument(val name: String, val mime: String, val text: String, val summary: String)

internal enum class MemoryDocumentError {
    UNSUPPORTED,
    UNREADABLE,
    TOO_LARGE,
    NO_TEXT,
    PROTECTED_PDF,
    TIMED_OUT,
}

internal class MemoryDocumentException(val reason: MemoryDocumentError) : IOException(reason.name)

private const val PDF = "application/pdf"
private const val MARKDOWN = "text/markdown"
private const val PLAIN_TEXT = "text/plain"
internal const val MAX_DOCUMENT_CHARS = 64_000
private const val MAX_TEXT_BYTES = MAX_DOCUMENT_CHARS * 4 + 3
private const val MAX_PDF_BYTES = 8 * 1024 * 1024
private const val IMPORT_TIMEOUT_MS = 10_000L

internal suspend fun readMemoryDocument(context: Context, uri: Uri): MemoryDocument =
    withContext(Dispatchers.IO) {
        withTimeoutOrNull(IMPORT_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    continuation.resumeWith(Result.success(readDocument(context, uri, signal) {
                        continuation.context.ensureActive()
                    }))
                } catch (failure: Exception) {
                    continuation.resumeWith(Result.failure(failure))
                }
            }
        } ?: reject(MemoryDocumentError.TIMED_OUT)
    }

private fun readDocument(
    context: Context,
    uri: Uri,
    signal: CancellationSignal,
    checkActive: () -> Unit,
): MemoryDocument {
    if (uri.scheme != "content") reject(MemoryDocumentError.UNSUPPORTED)
    val resolver = context.contentResolver
    try {
        val reportedName = resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            signal,
        )?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
        checkActive()
        val reportedMime = resolver.getType(uri)?.take(100)?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        val mime = documentMime(reportedMime, reportedName?.takeLast(10) ?: uri.lastPathSegment?.takeLast(10))
        val name = reportedName.orEmpty().take(160)
            .dropLastWhile(Char::isHighSurrogate)
            .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .trim()
            .ifEmpty { "Document" }

        checkActive()
        val asset = resolver.openAssetFileDescriptor(uri, "r", signal) ?: reject(MemoryDocumentError.UNREADABLE)
        asset.use {
            checkActive()
            return if (mime == PDF) {
                val pages = readPdf(context.applicationContext, asset, checkActive)
                val text = pages.filterNot(String::isBlank).joinToString("\n\n")
                MemoryDocument(name, mime, text, summarize(pages.asSequence().mapIndexed { index, page ->
                    context.getString(R.string.res_excerpt_page, index + 1) to page
                }))
            } else {
                val text = readText(asset, checkActive)
                MemoryDocument(name, mime, text, summarize(text.lineSequence().mapIndexed { index, line ->
                    context.getString(R.string.res_excerpt_line, index + 1) to line
                }))
            }
        }
    } catch (failure: MemoryDocumentException) {
        throw failure
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: IOException) {
        reject(MemoryDocumentError.UNREADABLE)
    } catch (_: ErrnoException) {
        reject(MemoryDocumentError.UNREADABLE)
    } catch (_: RuntimeException) {
        checkActive()
        reject(MemoryDocumentError.UNREADABLE)
    }
}

private fun documentMime(mime: String?, name: String?): String {
    val extension = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
    return when (mime) {
        PDF -> PDF
        MARKDOWN, "text/x-markdown" -> MARKDOWN
        PLAIN_TEXT -> if (extension == "md" || extension == "markdown") MARKDOWN else PLAIN_TEXT
        null, "application/octet-stream" -> when (extension) {
            "pdf" -> PDF
            "md", "markdown" -> MARKDOWN
            "txt" -> PLAIN_TEXT
            else -> reject(MemoryDocumentError.UNSUPPORTED)
        }
        else -> reject(MemoryDocumentError.UNSUPPORTED)
    }
}

private fun readText(asset: AssetFileDescriptor, checkActive: () -> Unit): String {
    val bytes = ByteArrayOutputStream()
    copyDocument(asset, MAX_TEXT_BYTES, checkActive) { buffer, count -> bytes.write(buffer, 0, count) }
    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray()))
        .toString().removePrefix("\uFEFF")
    if (text.length > MAX_DOCUMENT_CHARS) reject(MemoryDocumentError.TOO_LARGE)
    if (text.any { it.isISOControl() && it !in "\r\n\t" }) reject(MemoryDocumentError.UNREADABLE)
    return text
}

private fun readPdf(context: Context, asset: AssetFileDescriptor, checkActive: () -> Unit): List<String> {
    val file = Os.memfd_create("memory-document", OsConstants.MFD_CLOEXEC)
    try {
        copyDocument(asset, MAX_PDF_BYTES, checkActive) { buffer, count ->
            var offset = 0
            while (offset < count) {
                offset += Os.write(file, buffer, offset, count - offset)
            }
        }
        Os.lseek(file, 0, OsConstants.SEEK_SET)
        checkActive()
        return ParcelFileDescriptor.dup(file).use { descriptor ->
            extractPdfPages(context, descriptor, checkActive)
        }
    } finally {
        Os.close(file)
    }
}

private fun copyDocument(
    asset: AssetFileDescriptor,
    limit: Int,
    checkActive: () -> Unit,
    write: (ByteArray, Int) -> Unit,
) {
    val length = asset.declaredLength
    if (length > limit) reject(MemoryDocumentError.TOO_LARGE)
    val descriptor = asset.fileDescriptor
    if (asset.startOffset != 0L) Os.lseek(descriptor, asset.startOffset, OsConstants.SEEK_SET)
    val poll = arrayOf(StructPollfd().apply {
        fd = descriptor
        events = OsConstants.POLLIN.toShort()
    })
    val buffer = ByteArray(8192)
    val readLimit = if (length < 0) limit + 1 else length.toInt()
    var total = 0
    while (total < readLimit) {
        checkActive()
        if (Os.poll(poll, 100) == 0) continue
        val count = Os.read(descriptor, buffer, 0, minOf(buffer.size, readLimit - total))
        if (count == 0) {
            asset.parcelFileDescriptor.checkError()
            if (length >= 0) reject(MemoryDocumentError.UNREADABLE)
            break
        }
        total += count
        if (total > limit) reject(MemoryDocumentError.TOO_LARGE)
        write(buffer, count)
    }
}

private val EXCERPT_SPACES = Regex("\\s+")

private fun summarize(sections: Sequence<Pair<String, String>>): String {
    val excerpts = sections.flatMap { (location, content) ->
        content.lineSequence().map { it.trim() }
            .filter { it.any(Char::isLetterOrDigit) }
            .map { location to it }
    }.toList()
    if (excerpts.isEmpty()) reject(MemoryDocumentError.NO_TEXT)
    val substantial = excerpts.filter { (_, excerpt) -> excerpt.length >= 24 }.ifEmpty { excerpts }
    val indices = listOf(0, substantial.size / 2, substantial.lastIndex).distinct()
    return indices.joinToString("\n") { index ->
        val (location, excerpt) = substantial[index]
        val normalized = excerpt.replace(EXCERPT_SPACES, " ")
        val shortened = if (normalized.length > 180) {
            val end = if (normalized[179].isHighSurrogate()) 179 else 180
            normalized.take(end).trimEnd() + "…"
        } else {
            normalized
        }
        "$location $shortened"
    }
}

private fun reject(reason: MemoryDocumentError): Nothing = throw MemoryDocumentException(reason)
