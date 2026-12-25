package com.alpha.assistant.voice

import org.json.JSONArray

/**
 * The one interface between the bridge and an engine of the voice mode (split voice design, section 9). The GPT-Live session
 * ([LiveVoiceSession]) and the engine on the phone ([PhoneVoiceEngine]) implement it. The engine calls [LiveVoiceHost], and the bridge and
 * the screens call this. Every call runs on the main thread. The state members are Compose state.
 */
internal interface VoiceEngine {
    val active: Boolean
    val phase: LivePhase
    val level: Float
    /** The normalized level of audio at the speaker, from 0 to 1. */
    val playbackLevel: Float get() = 0f
    val playbackAudible: Boolean get() = playbackLevel > 0f
    /** The microphone can supply audio to this engine. */
    val microphoneActive: Boolean get() = false
    /** The end status. It is empty while the mode runs. */
    val status: String
    /** A short note while the mode runs, such as a reply that the voice cannot say (Alpha 51, R2), or empty. */
    val note: String get() = ""
    /** A hand-off of the newest turn started its web search (Alpha 51, F4). */
    fun searchStarted() {}
    /** The reply of the newest turn asks the person back (a clarify), so the next turn continues the same request (Alpha 52, L2). */
    fun replyAsks() {}
    /** The voice can say [text]. A walk of a scene goes on only with a sentence that it can say (Alpha 52, L4). */
    fun sayable(text: String): Boolean = true
    /** The end status is a key error, so the chat offers «Сервис ИИ». */
    val settingsRequired: Boolean
    val userSpeaking: Boolean
    /** The microphone button state. */
    val userMuted: Boolean
    /** The words of the current or the last reply. */
    val speech: String
    /** The count of host texts sent in this mode. */
    val texts: Int
    /** The decisions on each phrase of the person are on. */
    val classifierOn: Boolean
    /** Alphy speaks now, or holds a reply that can go on. */
    val speaksNow: Boolean
    /** The engine works only with an OpenAI account, so another provider ends it. */
    val openAiOnly: Boolean get() = false

    /** [firstSpeech]: an assistant button start. [triggers]: the questions of the classifier, or null for none. */
    fun start(host: LiveVoiceHost, firstSpeech: Boolean = false, triggers: JSONArray? = null)
    fun mute(muted: Boolean)
    /** A screen or an app that Alphy opened is in front. */
    fun away(away: Boolean)
    /** A touch on the stage starts ([down]) or ends: the microphone sound does not count for its time. */
    fun touch(down: Boolean)
    /** A sound of a screen plays for [ms]: the microphone sound does not count for its time. */
    fun sound(ms: Long)
    /** A result of the hand-off [delegationId]. It returns the client event id of the text. */
    fun commentary(delegationId: String, text: String): String
    /** A text of the host with no open hand-off, or for [delegationId]. */
    fun thinking(text: String, delegationId: String? = null)
    /** Runs [fire] when the first sentence after [armedNanos] starts to sound. */
    fun onsetAfter(armedNanos: Long, fire: () -> Unit)
    fun cancelOnset()
    /** Drops [sentence] once. */
    fun skip(sentence: String)
    /** The scene item of the classifier: its client event id, or null when the classifier is off. */
    fun createItem(text: String): String?
    /** Replaces the classifier questions with the [hint] that waits and the two [options] of an offer of two. */
    fun updateTriggers(hint: String?, options: List<String> = emptyList())
    fun deleteItem(itemId: String)
    fun stop(status: String = "")
    /** Counts the time with no speech again. */
    fun countSilence()
    /** Stop only the current reply. Leave the session and the conversation open. */
    val stopsByTap: Boolean get() = false
    fun tapStop() {}
    /** Stops the current reply and forgets its rest, so a text that comes now is said at once. */
    fun dropReply() = tapStop()
}
