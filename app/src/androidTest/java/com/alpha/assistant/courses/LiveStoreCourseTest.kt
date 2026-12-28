package com.alpha.assistant.courses

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.tools.agentAppAccepted
import com.alpha.assistant.tools.agentFixtureFinish
import com.alpha.assistant.tools.agentWrite
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.ui.PhoneVoiceSetup
import com.alpha.assistant.ui.ScriptedParts
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.ShellViewModel
import com.alpha.assistant.ui.SpeechRecord
import com.alpha.assistant.ui.VoicedParts
import com.alpha.assistant.ui.noCommand
import com.alpha.assistant.ui.phoneAudio
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.SileroVoice
import com.alpha.assistant.voice.SpeechSound
import com.alpha.assistant.voice.SpeechTrack
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * One lesson of the lesson mode that is made from the Content Store, for a screen record (tools/compose_acceptance/record-lesson.sh --course).
 * The chat model is the real one of the account. The slides are what that model draws, and no web search runs.
 *
 * Arguments (`run.py live-check --extra KEY=VALUE`): `storeRequest`, base64url of the UTF-8 request; `storeAddress`, the base of the store
 * (default: the store of the Mac from an emulator); `storeKey`, its access key (default: none); `storeListener`, a [Listener] name (default CHILD_4_6); `storeStayMs`, the pause after
 * the narration of each slide; `storeLessons`, how many lessons of the course the walk goes through (default 1); `storeEleven=true`, the paid voice of ElevenLabs when the host has its key; `storePicture=false`, a run for the words alone: a scripted painter draws, and the run ends when the course is ready; `storeCap`, the most HTTP calls of the chat model. The voice of the phone tells each slide. It writes
 * course-record.json, pictures, and the sound (speech.wav, speech.at) to live-check/<run id>.
 */
class LiveStoreCourseTest {
    @Test fun lesson() {
        var key: String? = null
        // The voice of the cloud is paid, so a run asks for it (`storeEleven=true`).
        val asked = InstrumentationRegistry.getArguments().getString("storeEleven") == "true"
        liveCheck("LiveStoreCourseTest", missing = { null }, model = { it.liveChatModel() }, eleven = if (asked) ({ key = it }) else null) { account, chosen ->
        val arguments = InstrumentationRegistry.getArguments()
        val request = arguments.getString("storeRequest")?.let { String(Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP)).trim() } ?: REQUEST
        val lessons = arguments.getString("storeLessons")?.toInt() ?: 1
        val cap = arguments.getString("storeCap")?.toInt() ?: CAP
        val words = arguments.getString("storePicture") == "false"
        val calls = AtomicInteger()
        val fixture = ShellFixture("live-store-course")
        key?.let { check(fixture.eleven.saveSearchKey(it).isSuccess) }
        val directory = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "live-check/" + arguments.getString("liveRunId"))
        val walk = StoreCourseWalk(ShellRobot("live-store-course"), fixture, directory, eleven = if (!asked) "off" else if (key == null) "not configured" else "on")
        val sound = SpeechRecord(directory, SileroVoice.SAMPLE_RATE)
        try {
            arguments.getString("storeKey")?.let { check(fixture.storeKeys.saveSearchKey(it).isSuccess) }
            VoiceSettings(fixture.context, fixture.voiceStore).apply {
                listener = arguments.getString("storeListener")?.let(Listener::valueOf) ?: Listener.CHILD_4_6
                storeAddress = arguments.getString("storeAddress") ?: "http://10.0.2.2:4747"
            }
            val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(chosen) },
                onHttpCall = { if (calls.incrementAndGet() > cap) throw CloudFailure("probe_cap", "The lesson used its chat calls.") })
            fixture.install(chat = walk.watched(object : ChatProvider {
                override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) =
                    if (words && request.slideNumber != null) emit(CloudEvent.Text(sketch(request)))
                    // Nobody has to look at the small drawing of a run for the words.
                    else if (words && request.turns.last().text.let { it.startsWith("You look at one picture") || it.startsWith("You check what one touch") }) emit(CloudEvent.RoundComplete("{\"faults\":[]}", false))
                    else cloud.respond(account.key, request, session, emit)
            }), phoneVoice = recordedNarration(fixture, ScriptedParts(), sound))
            fixture.launch().use {
                try { walk.play(checkNotNull(fixture.model), request, arguments.getString("storeStayMs")?.toLong() ?: STAY_MS, if (words) 0 else lessons) }
                finally { walk.write(calls.get()) }
            }
            // The record and the video stay. A course with a fault that its proofreader still sees, a course with a bare picture or a lost part of the request is not one to show.
            walk.faults(words).let { check(it.isEmpty()) { "The course has faults: $it" } }
            "${walk.slides.length()} slides, chat calls ${calls.get()} of $cap"
        } finally { sound.close(); walk.remove() }
        }
    }

    /** The same small drawing for each slide, with no model call. */
    private fun sketch(request: CloudRequest): String {
        val last = request.turns.last().text
        if (request.agentAppAccepted || "finish: REVIEW" in last) return JSONObject(agentFixtureFinish).apply { remove("checks") }.toString()
        val prompt = request.turns.first().text
        return agentWrite(drawing(Regex("touch\\\\*\":").containsMatchIn(prompt), checkNotNull(Regex("words\\\\*\":\\\\*\"([^\"\\\\]+)").find(prompt)).groupValues[1]).toString())
    }

    private companion object {
        const val REQUEST = "Сделай урок о том, почему идёт дождь"
        const val STAY_MS = 1_000L
        /** A guard, not a budget: the preparation has its own limit for each lesson, and it makes all lessons of the course. */
        const val CAP = 400
    }
}

