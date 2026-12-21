package com.alpha.assistant.memory

import com.alpha.assistant.R
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemoryDocumentWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun readsUtf8MarkdownFromAContentUri() = runBlocking {
        val content = "# Workshop notes\n\nЗавтра встреча в библиотеке.\nBring the revised plans."
        withDocument("notes.md", { writeText(content) }) { uri ->
            val document = readMemoryDocument(context, uri)
            assertTrue(document.name.endsWith("notes.md"))
            assertEquals("text/markdown", document.mime)
            assertEquals(content, document.text)
            assertTrue(document.summary.contains("Завтра встреча в библиотеке."))
            assertTrue(document.summary.contains(context.getString(R.string.res_excerpt_line, 3)))
        }
    }

    @Test
    fun readsTheSameSelectableTextOnEveryDevice() = runBlocking {
        withDocument("Workshop.pdf", {
            InstrumentationRegistry.getInstrumentation().context.assets.open("memory/Workshop.pdf").use { input ->
                outputStream().use { input.copyTo(it) }
            }
        }) { uri ->
            val file = readMemoryDocument(context, uri)
            assertTrue(file.text.contains("The workshop opens at ten."))
            assertTrue(file.text.contains("The second session starts after lunch."))
            assertTrue(file.summary.contains(context.getString(R.string.res_excerpt_page, 1)))
            assertTrue(file.summary.contains(context.getString(R.string.res_excerpt_page, 2)))
        }
    }

    @Test
    fun extractsPdfTextAndIdentifiesTheSourcePages() = runBlocking {
        withDocument("notes.pdf", {
            writePdf(listOf("The workshop opens at ten.", "The second session starts after lunch."))
            val evidence = File(context.getExternalFilesDir(null), "resonance").apply { mkdirs() }
            copyTo(File(evidence, "android-workshop.pdf"), overwrite = true)
        }) { uri ->
            val document = readMemoryDocument(context, uri)
            assertEquals("application/pdf", document.mime)
            assertTrue(document.text.contains("The workshop opens at ten."))
            assertTrue(document.text.contains("The second session starts after lunch."))
            assertTrue(document.summary.contains(context.getString(R.string.res_excerpt_page, 1) + " The workshop opens at ten."))
            assertTrue(document.summary.contains(context.getString(R.string.res_excerpt_page, 2) + " The second session starts after lunch."))
        }
    }

    @Test
    fun rejectsOverlongAndMalformedPdfsThenReadsTheNextDocument() = runBlocking {
        rejects("pages.pdf", MemoryDocumentError.TOO_LARGE) { writePdf(List(33) { "Page $it" }) }
        rejects("broken.pdf", MemoryDocumentError.UNREADABLE) { writeText("%PDF-1.6\n%%EOF") }
        withDocument("after.pdf", { writePdf(listOf("New reservation is at noon.")) }) { uri ->
            val summary = readMemoryDocument(context, uri).summary
            assertEquals(context.getString(R.string.res_excerpt_page, 1) + " New reservation is at noon.", summary)
        }
    }

    @Test
    fun rejectsOversizeTextWithNoPartialResult() = runBlocking {
        withDocument("limit.txt", { writeText("a".repeat(64_000)) }) { uri ->
            val document = readMemoryDocument(context, uri)
            assertEquals(64_000, document.text.length)
            assertTrue(document.summary.length <= 640)
            assertFalse(document.summary.contains(document.text))
        }
        rejects("large.txt", MemoryDocumentError.TOO_LARGE) { writeText("я".repeat(64_001)) }
    }

    @Test
    fun rejectsSourcesWithNoUsableText() = runBlocking {
        rejects("blank.txt", MemoryDocumentError.NO_TEXT) { writeText(" \n\t") }
        rejects("invalid.txt", MemoryDocumentError.UNREADABLE) { writeBytes(byteArrayOf(0xc3.toByte(), 0x28)) }
        rejects("image.pdf", MemoryDocumentError.NO_TEXT) { writePdf(listOf(null)) }
        rejects("invalid.pdf", MemoryDocumentError.UNREADABLE) { writeText("%PDF-1.7\ninvalid") }
        rejects("unknown.bin", MemoryDocumentError.UNSUPPORTED) { writeText("Unsupported file") }
    }

    private suspend fun rejects(
        name: String,
        expected: MemoryDocumentError,
        write: File.() -> Unit,
    ) = withDocument(name, write) { uri ->
        val failure = runCatching { readMemoryDocument(context, uri) }.exceptionOrNull()
        assertTrue("Unexpected failure type: ${failure?.javaClass?.simpleName}", failure is MemoryDocumentException)
        assertEquals(expected, (failure as MemoryDocumentException).reason)
    }

    private suspend fun withDocument(name: String, write: File.() -> Unit, check: suspend (Uri) -> Unit) {
        val directory = File(context.filesDir, "shared-images").apply { mkdirs() }
        val file = File.createTempFile("memory-document-", "-$name", directory)
        try {
            file.write()
            check(FileProvider.getUriForFile(context, "${context.packageName}.chat-camera", file))
        } finally {
            file.delete()
        }
    }

    private fun File.writePdf(pages: List<String?>) {
        val document = PdfDocument()
        try {
            val paint = Paint().apply {
                // Some OEM defaults turn "Th" into an unmapped Type 3 glyph. Use the same font on every device.
                typeface = context.resources.getFont(R.font.inter)
                fontFeatureSettings = "'liga' 0, 'dlig' 0"
                color = Color.BLACK
                textSize = 14f
            }
            for ((index, text) in pages.withIndex()) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(360, 240, index + 1).create())
                if (text == null) {
                    page.canvas.drawRect(20f, 20f, 160f, 120f, paint)
                } else {
                    page.canvas.drawText(text, 20f, 40f, paint)
                }
                document.finishPage(page)
            }
            outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }
}
