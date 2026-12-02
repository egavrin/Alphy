package com.alpha.assistant.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Review of 2026-12-02, item 5: the host placed the labels of a model on each frame (S4), so a line that moved past a still label in a game or a
 * glide made the label jump between two places. With the memory of its surface, a label keeps the place of the first frame of the run.
 */
@RunWith(AndroidJUnit4::class)
class SurfaceLabelsMemoryTest {
    private val surface = ToolSurface("main", 300, 200)
    private val label = """{"type":"text","x":150,"y":100,"size":14,"text":"12","align":"center","baseline":"middle","color":"#000000"}"""
    private fun line(y: Int) = """{"type":"line","x":20,"y":$y,"x2":280,"y2":$y,"stroke":2,"color":"#000000"}"""
    private fun score(value: Int) = """{"type":"text","x":40,"y":185,"size":12,"text":"$value","align":"center","baseline":"middle","color":"#000000"}"""
    private fun frame(vararg lines: Int, score: Int? = null) = JSONArray("[${(lines.map(::line) + label + listOfNotNull(score?.let(::score))).joinToString(",")}]")
    private fun text(placed: JSONArray?) = placed?.let { out -> (0 until out.length()).map(out::getJSONObject).single { it.optString("text") == "12" } }
    private fun place(c: JSONObject?) = c?.let { it.getDouble("x") to it.getDouble("y") }

    @Test fun aLabelKeepsThePlaceOfTheFirstFrameOfARun() {
        // With no memory, the line that crosses the label in the second frame moves it, and the label goes back in the third frame.
        assertNull(SurfaceLabels.placed(surface, frame(30)).commands)
        assertNotNull("the crossing line moves the label", SurfaceLabels.placed(surface, frame(100)).commands)

        val memory = SurfaceLabels.Memory()
        assertNull(SurfaceLabels.placed(surface, frame(30), memory).commands)
        assertNull("the label stays where the first frame put it", SurfaceLabels.placed(surface, frame(100), memory).commands)
        assertNull(SurfaceLabels.placed(surface, frame(160), memory).commands)

        // A run that starts with the crossing line keeps the moved place when the line goes.
        val other = SurfaceLabels.Memory()
        val moved = place(text(SurfaceLabels.placed(surface, frame(100), other).commands))
        assertNotNull(moved)
        assertEquals(moved, place(text(SurfaceLabels.placed(surface, frame(30), other).commands)))

        // A score that changes its words on each frame does not end the run of the still label.
        val game = SurfaceLabels.Memory()
        fun still(frame: JSONArray) = place(text(SurfaceLabels.placed(surface, frame, game).commands ?: frame))
        assertEquals(150.0 to 100.0, still(frame(30, score = 0)))
        assertEquals("the label stays while the score changes", 150.0 to 100.0, still(frame(100, score = 1)))
        assertEquals(150.0 to 100.0, still(frame(160, score = 2)))

        // A new line, such as the next part of a screen that streams in, places the labels again.
        assertNotNull("a new line places again", SurfaceLabels.placed(surface, frame(30, 100), memory).commands)
    }
}
