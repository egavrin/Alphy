package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.voice.LiveTransport
import com.alpha.assistant.voice.OkHttpLiveTransport
import org.junit.Test
import java.io.File

/**
 * The sound test of the content base plan (C2.1): GPT-Live of a real voice talk hears the three test sounds of job C2 while it listens and
 * while it speaks. The capture gets each sound as a microphone with no echo canceller hears the speaker. The chat is scripted, so a hand-off
 * that a sound starts costs no chat call and gets the short reply «Ответ без экрана.». Only `run.py live-check` starts it, and each talk
 * stops at [C2_VOICE_MS]. The report and `events.log` (marks `sound`, `heard`, `delegation`, `spoke`, `voice_phase`) go to
 * `live-check/<run id>/`.
 */
class LiveSoundTest {
    @Test fun idle() = talk("c2-idle", mapOf(1 to HELLO))

    @Test fun speaking() = talk("c2-speaking", mapOf(1 to LIONS, 2 to ELEPHANTS, 3 to GIRAFFES))

    @Test fun low() = talk("c2-low", mapOf(1 to LIONS, 4 to ELEPHANTS))

    /** The play check of C2.2: the sounds of [speaking], each after the gate of a sound button. The voice must go on over each sound. */
    @Test fun play() = talk("c2-play", mapOf(1 to LIONS, 2 to ELEPHANTS, 3 to GIRAFFES))

    private fun talk(name: String, answers: Map<Int, String>) {
        val runId = InstrumentationRegistry.getArguments().getString("liveRunId")
        val files = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null))
        liveCheck("LiveSoundTest#${name.removePrefix("c2-")}", missing = { account -> "Only OpenAI has GPT-Live.".takeIf { account.provider != AiProvider.OPENAI } },
            model = { null }) { account, _ ->
            val socket = OkHttpLiveTransport()
            val transport = LiveTransport { url, key, listener -> check(key == MARKER); socket.connect(url, account.key, listener) }
            lateinit var run: DialogueRun
            run = DialogueRun(DIALOGUES.getValue(name), File(files, "live-check/$runId"), "live", "dialogue.json")
            val replies = answers.mapValues { (_, text) -> StepReplies(chatDecision("answer", text)) }
            val report = run.run(transport, ScriptedChat(replies) { run.step }, Endpoints.PRODUCTION)
            "${report.getJSONArray("steps").length()} steps, ${report.opt("voiceSeconds")} voice seconds"
        }
    }

    private companion object {
        /** The key that [ShellFixture.install] saves. */
        const val MARKER = "alpha-test-only"
        const val HELLO = "Лев — большая дикая кошка. Он живёт в саванне и охотится вместе со своей семьёй."
        const val LIONS = "Львы живут семьями, которые называют прайдами. Львицы вместе охотятся на зебр и антилоп, а львы охраняют " +
            "свою землю и громко рычат. Днём львы много спят в тени деревьев."
        const val ELEPHANTS = "Слоны живут большими семьями, и главная в семье — самая старая слониха. Хоботом слон пьёт воду, " +
            "срывает листья и обнимает слонят. Слоны слышат друг друга издалека."
        const val GIRAFFES = "Жирафы — самые высокие животные на Земле. Длинная шея помогает им доставать листья акаций с высоких " +
            "веток. Спят жирафы совсем мало, иногда стоя."
    }
}
