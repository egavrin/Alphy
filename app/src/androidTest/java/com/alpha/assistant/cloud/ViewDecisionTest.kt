package com.alpha.assistant.cloud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Views plan R5: the routing step gets the views as host lines and the key view. view counts only with the kind screen and a listed id, and a
 * request with no view is the request of today.
 */
class ViewDecisionTest {
    private val earth = "space.scenes.earth"
    private val listed = setOf(earth, "space.screens.moon_phases")
    // An answer has no brief (ChatToolReply.hasBrief).
    private fun decision(kind: String, view: String) = JSONObject().put("kind", kind).put("text", "Вот Земля.")
        .put("brief", if (ChatToolReply.hasBrief(kind)) "The Earth in 3D" else "")
        .put("search", "none").put("show", kind == "screen").put("family", "explain").put("view", view).toString()

    @Test fun aScreenKeepsAListedViewAndEachOtherDecisionDropsIt() {
        assertEquals(earth, ChatToolReply.decode(decision("screen", earth), allowScreen = true, views = listed).view)
        for (kind in listOf("answer", "create")) assertEquals(kind, "", ChatToolReply.decode(decision(kind, earth), allowScreen = true, views = listed).view)
        assertEquals("", ChatToolReply.decode(decision("screen", ""), allowScreen = true, views = listed).view)
    }

    @Test fun anUnlistedViewOpensNothingAndCounts() {
        val before = ChatToolReply.unlistedViews.get()
        val decoded = ChatToolReply.decode(decision("screen", "space.scenes.mars"), allowScreen = true, views = listed)
        assertEquals("", decoded.view)
        assertEquals("screen", decoded.kind)
        assertEquals(before + 1, ChatToolReply.unlistedViews.get())
    }

    @Test fun theDecisionOfAViewGoesToTheShellAndBack() {
        val decoded = ChatToolReply.decode(decision("screen", earth), allowScreen = true, views = listed)
        assertEquals(decoded, ChatToolReply.decode(ChatToolReply.encode(decoded), allowScreen = true, views = listed))
    }

    @Test fun theSchemaAndTheTextHaveTheViewOnlyWithViews() {
        val plain = ChatToolReply.decisionSchema(false, false, allowScreen = true)
        assertFalse(plain.getJSONObject("properties").has("view"))
        val withViews = ChatToolReply.decisionSchema(false, false, allowScreen = true, allowView = true)
        assertTrue(withViews.getJSONObject("properties").has("view"))
        assertTrue((0 until withViews.getJSONArray("required").length()).any { withViews.getJSONArray("required").getString(it) == "view" })
        assertFalse(ChatToolReply.decisionSchema(false, false, allowScreen = false, allowView = true).getJSONObject("properties").has("view"))
        val text = ChatToolReply.viewInstructions(listOf(ChatToolReply.StoredView(earth, "- $earth (scene): The Earth in 3D. Actions: Night side.")))
        assertTrue(text.endsWith("STORED_VIEWS:\n- $earth (scene): The Earth in 3D. Actions: Night side.\nOFFERED_IN_THIS_TALK: none\nOFFER_WAITING: none"))
    }

    /** Views plan O1: an offer names a listed view that the reply does not show. A stop of a path can offer with no sentence (paths 6.2). */
    @Test fun anOfferNamesAListedViewThatTheReplyDoesNotShow() {
        val moon = "space.screens.moon_phases"
        fun offer(kind: String, view: String, offer: String, text: String) =
            ChatToolReply.decode(JSONObject(decision(kind, view)).put("offer", offer).put("offer_text", text).toString(), allowScreen = true, views = listed)
        val made = offer("answer", "", moon, "Хочешь посмотреть фазы Луны?")
        assertEquals(moon to "Хочешь посмотреть фазы Луны?", made.offer to made.offerText)
        assertEquals(made, ChatToolReply.decode(ChatToolReply.encode(made), allowScreen = true, views = listed))
        // The view of this reply and an unlisted id are no offer. A sentence over the limit leaves the offer with no sentence.
        assertEquals("" to "", offer("screen", earth, earth, "Хочешь?").let { it.offer to it.offerText })
        assertEquals("" to "", offer("answer", "", "space.scenes.mars", "Хочешь?").let { it.offer to it.offerText })
        assertEquals(moon to "", offer("answer", "", moon, "x".repeat(ChatToolReply.MAX_OFFER + 1)).let { it.offer to it.offerText })
        val schema = ChatToolReply.decisionSchema(false, false, allowScreen = true, allowView = true)
        val required = schema.getJSONArray("required").let { list -> List(list.length(), list::getString) }
        assertTrue(listOf("offer", "offer_text").all { it in required && schema.getJSONObject("properties").has(it) })
        val text = ChatToolReply.viewInstructions(listOf(ChatToolReply.StoredView(moon, "- $moon (screen): Moon phases.")), listOf(earth), moon)
        assertTrue(text.endsWith("OFFERED_IN_THIS_TALK: $earth\nOFFER_WAITING: $moon"))
    }
}
