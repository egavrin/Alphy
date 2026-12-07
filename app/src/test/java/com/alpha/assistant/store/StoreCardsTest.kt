package com.alpha.assistant.store

import com.alpha.assistant.ui.StoreWalk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A card id is unique only inside its subject (the real store has c1 in each subject): each lookup takes the subject and the id. */
class StoreCardsTest {
    private fun card(id: String, subject: String) =
        """{"id":"$id","subject":"$subject","text":"Card $id of $subject.","source":{"title":"Book","link":"https://example.org/$subject/$id"}}"""

    private fun step(id: String, cards: String) = """{"id":"$id","idea":"Idea.","text":"Text $id.","cards":[$cards],"show":null,"ask":null,"wait":false}"""

    private val pack = StorePack.parse("""
    {"subjects":[
      {"id":"a.star","title":"Star","line":"A star.","score":0.7,"steps":[${step("s1", "\"c1\"")},${step("s2", "\"c2\"")}]},
      {"id":"a.sun","title":"Sun","line":"The sun.","score":null,"steps":[${step("s1", "\"c1\"")},${step("s2", "\"c2\"")}]}
    ],
    "cards":[${card("c1", "a.star")},${card("c2", "a.star")},${card("c1", "a.sun")}],
    "links":[
      {"id":"l1","from":"a.star","to":"a.sun","kind":"feeds","claim":"c1","claimSubject":"a.sun"},
      {"id":"l2","from":"a.sun","to":"a.star","kind":"feeds","claim":"c2","claimSubject":"a.sun"}
    ],
    "views":[]}
    """.trimIndent())

    @Test fun theCardOfTheSubjectIsFound() {
        assertEquals("Card c1 of a.sun.", pack.card("a.sun", "c1")?.text)
        assertEquals("Card c1 of a.star.", pack.card("a.star", "c1")?.text)
        assertNull(pack.card("a.sun", "c2"))
    }

    @Test fun packCheckLooksInTheSubjectOfEachStepAndLink() {
        val (checked, dropped) = PackCheck.check(pack)
        // s2 of the sun names c2, which only the star has: the step goes.
        assertEquals(listOf("s1"), checked.subject("a.sun")!!.steps.map { it.id })
        assertEquals(listOf("s1", "s2"), checked.subject("a.star")!!.steps.map { it.id })
        // l2 claims c2 of the sun, which is absent: the link goes.
        assertEquals(listOf("l1"), checked.links.map { it.id })
        assertEquals(1, dropped.steps)
        assertEquals(1, dropped.links)
    }

    @Test fun theLinkSentenceAndTheRouteInputUseTheClaimSubject() {
        val (checked, _) = PackCheck.check(pack)
        val items = StoreWalk.items(checked, listOf(RouteCheck.Item("a.star", null), RouteCheck.Item("a.sun", "l1")))
        assertEquals("Card c1 of a.sun.", items.single { it.link != null }.sentence)
        assertTrue(StoreCalls.routeInput("light", checked).contains("l1: a.star feeds a.sun. Card c1 of a.sun."))
    }
}
