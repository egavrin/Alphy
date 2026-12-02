package com.alpha.assistant.semantic

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.ui.VisibleSemanticRuntime
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The search of the content base (stage 6, S1 to S5, the gate of M2, and content base plan, C1.5, C1.6, and C1.9). */
@RunWith(AndroidJUnit4::class)
class LibrarySearchTest {
    @get:Rule val semantic = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private fun text(name: String) = assets.open("library/$name").use { it.readBytes().decodeToString() }
    private val base by lazy { ContentBase.of(context.assets) }
    private val catalog by lazy { base.entries.map(LibraryEntry::of) }
    /**
     * The id that the fixtures of stage 6 give each entry of the base: AREA.NAME of a moved object, such as body.heart (its short name), else its id.
     * library-names.json and library-search.json were written before the content base, and no word of them changes.
     */
    private fun listed(id: String) = base.entry(id)?.optString("alias")?.takeIf { it.isNotEmpty() }?.let { "${id.substringBefore('.')}.$it" } ?: id
    /** The entries of the spec list (test fixture), with the entries of the base in place of their fixture entries. */
    private val all by lazy { catalog + LibraryEntry.parse(text("names.json")).filter { entry -> catalog.none { listed(it.id) == entry.id } } }
    private fun store() = File(context.cacheDir, "library-test-${System.nanoTime()}.bin").also { it.deleteOnExit() }

    /** A fake model: each text gets a vector of its letters, and [wait] ms before each answer. */
    private class Letters(val wait: Long = 0, val fail: Boolean = false) : LibraryVectors {
        var documents = 0
        private fun vector(text: String) = FloatArray(32) { index -> text.lowercase().count { it.code % 32 == index }.toFloat() }
        override suspend fun query(text: String): List<FloatArray> { delay(wait); if (fail) throw SemanticUnavailable(); return listOf(vector(text)) }
        override suspend fun documents(texts: List<String>): List<FloatArray> { if (fail) throw SemanticUnavailable(); documents += texts.size; return texts.map(::vector) }
    }

    /**
     * Gate of M2: for at least 90 of the 100 held-out requests, a fitting entry is among the 24 candidates. Also measures the load of the model
     * and the vectors of the catalog, and the search time of each request, on this device.
     */
    @Test fun aFittingEntryIsAmongTheCandidatesOfNinetyRequests() = runBlocking {
        val search = LibrarySearch(all, appModel(), store())
        val load = SystemClock.elapsedRealtime()
        search.warm()
        val loaded = SystemClock.elapsedRealtime() - load
        val requests = JSONObject(text("search.json")).getJSONArray("requests")
        val times = mutableListOf<Long>()
        val misses = mutableListOf<String>()
        for (index in 0 until requests.length()) {
            val request = requests.getJSONObject(index)
            val fits = request.getJSONArray("fits").let { list -> List(list.length()) { list.getString(it) } }
            val start = SystemClock.elapsedRealtime()
            val found = search.candidates(request.getString("text")).map { listed(it.id) }
            times += SystemClock.elapsedRealtime() - start
            if (found.none { it in fits }) misses += "${request.getString("id")}:${fits.joinToString("+")}:first=${found.take(3).joinToString("+")}"
        }
        val sorted = times.sorted()
        Log.i("AlphyLibraryGate", "entries=${all.size} requests=${requests.length()} found=${requests.length() - misses.size} load_ms=$loaded " +
            "search_median_ms=${sorted[sorted.size / 2]} search_max_ms=${sorted.last()} over_wait=${times.count { it > LIBRARY_WAIT_MS }} made=${search.made}")
        misses.forEach { Log.i("AlphyLibraryGate", "miss $it") }
        assertTrue("found ${requests.length() - misses.size} of ${requests.length()}: $misses", requests.length() - misses.size >= 90)
    }

