package com.alpha.assistant.cloud

import com.alpha.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Stage S1 of docs/superpowers/plans/2026-12-01-system-fixes.md: the person sees a text by the failure code, never the English message. */
class FailureTextTest {
    /** The codes that show the general text: faults of the model or the host that give the person no step but a retry. */
    private val general = setOf("decision_changed", "decision_language", "memory_fact", "tool_invalid", "widget_request",
        "video_control_required", "video_result_required", "tilt_surface_required")

    /** Each `CloudFailure("<code>"` literal of the app. Gradle runs a unit test in the module directory. */
    private val codes = File("src/main/java").walkTopDown().filter { it.isFile && it.extension == "kt" }
        .flatMap { Regex("""CloudFailure\(\s*"([a-z0-9_]+)"""").findAll(it.readText()).map { match -> match.groupValues[1] } }.toSet()

    @Test fun eachFailureCodeOfTheAppHasATextOrIsNamedForTheGeneralText() {
        assertTrue("run from the app module: ${codes.size} codes", codes.size > 50)
        assertEquals(emptyList<String>(), codes.filter { failureText(it) == R.string.failure_general && it !in general }.sorted())
        assertEquals("each general code still occurs and has no text of its own", general,
            general.filter { it in codes && failureText(it) == R.string.failure_general }.toSet())
    }

    /** Codes that the app builds from a status, a constant, or a sandbox result, so no literal names them. */
    @Test fun builtCodesHaveTheTextOfTheirGroup() {
        assertEquals(R.string.failure_refused, failureText("http_404"))
        for (code in listOf("widget_preview", "widget_spec", "javascript_timeout", "three_deadline"))
            assertEquals(code, R.string.failure_app, failureText(code))
        assertEquals(R.string.tool_generation_connection, failureText("widget_generation"))
        assertEquals(R.string.tool_generation_state, failureText("widget_state"))
        assertNotEquals(R.string.failure_general, failureText("app_file_edit"))
        assertEquals(R.string.failure_general, failureText("an_unknown_code"))
    }
}
