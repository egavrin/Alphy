package com.alpha.assistant.courses

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.util.Log
import androidx.core.content.edit
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiModels
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.cloudKey
import com.alpha.assistant.cloud.serviceKey
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.memory.AgentJobs
import com.alpha.assistant.memory.AgentStopReceiver
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.tools.agent.AppSteps
import com.alpha.assistant.tools.agent.TouchCheck
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.elevenChoice
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** How far the slides of a course of the store are. [ready] slides of [total] are made. */
internal data class CoursePrepared(val state: State, val ready: Int, val total: Int, val lesson: Int, val lessons: Int, val playable: Boolean) {
    enum class State { RUNNING, READY, STOPPED, FAILED }
}

/** The course is made of the material of the Content Store. Such a course is made whole before it plays, and its player never makes a slide. */
internal val CourseOutline.stored: Boolean get() = lessons.any { lesson -> lesson.slides.any { it.sources.isNotEmpty() } }

/** What a preparation used and where it stands, for each course. It outlives the process, so a run that goes on keeps its limits. */
internal class PreparationLog(context: Context, database: String) {
    private val prefs = context.getSharedPreferences("course-preparation-$database", Context.MODE_PRIVATE)

    fun read(course: String): JSONObject? = prefs.getString(course, null)?.let(::JSONObject)
    @Synchronized fun change(course: String, work: JSONObject.() -> Unit) = prefs.edit(commit = true) { putString(course, (read(course) ?: JSONObject()).apply(work).toString()) }
    /** The courses that wait for a run, the oldest first. */
    fun wanted(): List<String> = prefs.all.keys.mapNotNull { id -> read(id)?.takeIf { it.optString(STATE) == WANTED }?.let { id to it.optLong(AT) } }.sortedBy { it.second }.map { it.first }

    companion object {
        const val STATE = "state"
        const val WANTED = "wanted"
        const val STOPPED = "stopped"
        const val FAILED = "failed"
        const val DONE = "done"
        const val AT = "at"
        const val MS = "ms"
        const val CALLS = "calls"
        const val SCRIPTS = "scripts"
        const val ELEVEN_REQUESTS = "elevenRequests"
        const val ELEVEN_CHARACTERS = "elevenCharacters"
        const val NOTES = "notes"
        /** What the proofreader of the whole course found, "faults", and what the program still sees after the repair, "open". */
        const val PROOFREAD = "proofread"
        const val LINKS = "links"
        /** The slides whose touch or guess was done by the host, "checked", what was wrong, "faults", and what stays so after one repair, "open". */
        const val INTERACTIVE = "interactive"
    }
}

/**
 * Makes a course: first the text of each lesson with its reader, then one reading of all of them, and then the pictures of each lesson in its order.
 * It has no screen and no job, so any host can run it. A run goes on from the first slide that is not made, with the text that is written.
 */
