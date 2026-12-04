package com.alpha.assistant.ui

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

/**
 * The one style sheet of the app (docs/superpowers/specs/2026-11-30-style-system-design.md, section 4 and stage 1, R1 and R6). The owner
 * rejected Alpha 31 as a patchwork of fonts, blocks, and colors: every color, text style, corner, and space value lives in AlphaTheme.kt.
 */
class StyleSheetTest {
    /** The one source. Gradle runs a unit test in the module directory. */
    private val source = "com/alpha/assistant/ui/AlphaTheme.kt"

    /** A literal that sets a color, a text size, or a corner. */
    private val literals = mapOf(
        "color" to Regex("""\bColor\(0x|\bColor\.(White|Black|Red|Green|Blue|Gray|LightGray|DarkGray|Yellow|Cyan|Magenta|WHITE|BLACK|GRAY|RED|GREEN|BLUE|YELLOW)\b|""" +
            """\bColor\.(rgb|argb|parseColor)\(|"#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?""""),
        "text size" to Regex("""\b\d+(\.\d+)?f?\.sp\b|\btextSize\s*=\s*\d"""),
        "corner" to Regex("""\b(RoundedCornerShape|AbsoluteRoundedCornerShape|CutCornerShape|CornerRadius)\(|\bcornerRadius\(\s*\d|CornerRadius\s*=\s*\d"""),
    )

    /**
     * The named exceptions of R1: a file, the text of its line, and the reason. A drawing, a picture, and the mascot keep their own colors
     * (section 4: "Other colors appear only inside a picture or a chart").
     */
    private val exceptions = listOf(
        Triple("tools/SurfaceDrawing.kt", "Color.GRAY", "a drawing: the gray of a bitmap that has no muted role yet"),
        Triple("tools/SurfaceDrawing.kt", "Color.parseColor(", "a drawing: a hex color of a plan"),
        Triple("tools/SurfaceDrawing.kt", "Color.argb(", "a drawing: a step or a shadow mixed from a role color"),
        Triple("tools/SurfaceLabels.kt", "listOf(Color.WHITE, Color.BLACK)", "a drawing: a faint label of a model mixes toward white or black until it reads (S4)"),
        Triple("cloud/CloudProvider.kt", "drawColor(Color.WHITE)", "a picture: a photo with alpha lies on white before it goes to the model"),
        Triple("tools/NativeUiMotion.kt", "Color.Black.copy", "a drawing: the shade of a turned 3D layer"),
        Triple("tools/NativeVideoSurface.kt", "background(Color.Black)", "a picture: the black around a video"),
    )

    private fun code(line: String): String {
        val text = line.trim()
        if (text.startsWith("*") || text.startsWith("/*") || text.startsWith("//")) return ""
        return Regex("""(^|\s)//.*$""").replace(line, "")
    }

    @Test fun noColorTextSizeOrCornerLiteralLivesOutsideTheSource() {
        val root = File("src/main/java")
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val found = mutableListOf<String>()
        val used = mutableSetOf<Triple<String, String, String>>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            if (path == source) return@forEach
            file.readLines().forEachIndexed { index, line ->
                val text = code(line)
                for ((kind, pattern) in literals) if (pattern.containsMatchIn(text)) {
                    val exception = exceptions.firstOrNull { path.endsWith(it.first) && it.second in text }
                    if (exception != null) used += exception else found += "$path:${index + 1} $kind: ${line.trim()}"
                }
            }
        }
        assertEquals(emptyList<String>(), found)
        assertEquals("each exception still names a line", exceptions.toSet(), used)
    }

