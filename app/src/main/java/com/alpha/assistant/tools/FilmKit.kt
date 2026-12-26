package com.alpha.assistant.tools

import android.content.Context

/**
 * The kit of the film look (assets/filmkit/film.js), which draws the ink pictures of a lesson. A stored slide has only its short source: the kit goes
 * before it each time it runs.
 */
internal object FilmKit {
    /** The call of a slide, and never another name that ends so. */
    private const val MARK = "Film: "
    private val CALL = Regex("""(?<![\w$.])Film\(input\b""")
    private const val ID = "look.film."
    const val LINEN = ID + "linen"
    @Volatile private var kit: String? = null

    fun source(context: Context, source: String): String = if (!CALL.containsMatchIn(source)) source else "${text(context)}\ntry{\n$source\n}catch(e){const m=String(e&&e.message||e);throw new Error(m.startsWith('$MARK')?m:'$MARK'+m);}"

    /** What the source of a picture did wrong, from the error [message] of the sandbox, or null for another source. */
    fun reason(message: String?): String? = message?.substringAfter(MARK, "")?.lineSequence()?.first()?.trim()?.take(300)?.ifEmpty { null }

    /** The file of a texture of the kit, or null for another picture. */
    fun texture(id: String): String? = if (id.startsWith(ID)) "filmkit/${id.removePrefix(ID)}.webp" else null

    /** The kit with no comment lines, because the kit and a source share the limit of the sandbox. */
    private fun text(context: Context) = kit ?: context.assets.open("filmkit/film.js").bufferedReader().use { it.readText() }.lineSequence()
        .filterNot { line -> line.trimStart().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/**") } }.joinToString("\n").also { kit = it }
}
