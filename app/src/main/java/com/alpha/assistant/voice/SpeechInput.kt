package com.alpha.assistant.voice

/**
 * One way to turn speech into text (spec 12A): GigaAM on the phone ([LocalSpeechInput]), or a scripted input of a test. [capture] returns the
 * transcript only after the speech ends, or null when it heard no speech.
 */
internal interface SpeechInput {
    suspend fun capture(oneShot: Boolean, onLevel: (Float) -> Unit, onRecognizing: () -> Unit): String?
    /** «Завершить запись»: the speech so far becomes the utterance. */
    fun finish()
    fun cancel()
}