    /** Stage S2 of the plan of 2026-12-01: AlphaField draws every text input, so no other file calls a raw Material field. */
    @Test fun onlyAlphaFieldCallsARawTextField() {
        val root = File("src/main/java")
        val raw = Regex("""\b(OutlinedTextField|TextField)\(""")
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.relativeTo(root).invariantSeparatorsPath != "com/alpha/assistant/ui/AlphaField.kt" }
            .flatMap { file -> file.readLines().withIndex().filter { raw.containsMatchIn(code(it.value)) }.map { "${file.name}:${it.index + 1} ${it.value.trim()}" } }
            .toList()
        assertEquals(emptyList<String>(), found)
        // The focused line of AlphaField is the accent: it reads at 3 to 1 on the page and on a card.
        for (dark in listOf(false, true)) alphaColorScheme(dark).run {
            assertTrue("dark=$dark", contrast(primary, background) >= 3 && contrast(primary, surfaceContainer) >= 3)
        }
    }

    private fun luminance(color: Color): Double {
        fun channel(value: Float) = if (value <= 0.04045f) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    /** [top] with its alpha drawn over the opaque [under]. */
    private fun over(top: Color, under: Color): Color = Color(
        top.red * top.alpha + under.red * (1 - top.alpha), top.green * top.alpha + under.green * (1 - top.alpha),
        top.blue * top.alpha + under.blue * (1 - top.alpha))

    private fun contrast(a: Color, b: Color): Double {
        val (x, y) = luminance(a) to luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** The text pairs that the app draws, as roles of the color scheme. */
    private fun pairs(s: ColorScheme) = mapOf(
        "onSurface/surface" to (s.onSurface to s.surface),
        "onSurface/surfaceContainer" to (s.onSurface to s.surfaceContainer),
        "onSurface/surfaceContainerLow" to (s.onSurface to s.surfaceContainerLow),
        "onSurface/surfaceContainerHigh" to (s.onSurface to s.surfaceContainerHigh),
        "onSurface/surfaceVariant" to (s.onSurface to s.surfaceVariant),
        "primary/surface" to (s.primary to s.surface),
        "primary/surfaceContainer" to (s.primary to s.surfaceContainer),
        "primary/surfaceVariant" to (s.primary to s.surfaceVariant),
        "primary/primaryContainer" to (s.primary to s.primaryContainer),
        "onPrimary/primary" to (s.onPrimary to s.primary),
        "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
        "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
        "onSurfaceVariant/surfaceContainer" to (s.onSurfaceVariant to s.surfaceContainer),
        "onSurfaceVariant/surfaceContainerHigh" to (s.onSurfaceVariant to s.surfaceContainerHigh),
        "onSurfaceVariant/surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
        "onSurfaceVariant/surfaceContainerHighest" to (s.onSurfaceVariant to s.surfaceContainerHighest),
        "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
        "onSecondary/secondary" to (s.onSecondary to s.secondary),
        "onTertiary/tertiary" to (s.onTertiary to s.tertiary),
        "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
        "onError/error" to (s.onError to s.error),
        "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
        "error/surface" to (s.error to s.surface),
        "error/surfaceContainer" to (s.error to s.surfaceContainer),
        "inverseOnSurface/inverseSurface" to (s.inverseOnSurface to s.inverseSurface),
    )

    /**
     * The pairs of the owner's values (section 4) under 4.5 to 1. He chose these colors from the target pictures, so the job keeps them and
     * reports the conflict with R6: the dark accent on the soft accent and on the stage. The light muted text got a darker value in the review.
     * The label of a filled accent control reads at 4.5 to 1 in both themes (Alpha 54, S1): white on the dark accent read at 3.38.
     */
    private val belowBody = mapOf(
        "dark primary/surfaceVariant" to 4.25, "dark primary/primaryContainer" to 3.49,
    )

    @Test fun eachTextPairOfTheSourceReadsAt4Point5Or3WithANamedException() {
        val measured = mutableMapOf<String, Double>()
        for (dark in listOf(false, true)) {
            val mode = if (dark) "dark" else "light"
            val s = alphaColorScheme(dark)
            for ((pair, colors) in pairs(s)) measured["$mode $pair"] = contrast(colors.first, colors.second)
            for ((name, tone) in mapOf("success" to AlphaStyle.colors(dark).success, "warning" to AlphaStyle.colors(dark).warning)) {
                measured["$mode $name onSoft/soft"] = contrast(tone.onSoft, tone.soft)
                measured["$mode $name ink/surface"] = contrast(tone.ink, s.surface)
                measured["$mode $name ink/surfaceContainer"] = contrast(tone.ink, s.surfaceContainer)
            }
            // A switch (Alpha 54, S1): its accent track is a control shape on the page and a card, and its thumb lies on the track.
            assertTrue("$mode switch track", contrast(s.primary, s.background) >= 3 && contrast(s.primary, s.surfaceContainer) >= 3)
            assertTrue("$mode switch thumb", contrast(s.onPrimary, s.primary) >= 3)
            // The sign chip of a card of a list (Alpha 54, S3), chosen and not, its fill drawn over the card.
            for (on in listOf(true, false)) {
                val (chip, ink) = com.alpha.assistant.tools.signChipColors(s, on)
                measured["$mode item chip on=$on"] = contrast(ink, over(chip, if (on) s.primary else s.surfaceContainer))
            }
            // A line around a control is not text: 3 to 1 on the canvas, a card, and the bubble.
            for (surface in listOf(s.background, s.surfaceContainerLow, s.secondaryContainer))
                assertTrue("$mode outline on $surface", contrast(s.outline, surface) >= 3)
        }
        val low = measured.filter { (pair, ratio) -> ratio < 4.5 && pair !in belowBody }
        assertEquals("pairs under 4.5 to 1 with no named exception", emptyMap<String, Double>(), low)
        for ((pair, expected) in belowBody) {
            val ratio = checkNotNull(measured[pair]) { pair }
            assertEquals(pair, expected, ratio, 0.01)
            assertTrue("$pair keeps 3 to 1", ratio >= 3)
        }
    }

    private fun Any.slots(type: Class<*>): Map<String, Any?> = javaClass.methods
        .filter { it.parameterCount == 0 && it.name.startsWith("get") && it.returnType == type && !it.name.contains("Cached") }
        .associate { it.name.removePrefix("get").substringBefore('-') to it.invoke(this) }

    @Test fun everySlotOfBothColorSchemesIsAValueOfTheSource() {
        for (dark in listOf(false, true)) {
            val values = AlphaStyle.colors(dark).values().map { it.value.toLong() }.toSet()
            val slots = alphaColorScheme(dark).slots(Long::class.javaPrimitiveType!!)
            assertEquals("ColorScheme has 48 colors", 48, slots.size)
            val foreign = slots.filterValues { it !in values }.mapValues { (_, value) -> java.lang.Long.toHexString(value as Long) }
            assertEquals("dark=$dark", emptyMap<String, String>(), foreign)
        }
    }

    @Test fun theSectionFourValuesAreTheSource() {
        val light = AlphaStyle.light
        assertEquals(listOf(0xFFFBF5EC, 0xFFFFFDF8, 0xFFEBDFCC, 0xFFF3EBDC, 0xFF1E2B28, 0xFF5F6A65, 0xFF0E6B5B, 0xFFDCEEE7).map { Color(it) },
            listOf(light.canvas, light.card, light.line, light.stage, light.ink, light.muted, light.accent, light.accentSoft))
        val dark = AlphaStyle.dark
        assertEquals(listOf(0xFF1A1714, 0xFF24201C, 0xFF3A342C, 0xFF2E2924, 0xFF2B2621, 0xFFF4ECDF, 0xFFB7AC9C, 0xFF2E9C84, 0xFF1A1714, 0xFF1F3D36)
            .map { Color(it) }, listOf(dark.canvas, dark.card, dark.line, dark.stage, dark.bubble, dark.ink, dark.muted, dark.accent, dark.onAccent, dark.accentSoft))
        assertEquals(listOf(24.dp, 16.dp), listOf(AlphaStyle.cardCorner, AlphaStyle.blockCorner))
        assertEquals(listOf(8.dp, 12.dp, 16.dp, 24.dp), listOf(AlphaStyle.space1, AlphaStyle.space2, AlphaStyle.space3, AlphaStyle.space4))
    }

    @Test fun fiveTextStylesInTheOneFontFillEveryTypographySlot() {
        fun style(size: Int, line: Int, weight: Int) = Triple(size.sp, line.sp, FontWeight(weight))
        val styles = mapOf(AlphaStyle.title to style(22, 28, 800), AlphaStyle.heading to style(17, 22, 800), AlphaStyle.body to style(15, 22, 500),
            AlphaStyle.label to style(13, 18, 700), AlphaStyle.small to style(12, 16, 600))
        for ((text, expected) in styles) {
            assertEquals(expected, Triple(text.fontSize, text.lineHeight, text.fontWeight))
            assertEquals(AlphaStyle.font, text.fontFamily)
            assertEquals(0.sp, text.letterSpacing)
        }
        val slots = AlphaTypography.slots(TextStyle::class.java)
        assertEquals("Typography has 30 styles", 30, slots.size)
        assertEquals(emptyMap<String, Any?>(), slots.filterValues { it !in styles.keys })
    }

    @Test fun threeCornerSizesFillEveryShapeSlot() {
        val corners = setOf<CornerBasedShape>(AlphaStyle.card, AlphaStyle.block, AlphaStyle.pill)
        val slots = AlphaShapes.slots(CornerBasedShape::class.java)
        assertEquals("Shapes has 8 sizes", 8, slots.size)
        assertEquals(emptyMap<String, Any?>(), slots.filterValues { it !in corners })
    }
}
