package com.alpha.assistant.cloud

import java.net.URI

/** The production base of Exa, the one search service of every chat provider (docs/superpowers/specs/2026-12-01-exa-search-design.md, 7.1). */
internal const val EXA_BASE = "https://api.exa.ai"

/** The production base of Typesafe, the service of Jev, the decisions on each phrase of the voice mode on the phone (split voice design, section 10). */
internal const val TYPESAFE_BASE = "https://api.typesafe.ai"
/** The production base of ElevenLabs, the cloud voice of the engine on the phone («Голос на телефоне»). */
internal const val ELEVEN_BASE = "https://api.elevenlabs.io"

/** Base URL of each provider. Tests replace it with a loopback server. */
internal fun interface Endpoints {
    fun base(provider: AiProvider): String

    /**
     * The Exa base: the loopback base of a test endpoint, so one loopback server answers the chat and the search, else production. No test
     * endpoint sends its Exa request to production by omission.
     */
    fun exa(): String = loopbackBase() ?: EXA_BASE

    /** The Typesafe base, by the rule of [exa]. */
    fun typesafe(): String = loopbackBase() ?: TYPESAFE_BASE

    /** The ElevenLabs base, by the rule of [exa]. */
    fun eleven(): String = loopbackBase() ?: ELEVEN_BASE

    private fun loopbackBase(): String? = AiProvider.entries.firstNotNullOfOrNull { provider -> runCatching { base(provider) }.getOrNull()?.takeIf(::loopback) }

    companion object {
        val PRODUCTION = Endpoints { it.profile.baseUrl }
    }
}

private fun loopback(base: String): Boolean =
    runCatching { URI(base) }.getOrNull()?.let { it.scheme == "http" && it.host in listOf("127.0.0.1", "localhost") } == true

/** Returns the base URL only when it is the provider production URL or plain HTTP on loopback. */
internal fun Endpoints.checked(provider: AiProvider): String = checkedBase(base(provider), provider.profile.baseUrl)

/** The Exa base, only when it is the Exa production URL or plain HTTP on loopback: the Exa key goes to no other host. */
internal fun Endpoints.checkedExa(): String = checkedBase(exa(), EXA_BASE)

/** The Typesafe base, only when it is the Typesafe production URL or plain HTTP on loopback: the Typesafe key goes to no other host. */
internal fun Endpoints.checkedTypesafe(): String = checkedBase(typesafe(), TYPESAFE_BASE)

/** The ElevenLabs base, only when it is the ElevenLabs production URL or plain HTTP on loopback: the ElevenLabs key goes to no other host. */
internal fun Endpoints.checkedEleven(): String = checkedBase(eleven(), ELEVEN_BASE)

private fun checkedBase(base: String, production: String): String {
    val uri = URI(base)
    require(uri.userInfo == null && uri.query == null && uri.fragment == null)
    require(base == production || loopback(base))
    return base
}
