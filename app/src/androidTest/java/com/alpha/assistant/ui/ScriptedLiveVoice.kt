package com.alpha.assistant.ui

import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import org.json.JSONObject

/** The server side of a scripted GPT-Live talk on [socket]: the person's words, and the voice saying each marked text of the host. */
internal class ScriptedLiveVoice(private val socket: FakeLiveTransport, private val robot: ShellRobot) {
    private var at = 100L
    private var marker = 1

    /** The text of each commentary and thinking append, in their order. */
    fun said(): List<String> = socket.sent.map(::JSONObject)
        .filter { it.getString("type") == "session.commentary.append" || it.getString("type") == "session.thinking.append" }.map { it.optString("content") }

    /** The person says [text] as caption piece [id] with the classifier [answers], and GPT-Live hands it over as [id]. */
    fun say(text: String, id: String, vararg answers: Triple<String, String, Double>) {
        socket.emit(inputDelta(text, at, at + 500, "p$id"))
        if (answers.isNotEmpty()) socket.emit(liveDecision("p$id", true, *answers))
        socket.emit(liveDelegation(id, at + 600))
        at += 2_000
    }

    /** The host sent [text] with the mark: the voice says it with its audio, so its sentence fires and its reply ends. The next audio starts [next] ms later. */
    fun hear(text: String, next: Long = 1_500) {
        robot.waitUntil(20_000) { MARK + text in said() }
        socket.emit(outputDelta(text, at, at + 600))
        socket.emit(outputAudio(marker++, LIVE_RATE * 6 / 10))
        at += next
    }
}
