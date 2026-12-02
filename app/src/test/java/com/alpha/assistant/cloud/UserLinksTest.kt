package com.alpha.assistant.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

/** The links of a user message (spec 7.5), and the review of 2026-12-02, finding 9: a bracket of the link stays with it. */
class UserLinksTest {
    @Test fun aBracketOfTheLinkStays() {
        assertEquals(listOf("https://ru.wikipedia.org/wiki/Энтропия_(физика)"), userLinks("Прочитай https://ru.wikipedia.org/wiki/Энтропия_(физика)"))
        assertEquals(listOf("https://ru.wikipedia.org/wiki/Энтропия_(физика)"), userLinks("Прочитай https://ru.wikipedia.org/wiki/Энтропия_(физика)."))
    }

    @Test fun closingPunctuationAfterTheLinkGoes() {
        assertEquals(listOf("https://a.example/page"), userLinks("(см. https://a.example/page)."))
        assertEquals(listOf("https://a.example/page"), userLinks("Вот https://a.example/page, и всё!"))
    }
}
