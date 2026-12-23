package com.alpha.assistant.tools

import android.graphics.Color
import android.net.Uri
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.MainActivity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The picture view of an SVG picture treats the SVG as untrusted text: it draws it, and it runs and loads nothing of it. */
@RunWith(AndroidJUnit4::class)
class VectorPictureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /**
     * An SVG with a script, an event handler, an outside image, an outside style sheet, an outside font, and a link draws its own shape.
     * The script changes no color, and the view asks for no address except its page and its picture.
     */
    @Test fun anSvgRunsNoScriptAndLoadsNoOutsideResource() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 100 100" onload="document.getElementById('shape').setAttribute('fill','#ff0000')">
            <style>@import url("https://example.org/style.css"); @font-face { font-family: Outside; src: url("https://example.org/font.woff2"); } text { font-family: Outside; }</style>
            <a href="https://example.org/page"><rect id="shape" width="100" height="100" fill="#00ff00"/></a>
            <image href="https://example.org/picture.png" xlink:href="https://example.org/old.png" width="10" height="10"/>
            <use href="https://example.org/shapes.svg#one"/>
            <text x="10" y="90">text</text>
            <script>document.getElementById('shape').setAttribute('fill','#ff0000'); fetch('https://example.org/data');</script>
            <script href="https://example.org/code.js"/>
        </svg>"""
        val file = File.createTempFile("picture", ".svg", instrumentation.targetContext.cacheDir).apply { writeText(svg) }
        val blocked = CopyOnWriteArrayList<Uri>()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.addContentView(VectorPictures.view(it, file, blocked::add), ViewGroup.LayoutParams(600, 600)) }
                val end = System.currentTimeMillis() + 10_000
                fun center() = instrumentation.uiAutomation.takeScreenshot().getPixel(300, 300)
                while (center() != Color.GREEN && System.currentTimeMillis() < end) Thread.sleep(200)
                // The time in which a script or a load would show.
                Thread.sleep(2_000)
                assertEquals("the color of the shape", Color.GREEN, center())
                assertEquals(emptyList<Uri>(), blocked.toList())
            }
        } finally { file.delete() }
    }
}