internal class CoursePreparation(
    private val store: CourseStore, private val making: CourseMaking, private val log: PreparationLog, private val changed: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The model calls of the present lesson. */
    private var used = 0
    private var left = 0

    /** A call that only makes a slide better needs room for the slides that are still to write. */
    private fun spare() = used + left * CALLS_FOR_A_SLIDE < LESSON_CALLS

    private val counted = making.through(object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (used >= LESSON_CALLS) throw CloudFailure("course_calls", "The lesson used its $LESSON_CALLS model calls.")
            used++
            making.model.respond(key, request, session, emit)
        }
    })
    val controller = counted.controller(store, ::spare)
    private val voice = making.voice(store.databaseName)

    /** True when every slide is made. A cancelled run keeps what it has and goes on later. */
    suspend fun run(courseId: String): Boolean {
        val started = now()
        val before = log.read(courseId)?.optLong(PreparationLog.MS) ?: 0
        val session = CloudSession()
        try {
            val done = withTimeoutOrNull((COURSE_MS - before).coerceAtLeast(1)) {
                coroutineScope {
                    // An HTTP read does not see a cancelled coroutine, so the session closes its connection.
                    val guard = launch { try { awaitCancellation() } finally { session.cancel() } }
                    try { all(courseId, session) } finally { guard.cancel() }
                }
            }
            if (done == null) Log.w(TAG, "course preparation used its ${COURSE_MS / 60_000} minutes")
            return done == true
        } finally {
            log.change(courseId) { put(PreparationLog.MS, before + now() - started) }
        }
    }

    private suspend fun all(courseId: String, session: CloudSession): Boolean {
        val key = making.key()
        voice.sounds.keepOnly(store.courses().mapTo(HashSet()) { it.id })
        while (true) {
            val course = store.course(courseId) ?: return false
            try {
                val scripts = texts(course, key, session)
                // A course with nothing to touch has an empty record, and not none.
                if (log.read(courseId)?.optJSONObject(PreparationLog.INTERACTIVE)?.optLong("revision", -1) != course.outlineRevision)
                    log.change(courseId) { put(PreparationLog.INTERACTIVE, JSONObject().put("revision", course.outlineRevision).put("checked", JSONArray()).put("faults", JSONArray()).put("open", JSONArray())) }
                for (lesson in course.outline.lessons) scripts[lesson.id]?.let { lesson(course, lesson, it, key, session) }
                log.read(courseId)?.let { Log.i(TAG, "course voice requests=${it.optInt(PreparationLog.ELEVEN_REQUESTS)} characters=${it.optInt(PreparationLog.ELEVEN_CHARACTERS)}") }
                return true
            } catch (stale: CourseStoreException) {
                // The person changed the plan while a slide was made. The new plan starts from its first slide that is not made.
                if (stale.reason != CourseRejection.STALE_REVISION) throw stale
            }
        }
    }

    private fun id(course: CourseSnapshot, lesson: CourseLessonPlan) = "${course.outlineRevision}:${lesson.id}"

    /** The numbers of the slides of [lesson] in the course that are still to make. */
    private fun missing(course: CourseSnapshot, lesson: CourseLessonPlan): List<Int> = course.outline.steps().let { steps ->
        steps.indices.filter { steps[it].lessonId == lesson.id && it >= course.progress.completedSlides && !loads(course.id, steps[it]) }
    }

    /** [work] with its model calls counted for [id], also when it goes on in a later run. [slides] are still to make in it. */
    private suspend fun <T> counting(course: CourseSnapshot, id: String, slides: Int, work: suspend () -> T): T {
        used = log.read(course.id)?.optJSONObject(PreparationLog.CALLS)?.optInt(id) ?: 0
        left = slides
        try { return work() } finally {
            log.change(course.id) { put(PreparationLog.CALLS, (optJSONObject(PreparationLog.CALLS) ?: JSONObject()).put(id, used)) }
            Log.i(TAG, "model calls=$used for $id")
        }
    }

    /** The texts of all lessons that still have a slide to make, read as a whole. No picture is painted before them, so a repair costs none. */
    private suspend fun texts(course: CourseSnapshot, key: String, session: CloudSession): Map<String, LessonScript> {
        making.material.explanation(course.setup.goal)?.let { links -> log.change(course.id) { put(PreparationLog.LINKS, links) } }
        val written = LinkedHashMap<String, LessonScript>()
        for (lesson in course.outline.lessons) {
            val missing = missing(course, lesson).ifEmpty { continue }
            written[lesson.id] = counting(course, id(course, lesson), missing.size) { script(course, lesson, id(course, lesson), written, key, session) }
        }
        val before = log.read(course.id)?.optJSONObject(PreparationLog.PROOFREAD)
        if (written.isEmpty() || before?.optInt("revision", -1) == course.outlineRevision.toInt()) return written
        // A course that the learner is already in goes on: its first lessons are told, and a part of a course cannot be read against the request.
        if (written.size < course.outline.lessons.size || course.outline.lessons.any { missing(course, it).size < it.slides.size }) return written
        counting(course, "${course.outlineRevision}:proof", 0) { proofread(course, written, key, session) }
        return written
    }

    /**
     * Lets one reader hear all of [written] one time, and the writer of each lesson repair the slides that it names one time. After that only the program
     * checks: the links of the plan, a part of the request that no slide got, and the form of each repaired text. What it finds goes to the record.
     */
    private suspend fun proofread(course: CourseSnapshot, written: LinkedHashMap<String, LessonScript>, key: String, session: CloudSession) {
        val lessons = course.outline.lessons
        val links = log.read(course.id)?.optJSONObject(PreparationLog.LINKS)
        val language = StoreCalls.scriptLanguage("${course.setup.topic} ${course.setup.goal}")
        val faults = try { counted.proof().read(course, lessons.map { written.getValue(it.id) }, links, language, key, session) } catch (cancel: CancellationException) { throw cancel } catch (failure: Exception) {
            session.check()
            // A course that nobody could read has no record of it, so a later run reads it.
            Log.w(TAG, "course not proofread: ${failure.javaClass.simpleName} ${failure.message?.take(200)}")
            return
        }
        Log.i(TAG, "course proofread faults=${faults.size} ${faults.joinToString(" | ").take(600)}")
        val open = links?.let { CourseOutlineService.unclosed(it, course.setup) + listOfNotNull(it.getJSONArray("parts").length().takeIf { parts -> parts > lessons.size }?.let { parts -> "part: the request has $parts parts, and the course has ${lessons.size} lessons" }) }.orEmpty().toMutableList()
        for ((at, own) in faults.filter { it.lesson != null }.groupBy { it.lesson!! }.toSortedMap()) {
            val lesson = lessons[at]
            val (script, left) = controller.repair(course, lesson.id, scene(lessons.take(at), written), written, own.map { "slide ${it.slide!! + 1}: ${it.text}" }, key, session)
            written[lesson.id] = script
            open += left.map { "${at + 1}.${it.removePrefix("slide ")}".replaceFirst(":", "") }
        }
        // An absent part that the reader gave to a slide was repaired there. One that no slide got stays absent.
        if (faults.none { it.lesson != null && it.kind == CourseProof.PART }) open += faults.filter { it.lesson == null }.map { it.toString() }
        log.change(course.id) {
            val scripts = optJSONObject(PreparationLog.SCRIPTS) ?: JSONObject()
            for (lesson in lessons) scripts.put(id(course, lesson), written.getValue(lesson.id).json())
            put(PreparationLog.SCRIPTS, scripts)
            put(PreparationLog.PROOFREAD, JSONObject().put("revision", course.outlineRevision).put("faults", JSONArray(faults.map { it.toString() })).put("open", JSONArray(open)))
        }
    }

    private fun scene(before: List<CourseLessonPlan>, written: Map<String, LessonScript>) = before.lastOrNull()?.let { written[it.id]?.scene }.orEmpty()

    private suspend fun lesson(course: CourseSnapshot, lesson: CourseLessonPlan, text: LessonScript, key: String, session: CloudSession) {
        val steps = course.outline.steps()
        val missing = missing(course, lesson)
        counting(course, id(course, lesson), missing.size) {
            var script = if (text.sheet != null) text else controller.sheeted(text, log.read(course.id)?.optJSONObject(PreparationLog.SCRIPTS)?.optJSONObject(LAST_SHEET), key, session).also { made ->
                log.change(course.id) { getJSONObject(PreparationLog.SCRIPTS).put(id(course, lesson), made.json()).put(LAST_SHEET, made.sheet) }
            }
            sound(course, script)
            for (index in missing) {
                val slide = steps[index].slide
                val content = try { controller.prepare(course, index, script, key, session) } catch (failure: CourseWorkflowException) {
                    // A second try costs less than a course that stops at one bad answer.
                    Log.w(TAG, "slide ${index + 1} again: ${failure.reason}")
                    controller.prepare(course, index, script, key, session)
                }
                val (told, checked) = interactive(course, lesson, index, script, content, key, session)
                script = told
                store.savePrepared(course.id, course.outlineRevision, slide.id, checked, replace = true)
                left--
                changed()
            }
        }
    }

    /** The text of [lesson], written one time and kept, so that a run that goes on tells the same story. */
    private suspend fun script(course: CourseSnapshot, lesson: CourseLessonPlan, id: String, written: Map<String, LessonScript>, key: String, session: CloudSession): LessonScript {
        val kept = log.read(course.id)?.optJSONObject(PreparationLog.SCRIPTS)
        kept?.optJSONObject(id)?.let { return LessonScript.parse(it, lesson.slides.map { slide -> slide.kind }) }
        val scene = kept?.optString(LAST_SCENE).orEmpty()
        val (script, notes) = controller.script(course, lesson.id, scene, written, key, session)
        log.change(course.id) {
            put(PreparationLog.SCRIPTS, (optJSONObject(PreparationLog.SCRIPTS) ?: JSONObject()).put(id, script.json()).put(LAST_SCENE, script.scene))
            put(PreparationLog.NOTES, (optJSONObject(PreparationLog.NOTES) ?: JSONObject()).put(id, notes))
        }
        return script
    }

    /** The sound of [script], made before its pictures, because its text does not change after this. */
    /**
     * A step of its own after a slide is made, and before the next picture starts from it: the host does what the learner does there, and one reader compares
     * the screen before and after with what the voice says. What they find is repaired one time: a picture by its painter, a guess by the writer of its words.
     * Then only the host looks again, and what stays goes to the record.
     */
    private suspend fun interactive(course: CourseSnapshot, lesson: CourseLessonPlan, index: Int, script: LessonScript, made: CourseSlideContent, key: String, session: CloudSession): Pair<LessonScript, CourseSlideContent> {
        val kind = course.outline.steps()[index].slide.kind
        val at = lesson.slides.indexOfFirst { it.id == course.outline.steps()[index].slide.id }
        val name = "${course.outline.lessons.indexOf(lesson) + 1}.${at + 1}"
        if (kind != CourseSlideKind.CHOICE && (script.slides[at].touch.isEmpty() || parseCourseSpec(made, kind).surfaces.isEmpty())) return script to made
        val faults = mutableListOf<String>()
        val open = mutableListOf<String>()
        var told = script
        var content = made
        suspend fun <T> attempt(what: String, other: T, work: suspend () -> T): T = try { work() } catch (cancel: CancellationException) { throw cancel } catch (failure: Exception) {
            session.check()
            other.also { open += "$what: ${AppSteps.failureText(failure).take(200)}" }
        }
        suspend fun read(play: TouchCheck.Result) = play.image?.let { attempt("nobody compared the frames", emptyList()) { controller.touchFaults(told.slides[at], it, key, session) } }.orEmpty()
        // A busy sandbox is no fault of the slide, so the host tries a second time.
        val play = attempt("the host could not touch it", null) {
            try { controller.touch(course, index, made) } catch (cancel: CancellationException) { throw cancel } catch (failure: Exception) {
                Log.w(TAG, "touch of $name again: ${AppSteps.failureText(failure).take(200)}")
                controller.touch(course, index, made)
            }
        }
        // A guess with no picture behind it has nothing that a reader can compare.
        if (play != null && play.image == null && play.faults.isEmpty()) return script to made
        if (play != null) {
            val said = if (play.faults.isEmpty()) read(play) else emptyList()
            faults += play.faults + said
            if (faults.isNotEmpty()) attempt("its repair could not be used", Unit) {
                if (kind == CourseSlideKind.CHOICE) {
                    val (again, left) = controller.repair(course, lesson.id, script.scene, mapOf(lesson.id to script), faults.map { "slide ${at + 1}: $it" }, key, session)
                    told = LessonScript(again.scene, again.slides, script.sheet)
                    open += left.map { it.substringAfter(": ") }
                    content = controller.prepare(course, index, told, key, session)
                    sound(course, told)
                    log.change(course.id) { getJSONObject(PreparationLog.SCRIPTS).put(id(course, lesson), told.json()) }
                } else {
                    val new = controller.prepare(course, index, script, key, session, CourseGeneration.Again(LessonSheet.into(parseCourseSpec(made, kind).source, JSONObject()), faults.toList()))
                    val second = controller.touch(course, index, new)
                    // A picture that the host accepted never gives its place to one that it refuses.
                    if (play.faults.isEmpty() && second.faults.isNotEmpty()) open += said else {
                        content = new
                        open += second.faults
                        // The reader has not seen a touch that did not work. Its one reading comes now.
                        if (play.faults.isNotEmpty() && second.faults.isEmpty()) open += read(second)
                    }
                }
            }
        }
        Log.i(TAG, "interactive $name faults=${faults.size} open=${open.size} ${(faults + open).joinToString(" | ").take(600)}")
        log.change(course.id) {
            val old = getJSONObject(PreparationLog.INTERACTIVE)
            // A slide that is made again has only its last check.
            fun put(field: String, new: List<String>) = old.put(field, JSONArray(old.optJSONArray(field)?.let { list -> List(list.length(), list::getString) }.orEmpty().filter { it.substringBefore(' ') != name } + new))
            put("checked", listOf(name)); put("faults", faults.map { "$name $it" }); put("open", open.map { "$name $it" })
            put(PreparationLog.INTERACTIVE, old)
        }
        return told to content
    }

    private suspend fun sound(course: CourseSnapshot, script: LessonScript) {
        val spent = log.read(course.id)?.optInt(PreparationLog.ELEVEN_CHARACTERS) ?: 0
        val made = voice.make(course.id, script.slides.flatMap { it.narration.texts },
            StoreCalls.scriptLanguage("${course.setup.topic} ${course.setup.goal}"), ELEVEN_COURSE - spent)
        if (made.requests == 0) return
        log.change(course.id) {
            put(PreparationLog.ELEVEN_REQUESTS, optInt(PreparationLog.ELEVEN_REQUESTS) + made.requests)
            put(PreparationLog.ELEVEN_CHARACTERS, spent + made.characters)
        }
    }

    private fun loads(courseId: String, step: CourseStep) = store.slide(courseId, step.slide.id)?.let { runCatching { checkSavedSlide(step, it.content) }.isSuccess } == true

    companion object {
        /** Guards against a run with no end, not budgets: a usual lesson uses about a third. */
        const val LESSON_CALLS = 120
        const val COURSE_MS = 60 * 60_000L
        /** The characters of one course that go to ElevenLabs. A course of three lessons has about 6,000. */
        const val ELEVEN_COURSE = 40_000
        /** What a slide needs at least: its writing, and one repair. */
        private const val CALLS_FOR_A_SLIDE = 2
        private const val LAST_SCENE = "scene"
        private const val LAST_SHEET = "sheet"
        private const val TAG = "AlphyStore"
    }
}

