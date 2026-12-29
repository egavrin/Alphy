package com.alpha.assistant.courses

import android.content.Context
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.store.ContentStoreClient
import com.alpha.assistant.store.StoreAddress
import com.alpha.assistant.tools.ToolGenerationService
import com.alpha.assistant.tools.three.ThreeSceneAssets
import com.alpha.assistant.ui.SLIDE_SPEECH
import com.alpha.assistant.voice.ElevenChoice
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.SileroAccentor
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What makes the slides of a course: the model, its [key], and the Content Store of the [settings] with its [storeKey]. It has no screen, so a job in the background can use it. */
internal class CourseMaking(
    private val app: Context, private val provider: ChatProvider, val key: () -> String, private val settings: VoiceSettings,
    private val eleven: () -> ElevenChoice? = { null }, private val speech: ElevenVoice = SLIDE_SPEECH,
    private val storeKey: () -> String? = { null },
) {
    val ages: IntRange? get() = settings.listener.ages
    val material = CourseMaterial(::client, { age(settings.listener).coerceAtMost(AGE_MAX) }, ThreeSceneAssets(app)::importGenerated)

    private var opened: Pair<String, ContentStoreClient>? = null

    @Synchronized fun client(): ContentStoreClient? {
        val base = StoreAddress.base(settings.storeAddress) ?: return null
        opened?.takeIf { it.first == base }?.let { return it.second }
        return ContentStoreClient(base, File(app.cacheDir, "store-files"), storeKey).also { opened = base to it }
    }

    /** The same work with each model call through [other]. */
    fun through(other: ChatProvider) = CourseMaking(app, other, key, settings, eleven, speech, storeKey)

    /** The sounds of the courses of [database]. */
    fun voice(database: String) = CourseVoice(CourseSounds(app, database), eleven, speech) { SileroAccentor(app.assets) }

    val model: ChatProvider get() = provider

    /** With [spare] false, the calls that only make a slide better stay out. */
    fun controller(store: CourseStore, spare: () -> Boolean = { true }) = CourseController(store,
        CourseGeneration(ToolGenerationService(provider, SandboxClient(app)), { ages }, spare) { prompt, images, key, session ->
            provider.courseReply(CloudRequest(listOf(CloudTurn("user", prompt, images)), search = false, jsonObject = true), key, session, SCRIPT_REPLY_LIMIT)
        }, material,
        LessonWriter({ ages }, spare) { prompt, key, session ->
            provider.courseReply(CloudRequest(listOf(CloudTurn("user", prompt)), search = false, jsonObject = true), key, session, SCRIPT_REPLY_LIMIT)
        }, SlideSounds(voice(store.databaseName), PreparationLog(app, store.databaseName)))

    /** The last reader of all lessons of a course. */
    fun proof() = CourseProof({ ages }) { prompt, key, session ->
        provider.courseReply(CloudRequest(listOf(CloudTurn("user", prompt)), search = false, jsonObject = true, careful = true), key, session, SCRIPT_REPLY_LIMIT)
    }

    companion object {
        /** The store has courses up to this age. */
        const val AGE_MAX = 10
        /** A lesson of eight slides with its pictures has about 12,000 characters. */
        private const val SCRIPT_REPLY_LIMIT = 30_000

        fun age(listener: Listener) = when (listener) { Listener.CHILD_4_6 -> 5; Listener.CHILD_7_10, Listener.ADULT -> 8; Listener.TEEN -> 13 }
    }
}

/** One text answer with at most [limit] characters. */
internal suspend fun ChatProvider.courseReply(request: CloudRequest, key: String, session: CloudSession, limit: Int): String {
    var length = 0
    var completed: String? = null
    currentCoroutineContext().ensureActive()
    session.check()
    respond(key, request, session) { event ->
        currentCoroutineContext().ensureActive()
        session.check()
        when (event) {
            is CloudEvent.Text -> {
                check(event.value.length <= limit - length)
                length += event.value.length
            }
            is CloudEvent.RoundComplete -> {
                check(!event.hasToolCalls && completed == null && event.text.length <= limit)
                completed = event.text.trim().takeIf { it.isNotEmpty() } ?: error("Empty course reply.")
            }
            else -> error("Unexpected course response.")
        }
    }
    currentCoroutineContext().ensureActive()
    session.check()
    return checkNotNull(completed) { "The course reply did not complete." }
}