/** The narration of the slides in the Silero voice of the phone, heard on the speaker and kept in [record]. [parts] keeps each spoken sentence. */
internal fun recordedNarration(fixture: ShellFixture, parts: ScriptedParts, record: SpeechRecord) = PhoneVoiceSetup({ phoneAudio() }, { parts }, noCommand(),
    slideParts = { VoicedParts(parts, fixture.context, ears = false) }, slideSound = {
        object : SpeechSound {
            private val track = SpeechTrack(SileroVoice.SAMPLE_RATE)
            override fun play(samples: ShortArray) { record.play(samples); track.play(samples) }
            override suspend fun finish() = track.finish()
            override fun stop() { track.stop(); record.flush() }
            override fun close() = track.close()
        }
    })

/** The number of the slide that an app agent request makes. The slide prompt can stand inside a JSON string of the request. */
internal val CloudRequest.slideNumber: Int? get() = if (generationStage != CloudGenerationStage.AGENT) null
    else Regex("""reachedSlideNumber\\*":(\d+)""").find(turns.first().text)?.groupValues?.get(1)?.toInt()

/**
 * Asks for a lesson in the chat as a person does, accepts its outline, and goes through each slide of the first lessons. The record holds the
 * request, the calls of the store, the outline with its sources, and for each slide its generation, its sources, and what the walk pressed.
 */
internal class StoreCourseWalk(private val robot: ShellRobot, private val fixture: ShellFixture, private val directory: File, private val eleven: String = "off") {
    private val record = JSONObject()
    val slides = JSONArray()
    /** The device time of the start and the end of each lesson, so that the record can be cut into one video for each. */
    private val stages = JSONArray()
    /** The device times of each wait for the model, so that the finished video can leave them out. */
    private val waits = JSONArray()
    /** The time that a slide with no narration stays, and that each lesson of the outline stays. */
    private var readMs = 0L
    private val made = sortedMapOf<Int, JSONObject>()
    private var model: ShellViewModel? = null
    @Volatile private var requests = 0
    /** The place of the button back on each slide of the walk, and of each drawing. */
    val places = mutableListOf<Rect>()
    val drawings = mutableListOf<Rect>()
    /** The plan is ready. A later text call reads or writes a narration. */
    @Volatile private var planned = false
    /** What the plan shows to the person. */
    var planTexts = emptyList<String>(); private set