/**
 * The preparations of this phone, one course at a time, as one job of Android. [start] is the only entry: a screen calls it after the person agreed,
 * and a run in the background can call it for a course that it made. The saved slides are the result, so a job that Android stops goes on later.
 */
internal object CoursePreparations {
    private const val SLOT = 1
    private const val NOTICE = 7202
    private const val DATABASE = "database"

    private val hosts = ConcurrentHashMap<String, CourseMaking>()
    /** It grows with each made slide and each start and end. */
    private val ticks = MutableStateFlow(0)
    val changes: StateFlow<Int> = ticks.asStateFlow()
    @Volatile private var running: Pair<String, Job>? = null

    /** The work of an open app, for the jobs of [database] in this process. A process with no screen makes its own. */
    fun host(context: Context, database: String, making: CourseMaking) {
        hosts[database] = making
        if (PreparationLog(context, database).wanted().isNotEmpty() && scheduler(context).getPendingJob(SLOT) == null) schedule(context, database)
    }

    fun start(context: Context, database: String, courseId: String) {
        PreparationLog(context, database).change(courseId) {
            put(PreparationLog.STATE, PreparationLog.WANTED).put(PreparationLog.AT, System.currentTimeMillis())
            // The person asks again, so the limits start again. What is made and read stays.
            remove(PreparationLog.MS); remove(PreparationLog.CALLS)
        }
        // A job that runs takes the course when it is done with the others.
        if (running == null) schedule(context, database)
        changed()
    }

