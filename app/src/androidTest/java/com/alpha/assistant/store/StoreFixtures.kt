package com.alpha.assistant.store

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

/**
 * A fake Content Store that answers by the contract: a pack about bridges with invented ids and titles (A10), its picture files, and the
 * files of one scene whose step waits for the learner. No id of the pack is a catalog id of the bundled content.
 */
internal object StoreFixtures {
    const val ARCH = "eng.bridges.arch"
    const val CABLE = "eng.bridges.cable"
    const val DECK = "eng.bridges.deck"
    const val ARCH_PICTURE = "eng.bridges.arch_picture"
    const val ARCH_SIDE = "eng.bridges.arch_side"
    const val CABLE_PICTURE = "eng.bridges.cable_picture"
    const val DECK_SCENE = "eng.bridges.deck_scene"
    const val WAITS = "loaded"
    val ARCH_STEPS = listOf("Арка держит мост, потому что камни давят друг на друга.", "Каждый камень передаёт груз соседу вниз по дуге.",
        "Запомни: арка работает на сжатие.")
    val CABLE_STEPS = listOf("Вантовый мост висит на тросах от высоких опор.", "Запомни: тросы тянут пролёт вверх.")
    val DECK_STEPS = listOf("Настил моста лежит на балках.", "Положи груз на настил и посмотри, как он прогнётся.", "Запомни: балка гнётся под грузом.")
    const val ASK = "Что держит арку?"

    /** The color of the large picture (1600×1200), which [pack] with pictures shows for the side of the arch. */
    val BIG_COLOR = Color.rgb(150, 90, 180)
    val ARCH_COLOR = Color.rgb(200, 120, 60)