    /** [provider] with the time and the model steps of each slide, by the slide number of its request. A slide is made before it shows. */
    fun watched(provider: ChatProvider) = object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            val number = request.slideNumber
            requests++
            val started = SystemClock.elapsedRealtime()
            val stage = if (request.chatDecision) "decisionMs" else "outlineMs"
            try { provider.respond(key, request, session, emit) } finally {
                val now = SystemClock.elapsedRealtime()
                synchronized(made) {
                    if (number == null) { if (request.generationStage == null && !planned) record.put(stage, now - started) }
                    else made.getOrPut(number) { JSONObject().put("startedMs", started).put("modelSteps", 0) }.let {
                        it.put("modelSteps", it.getInt("modelSteps") + 1).put("generationMs", now - it.getLong("startedMs"))
                    }
                }
            }
        }
    }

    fun play(model: ShellViewModel, request: String, stayMs: Long, lessons: Int = 1) {
        this.model = model
        readMs = if (stayMs < STAY_MS) stayMs else READ_MS
        val store = model.courseStore
        record.put("request", request).put("startedAt", System.currentTimeMillis())
        robot.waitFor(robot.text(R.string.composer_label))
        robot.edit(robot.text(R.string.composer_label), request)
        SystemClock.sleep(readMs)
        robot.click(robot.text(R.string.composer_send))
        val start = robot.text(R.string.course_prepare)
        val failed = robot.text(R.string.shell_course_plan_failed)
        fun planned() = waiting { robot.waitUntil(LONG_MS) { robot.find(start) != null || robot.find(failed) != null } }
        planned()
        if (robot.find(start) == null) {
            record.put("planRetried", true)
            robot.click(robot.text(R.string.shell_course_plan))
            robot.waitGone(failed)
            planned()
        }
        check(robot.find(start) != null) { "The outline did not come." }
        this.planned = true
        planTexts = robot.texts()
        picture("outline")
        // The viewer sees each lesson of the course before it opens. A title that does not come into view does not end the record.
        for (lesson in model.courseSetup?.outline?.outline?.lessons.orEmpty()) {
            try { robot.reveal(lesson.title, forward = null) } catch (_: AssertionError) { }
            SystemClock.sleep(readMs)
        }
        robot.click(start)
        robot.waitUntil { store.courses().size == 1 }
        val course = store.courses().single()
        record.put("topic", course.setup.topic).put("outline", JSONArray(course.outline.encode()))
        val told = course.outline.lessons.take(lessons)
        prepared(model, course)
        if (lessons == 0) {
            course.outline.lessons.flatMapIndexed { at, lesson -> lesson.slides.map { at to it } }.forEachIndexed { index, (at, plan) -> slides.put(row(index, at, plan, checkNotNull(store.slide(course.id, plan.id)).content)) }
            return
        }
        opened(robot.text(R.string.course_begin))
        val calls = requests
        val walked = told.flatMapIndexed { at, lesson -> lesson.slides.map { at to it } }
        val total = course.outline.steps().size
        walked.forEachIndexed { index, (at, plan) ->
            val position = robot.text(R.string.course_slide_position, index + 1, total)
            robot.waitUntil { robot.find(position)?.isVisibleToUser == true }
            quiet()
            val content = checkNotNull(store.slide(course.id, plan.id)).content
            val spec = parseCourseSpec(content, plan.kind)
            robot.awaitFrames(10)
            val row = row(index, at, plan, content)
            // A scene that does not open leaves the slide with no canvas. The record says so and goes on.
            nodes(JSONObject(content.uiJson)).firstOrNull { it.getString("type") == "canvas" }?.optString("text")?.let { canvas ->
                row.put("opened", try { robot.waitUntil { robot.texts().any { it.startsWith("$canvas.") || it == canvas } }; true } catch (_: AssertionError) { false })
            }
            slides.put(row)
            if (stages.length() == at) stages.put(JSONObject().put("lesson", at + 1).put("title", told[at].title)
                .put("startedAt", row.getLong("shownAt")))
            canvasBounds(content)?.let { drawings += it }
            // A picture of the host is read from its file after the slide opens.
            if (spec.generatedImages.isNotEmpty()) SystemClock.sleep(1_500)
            picture("slide-${index + 1}")
            told(stayMs, silent = !row.has("narration"))
            row.put("toldAt", System.currentTimeMillis())
            // A drawn slide goes on with no touch, so a control that the walk cannot use does not end the record.
            val pressed = try { press(plan, content) } catch (failure: Throwable) {
                if (plan.kind.requiresAnswer) throw failure
                row.put("pressFailed", failure.message)
                null
            }
            pressed?.let { row.put("pressed", it); robot.awaitFrames(10); if (!plan.kind.requiresAnswer) SystemClock.sleep(TOUCH_MS); picture("slide-${index + 1}-pressed") }
            if (pressed != null) told(stayMs, silent = false)
            if (plan == told[at].slides.last()) {
                // The viewer sees the end of the lesson before the header goes on to the next one.
                SystemClock.sleep(STAGE_MS)
                stages.getJSONObject(at).put("endedAt", System.currentTimeMillis())
            }
            quiet()
            if (index == walked.lastIndex && total > walked.size) return
            val next = when {
                index + 1 == total -> robot.text(R.string.course_finish)
                plan == told[at].slides.last() -> robot.text(R.string.course_next_lesson, at + 2)
                else -> robot.text(R.string.course_next)
            }
            robot.waitUntil { robot.find(next)?.isEnabled == true }
            places += robot.bounds(robot.text(R.string.course_slide_previous))
            robot.click(next)
        }
        robot.waitFor(robot.text(R.string.course_complete))
        check(requests == calls) { "The player made ${requests - calls} model calls." }
        record.put("complete", true)
    }

    /** What the record says of one slide: its plan, its words, and its voice. */
    private fun row(index: Int, at: Int, plan: CourseSlidePlan, content: CourseSlideContent): JSONObject {
        val spec = parseCourseSpec(content, plan.kind)
        val row = JSONObject().put("slide", index + 1).put("lesson", at + 1).put("kind", plan.kind.name).put("goal", plan.goal).put("shownAt", System.currentTimeMillis())
            .put("drawn", spec.surfaces.isNotEmpty()).put("bare", spec.surfaces.isNotEmpty() && bare(spec.source)).put("steps", JSONArray(plan.sources)).put("own", plan.own).put("source", spec.source.substringAfterLast("const SHEET"))
            .put("sources", JSONArray(content.sources.map { JSONObject().put("title", it.title).put("url", it.url) }))
        CourseNarration.read(spec, plan.kind)?.let { row.put("narration", JSONObject().put("text", it.text).put("after", it.after).put("correct", it.correct).put("wrong", it.wrong)) }
        row.put("words", StageParts(JSONObject(content.uiJson), JSONObject(content.stateJson)).words)
        CourseExercise.read(spec, plan.kind)?.let { row.put("question", it.prompt.question).put("options", JSONArray(it.prompt.options.map { option -> option.label })) }
        parseVisual(spec)?.let { row.put("route", it.first).put("views", JSONArray(it.second)) }
        plan.visual?.let { row.put("plannedRoute", it.route.wire) }
        return row
    }

    /** Stays until the voice has told its whole text, and then for [ms]. A slide with no voice stays for the time to read it. */
    private fun told(ms: Long, silent: Boolean) {
        SystemClock.sleep(if (silent) readMs else VOICE_START_MS)
        robot.waitUntil(TELLING_MS) { model?.slideVoice?.speaking != true }
        SystemClock.sleep(ms)
    }

    private fun waiting(wait: () -> Unit) {
        val from = System.currentTimeMillis()
        wait()
        waits.put(JSONObject().put("from", from).put("to", System.currentTimeMillis()))
    }

    /** Waits until the background job made the whole course. The learner looks at the card of the chat, and this wait is not in the finished video. */
    private fun prepared(model: ShellViewModel, course: CourseSnapshot) = waiting {
        val again = robot.text(R.string.course_prepare_again)
        val started = SystemClock.elapsedRealtime()
        fun state() = model.courseWork[course.id]?.state
        robot.waitUntil { state() != null }
        SystemClock.sleep(readMs)
        picture("preparing")
        repeat(2) { attempt ->
            robot.waitUntil(PREPARE_MS) { state() != CoursePrepared.State.RUNNING }
            if (state() == CoursePrepared.State.READY) return@repeat
            check(attempt == 0) { "The course is not ready: ${model.courseWork[course.id]}" }
            record.put("prepareRetried", true)
            robot.click(again)
            robot.waitUntil { state() == CoursePrepared.State.RUNNING }
            robot.waitUntil(PREPARE_MS) { state() != CoursePrepared.State.RUNNING }
        }
        check(state() == CoursePrepared.State.READY) { "The course is not ready: ${model.courseWork[course.id]}" }
        record.put("preparedMs", SystemClock.elapsedRealtime() - started)
    }

    private fun opened(begin: String) {
        robot.waitUntil { robot.find(begin) != null }
        SystemClock.sleep(readMs)
        picture("ready")
        robot.click(begin)
    }

    /** A made lesson never says that it is made. */
    private fun quiet() {
        val texts = robot.texts()
        for (id in listOf(R.string.course_next_preparing, R.string.course_generation_waiting, R.string.res_opening_lesson, R.string.course_slide_missing))
            check(robot.text(id) !in texts) { "The lesson shows «${robot.text(id)}»." }
    }

    /** One touch of the learner: the right option of a choice, or the first control of a drawn slide. Null for a slide with nothing to press. */
    private fun press(plan: CourseSlidePlan, content: CourseSlideContent): String? {
        CourseExercise.read(parseCourseSpec(content, plan.kind), plan.kind)?.let { exercise ->
            val key = JSONObject(JSONObject(parseCourseSpec(content, plan.kind).initialState).getString(EXERCISE_FIELD))
            fun label(id: String) = exercise.prompt.options.first { it.id == id }.label
            // The slide text can repeat a label, so the option is the match that a finger can press.
            fun choose(option: String) { robot.reveal(option); pressable(option) }
            val answer = when (plan.kind) {
                CourseSlideKind.CHOICE -> label(key.getString("correct")).also(::choose)
                CourseSlideKind.ORDER -> key.getJSONArray("correctOrder").let { ids -> List(ids.length()) { label(ids.getString(it)) } }.onEach(::choose).joinToString()
                else -> key.getJSONArray("accepted").getString(0).also { robot.edit(robot.text(R.string.course_answer_label), it) }
            }
            if (plan.kind != CourseSlideKind.CHOICE) choose(robot.text(R.string.course_check))
            val done = checkNotNull(model).courseStore
            robot.waitUntil { done.courses().first { course -> course.outline.steps().any { it.slide.id == plan.id } }.let { course -> course.progress.completedSlides > course.outline.steps().indexOfFirst { it.slide.id == plan.id } } }
            return answer
        }
        val control = controls(JSONObject(content.uiJson)).firstOrNull() ?: return null
        val label = control.optString("text")
        if (control.getString("type") != "slider") { robot.reveal(label); pressable(label); return label }
        drag(label)
        return label
    }

    /** Moves the slider [label] to its most, or to its least. */
    fun drag(label: String, most: Boolean = true) {
        val range = checkNotNull(search(label) { it.rangeInfo != null }) { "No slider $label" }
        range.performAction(AccessibilityAction.ACTION_SET_PROGRESS.id, Bundle().apply {
            putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, range.rangeInfo.run { if (most) max else min })
        })
    }

    fun pressable(label: String) {
        var node: AccessibilityNodeInfo? = null
        robot.waitUntil { node = search(label) { it.isClickable && it.isEnabled && it.isVisibleToUser }; node != null }
        check(robot.diagnostics.click(label, node))
    }

    /** The nearest ancestor with [accept] of a node that shows [label]. */
    private fun search(label: String, accept: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString()?.trimEnd() == label || node.contentDescription?.toString() == label)
                generateSequence(node) { it.parent }.firstOrNull(accept)?.let { return it }
            repeat(node.childCount) { visit(node.getChild(it))?.let { found -> return found } }
            return null
        }
        return visit(robot.diagnostics.freshRoot())
    }

    private fun controls(node: JSONObject) = nodes(node).filter { it.getString("type") in PRESSED && it.optString("text").isNotBlank() }

    private fun canvasBounds(content: CourseSlideContent): Rect? {
        val name = nodes(JSONObject(content.uiJson)).firstOrNull { it.getString("type") == "canvas" }?.optString("text") ?: return null
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? = if (node == null) null
            else node.takeIf { it.contentDescription?.startsWith("$name.") == true } ?: (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        return visit(robot.diagnostics.freshRoot())?.let { node -> Rect().also(node::getBoundsInScreen) }
    }

    private fun nodes(node: JSONObject): List<JSONObject> = listOf(node) +
        (node.optJSONArray("children")?.let { list -> (0 until list.length()).flatMap { nodes(list.getJSONObject(it)) } }.orEmpty())

    private fun picture(name: String) {
        check(directory.isDirectory || directory.mkdirs())
        robot.saveScreen(File(directory, "$name.png"))
    }

    fun write(httpCalls: Int? = null) {
        check(directory.isDirectory || directory.mkdirs())
        synchronized(made) {
            for (at in 0 until slides.length()) slides.getJSONObject(at).let { row ->
                made[row.getInt("slide")]?.let { row.put("generationMs", it.opt("generationMs")).put("modelSteps", it.getInt("modelSteps")) }
            }
            record.put("storeCalls", JSONArray(model?.courseMaterial?.calls.orEmpty())).put("storeGaps", JSONArray(model?.courseMaterial?.gaps.orEmpty())).put("explanation", model?.courseMaterial?.explanation).put("missingParts", JSONArray(model?.courseMaterial?.missing.orEmpty())).put("unexplained", JSONArray(model?.courseMaterial?.unexplained.orEmpty())).put("stages", stages).put("waits", waits).put("slides", slides).put("httpCalls", httpCalls)
            model?.courseStore?.let { store -> store.courses().singleOrNull()?.let { record.put("preparation", PreparationLog(fixture.context, store.databaseName).read(it.id)).put("eleven", eleven) } }
            record.put("proofread", record.optJSONObject("preparation")?.optJSONObject(PreparationLog.PROOFREAD))
            record.put("interactive", record.optJSONObject("preparation")?.optJSONObject(PreparationLog.INTERACTIVE))
            for (name in listOf(PreparationLog.ELEVEN_REQUESTS, PreparationLog.ELEVEN_CHARACTERS)) record.put(name, record.optJSONObject("preparation")?.optInt(name) ?: 0)
            File(directory, "course-record.json").writeText(record.toString(2))
        }
    }

    /** What makes the course unfit to show: a drawn slide with only its place (not in a text pass, [words]), and parts of the request with no lesson. */
    fun faults(words: Boolean): List<String> = model?.courseMaterial?.missing.orEmpty().map { "no lesson for «$it»" } +
        (record.optJSONObject("proofread")?.optJSONArray("open")?.let { open -> List(open.length()) { "proofread: ${open.getString(it)}" } } ?: listOf("nobody read the whole course")) +
        (record.optJSONObject("interactive")?.optJSONArray("open")?.let { open -> List(open.length()) { "interactive: ${open.getString(it)}" } } ?: listOf("nobody checked the touches")) +
        if (words) emptyList() else (0 until slides.length()).map(slides::getJSONObject).filter { it.optBoolean("bare") }.map { "slide ${it.getInt("slide")} has only its place" }

    fun remove() {
        CoursePreparations.forget(fixture.context, "${fixture.store.databaseName}-courses.db")
        fixture.remove()
        for (part in listOf("courses", "memory")) fixture.context.deleteDatabase("${fixture.store.databaseName}-$part.db")
    }

    private companion object {
        const val LONG_MS = 600_000L
        const val STAY_MS = 1_000L
        const val READ_MS = 3_000L
        /** The limit of the preparation, and the time of its last call. */
        const val PREPARE_MS = 47 * 60_000L
        const val STAGE_MS = 3_000L
        const val VOICE_START_MS = 500L
        /** The change after a touch takes 3 to 4 seconds. */
        const val TOUCH_MS = 4_000L
        const val TELLING_MS = 90_000L
        val PRESSED = setOf("button", "toggle", "checkbox", "slider")
    }
}