    fun stop(context: Context, database: String, courseId: String) {
        PreparationLog(context, database).change(courseId) { if (optString(PreparationLog.STATE) == PreparationLog.WANTED) put(PreparationLog.STATE, PreparationLog.STOPPED) }
        running?.takeIf { it.first == courseId }?.second?.cancel()
        changed()
    }

    /** Null for a course that is not from the store: its player makes its slides. */
    fun status(context: Context, database: String, store: CourseStore, course: CourseSnapshot): CoursePrepared? {
        if (!course.outline.stored) return null
        val made = store.slideIds(course.id)
        val steps = course.outline.steps()
        val at = steps.indexOfFirst { it.slide.id !in made }
        val here = steps.getOrNull(course.progress.completedSlides)
        val saved = PreparationLog(context, database).read(course.id)
        val wanted = saved?.optString(PreparationLog.STATE)
        val state = if (at < 0 && wanted != PreparationLog.WANTED) PreparationLog.DONE else wanted
        return CoursePrepared(when (state) {
            PreparationLog.DONE -> CoursePrepared.State.READY
            PreparationLog.WANTED -> CoursePrepared.State.RUNNING
            PreparationLog.FAILED -> CoursePrepared.State.FAILED
            else -> CoursePrepared.State.STOPPED
        }, steps.count { it.slide.id in made }, steps.size,
            if (at < 0) course.outline.lessons.size else course.outline.lessons.indexOfFirst { it.id == steps[at].lessonId } + 1, course.outline.lessons.size,
            playable = here == null || steps.filter { it.lessonId == here.lessonId }.all { it.slide.id in made })
    }

