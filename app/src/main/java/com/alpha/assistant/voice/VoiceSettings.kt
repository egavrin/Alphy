package com.alpha.assistant.voice

import android.content.Context
import com.alpha.assistant.cloud.LiveVoice

/** «Голосовой режим» (split voice design, section 9): GPT-Live, or the engine on the phone ([PhoneVoiceEngine]). */
internal enum class VoiceEngineKind { GPT_LIVE, PHONE }

/** «Когда слушать» of the engine on the phone: after the name «Альфи», or each phrase in the voice mode. */
internal enum class ListenWay { NAME, ALWAYS }

/**
 * «Кто слушает» (the telling plan of 2026-12-02, T1): the listener whose rules of telling each spoken explanation follows. [key] names its part
 * of the rules in kit/prompt.md, section "Telling listeners", and its walk in kit/src/form-base.js WALKS. [ages] are the years of a child
 * listener, for the age bands of the teaching notes of the Content Store (StoreCalls.notes).
 */
internal enum class Listener(val key: String, val ages: IntRange? = null) { CHILD_4_6("child4", 4..6), CHILD_7_10("child7", 7..10), TEEN("teen"), ADULT("adult") }

/** The Silero speaker of «Голос ассистента»: «Женский» is XENIA, «Мужской» is EUGENE. */
internal val LiveVoice.silero: SileroSpeaker get() = if (male) SileroSpeaker.EUGENE else SileroSpeaker.XENIA

/** The voice preferences of «Голос». [name] is the preference file: the app passes [STORE]. */
internal class VoiceSettings(context: Context, name: String = STORE) {
    companion object {
        /** The preference file of the app. */
        const val STORE = "alpha_voice"
    }
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    /** «Голос ассистента» of both engines: the GPT-Live voice, and its Silero speaker ([silero]). «Женский» by default. */
    var liveVoice: LiveVoice
        get() = LiveVoice.entries.firstOrNull { it.name == prefs.getString("live_voice", null) } ?: LiveVoice.FEMALE
        set(value) { prefs.edit().putString("live_voice", value.name).apply() }
    /** «Кто слушает». A child of 7 to 10 by default (the owner's decision of 2026-12-02). The next start of the voice mode takes it. */
    var listener: Listener
        get() = Listener.entries.firstOrNull { it.name == prefs.getString("listener", null) } ?: Listener.CHILD_7_10
        set(value) { prefs.edit().putString("listener", value.name).apply() }
    /** «Голосовой режим». The engine on the phone by default (the owner's decision of 2026-12-03). The next start of the voice mode takes it. */
    var engine: VoiceEngineKind
        get() = VoiceEngineKind.entries.firstOrNull { it.name == prefs.getString("engine", null) } ?: VoiceEngineKind.PHONE
        set(value) { prefs.edit().putString("engine", value.name).apply() }
    /** «Когда слушать». After the name by default. */
    var listenWay: ListenWay
        get() = ListenWay.entries.firstOrNull { it.name == prefs.getString("listen_way", null) } ?: ListenWay.NAME
        set(value) { prefs.edit().putString("listen_way", value.name).apply() }
    /**
     * «Слушать „Альфи“ на экране чата» (E16): the name opens the voice mode while the chat is on the screen.
     * A microphone grant for dictation is not consent to keep listening for the name.
     */
    var appListening: Boolean
        get() = prefs.getBoolean("app_listening", false)
        set(value) { prefs.edit().putBoolean("app_listening", value).apply() }
    /**
     * «Модель решений» of the engine on the phone (Alpha 53). «На телефоне» by default for each install, new or updated: the Alpha 52 switch
     * «Решать на телефоне» and its proof counts (file alpha_local_decisions) are not read. The next start of the voice mode takes it.
     */
    var decisionModel: DecisionModel
        get() = DecisionModel.entries.firstOrNull { it.name == prefs.getString("decision_model", null) } ?: DecisionModel.PHONE
        set(value) { prefs.edit().putString("decision_model", value.name).apply() }
    /** «Звучание голоса» of the engine on the phone: ElevenLabs by default, and Silero speaks while no ElevenLabs key is saved. The next start of the voice mode takes it. */
    var phoneVoice: PhoneVoice
        get() = PhoneVoice.entries.firstOrNull { it.name == prefs.getString("phone_voice", null) } ?: PhoneVoice.ELEVENLABS
        set(value) { prefs.edit().putString("phone_voice", value.name).apply() }
    /**
     * «Адрес хранилища» (A1): the base URL of the Content Store, as the person typed it. Empty by default: then no request goes to a store, and the
     * talk is as in Alpha 59. Only an address that StoreAddress checks gets a request.
     */
    var storeAddress: String
        get() = prefs.getString("store_address", null).orEmpty()
        set(value) { prefs.edit().putString("store_address", value.trim()).apply() }
}
