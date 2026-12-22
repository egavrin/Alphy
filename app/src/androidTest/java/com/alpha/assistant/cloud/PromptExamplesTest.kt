package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.voice.LiveProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * D1 of the talk fixes: the texts that the models read name no real subject as an example that a model can copy, such as the offer about the
 * heart of one bird. Each example names a shape or a placeholder. The decision question texts that the model on the phone learned stay as
 * they were, so this test does not read them.
 */
class PromptExamplesTest {
    @Test fun noModelTextHasACopyableSubjectExample() {
        val prompt = InstrumentationRegistry.getInstrumentation().targetContext.assets.open("appfile/prompt.json").use { it.readBytes().decodeToString() }
        val texts = mapOf(
            "NextIdeas" to NextIdeas.instructions(null, emptyList()),
            "ViewDecider" to ViewDecider.question(emptyList()).toString(),
            "routing views" to ChatToolReply.viewInstructions(emptyList()),
            "follow views" to ChatToolReply.followViewInstructions(emptyList()),
            "photo screens" to ChatToolReply.PHOTO_SCREEN_RULE,
            "voice screens" to ChatToolReply.voiceScreenInstructions,
            "GPT-Live" to LiveProtocol.instructions(),
            "talk reader" to TalkReader.call(emptyList(), emptyList(), java.time.ZonedDateTime.now()) { true }.instructions,
            "agent run" to AgentRun.instructions(health = true),
            "prompt.json" to prompt)
        val found = texts.flatMap { (name, text) -> DENIED.findAll(text).map { "$name: ${it.value}" }.toList() }
        assertEquals(emptyList<String>(), found)
    }

    private companion object {
        /** The subject examples that the source audit of Alpha 55 found in the model texts. */
        val DENIED = Regex("колибри|Землю в 3D|Землю и Марс|вомбат|гепард|радуга|как устроен атом|умножения на семь|планет в Солнечной|Войну и мир",
            RegexOption.IGNORE_CASE)
    }
}
