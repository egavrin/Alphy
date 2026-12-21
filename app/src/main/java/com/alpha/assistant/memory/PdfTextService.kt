package com.alpha.assistant.memory

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.pdf.PdfRenderer
import android.os.*
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val MAX_PDF_PAGES = 32
private const val PAGES = "pages"

/** Each import gets a fresh isolated process with only the in-memory file descriptor. */
internal class PdfTextService : Service() {
    private val worker = HandlerThread("PdfText")

    override fun onBind(intent: Intent): IBinder {
        check(Process.isIsolated())
        worker.start()
        return Messenger(Handler(worker.looper) { request ->
            val response = Message.obtain()
            try {
                val pages = (request.obj as ParcelFileDescriptor).use(::extract)
                response.data.putStringArrayList(PAGES, pages)
            } catch (error: MemoryDocumentException) {
                response.arg1 = error.reason.ordinal + 1
            } catch (_: SecurityException) {
                response.arg1 = MemoryDocumentError.PROTECTED_PDF.ordinal + 1
            } catch (_: Exception) {
                response.arg1 = MemoryDocumentError.UNREADABLE.ordinal + 1
            }
            try {
                request.replyTo.send(response)
            } catch (_: RemoteException) {
                // The caller has gone away.
            }
            true
        }).binder
    }

    override fun onDestroy() {
        worker.quit()
        super.onDestroy()
    }

    private fun extract(file: ParcelFileDescriptor): ArrayList<String> = PdfRenderer(file).use { renderer ->
        val count = renderer.pageCount
        if (count > MAX_PDF_PAGES) throw MemoryDocumentException(MemoryDocumentError.TOO_LARGE)
        var used = 0
        ArrayList<String>(count).apply {
            repeat(count) { index ->
                renderer.openPage(index).use { page ->
                    val separator = if (used == 0) 0 else 2
                    val text = buildString {
                        for (content in page.textContents) {
                            if (isNotEmpty()) append('\n')
                            if (content.text.length > MAX_DOCUMENT_CHARS - used - separator - length) {
                                throw MemoryDocumentException(MemoryDocumentError.TOO_LARGE)
                            }
                            append(content.text)
                        }
                    }.trim()
                    if (text.isNotEmpty()) used += separator + text.length
                    add(text)
                }
            }
        }
    }
}

/** Runs on the import IO dispatcher. Never send a URI, credential, or access to the Memory database. */
internal fun extractPdfPages(context: Context, file: ParcelFileDescriptor, checkActive: () -> Unit): List<String> {
    val result = CompletableFuture<Result<List<String>>>()
    fun fail(reason: MemoryDocumentError = MemoryDocumentError.UNREADABLE) {
        result.complete(Result.failure(MemoryDocumentException(reason)))
    }
    val receiver = Messenger(Handler(Looper.getMainLooper()) { reply ->
        try {
            val pages = reply.data.getStringArrayList(PAGES)
            when {
                reply.arg1 != 0 -> fail(MemoryDocumentError.entries.getOrNull(reply.arg1 - 1) ?: MemoryDocumentError.UNREADABLE)
                pages == null || pages.size > MAX_PDF_PAGES || pages.sumOf { it.length } > MAX_DOCUMENT_CHARS -> fail()
                else -> result.complete(Result.success(pages))
            }
        } catch (_: RuntimeException) {
            fail()
        }
        true
    })
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (result.isDone) return
            try {
                Messenger(binder).send(Message.obtain().apply { obj = file; replyTo = receiver })
            } catch (_: RemoteException) {
                fail()
            } catch (_: RuntimeException) {
                fail()
            }
        }
        override fun onServiceDisconnected(name: ComponentName) = fail()
        override fun onBindingDied(name: ComponentName) = fail()
        override fun onNullBinding(name: ComponentName) = fail()
    }
    val instance = UUID.randomUUID().toString().replace("-", "")
    val bound = context.bindIsolatedService(Intent(context, PdfTextService::class.java),
        Context.BIND_AUTO_CREATE, instance, context.mainExecutor, connection)
    try {
        if (!bound) throw MemoryDocumentException(MemoryDocumentError.UNREADABLE)
        while (true) {
            checkActive()
            try {
                return result.get(100, TimeUnit.MILLISECONDS).getOrThrow()
            } catch (_: TimeoutException) {
                // Check the outer import deadline or user cancellation while the parser is busy.
            }
        }
    } finally {
        result.cancel(false)
        context.unbindService(connection)
    }
}