    @Test fun countryNamesOverrideRegionAndOwnNamesCanCrossRegions() = runBlocking {
        val fixture = ContentBase(
            """{"format":1,"countries":{"ru":["Russia","Russian","Россия"],"jp":["Japan","Япония"],"gb":["UK"]},"entries":[
              {"id":"ru.symbols.flag","country":"ru","names":{"en":["Russian flag"],"ru":["флаг России"]},"words":["flag","флаг"]},
              {"id":"ru.crafts.doll","country":"ru","names":{"en":["matryoshka"],"ru":["матрёшка"]}},
              {"id":"ru.crafts.hedgehog","country":"ru","names":["ёж"]},
              {"id":"world.symbols.flag","names":["flag"],"words":["флаг"]}
            ]}"""
        ) { error("This catalog has no files") }
        val entries = fixture.entries.map(LibraryEntry::of)
        for (vectors in listOf(null, Letters())) {
            var region = "ru"
            val search = LibrarySearch(entries, vectors, null, countries = fixture.countries, region = { region })
            val flag = "ru.symbols.flag"
            val doll = "ru.crafts.doll"
            suspend fun ids(request: String, count: Int = LIBRARY_CANDIDATES) = search.candidates(request, count).map(LibraryEntry::id)
            assertTrue(flag in ids("Show a flag"))
            assertEquals("world.symbols.flag", ids("Show the flag of Japan", 1).first())
            assertFalse(flag in ids("Как выглядит флаг Японии?"))
            assertFalse(flag in ids("Show the UK flag"))
            region = "gb"
            assertFalse(flag in ids("Show a flag"))
            assertTrue(flag in ids("Show the Russian flag"))
            assertTrue(doll in ids("Matryoshka."))
            assertTrue("ru.crafts.hedgehog" in ids("Ёж!"))
            assertTrue(doll in ids("Show a matryoshka"))
            assertTrue(doll in ids("Покажи мне матрёшку."))
            region = ""
            assertFalse(flag in ids("Show a flag"))
            assertTrue(flag in ids("Show the flag of Russia"))
        }
    }

    @Test fun anUnsupportedCatalogDoesNotReadItsCountryData() {
        val base = ContentBase("""{"format":2,"countries":{"ru":{"en":["Russia"]}},"entries":[]}""") { error("No files") }
        assertTrue(base.entries.isEmpty())
        assertTrue(base.countries.isEmpty())
    }

    /** A request that names a base picture keeps it, and only a request with no base picture gets web photos (spec 7.6). */
    @Test fun basePictureWinsOverWebPhotos() {
        val search = LibrarySearch(catalog, null, null)
        for (request in listOf("покажи флейту", "пчела", "сердце человека")) assertTrue(request, search.hasPicture(request))
        for (request in listOf("покажи вомбата", "как выглядит Эйфелева башня", "покажи гепарда в прыжке")) assertFalse(request, search.hasPicture(request))
    }

    @Test fun aNameInRussianOrEnglishFindsItsEntryFirst() = runBlocking {
        val search = LibrarySearch(all, appModel(), store())
        for ((request, id) in listOf("Покажи сердце и его камеры" to "body.human.heart", "How is the heart built?" to "body.human.heart",
            "Расскажи про кольца Сатурна" to "space.sky.saturn", "Name the sides of a right triangle" to "math.figures.right_triangle")) {
            assertEquals(request, id, search.candidates(request).first().id)
        }
    }

