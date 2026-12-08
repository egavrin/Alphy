package com.alpha.assistant.voice

import android.content.Context
import com.alpha.assistant.cloud.LiveVoice

/** «Голосовой режим» (split voice design, section 9): GPT-Live, or the engine on the phone ([PhoneVoiceEngine]). */
internal enum class VoiceEngineKind { GPT_LIVE, PHONE }

/** «Когда слушать» of the engine on the phone: after the name «Альфи», or each phrase in the voice mode. */
internal enum class ListenWay { NAME, ALWAYS }

/**
 * «Кто слушает» (the telling plan of 2026-12-02, T1): the listener whose rules of telling each spoken explanation follows. [key] names its part
 * of the rules in kit/prompt.md, section "Telling listeners", and its walk in kit/src/form-base.js WALKS.
 */
internal enum class Listener(val key: String) { CHILD_4_6("child4"), CHILD_7_10("child7"), TEEN("teen"), ADULT("adult") }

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
     * «Слушать „Альфи“ на экране чата» (E16): the name opens the voice mode while the chat is on the screen. On by default, and only with the
     * engine on the phone, so a person who keeps GPT-Live loads no recognition model.
     */
    var appListening: Boolean
        get() = prefs.getBoolean("app_listening", true)
        set(value) { prefs.edit().putBoolean("app_listening", value).apply() }
    /**
     * «Модель решений» of the engine on the phone (Alpha 53). «На телефоне» by default for each install, new or updated: the Alpha 52 switch
     * «Решать на телефоне» and its proof counts (file alpha_local_decisions) are not read. The next start of the voice mode takes it.
     */
    var decisionModel: DecisionModel
        get() = DecisionModel.entries.firstOrNull { it.name == prefs.getString("decision_model", null) } ?: DecisionModel.PHONE
        set(value) { prefs.edit().putString("decision_model", value.name).apply() }
    /** «Голос на телефоне»: Silero by default. ElevenLabs needs its key and a chosen voice. The next start of the voice mode takes it. */
    var phoneVoice: PhoneVoice
        get() = PhoneVoice.entries.firstOrNull { it.name == prefs.getString("phone_voice", null) } ?: PhoneVoice.SILERO
        set(value) { prefs.edit().putString("phone_voice", value.name).apply() }
    /** «Голос ElevenLabs»: the id and the name of the chosen voice of the account, or empty. */
    var elevenVoice: ElevenVoice.Voice?
        get() = prefs.getString("eleven_voice", null)?.takeIf { it.isNotEmpty() }?.let { ElevenVoice.Voice(it, prefs.getString("eleven_voice_name", null).orEmpty()) }
        set(value) { prefs.edit().putString("eleven_voice", value?.id).putString("eleven_voice_name", value?.name).apply() }
    /**
     * «Адрес хранилища» (A1): the base URL of the Content Store, as the person typed it. Empty by default: then no request goes to a store, and the
     * talk is as in Alpha 59. Only an address that StoreAddress checks gets a request.
     */
    var storeAddress: String
        get() = prefs.getString("store_address", null).orEmpty()
        set(value) { prefs.edit().putString("store_address", value.trim()).apply() }
}
