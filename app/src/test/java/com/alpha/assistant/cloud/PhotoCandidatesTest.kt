package com.alpha.assistant.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

/** The candidates of a photo search (the owner's phone, Alpha 39: one photo of a card, because small thumbs and repeats took the 8 places). */
class PhotoCandidatesTest {
    private fun commons(url: String) = WebPicture(url, "https://commons.wikimedia.org/wiki/Category:Cheetahs", "commons.wikimedia.org", "")
    private fun pexels(id: Int) = WebPicture("https://images.pexels.com/photos/$id/a.jpeg?w=640", "https://www.pexels.com/photo/$id/", "pexels.com", "")
    private val thumbs = "https://thumb.wikimedia.org/wikipedia/commons/thumb"

    @Test fun aSmallThumbGoesAndOneFileIsOnePhoto() {
        val narrow = commons("$thumbs/6/6b/Gepard.jpg/250px-Gepard.jpg?utm_content=parser")
        val tiny = commons("$thumbs/a/ab/Sprint.jpg/120px-Sprint.jpg")
        val wide = commons("$thumbs/6/6b/Gepard.jpg/960px-Gepard.jpg?utm_content=gallery")
        val original = commons("https://upload.wikimedia.org/wikipedia/commons/6/6b/Gepard.jpg")
        val alone = commons("https://upload.wikimedia.org/wikipedia/commons/c/cd/Run.jpg")
        assertEquals(listOf(wide, pexels(1), alone), photoCandidates(listOf(narrow, tiny, pexels(1), wide, original, alone)))
    }

    @Test fun atMost16CandidatesStayInTheirOrder() {
        assertEquals((1..PHOTO_CANDIDATES).map(::pexels), photoCandidates((1..20).map(::pexels)))
    }
}