    private fun picture(color: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG, width: Int = 320, height: Int = 240): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(format, 100, it) }.toByteArray()
    }

    val files: Map<String, ByteArray> by lazy {
        mapOf("arch.png" to picture(ARCH_COLOR), "big.png" to picture(BIG_COLOR, width = 1600, height = 1200), "side.png" to picture(Color.rgb(90, 140, 200)),
            "cable.png" to picture(Color.rgb(60, 160, 90)), "stone.webp" to picture(Color.GRAY, Bitmap.CompressFormat.WEBP_LOSSLESS),
            "scene.js" to SCENE.toByteArray(), "deck.json" to """{"span":12,"load":3}""".toByteArray()) +
            VECTORS.associateWith { name -> InstrumentationRegistry.getInstrumentation().context.assets.open("store/$name").use { it.readBytes() } } +
            (LARGE_VECTOR to ("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 800 600\">" + "<circle cx=\"4\" cy=\"4\" r=\"2\"/>".repeat(3_000) + "</svg>").toByteArray())
    }

    fun hash(name: String) = ContentStoreClient.sha256(checkNotNull(files[name]))

    private fun file(name: String) = JSONObject().put("name", name).put("hash", hash(name)).put("bytes", checkNotNull(files[name]).size)

    private fun step(id: String, text: String, cards: List<String>, view: String?, action: String? = null, ask: Boolean = false, wait: Boolean = false) =
        JSONObject().put("id", id).put("idea", text).put("text", text).put("cards", JSONArray(cards))
            .put("show", view?.let { JSONObject().put("view", it).put("action", action ?: JSONObject.NULL) } ?: JSONObject.NULL)
            .put("ask", if (ask) JSONObject().put("text", ASK).put("answer", "Сжатие камней.").put("card", "c1") else JSONObject.NULL)
            .put("wait", wait)

    private fun subject(id: String, title: String, line: String, score: Double?, steps: List<JSONObject>) =
        JSONObject().put("id", id).put("title", title).put("line", line).put("score", score ?: JSONObject.NULL).put("steps", JSONArray(steps))

    private fun picture(id: String, subject: String, name: String, file: String, waits: String? = null) = JSONObject().put("id", id).put("subject", subject)
        .put("kind", "picture").put("names", JSONObject().put("ru", JSONArray(listOf(name)))).put("line", JSONObject().put("ru", name)).put("actions", JSONArray())
        .put("waits", waits ?: JSONObject.NULL).put("files", JSONArray(listOf(file(file))))

    /**
     * The pack: the arch (three steps over two pictures, the second step asks when [ask]), the cable bridge, and the deck with a scene step that
     * waits. [links] keeps the links: the arch needs the cable bridge (l1), and the cable bridge feeds the deck (l2). [extra] adds a step with
     * an absent card for the record of [PackCheck]. With [pictures], the deck view is a picture whose wait no scene ends, for an emulator with
     * no 3D, and the side of the arch is a large picture (1600×1200) beside the small ones (320×240). With [archWait], the second
     * step of the arch waits for the state field of its picture, which no scene sets.
     */
    fun pack(ask: Boolean = false, links: Boolean = true, extra: Boolean = false, wait: Boolean = true, pictures: Boolean = false,
        archWait: Boolean = false, teaching: Boolean = false): String {
        val arch = subject(ARCH, "Арочный мост", "Почему арка держит мост", 0.72, listOfNotNull(
            step("s1", ARCH_STEPS[0], listOf("c1"), ARCH_PICTURE),
            step("s2", ARCH_STEPS[1], listOf("c1", "c2"), ARCH_SIDE, ask = ask, wait = archWait),
            step("s9", "Лишний шаг.", listOf("c404"), null).takeIf { extra },
            step("s3", ARCH_STEPS[2], listOf("c2"), null))).also { if (teaching) it.put("teaching", JSONObject(ARCH_TEACHING)) }
        val cable = subject(CABLE, "Вантовый мост", "Как тросы держат мост", null, listOf(
            step("s1", CABLE_STEPS[0], listOf("c3"), CABLE_PICTURE), step("s2", CABLE_STEPS[1], listOf("c3"), null)))
        val deck = subject(DECK, "Настил моста", "Как балка держит груз", null, listOf(
            step("s1", DECK_STEPS[0], listOf("c4"), DECK_SCENE), step("s2", DECK_STEPS[1], listOf("c4"), DECK_SCENE, wait = wait),
            step("s3", DECK_STEPS[2], listOf("c4"), null)))
        fun card(id: String, subject: String) = JSONObject().put("id", id).put("subject", subject).put("text", "Карточка $id.")
            .put("source", JSONObject().put("title", "Учебник мостов").put("link", "https://example.org/$id"))
        fun link(id: String, from: String, to: String, kind: String, claim: String, claimSubject: String) = JSONObject().put("id", id).put("from", from)
            .put("to", to).put("kind", kind).put("claim", claim).put("claimSubject", claimSubject)
        val scene = sceneView().takeUnless { pictures } ?: picture(DECK_SCENE, DECK, "настил", "stone.webp", waits = WAITS)
        return JSONObject().put("subjects", JSONArray(listOf(arch, cable, deck)))
            .put("cards", JSONArray(listOf(card("c1", ARCH), card("c2", ARCH), card("c3", CABLE), card("c4", DECK))))
            .put("links", JSONArray(if (!links) emptyList() else listOf(link("l1", ARCH, CABLE, "needs", "c3", CABLE), link("l2", CABLE, DECK, "feeds", "c4", DECK))))
            .put("views", JSONArray(listOf(picture(ARCH_PICTURE, ARCH, "арка", "arch.png"), picture(ARCH_SIDE, ARCH, "арка сбоку", if (pictures) "big.png" else "side.png", waits = WAITS.takeIf { archWait }),
                picture(CABLE_PICTURE, CABLE, "ванты", "cable.png"), scene))).toString()
    }

    /** The scene view of the deck in the store form: its code, one texture, and with [data] the data file, and the actions of [actions]. */
    private fun sceneView(actions: List<String> = listOf("load"), data: Boolean = false): JSONObject {
        fun action(id: String) = JSONObject().put("id", id).put("names", JSONObject().put("ru", SCENE_ACTIONS.getValue(id)))
            .put("line", JSONObject().put("ru", SCENE_ACTIONS.getValue(id) + "."))
        return JSONObject().put("id", DECK_SCENE).put("subject", DECK).put("kind", "scene")
            .put("names", JSONObject().put("ru", JSONArray(listOf("настил в 3D")))).put("line", JSONObject().put("ru", "Настил с грузом."))
            .put("actions", JSONArray(actions.map(::action)))
            .put("waits", WAITS).put("files", JSONArray(listOfNotNull(file("scene.js"), file("stone.webp"), file("deck.json").takeIf { data })))
            .put("scene", JSONObject().put("contract", 1).put("code", "scene.js")
                .put("textures", JSONArray(listOf(JSONObject().put("slot", "stone").put("file", "stone.webp").put("width", 320).put("height", 240))))
                .put("data", JSONArray(listOfNotNull("deck.json".takeIf { data }))))
    }

    private val SCENE_ACTIONS = mapOf("load" to "Груз", "lift" to "Подъём")
    /** The files of the scene view of [scenes] by name: the store client asks for each by its hash. */
    val SCENE_FILES = listOf("scene.js", "stone.webp", "deck.json")

    /**
     * A pack of one subject whose views are one scene, as the store sends the app scenes: two actions, a texture, and a data file. Step 1 shows
     * the scene, step 2 presses the action load and waits for the state field [WAITS], and step 3 presses the action lift.
     */
    fun scenes(): String {
        val deck = subject(DECK, "Настил моста", "Как балка держит груз", 0.9, listOf(
            step("s1", DECK_STEPS[0], listOf("c4"), DECK_SCENE), step("s2", DECK_STEPS[1], listOf("c4"), DECK_SCENE, action = "load", wait = true),
            step("s3", DECK_STEPS[2], listOf("c4"), DECK_SCENE, action = "lift")))
        val card = JSONObject().put("id", "c4").put("subject", DECK).put("text", "Карточка c4.")
            .put("source", JSONObject().put("title", "Учебник мостов").put("link", "https://example.org/c4"))
        return JSONObject().put("subjects", JSONArray(listOf(deck))).put("cards", JSONArray(listOf(card))).put("links", JSONArray())
            .put("views", JSONArray(listOf(sceneView(listOf("load", "lift"), data = true)))).toString()
    }

    const val STAR = "light.star"
    const val SUN = "light.sun"
    const val LEAF = "light.leaf"
    const val LESSON_ASK = "Что светит ярче всех?"
    /** The views of [lesson]: the star shows its picture at step 1, the sun has a picture that no step shows, and the leaf shows its picture at step 2. */
    val LESSON_VIEWS = listOf("light.star_picture", "light.sun_picture", "light.leaf_picture")
    private val ORDINALS = listOf("первый", "второй", "третий", "четвёртый", "пятый")
    /** The Russian text of step [n] (from 1) of the subject [title] of [lesson]. */
    fun lessonStep(title: String, n: Int) = "$title, шаг ${ORDINALS[n - 1]}."

    /**
     * A lesson pack as the real store gives it: three subjects of five steps (an ask at step 3 of the star), each with its own cards c1 and c2
     * (a card id is unique only inside its subject), and two links whose claim cards are English texts of the next subject.
     */
    fun lesson(): String {
        fun card(id: String, subject: String, text: String) = JSONObject().put("id", id).put("subject", subject).put("text", text)
            .put("source", JSONObject().put("title", "Book").put("link", "https://example.org/$subject/$id"))
        fun steps(title: String, view: Int?, viewId: String?, ask: Int?) = (1..5).map { n ->
            step("s$n", lessonStep(title, n), listOf("c1", "c2"), viewId.takeIf { n == view }).also { step ->
                if (n == ask) step.put("ask", JSONObject().put("text", LESSON_ASK).put("answer", "Солнце.").put("card", "c1"))
            }
        }
        val subjects = listOf(subject(STAR, "Звезда", "Звёзды светят.", 0.8, steps("Звезда", 1, LESSON_VIEWS[0], 3)),
            subject(SUN, "Солнце", "Солнце светит.", null, steps("Солнце", null, null, null)),
            subject(LEAF, "Лист", "Лист ловит свет.", null, steps("Лист", 2, LESSON_VIEWS[2], null)))
        val cards = listOf(STAR, SUN, LEAF).flatMap { subject ->
            listOf(card("c1", subject, "This card of the ${subject.substringAfter('.')} is English."), card("c2", subject, "Карточка $subject c2."))
        }
        fun link(id: String, from: String, to: String) = JSONObject().put("id", id).put("from", from).put("to", to).put("kind", "feeds")
            .put("claim", "c1").put("claimSubject", to)
        return JSONObject().put("subjects", JSONArray(subjects)).put("cards", JSONArray(cards))
            .put("links", JSONArray(listOf(link("l1", STAR, SUN), link("l2", SUN, LEAF))))
            .put("views", JSONArray(listOf(picture(LESSON_VIEWS[0], STAR, "звезда", "arch.png"), picture(LESSON_VIEWS[1], SUN, "солнце", "cable.png"),
                picture(LESSON_VIEWS[2], LEAF, "лист", "big.png")))).toString()
    }

    /** The pack of one subject alone, as the store answers the title of a linked subject. */
    fun only(subject: String, pictures: Boolean = false): String = JSONObject(pack(pictures = pictures)).also { root ->
        val subjects = root.getJSONArray("subjects")
        root.put("subjects", JSONArray((0 until subjects.length()).map(subjects::getJSONObject).filter { it.getString("id") == subject }))
        root.put("links", JSONArray())
    }.toString()

    val BRIDGES: String by lazy { pack() }

    /** The answer for exactly the subjects [ids] of [from] in their order, with only their cards, views, and the links between them. An unknown id is left out. */
    fun byIds(ids: List<String>, from: String = pack(pictures = true, wait = false)): String = JSONObject(from).also { root ->
        fun items(name: String) = root.getJSONArray(name).let { list -> (0 until list.length()).map(list::getJSONObject) }
        val subjects = items("subjects").associateBy { it.getString("id") }
        root.put("subjects", JSONArray(ids.mapNotNull(subjects::get)))
        listOf("cards", "views").forEach { name -> root.put(name, JSONArray(items(name).filter { it.getString("subject") in ids })) }
        root.put("links", JSONArray(items("links").filter { it.getString("from") in ids && it.getString("to") in ids }))
    }.toString()

    /** The answer of `POST /api/find` for [query]: the bridge subjects and one view, or a miss. */
    fun found(query: String, miss: Boolean = false): String {
        val results = if (miss) emptyList() else listOf(ARCH, CABLE).map { JSONObject().put("kind", "subject").put("id", it).put("score", 0.7).put("title", it)
            .put("line", it).put("topic", "eng.bridges").put("age", 5).put("steps", 3).put("seconds", 30).put("views", 1) } +
            JSONObject().put("kind", "view").put("id", ARCH_SIDE).put("viewKind", "picture").put("score", 0.6).put("line", "арка сбоку").put("subject", ARCH)
                .put("animated", false).put("file", JSONObject().put("name", "side.png").put("hash", hash("side.png")))
        return JSONObject().put("query", query).put("miss", miss).put("results", JSONArray(results)).toString()
    }

    /**
     * The answer of `POST /api/contents` for [ids] of the bridges, from the same steps, cards, and views as [byIds]. As in the store, an id
     * `SUBJECT#STEP` gives its subject with only the named steps and their cards. [needs] has the subjects that a subject needs, [related] those beside it, and [ages] its age.
     * [shown] has the name of the file in [files] of a view by its id. Another view has a file that the store does not give.
     */
    fun contents(ids: List<String>, needs: Map<String, List<String>> = emptyMap(), ages: Map<String, Int> = emptyMap(), shown: Map<String, String> = emptyMap(),
        related: Map<String, List<String>> = emptyMap(), mistakes: Map<String, String> = emptyMap()): String {
        val named = ids.filter { '#' in it }
        val root = JSONObject(byIds(ids.map { it.substringBefore('#') }.distinct()))
        fun kept(subject: String, step: JSONObject) = named.none { it.startsWith("$subject#") } || "$subject#${step.getString("id")}" in named
        fun items(name: String) = root.getJSONArray(name).let { list -> (0 until list.length()).map(list::getJSONObject) }
        return JSONObject().put("subjects", JSONArray(items("subjects").map { subject ->
            val id = subject.getString("id")
            JSONObject().put("id", id).put("title", subject.getString("title")).put("line", subject.getString("line")).put("topic", "eng.bridges").put("age", ages[id] ?: 5)
                .put("steps", JSONArray(subject.getJSONArray("steps").let { list -> (0 until list.length()).map(list::getJSONObject) }.filter { kept(id, it) }.map { step ->
                    JSONObject().put("id", step.getString("id")).put("idea", step.getString("idea")).put("text", step.getString("text")).put("cards", step.getJSONArray("cards"))
                        .put("show", step.get("show")) }))
                .put("must", JSONArray()).put("telling", JSONObject.NULL)
                .put("mistakes", JSONArray(listOfNotNull(mistakes[id]).map { JSONObject().put("mistake", it).put("do", "Скажи, как есть.") }))
                .put("cards", JSONArray(items("cards").filter { it.getString("subject") == id }.map { card -> JSONObject().put("id", card.getString("id"))
                    .put("text", card.getString("text")).put("quote", "q").put("source", card.getJSONObject("source").put("licence", "CC BY")) }))
                .put("views", JSONArray(items("views").filter { it.getString("subject") == id }.map { view -> JSONObject().put("id", view.getString("id"))
                    .put("viewKind", "picture").put("line", view.getJSONObject("line").getString("ru")).put("animated", false)
                    .put("file", shown[view.getString("id")]?.let(::file) ?: JSONObject().put("name", "a.png").put("hash", "h")) }))
                .put("needs", JSONArray(needs[id].orEmpty())).put("related", JSONArray(related[id].orEmpty()))
        })).toString()
    }

    const val COURSE = "eng.bridges@5"
    const val COURSE_TITLE = "Мосты"
    fun lessonTitle(n: Int) = "Мосты, часть $n"

    /** The course of the bridges, one lesson for each list of subjects. Each step of [pack] is a required point with the idea «Point SUBJECT STEP». */
    fun course(vararg lessons: List<String>): String {
        val steps = mapOf(ARCH to 3, CABLE to 2, DECK to 3)
        return JSONObject().put("course", JSONObject().put("id", COURSE).put("topic", "eng.bridges").put("title", COURSE_TITLE).put("lang", "ru").put("age", 5)
            .put("seconds", 60 * lessons.size)).put("lessons", JSONArray(lessons.mapIndexed { index, subjects ->
                JSONObject().put("n", index + 1).put("title", lessonTitle(index + 1)).put("subjects", JSONArray(subjects)).put("seconds", 60)
                    .put("must", JSONArray(subjects.flatMap { subject -> (1..steps.getValue(subject)).map { n ->
                        JSONObject().put("subject", subject).put("step", "s$n").put("idea", "Point $subject s$n") } }))
            })).toString()
    }

    const val IDEA_4_6 = "Камни арки держатся друг за друга."
    const val IDEA_7_10 = "Сила сжатия идёт по дуге к опорам."
    const val ADULT_NOTE = "Покажите ребёнку настоящий арочный мост."
    /** The teaching notes of the arch, which [pack] with teaching gives: two age bands, one mistake that sources contest, and a note for the adult. */
    val ARCH_TEACHING = """{"goal_by_age":{"4-6":{"text":"Знает, что арка держит мост.","cards":[]},"7-10":{"text":"Объясняет, что арка работает на сжатие.","cards":["c2"]}},
        "mistakes":[{"mistake":"Думает, что камни держит клей.","do":"Показать, как камни давят друг на друга.","contested":"Одна книга называет раствор, другая нет.","cards":["c1"]}],
        "telling":{"note":"Сравнения придуманы для этого теста.",
          "4-6":{"idea":"$IDEA_4_6","comparison_or_story":"Арка как друзья, что держатся за плечи.","game":"Построй арку из кубиков.","song_idea":"Песенка про камни.","questions":["Что держит арку?"],"cards":[]},
          "7-10":{"idea":"$IDEA_7_10","comparison_or_story":"Арка как согнутая линейка между книгами.","game":"Нагрузи арку из картона.","song_idea":"Куплет про опоры.","questions":["Куда уходит груз?"],"cards":[]}},
        "adult_note":[{"text":"$ADULT_NOTE","cards":[]}]}"""

    /** The animated SVG pictures of the test assets (store/): seven scenes of 3 s in a loop of 21 s, and a timer with a loop of 12 s. */
    val VECTORS = listOf("steps.svg", "timer.svg")
    /** An SVG picture that is too long for the prompt of a slide. */
    const val LARGE_VECTOR = "large.svg"

    /** The pack of the arch alone, whose first picture is the SVG picture [name] of [VECTORS]. */
    fun vector(name: String): String = JSONObject(only(ARCH)).also { root ->
        root.getJSONArray("views").getJSONObject(0).put("files", JSONArray(listOf(file(name))))
    }.toString()

    /** A scene of the contract (content/GUIDE.md "A scene") with one texture and one action. */
    private const val SCENE = """export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas });
  const scene = new THREE.Scene();
  const camera = new THREE.PerspectiveCamera(40, viewport.width / viewport.height, 0.1, 50);
  camera.position.set(0, 0, 3);
  const deck = new THREE.Mesh(new THREE.BoxGeometry(2, 0.2, 1), new THREE.MeshBasicMaterial());
  scene.add(deck);
  await bindTexture("stone", deck);
  renderer.render(scene, camera);
  return {
    event(event) { if (event.type === "action" && event.actionId === "load") deck.rotation.z = 0.1; renderer.render(scene, camera); },
    frame() { renderer.render(scene, camera); },
    snapshot() { return { state }; },
    dispose() { renderer.dispose(); }
  };
}
"""

    /**
     * The fake store on loopback: [answer] gives the pack text of each question (null for an empty pack), [delayMs] holds each pack answer, and
     * [questions] keeps each question in its order.
     */
    class FakeStore(@Volatile var answer: (String) -> String? = { BRIDGES }, @Volatile var delayMs: Long = 0) : AutoCloseable {
        val questions = CopyOnWriteArrayList<String>()
        /** The answer of a pack request of ids (null for an empty pack), and each such request in its order. */
        @Volatile var packs: (List<String>) -> String? = { byIds(it) }
        val idRequests = CopyOnWriteArrayList<List<String>>()
        /** The answer of each course request (null for no course), and the body of each. */
        @Volatile var course: String? = null
        val courseRequests = CopyOnWriteArrayList<JSONObject>()
        @Volatile var courseDelayMs = 0L
        /** The answer of each search and each read of contents (null for 404, as a store before the search contract), and the body of each. */
        @Volatile var find: (String) -> String? = { found(it) }
        @Volatile var contents: (List<String>) -> String? = { StoreFixtures.contents(it) }
        val finds = CopyOnWriteArrayList<JSONObject>()
        val reads = CopyOnWriteArrayList<List<String>>()
        /** The error of the contract for a body with an unknown key, another age or language, or a list over its limit. */
        private fun refused(body: JSONObject, keys: Set<String>) = body.keys().asSequence().any { it !in keys } || body.optInt("age", 5) !in 3..10 ||
            body.optString("lang") !in setOf("ru", "en") || body.optInt("limit", 8) !in 1..20 || body.has("ids") && body.getJSONArray("ids").length() !in 1..12
        private fun reply(text: String?) = text?.let { MockResponse.Builder().body(it).build() } ?: MockResponse.Builder().code(404).body("{}").build()
        val fileReads = ConcurrentHashMap<String, Int>()
        /** The answers of GET /api/land by topic and of GET /api/world (knowledge map plan, job 1). Each carries the hash of its body as its ETag. */
        val lands = ConcurrentHashMap<String, String>()
        @Volatile var world: String? = null
        /** Each land and world request as (path and topic, its If-None-Match or empty), in order. */
        val mapRequests = CopyOnWriteArrayList<Pair<String, String>>()
        /** With [offline], each land and world request fails with 503, as a store that cannot answer. */
        @Volatile var offline = false
        private fun tagged(request: RecordedRequest, body: String?): MockResponse {
            val match = request.headers["If-None-Match"].orEmpty()
            mapRequests += (request.url.encodedPath + request.url.queryParameter("topic")?.let { "?$it" }.orEmpty()) to match
            if (offline) return MockResponse.Builder().code(503).build()
            body ?: return MockResponse.Builder().code(404).body("{}").build()
            val etag = "\"" + ContentStoreClient.sha256(body.toByteArray()) + "\""
            if (match == etag) return MockResponse.Builder().code(304).addHeader("ETag", etag).build()
            return MockResponse.Builder().addHeader("ETag", etag).addHeader("Content-Type", "application/json").body(body).build()
        }
        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    if (path == "/api/land") return tagged(request, lands[request.url.queryParameter("topic")])
                    if (path == "/api/world") return tagged(request, world)
                    if (path == "/api/course") {
                        courseRequests += JSONObject(checkNotNull(request.body).utf8())
                        if (courseDelayMs > 0) Thread.sleep(courseDelayMs)
                        return MockResponse.Builder().body(course ?: """{"course":null,"lessons":[]}""").build()
                    }
                    if (path == "/api/find" || path == "/api/contents") {
                        val body = JSONObject(checkNotNull(request.body).utf8())
                        val search = path == "/api/find"
                        if (refused(body, if (search) setOf("query", "lang", "age", "kinds", "limit") else setOf("ids", "lang", "age")))
                            return MockResponse.Builder().code(400).body("{}").build()
                        if (search) { finds += body; return reply(find(body.getString("query"))) }
                        val ids = body.getJSONArray("ids").let { list -> (0 until list.length()).map(list::getString) }
                        reads += ids
                        return reply(contents(ids))
                    }
                    if (path == "/api/lesson/pack") {
                        val body = JSONObject(checkNotNull(request.body).utf8())
                        if (body.has("q") == body.has("ids")) return MockResponse.Builder().code(400).body("{}").build()
                        body.optJSONArray("ids")?.let { list ->
                            val ids = (0 until list.length()).map(list::getString)
                            idRequests += ids
                            return MockResponse.Builder().body(packs(ids) ?: """{"subjects":[],"cards":[],"links":[],"views":[]}""").build()
                        }
                        val question = body.getString("q")
                        // The warm pack of the start of the voice mode is no question of the talk.
                        if (question == ContentStoreClient.WARM) return MockResponse.Builder().body("""{"subjects":[],"cards":[],"links":[],"views":[]}""").build()
                        questions += question
                        if (delayMs > 0) Thread.sleep(delayMs)
                        return MockResponse.Builder().body(answer(question) ?: """{"subjects":[],"cards":[],"links":[],"views":[]}""").build()
                    }
                    val hash = path.removePrefix("/api/files/")
                    val bytes = files.values.find { ContentStoreClient.sha256(it) == hash } ?: return MockResponse.Builder().code(404).build()
                    fileReads.merge(hash, 1, Int::plus)
                    return MockResponse.Builder().body(Buffer().write(bytes)).build()
                }
            }
            start()
        }
        val base: String get() = server.url("/").toString().removeSuffix("/")
        val requests: Int get() = server.requestCount
        override fun close() = server.close()
    }
}
