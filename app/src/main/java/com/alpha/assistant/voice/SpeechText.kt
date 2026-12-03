package com.alpha.assistant.voice

import android.media.AudioAttributes
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.markdownParser
import com.alpha.assistant.cloud.sourceReference
import com.alpha.assistant.cloud.sourceUrls
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.node.Block
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text

/** The audio of the composer microphone and of the Silero voice: the focus request of the recording and the sound use it (spec 12.6). */
internal val ASSISTANT_SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

private val citation = Regex("""\s*""" + sourceReference.pattern)

/** The words of a reply that the voice reads: no code blocks, Markdown marks, link URLs, source chips, or source note (spec 12.3). */
internal fun speakableText(markdown: String, parse: (String) -> Node = markdownParser::parse): String {
    val text = listOf(ChatToolReply.SOURCE_LIMITATION, ChatToolReply.NO_SOURCES).fold(markdown) { rest, note -> rest.replace(note, "") }
    val words = StringBuilder()
    fun visit(node: Node) {
        when (node) {
            is FencedCodeBlock, is IndentedCodeBlock, is HtmlBlock, is HtmlInline -> return
            is Text -> words.append(node.literal.replace(citation, ""))
            is Code -> words.append(node.literal)
            is SoftLineBreak, is HardLineBreak -> words.append(' ')
            else -> generateSequence(node.firstChild) { it.next }.forEach(::visit)
        }
        if (node is Block || node is TableRow) words.append('\n') else if (node is TableCell) words.append(' ')
    }
    // A reply that does not parse is not read: the voice would read its Markdown marks.
    visit(runCatching { parse(text) }.getOrElse { return "" })
    return sourceUrls.replace(words, "").lines().map { it.replace(spaces, " ").trim() }.filter(String::isNotEmpty).joinToString("\n")
}

private val spaces = Regex("""\s+""")
internal val sentenceEnd =Regex("""(?<=[.!?…])\s+""")

/** Splits [text] into chunks of at most [max] characters: at sentence ends, and at spaces in a longer sentence. */
internal fun speechChunks(text: String, max: Int): List<String> {
    require(max > 0)
    val chunks = mutableListOf<String>()
    var chunk = ""
    // Pieces fill a chunk up to the limit, so an engine or a request gets as few chunks as it can.
    fun add(piece: String) {
        chunk = when {
            chunk.isEmpty() -> piece
            chunk.length + 1 + piece.length <= max -> "$chunk $piece"
            else -> { chunks += chunk; piece }
        }
    }
    for (sentence in text.trim().split(sentenceEnd)) {
        if (sentence.length <= max) add(sentence) else sentence.split(spaces).flatMap { it.chunked(max) }.forEach(::add)
    }
    if (chunk.isNotEmpty()) chunks += chunk
    return chunks
}