    private fun changed() = ticks.update { it + 1 }

    private fun scheduler(context: Context) = context.getSystemService(JobScheduler::class.java).forNamespace("alphy.courses")

    private fun schedule(context: Context, database: String) {
        fun job(byPerson: Boolean) = JobInfo.Builder(SLOT, ComponentName(context, CourseJobService::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setUserInitiated(byPerson).setPersisted(true).setExtras(PersistableBundle().apply { putString(DATABASE, database) }).build()
        // Android lets a job run for a long time only when the person asked for it on an open screen. Another job stops after some minutes and goes on later.
        val placed = try { scheduler(context).schedule(job(true)) == JobScheduler.RESULT_SUCCESS } catch (_: RuntimeException) { false }
        if (!placed) check(scheduler(context).schedule(job(false)) == JobScheduler.RESULT_SUCCESS)
    }

    suspend fun execute(context: Context, params: JobParameters, show: (Notification) -> Unit): Unit = withContext(Dispatchers.IO) {
        val database = params.extras.getString(DATABASE) ?: return@withContext
        val log = PreparationLog(context, database)
        if (log.wanted().isEmpty()) return@withContext
        val making = hosts[database] ?: SecureKeyStore(context).let { keys ->
            CourseMaking(context, CloudChatProvider(keys, AiModels(context), SecureKeyStore.exa(context), AgentJobs.endpoints(context)), { keys.cloudKey(context) }, VoiceSettings(context),
                { elevenChoice(VoiceSettings(context), SecureKeyStore.eleven(context)) }, storeKey = SecureKeyStore.contentStore(context)::serviceKey)
        }
        CourseStore(context, database).use { store ->
            while (true) {
                val id = log.wanted().firstOrNull() ?: break
                fun tell() { store.course(id)?.let { status(context, database, store, it) }?.let { show(notice(context, database, id, it)) }; changed() }
                val work = launch {
                    val state = try {
                        if (CoursePreparation(store, making, log, ::tell).run(id)) PreparationLog.DONE else PreparationLog.FAILED
                    } catch (cancel: CancellationException) { throw cancel } catch (failure: Exception) {
                        Log.w("AlphyStore", "course preparation failed: ${failure.javaClass.simpleName} ${failure.message?.take(200)}")
                        PreparationLog.FAILED
                    }
                    log.change(id) { if (optString(PreparationLog.STATE) == PreparationLog.WANTED) put(PreparationLog.STATE, state) }
                }
                running = id to work
                try { tell(); work.join() } finally { running = null }
                // [stop] ends only this course. A stop of the job itself ends this loop here.
                if (work.isCancelled) log.change(id) { if (optString(PreparationLog.STATE) == PreparationLog.WANTED) put(PreparationLog.STATE, PreparationLog.STOPPED) }
                changed()
                if (log.read(id)?.optString(PreparationLog.STATE) == PreparationLog.DONE && AgentJobs.noticesAllowed(context))
                    context.getSystemService(NotificationManager::class.java).notify(NOTICE + 1,
                        AgentJobs.quiet(context, R.string.course_ready_notice).setAutoCancel(true).setContentIntent(open(context)).build())
            }
        }
    }

    /** The notice names no theme, as each notice of the work of Alphy. */
    private fun notice(context: Context, database: String, id: String, at: CoursePrepared): Notification {
        val stop = PendingIntent.getBroadcast(context, NOTICE, Intent(context, AgentStopReceiver::class.java).putExtra(AgentStopReceiver.COURSE, id)
            .putExtra(AgentStopReceiver.DATABASE, database), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return AgentJobs.quiet(context, R.string.course_preparing_notice).setOngoing(true).setOnlyAlertOnce(true)
            .setContentText(context.getString(R.string.course_made, at.ready, at.total)).setProgress(at.total, at.ready, false).setContentIntent(open(context))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.agent_stop), stop).build()).build()
    }

