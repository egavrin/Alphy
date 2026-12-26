package com.alpha.assistant.tools.agent

import android.content.Context
import com.alpha.assistant.tools.ToolGenerationSmoke
import com.alpha.assistant.tools.ToolPreview
import com.alpha.assistant.tools.ToolSpec
import org.json.JSONObject

/**
 * The host touches the one control of a picture. It plays the picture two times to the same moment, with the touch and without it, on a clock of its own.
 * So what moves by itself is the same in both, and each difference comes from the touch.
 */
internal object TouchCheck {
    /** What the host finds wrong. [image] has the picture just before its touch and, under it, when its change is done. It is null when the touch did not play. */
    class Result(val faults: List<String>, val image: String?)

    private class Play(val before: ToolPreview, val after: ToolPreview, val restarted: Boolean, val failure: String?)

    /** The touch of the one control in [ui], or null when it has none. */
    fun step(ui: JSONObject): AppStep? = controls(ui).firstOrNull()?.let { node ->
        val id = node.optString("action").ifEmpty { node.optString("bind") }
        if (node.optString("type") == "slider") AppStep.Set(id, node.optDouble("max", 1.0), null, null) else AppStep.Tap(id, null, null)
    }

    private fun controls(node: JSONObject): List<JSONObject> = node.optJSONArray("children")?.let { list -> List(list.length()) { controls(list.getJSONObject(it)) }.flatten() }
        ?: listOf(node).filter { it.optString("type") in setOf("button", "slider") }

    suspend fun run(context: Context, spec: ToolSpec, smoke: () -> ToolGenerationSmoke): Result {
        val touch = step(spec.ui) ?: return Result(listOf("The picture has no control, and its slide promises one touch."), null)
        val touched = play(spec, smoke(), touch)
        touched.failure?.let { return Result(listOf("The touch gives an error, and the picture stops: ${it.take(300)}"), null) }
        val quiet = play(spec, smoke(), null)
        val faults = buildList {
            if (AppSnapshot.changed(context, quiet.after, touched.after) < LEAST_CHANGE) add("The touch changes nothing: ${AFTER_MS / 1_000} seconds after it, the picture is the same as with no touch.")
            else if (inked(touched.after) * MOST_LOST < inked(quiet.after)) add("The picture loses its things after the touch: most of what was drawn is gone.")
            if (touched.restarted) add("The picture starts again from its first frame when it is touched. The touch goes on from the frame that the learner sees, so it never sets t back.")
        }
        return Result(faults, image(context, touched))
    }

    /** The picture as it plays with no touch, at its start and, under it, at its end. */
    suspend fun still(context: Context, spec: ToolSpec, smoke: ToolGenerationSmoke): String = play(spec, smoke, null, 0).let { image(context, it) }

    private fun image(context: Context, play: Play): String = AppSnapshot.drawings(context, listOf(play.before, play.after)).let { shot -> try { AppSnapshot.dataUrl(shot) } finally { shot.recycle() } }

    private suspend fun play(spec: ToolSpec, smoke: ToolGenerationSmoke, touch: AppStep?, first: Long = BEFORE_MS): Play = smoke.probe {
        fun shown() = ToolPreview(spec, state.toString(), ui.toString(), surfaces = surfaces)
        val early = AppSteps.run(this, listOf(AppStep.Wait(first)), everyStep = false).failure
        val before = shown()
        val at = state.optDouble("t")
        val failure = early ?: touch?.let { AppSteps.run(this, listOf(it), everyStep = false).failure }
        // The step of the kit may add time, and it never takes some away.
        val restarted = state.optDouble("t") < at
        Play(before, shown(), restarted, failure ?: AppSteps.run(this, listOf(AppStep.Wait(AFTER_MS)), everyStep = false).failure).let { Play(it.before, shown(), it.restarted, it.failure) }
    }

    private fun inked(preview: ToolPreview) = preview.surfaces?.optJSONObject(preview.spec.surfaces.keys.first())?.optJSONArray("commands")?.length() ?: 0

    private const val BEFORE_MS = 2_000L
    /** The change of a touch is complete after 3 to 4 seconds. */
    private const val AFTER_MS = 5_000L
    /** The least part of the picture that another state must change: about 300 of its 307,200 points. */
    private const val LEAST_CHANGE = .001
    private const val MOST_LOST = 3
}
