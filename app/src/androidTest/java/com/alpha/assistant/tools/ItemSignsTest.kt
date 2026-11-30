package com.alpha.assistant.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.appfile.AppFileCompiler
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream

/**
 * The signs of a list and of a comparison (docs/superpowers/specs/2026-11-30-style-system-design.md, stages 3 and 4, C4 and C5): a sign is
 * never an emoji. The host shows the ready picture of the base by the name of the thing, else the sign of the kit, else the number of the
 * item or the first letter of the name. A list shows one kind of sign: pictures only when each thing has one and none has a text sign. The kit gives the signs (kit/test/signs.test.js), and the host finds the pictures with no search call.
 */
@RunWith(AndroidJUnit4::class)
class ItemSignsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val base = testContentBase()

    @Test fun aPictureOfTheBaseIsFoundByTheNameOfAThingInAnyCaseAndLanguage() {
        assertEquals("space.sky.mercury", base.pictureNamed("Меркурий"))
        assertEquals("space.sky.earth", base.pictureNamed("  ЗЕМЛЯ "))
        assertEquals("space.sky.mars", base.pictureNamed("Mars"))
        assertNull(base.pictureNamed("Корень"))
        assertNull(base.pictureNamed(""))
    }

    @Test fun twoPicturesOfOneNameGiveTheFirstOfTheIndexAndAPictureWithNoFileGivesNone() {
        fun entry(id: String, name: String, file: Boolean) = JSONObject().put("id", id).put("kind", "picture").put("names", JSONObject().put("ru", JSONArray().put(name)))
            .apply { if (file) put("file", JSONObject().put("path", "entries/$id.webp").put("width", 8).put("height", 8)) }
        val catalog = JSONObject().put("format", ContentBase.FORMAT).put("entries", JSONArray().put(entry("a.x.cat", "Кот", true)).put(entry("b.x.cat", "кот", true))
            .put(entry("c.x.dog", "пёс", false)).put(entry("d.x.fox", "лиса", true)))
        // The file of the fox does not open, so the fox has no picture either.
        val two = ContentBase(catalog.toString()) { path -> if ("fox" in path) throw java.io.IOException(path) else ByteArrayInputStream(ByteArray(1)) }
        assertEquals("a.x.cat", two.pictureNamed("кот"))
        assertNull(two.pictureNamed("пёс"))
        assertNull(two.pictureNamed("лиса"))
    }

    @Test fun theSignOfAThingIsItsPictureElseItsSignWithNoEmojiElseTheFallback() {
        assertEquals("space.sky.mercury" to "1", thingSign(base, "Меркурий", "☿️", "1"))
        assertEquals(null to "2", thingSign(base, "Ничто такое", "🎯", "2"))
        assertEquals(null to "3", thingSign(base, "Ничто такое", "🇷🇺", "3"))
        assertEquals(null to "-ся", thingSign(base, "Постфикс", "-ся", "4"))
        assertEquals(null to "февраль 1917", thingSign(base, "Февраль", "февраль 1917", "5"))
        assertEquals(null to "Р", thingSign(base, "Рыжик", "", "Р"))
        assertEquals(null to "∅", thingSign(base, "Пусто", "∅", "6"))
    }

    @Test fun aListShowsOneKindOfSignPicturesOnlyWhenEachThingHasOneAndNoneHasATextSign() {
        fun ids(vararg things: Triple<String, String, String>) = thingSigns(base, things.toList()).map { it.first }
        fun texts(vararg things: Triple<String, String, String>) = thingSigns(base, things.toList()).map { it.second }
        // Each thing has a picture, and the signs are emoji, the numbers of the items, or none: pictures.
        assertEquals(listOf("space.sky.mercury", "space.sky.earth", "space.sky.mars"),
            ids(Triple("Меркурий", "☿️", "1"), Triple("Земля", "2", "2"), Triple("Марс", "", "3")))
        // A year is information: no picture takes its place, also for the things that have one (the dates list of the stage 3 sheets).
        assertEquals(listOf<String?>(null, null), ids(Triple("Меркурий", "1974", "1"), Triple("Марс", "1965", "2")))
        assertEquals(listOf("1974", "1965"), texts(Triple("Меркурий", "1974", "1"), Triple("Марс", "1965", "2")))
        // One thing with no picture: the whole list shows its texts, never a picture beside a chip.
        assertEquals(listOf<String?>(null, null), ids(Triple("Меркурий", "", "1"), Triple("Ничто такое", "🎯", "2")))
        assertEquals(listOf("1", "2"), texts(Triple("Меркурий", "", "1"), Triple("Ничто такое", "🎯", "2")))
    }

    @Test fun anItemsScreenWithItsLongestSignIsAScreenThatTheHostTakes() = runBlocking {
        // A sign inside the picture has no fault up to 1.25 times its cap of 14 (kit BUDGET.sign): 17 characters.
        val text = listOf("items(\"Даты\", lang=\"ru\")", "control = choice(\"Дата\")", "i1 = item(\"Война\", \"абвгдежзийклмнопр\", \"Началась война.\")",
            "i2 = item(\"Мир\", \"1918\", \"Война кончилась.\")").joinToString("\n") + "\n"
        val compiled = AppFileCompiler(context, SandboxClient(context)) { base }.compile(text)
        assertEquals(emptyList<String>(), compiled.faults)
        val spec = ToolSpec.parse(checkNotNull(compiled.definition))
        val choice = nodes(spec.ui).single { it.optString("type") == "singleChoice" }
        assertEquals("items", choice.getString("variant"))
        assertEquals(listOf("абвгдежзийклмнопр", "1918"), choice.getJSONArray("signs").let { signs -> List(signs.length(), signs::getString) })
        // A sign for each option, or none: a list of signs of another length is a screen that the host refuses.
        val definition = JSONObject(compiled.definition!!)
        nodes(definition.getJSONObject("ui")).single { it.optString("type") == "singleChoice" }.put("signs", JSONArray().put("1"))
        assertTrue(runCatching { ToolSpec.parse(definition.toString()) }.isFailure)
    }

    private fun nodes(node: JSONObject): List<JSONObject> = listOf(node) + (node.optJSONArray("children")?.let { children ->
        List(children.length()) { children.getJSONObject(it) }.flatMap(::nodes) } ?: emptyList())
}