    @Test fun aSlowSearchDoesNotDelayTheTemplateCall() = runBlocking {
        val search = LibrarySearch(catalog, Letters(wait = 300), store())
        val start = SystemClock.elapsedRealtime()
        val found = LibrarySearch.within(search.query("сердце", this))
        val waited = SystemClock.elapsedRealtime() - start
        assertTrue("waited $waited ms", waited < LIBRARY_WAIT_MS + 100)
        // A late search gives the word match at once (fix list 4, K1): the entry with the word in its name first. Other entries of the base can
        // have the word in their line, so the count of the matches grows with the base.
        assertEquals("body.human.heart", found.entries.first().id)
        assertTrue(found.mark, found.mark.endsWith(" words"))
        // A ready search gives its candidates, and the host line names each one with its parts.
        // The search of a request lists the stored scenes too, and the screen call gets the candidates with no scene (views spec 7.2).
        val ready = LibrarySearch.within(LibrarySearch(catalog, Letters(), store()).query("сердце", this)).withoutScenes()
        assertEquals("body.human.heart" to LibraryFound.VECTORS, ready.entries.first().id to ready.source)
        // The test base has more than 8 checked screens (content base plan, C3), so the search adds 8 screens to the 24 pictures.
        assertEquals("${LIBRARY_CANDIDATES + LIBRARY_SCREENS} vectors", ready.mark)
        val line = AppFilePrompt.load(context).candidatesText(ready.entries)
        assertTrue(line, line.contains("- body.human.heart (picture): ") && line.contains("Parts: vena_cava, ") && line.lines().size == ready.entries.size + 1)
        // An entry with no part has no part list, as in kit/prompt.js.
        assertTrue(line, line.lines().any { it.startsWith("- space.sky.star (picture): ") && "Parts" !in it })
        assertEquals("", AppFilePrompt.load(context).candidatesText(emptyList()))
        assertEquals("0 none", LibrarySearch.within(null).mark)
    }

