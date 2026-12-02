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
        assertTrue(text.endsWith("STORED_VIEWS:\n- $earth (scene): The Earth in 3D. Actions: Night side."))
    }

    /**
     * R1 of the next-step plan: the routing step and the follow call decide no offer. Their schemas have no keys offer and offer_text, a reply
     * with them is refused, and their texts have no offer rules.
     */
    @Test fun noRoutingReplyOrFollowCallOffers() {
        val schema = ChatToolReply.decisionSchema(false, false, allowScreen = true, allowView = true)
        assertFalse(listOf("offer", "offer_text").any { schema.getJSONObject("properties").has(it) })
        assertFalse(listOf("offer", "offer_text").any { ChatToolReply.followSchema(views = true).getJSONObject("properties").has(it) })
        val withOffer = JSONObject(decision("answer", "")).put("offer", "space.screens.moon_phases").put("offer_text", "Хочешь?").toString()
        assertTrue(runCatching { ChatToolReply.decode(withOffer, allowScreen = true, views = listed) }.isFailure)
        val texts = ChatToolReply.viewInstructions(emptyList()) + ChatToolReply.followViewInstructions(emptyList())
        assertFalse(texts, listOf("offer_text", "OFFERED_IN_THIS_TALK", "OFFER_WAITING").any { it in texts })
    }
}