    private fun open(context: Context) = PendingIntent.getActivity(context, NOTICE, context.packageManager.getLaunchIntentForPackage(context.packageName)!!,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Ends the work on [database] and forgets it, for a database that goes away. */
    fun forget(context: Context, database: String) {
        stopAll(context, database)
        hosts.remove(database)
        context.deleteSharedPreferences("course-preparation-$database")
        CourseSounds(context, database).keepOnly(emptySet())
    }

    /** The person ended the job in the list of Android, so no course goes on by itself. */
    fun stopAll(context: Context, database: String) { PreparationLog(context, database).run { wanted().forEach { stop(context, database, it) } } }

    fun database(params: JobParameters): String? = params.extras.getString(DATABASE)
    const val NOTICE_ID = NOTICE
}

class CourseJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var active: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        active = scope.launch {
            try {
                CoursePreparations.execute(applicationContext, params) { setNotification(params, CoursePreparations.NOTICE_ID, it, JOB_END_NOTIFICATION_POLICY_REMOVE) }
            } finally { if (active === coroutineContext[Job]) jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val user = params.stopReason == JobParameters.STOP_REASON_USER
        active.also { active = null }?.cancel()
        if (user) CoursePreparations.database(params)?.let { CoursePreparations.stopAll(applicationContext, it) }
        // The made slides are saved, so the next run goes on from them.
        return !user && params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
