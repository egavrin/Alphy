package com.alpha.assistant.voice

import android.content.Context
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Capability
import com.alpha.assistant.cloud.LiveVoice

/** «Источник голоса» (spec 12.2): the phone engine, the cloud voice of the provider, or the Silero voice on the phone. */
internal enum class SpeechSource { PHONE, CLOUD, SILERO }

/** «Распознавание речи»: the provider or the phone recognizer as for the account, or GigaAM on the phone for every account. */
internal enum class Recognition { DEFAULT, GIGAAM }

/** «Голосовой движок» (split voice design, section 9): GPT-Live, or the engine on the phone ([PhoneVoiceEngine]). */
internal enum class VoiceEngineKind { GPT_LIVE, PHONE }

/** «Когда слушать» of the engine on the phone: after the name «Алфи», or each phrase in the voice mode. */
internal enum class ListenWay { NAME, ALWAYS }

/**
 * «Кто слушает» (the telling plan of 2026-12-02, T1): the listener whose rules of telling each spoken explanation follows. [key] names its part
 * of the rules in kit/prompt.md, section "Telling listeners", and its walk in kit/src/form-base.js WALKS.
 */
internal enum class Listener(val key: String) { CHILD_4_6("child4"), CHILD_7_10("child7"), TEEN("teen"), ADULT("adult") }

/** The voice preferences of «Голос» (spec 12.2). [name] is the preference file: the app passes [STORE]. */
internal class VoiceSettings(context: Context, name: String = STORE) {
    companion object {
        /** The preference file of the app. */
        const val STORE = "alpha_voice"
    }
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    /** «Читать ответы вслух». Off by default. */
    var readAloud: Boolean
        get() = prefs.getBoolean("read_aloud", false)
        set(value) { prefs.edit().putBoolean("read_aloud", value).apply() }
    /** The stored «Источник голоса». «Телефон» by default. */
    var source: SpeechSource
        get() = SpeechSource.entries.firstOrNull { it.name == prefs.getString("source", null) } ?: SpeechSource.PHONE
        set(value) { prefs.edit().putString("source", value.name).apply() }
    /** «Голос ассистента» of the voice mode (views job, part 3). The female voice by default. */
    var liveVoice: LiveVoice
        get() = LiveVoice.entries.firstOrNull { it.name == prefs.getString("live_voice", null) } ?: LiveVoice.FEMALE
        set(value) { prefs.edit().putString("live_voice", value.name).apply() }
    /** «Кто слушает». A child of 7 to 10 by default (the owner's decision of 2026-12-02). The next start of the voice mode takes it. */
    var listener: Listener
        get() = Listener.entries.firstOrNull { it.name == prefs.getString("listener", null) } ?: Listener.CHILD_7_10
        set(value) { prefs.edit().putString("listener", value.name).apply() }
    /** «Голос Силеро»: the speaker of the Silero source. Xenia by default. */
    var sileroSpeaker: SileroSpeaker
        get() = SileroSpeaker.entries.firstOrNull { it.name == prefs.getString("silero_speaker", null) } ?: SileroSpeaker.XENIA
        set(value) { prefs.edit().putString("silero_speaker", value.name).apply() }
    /** «Распознавание речи». The way of the account by default. */
    var recognition: Recognition
        get() = Recognition.entries.firstOrNull { it.name == prefs.getString("recognition", null) } ?: Recognition.DEFAULT
        set(value) { prefs.edit().putString("recognition", value.name).apply() }
    /** «Голосовой движок». GPT-Live by default in this release (the owner's decision of 2026-12-03). The next start of the voice mode takes it. */
    var engine: VoiceEngineKind
        get() = VoiceEngineKind.entries.firstOrNull { it.name == prefs.getString("engine", null) } ?: VoiceEngineKind.GPT_LIVE
        set(value) { prefs.edit().putString("engine", value.name).apply() }
    /** «Когда слушать». After the name by default. */
    var listenWay: ListenWay
        get() = ListenWay.entries.firstOrNull { it.name == prefs.getString("listen_way", null) } ?: ListenWay.NAME
        set(value) { prefs.edit().putString("listen_way", value.name).apply() }
    /**
     * «Слушать „Алфи“ в приложении» (E16): the name opens the voice mode while the app is on the screen. On by default, and only with the
     * engine on the phone, so a person who keeps GPT-Live loads no recognition model.
     */
    var appListening: Boolean
        get() = prefs.getBoolean("app_listening", true)
        set(value) { prefs.edit().putBoolean("app_listening", value).apply() }
    /** The source for an account of [provider]: «Телефон» when [provider] does not offer the stored source, which stays stored. */
    fun sourceFor(provider: AiProvider?): SpeechSource = source.takeIf { it in speechSources(provider) } ?: SpeechSource.PHONE
}

/** The sources that an account of [provider] offers: «Облако» only with cloud voice (spec 12.2). «Силеро» needs no account. */
internal fun speechSources(provider: AiProvider?): List<SpeechSource> = listOfNotNull(SpeechSource.PHONE,
    SpeechSource.CLOUD.takeIf { provider != null && Capability.CLOUD_VOICE in provider.profile.capabilities }, SpeechSource.SILERO)
