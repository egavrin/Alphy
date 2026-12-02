package com.alpha.assistant.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.TextRunShaper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.dp
import com.alpha.assistant.tools.DrawingFont
import com.alpha.assistant.tools.labelWidth
import com.alpha.assistant.tools.textLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R3 of the style sheet (docs/superpowers/specs/2026-11-30-style-system-design.md): the app has its own font, the same on every phone, and
 * each of the five text styles uses it. Failure case of Alpha 31: no font of the app, so each phone drew its own system font.
 */
class AlphaFontTest {
    private val robot = ShellRobot("alpha-font")

    /** Russian, English, and Polish are in Nunito. Korean is not, so the system font draws it. */
    private val samples = listOf("Привет, как дела? Ёжик съел щи.", "The quick brown fox jumps over", "Zażółć gęślą jaźń, Łódź", "안녕하세요 반갑습니다")

    @Test fun eachTextStyleDrawsInTheOneFontAndKoreanFallsBackToTheSystemFont() {
        val fixture = ShellFixture("alpha-font")
        try {
            fixture.install()
            fixture.launch().use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        AlphaTheme {
                            Surface(color = MaterialTheme.colorScheme.background) {
                                val type = MaterialTheme.typography
                                Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for ((name, style) in listOf("title" to type.titleLarge, "heading" to type.titleMedium, "body" to type.bodyLarge,
                                            "label" to type.labelLarge, "small" to type.bodySmall)) {
                                        Text("$name: ${samples[0]}", style = style)
                                        samples.drop(1).forEach { Text(it, style = style) }
                                    }
                                }
                            }
                        }
                    }
                }
                robot.waitFor("small: ${samples[0]}")
                robot.awaitFrames(3)
                for ((name, expected) in listOf("title" to AlphaStyle.title, "heading" to AlphaStyle.heading, "body" to AlphaStyle.body,
                        "label" to AlphaStyle.label, "small" to AlphaStyle.small)) {
                    val style = textLayout(scenario, "$name: ${samples[0]}").layoutInput.style
                    assertEquals(name, AlphaStyle.font, style.fontFamily)
                    assertEquals(name, listOf(expected.fontSize, expected.fontWeight), listOf(style.fontSize, style.fontWeight))
                }
                val tag = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("styleTag") ?: "test"
                robot.saveScreen(File(File(fixture.context.getExternalFilesDir(null), "look").apply { mkdirs() }, "font-$tag.png"))
            }
            val resolver = createFontFamilyResolver(fixture.context)
            fun typeface(weight: Int) = resolver.resolve(AlphaStyle.font, FontWeight(weight)).value as Typeface
            fun paint(weight: Int) = Paint().apply { typeface = typeface(weight); textSize = 48f }
            // The weight axis of the variable font works: the extra bold text is wider than the body text.
            assertTrue("the weight axis changes the width", paint(800).measureText(samples[0]) > paint(500).measureText(samples[0]) * 1.03f)
            // A glyph of a font that the app loaded from its resources has no file. A glyph of the system fallback comes from /system/fonts.
            for (text in samples) {
                val glyphs = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, false, paint(500))
                val files = (0 until glyphs.glyphCount()).map { glyphs.getFont(it).file?.path }
                if (text == samples.last()) assertTrue("Korean comes from the system font: $files", files.filter { it != null }.size > files.size / 2)
                else assertTrue("$text is all in the app font: $files", files.all { it == null })
            }
            // The texts of a drawing take the font of the small text (the owner's word of 2026-12-02), and the width table of the labels of a
            // drawing holds each of their lines on the wide side.
            val drawing = Paint().apply { typeface = checkNotNull(DrawingFont.typeface) { "AlphaTheme loads the font of a drawing" }; textSize = 48f }
            for (text in samples.dropLast(1)) {
                assertEquals(text, paint(AlphaStyle.small.fontWeight!!.weight).measureText(text), drawing.measureText(text), 0.01f)
                assertTrue("the table holds «$text»", labelWidth(text, 48f) >= drawing.measureText(text))
            }
        } finally { fixture.remove() }
    }
}
