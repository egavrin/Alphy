package com.alpha.assistant.ui

import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import org.json.JSONObject
import org.junit.Test

/**
 * The live probe of the reading screen: in a real voice talk the person asks for a screen of `read`, the scripted chat gives the template
 * file of a fixture, and GPT-Live walks its units. The question is what the voice says for the say line of each unit step: the syllable or
 * the sound as written, a spelled letter, or other. Only `run.py live-check` starts it, and each talk stops at [READ_VOICE_MS]. The report
 * and `events.log` (marks `thinking`, `spoke`, and the stage steps) go to `live-check/<run id>/`.
 */
class LiveReadTest {
    /** «корова» by syllables (read-3): the say lines «Ко.», «Ро.», and «Ва.». */
    @Test fun syllables() = talk("read-syllables", "read-3", "Смотри на экран.")

    /** «sheep» by its sounds sh, ee, and p, then the whole word (read-join). */
    @Test fun sounds() = talk("read-sounds", "read-join", "Look at the screen.")

    private fun talk(name: String, fixture: String, answer: String) {
        // A screen that the person asked to see, with the template file of the fixture as the reply of the template call.
        val decision = JSONObject(chatDecision("screen", answer, "A reading screen for the request")).put("show", true).toString()
        scriptedLiveTalk("LiveReadTest#${name.removePrefix("read-")}", name,
            mapOf(1 to StepReplies(decision, listOf(TEMPLATE to Scripted.Text(appFilePlan("template/$fixture"))))))
    }

    private companion object {
        const val TEMPLATE = "APP_FILE_TEMPLATE"
    }
}
