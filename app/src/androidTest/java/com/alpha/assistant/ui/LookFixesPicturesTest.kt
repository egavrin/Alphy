package com.alpha.assistant.ui

import android.content.res.Configuration
import android.content.res.Resources
import com.alpha.assistant.tools.AgentScriptProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Alpha 54, the look rule: the pictures of the look fixes at phone width in the light and the dark theme. An items screen on the stage has
 * a chosen card, which is filled with the accent (S1, the label on the accent) and holds a sign chip (S3).
 */
class LookFixesPicturesTest {
    private val stage = StageShell("look-fixes")
    private val robot get() = stage.robot
    @After fun remove() = stage.remove()

    @Test fun itemsScreenLight() = items(dark = false)

    @Test fun itemsScreenDark() = items(dark = true)

    private fun items(dark: Boolean) {
        val night = checkNotNull(Regex("""Night mode: (\S+)""").find(robot.shell("cmd uimode night"))).groupValues[1]
        try {
            robot.shell("cmd uimode night ${if (dark) "yes" else "no"}")
            val mode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            robot.waitUntil { (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == mode }
            val shell = TemplateShell(stage.fixture, robot, stage.socket)
            shell.live(TemplateTalk(AgentScriptProvider(ITEMS))) { scenario, model, _ ->
                shell.screen(model)
                robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, "Попроси помощи") }
                robot.awaitFrames(30)
                val name = "items-${if (dark) "dark" else "light"}.png"
                robot.saveScreen(File(stage.fixture.context.getExternalFilesDir(null), "alpha-54").apply { mkdirs() }.resolve(name))
                assertTrue(robot.composedTextIn(scenario, STAGE, "Заметь"))
            }
        } finally { robot.shell("cmd uimode night $night") }
    }

    private companion object {
        const val STAGE = "dialogue_stage"
        /** The list of the owner's stress screen (evidence/impeccable-review-2026-12-04/sheet.png, F7): a sign over each label. */
        val ITEMS = listOf("items(\"Как справиться со стрессом\", lang=\"ru\")", "control = choice(\"Что помогает\")",
            "i1 = item(\"Заметь\", \"Школа\", \"Заметь, что тебе трудно.\")", "i2 = item(\"Подыши\", \"Вдох — выдох\", \"Медленно подыши.\")",
            "i3 = item(\"Расскажи\", \"Разговор\", \"Расскажи близкому, что случилось.\")",
            "i4 = item(\"Попроси помощи\", \"Помощь\", \"Попроси взрослого помочь.\")").joinToString("\n", postfix = "\n")
    }
}