    /** K1: a model that has not loaded never answers, and a request that names an object gets it from the word match inside the wait. */
    @Test fun aModelThatNeverAnswersGivesTheWordMatchInsideTheWait() = runBlocking {
        val loading = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val search = LibrarySearch(catalog, Never, store())
            for ((request, id) in listOf("Объясни, как работает сердце" to "body.human.heart", "How does the heart work?" to "body.human.heart",
                "А почему у сердца четыре камеры" to "body.human.heart", "Расскажи про кольца Сатурна" to "space.sky.saturn")) {
                val start = SystemClock.elapsedRealtime()
                val found = LibrarySearch.within(search.query(request, loading))
                val waited = SystemClock.elapsedRealtime() - start
                assertTrue("$request waited $waited ms", waited < LIBRARY_WAIT_MS + 100)
                assertTrue("$request: ${found.entries.map { it.id }}", id in found.entries.map { it.id })
                assertEquals(request, LibraryFound.WORDS, found.source)
            }
        } finally { loading.cancel() }
    }

    /** K1: a model that loads late gives the word match to the first call, and the ranked list to a later request. */
    @Test fun aLateModelGivesTheWordMatchFirstAndTheRankedListLater() = runBlocking {
        val loaded = SystemClock.elapsedRealtime() + 600
        val late = object : LibraryVectors {
            val letters = Letters()
            override suspend fun query(text: String): List<FloatArray> { delay(maxOf(0, loaded - SystemClock.elapsedRealtime())); return letters.query(text) }
            override suspend fun documents(texts: List<String>) = letters.documents(texts)
        }
        val search = LibrarySearch(catalog, late, store())
        val first = LibrarySearch.within(search.query("Объясни, как работает сердце", this))
        assertEquals(LibraryFound.WORDS to "body.human.heart", first.source to first.entries.first().id)
        delay(maxOf(0, loaded - SystemClock.elapsedRealtime()) + 100)
        val later = LibrarySearch.within(search.query("Покажи, как кровь течёт по сердцу", this)).withoutScenes()
        assertEquals(LibraryFound.VECTORS to LIBRARY_CANDIDATES + LIBRARY_SCREENS, later.source to later.entries.size)
    }

    /** A model that has not loaded: each query waits until the test ends. */
    private object Never : LibraryVectors {
        override suspend fun query(text: String): List<FloatArray> = awaitCancellation()
        override suspend fun documents(texts: List<String>): List<FloatArray> = awaitCancellation()
    }

    @Test fun noModelGivesTheWordMatchOnly() = runBlocking {
        val found = LibrarySearch(all, Letters(fail = true), store()).candidates("Нарисуй сердце")
        assertEquals("body.human.heart", found.map { it.id }.first { it in catalog.map(LibraryEntry::id) })
        assertTrue(found.map { it.id }.toString(), found.isNotEmpty() && found.size < all.size)
        assertEquals(emptyList<LibraryEntry>(), LibrarySearch(all, null, null).candidates("Спой мне колыбельную песню"))
    }

    @Test fun aNewSignatureIgnoresTheOldVectors() = runBlocking {
        val file = store()
        val first = Letters()
        LibrarySearch(catalog, first, file, signature = "model-a").warm()
        assertEquals(catalog.size, first.documents)
        val again = Letters()
        LibrarySearch(catalog, again, file, signature = "model-a").warm()
        assertEquals("the same signature keeps the vectors", 0, again.documents)
        val other = Letters()
        LibrarySearch(catalog, other, file, signature = "model-b").warm()
        assertEquals("a new signature makes new vectors", catalog.size, other.documents)
    }

    /**
     * The stand of the content base (content base plan, C1.9, and test T2): the search of the test base (the base and the five test pictures) with
     * the model of the app finds the entries of each request of sets A and B of kit/modelcheck.js. The test writes them, best first, to
     * stand-found.json in the external files directory, and the job pulls it to kit/test/fixtures/template-stand-found.json. The right
     * entry of each request with one, such as the new test picture of the kite, is among the candidates.
     */
    @Test fun theStandRequestsFindTheirEntries() = runBlocking {
        val test = testContentBase().entries.map(LibraryEntry::of)
        val search = LibrarySearch(test, appModel(), store())
        search.warm()
        val requests = JSONObject(text("stand.json")).getJSONArray("requests")
        val out = JSONObject()
        val misses = mutableListOf<String>()
        for (index in 0 until requests.length()) {
            val request = requests.getJSONObject(index)
            val start = SystemClock.elapsedRealtime()
            val found = search.candidates(request.getString("text")).map { it.id }
            val ms = SystemClock.elapsedRealtime() - start
            out.put(request.getString("id"), JSONObject().put("found", JSONArray(found)).put("ms", ms))
            val entry = request.optString("entry").takeIf { !request.isNull("entry") && it.isNotEmpty() }
            if (entry != null && entry !in found) misses += "${request.getString("id")}:$entry"
            Log.i("AlphyStand", "${request.getString("id")} ${ms} ms rank ${entry?.let { found.indexOf(it) + 1 } ?: "-"} first ${found.take(3).joinToString("+")}")
        }
        java.io.File(context.getExternalFilesDir(null), "stand-found.json").writeText(JSONObject()
            .put("about", "The entries that LibrarySearch found with the model of the app for each request of the stand (sets A and B of kit/modelcheck.js), " +
                "over the test base: the content base and the five test pictures. Written by LibrarySearchTest#theStandRequestsFindTheirEntries.")
            .put("signature", VECTOR_SIGNATURE).put("entries", test.size).put("requests", out).toString(1) + "\n")
        assertEquals("right entries not found", emptyList<String>(), misses)
    }

    /**
     * C1.6: the time of a search over 10000 generated entries on this device. Each entry has names, a line, and words of its own and a stored vector
     * (made by a fake model of the size of the app model, so no hour goes to their vectors). The query vector comes from the model of the app. The
     * test logs the time to read the stored vectors and the median and the longest search, and each search ends inside the wait of a template call.
     */
    @Test fun aSearchOfTenThousandEntriesEndsInsideTheWait() = runBlocking {
        val runtime = SemanticRuntime.get(context)
        val side = runtime.queries("сердце").first().size
        val random = java.util.Random(7)
        val model = object : LibraryVectors {
            override suspend fun query(text: String) = runtime.queries(text)
            override suspend fun documents(texts: List<String>) = texts.map { FloatArray(side) { random.nextFloat() - 0.5f } }
        }
        val many = catalog + (0 until 10_000 - catalog.size).map { index ->
            LibraryEntry("gen.things.thing_$index", "picture", listOf("предмет $index", "thing $index"), listOf("слово$index", "word$index", "вещь"), "a generated thing $index",
                listOf("part_a", "part_b"))
        }
        val file = store()
        LibrarySearch(many, model, file).warm()
        // A new search reads the stored vectors once, as the voice mode does at its start (S5).
        val search = LibrarySearch(many, model, file)
        val read = SystemClock.elapsedRealtime()
        search.warm()
        val readMs = SystemClock.elapsedRealtime() - read
        assertEquals("the stored vectors are used", 0, search.made)
        val requests = listOf("Покажи сердце", "Как выглядит Сатурн?", "What does an owl look like?", "Из чего состоит глаз?", "Show me a rocket",
            "Покажи предмет 5000", "Почему небо голубое?", "How does the heart work?", "Расскажи про кометы", "Name the sides of a right triangle")
        search.candidates(requests[0])
        val times = requests.map { request ->
            val start = SystemClock.elapsedRealtime()
            val found = search.found(request)
            (SystemClock.elapsedRealtime() - start).also { assertEquals(request, LibraryFound.VECTORS, found.source) }
        }.sorted()
        val queryMs = requests.map { request -> SystemClock.elapsedRealtime().let { start -> runtime.queries(request); SystemClock.elapsedRealtime() - start } }.sorted()
        Log.i("AlphyLibraryScale", "entries=${many.size} vector_side=$side read_ms=$readMs file_bytes=${file.length()} search_median_ms=${times[times.size / 2]} " +
            "search_max_ms=${times.last()} query_median_ms=${queryMs[queryMs.size / 2]} times=$times")
        assertTrue("search times $times ms", times[times.size / 2] <= LIBRARY_WAIT_MS)
    }

    /**
     * Views plan R4: the search knows the kind scene. «Земля в 3D» gives the Earth scene first among its views, a screen call gets no scene,
     * the views hold at most 3 scenes and 3 ready screens, and a device with no three.js support lists no scene.
     */
    @Test fun aSceneIsAViewAndNeverACandidateOfAScreenCall() = runBlocking {
        val earth = "space.scenes.earth"
        for (vectors in listOf(appModel(), null)) {
            val search = LibrarySearch(catalog, vectors, vectors?.let { store() }, scenesRun = { true })
            val found = LibrarySearch.within(search.query("Земля в 3D", this), wait = 30_000)
            assertEquals(earth, found.views.first().id)
            assertTrue(found.views.count { it.kind == LibraryFound.SCENE } <= LIBRARY_SCENES)
            assertTrue(found.views.count { it.kind == "screen" } <= LIBRARY_VIEW_SCREENS)
            assertTrue(found.views.all { it.kind == LibraryFound.SCENE || it.kind == "screen" })
            val prompt = AppFilePrompt.load(context)
            val candidates = prompt.candidatesText(found.withoutScenes().entries)
            for (scene in catalog.filter { it.kind == LibraryFound.SCENE }) assertFalse(scene.id, scene.id in candidates)
            assertFalse(search.candidates("Земля в 3D").any { it.kind == LibraryFound.SCENE })
            val none = LibrarySearch(catalog, vectors, vectors?.let { store() }, scenesRun = { false })
            val plain = LibrarySearch.within(none.query("Земля в 3D", this), wait = 30_000)
            assertTrue(plain.entries.none { it.kind == LibraryFound.SCENE })
        }
    }

    /** Views spec 7.4: a scene that failed in this app run is listed no more. */
    @Test fun aFailedSceneIsListedNoMore() = runBlocking {
        val search = LibrarySearch(catalog, null, null, scenesRun = { true })
        try {
            LibrarySearch.failedScenes += "space.scenes.moon"
            val found = LibrarySearch.within(search.query("Покажи Луну в 3D", this))
            assertTrue(found.views.none { it.id == "space.scenes.moon" })
        } finally { LibrarySearch.failedScenes -= "space.scenes.moon" }
    }

    private fun appModel(): LibraryVectors {
        val runtime = SemanticRuntime.get(context)
        return object : LibraryVectors {
            override suspend fun query(text: String) = runtime.queries(text)
            override suspend fun documents(texts: List<String>) = runtime.documents(texts)
        }
    }
}
