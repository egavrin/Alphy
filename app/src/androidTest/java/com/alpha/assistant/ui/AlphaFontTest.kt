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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.tools.DrawingFont
import com.alpha.assistant.tools.labelWidth
import com.alpha.assistant.tools.textLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlphaFontTest {
    private val robot = ShellRobot("alpha-font")

    /** Both text families cover the Latin and Cyrillic samples. Korean uses the system fallback. */
    private val samples = listOf("Привет, как дела? Ёжик съел щи.", "The quick brown fox jumps over", "Zażółć gęślą jaźń, Łódź", "안녕하세요 반갑습니다")

    @Test fun interfaceAndReadingFontsSupportCyrillicLatinAndSystemFallback() {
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
            fun paint(font: FontFamily, weight: Int) = Paint().apply {
                typeface = resolver.resolve(font, FontWeight(weight)).value as Typeface
                textSize = 48f
            }
            assertTrue("the weight axis changes the width",
                paint(AlphaStyle.font, 800).measureText(samples[0]) > paint(AlphaStyle.font, 500).measureText(samples[0]) * 1.03f)
            // App glyphs have no file. Fallback glyphs come from system font files.
            for (font in listOf(AlphaStyle.font, AlphaStyle.readingFont)) for (text in samples) {
                val glyphs = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, false, paint(font, 400))
                val files = (0 until glyphs.glyphCount()).map { glyphs.getFont(it).file?.path }
                if (text == samples.last()) assertTrue("Korean comes from the system font: $files", files.count { it != null } > files.size / 2)
                else assertTrue("$text is all in the app font: $files", files.all { it == null })
            }
            // Diagram layout uses the calibrated Nunito advances even when interface typography changes.
            val nunito = FontFamily(Font(R.font.nunito, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))))
            val reference = paint(nunito, 600)
            val drawing = Paint().apply { typeface = checkNotNull(DrawingFont.typeface) { "AlphaTheme loads the font of a drawing" }; textSize = 48f }
            for (text in samples.dropLast(1)) {
                assertEquals(text, reference.measureText(text), drawing.measureText(text), 0.01f)
                assertTrue("the table holds «$text»", labelWidth(text, 48f) >= drawing.measureText(text))
            }
        } finally { fixture.remove() }
    }
}
