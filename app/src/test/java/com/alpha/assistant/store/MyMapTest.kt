package com.alpha.assistant.store

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map of the phone (knowledge map plan, job 1): the kept lands with their ETag, the new ids of a second keep, the stars, the last land, and the goals. */
class MyMapTest {
    private val dir: File = Files.createTempDirectory("my-map").toFile()

    private fun land(vararg ids: String) = """{"id":"t.land","name":"Земля","parent":"t","area":"t","subjects":[""" +
        ids.joinToString(",") { """{"id":"$it","topic":"t.land","name":"Имя $it","line":"","age":3,"needs":[],"page":false}""" } + "]}"

    @Test fun aKeptLandIsReadWithItsTag() {
        val map = MyMap(dir)
        assertNull(map.land("t.land"))
        assertEquals(emptySet<String>(), map.keep("t.land", land("t.a", "t.b"), "\"e1\""))
        val again = MyMap(dir)
        assertEquals(listOf("t.a", "t.b"), again.land("t.land")?.subjects?.map { it.id })
        assertEquals("Земля", again.land("t.land")?.name)
        assertEquals("\"e1\"", again.etag("t.land"))
    }

    @Test fun aSecondKeepGivesTheNewIds() {
        val map = MyMap(dir)
        map.keep("t.land", land("t.a", "t.b"), "e1")
        assertEquals(setOf("t.c"), map.keep("t.land", land("t.a", "t.c", "t.b"), "e2"))
        assertEquals("e2", map.etag("t.land"))
        assertEquals(emptySet<String>(), map.keep("t.land", land("t.a"), "e3"))
    }

    @Test fun aLandThatDoesNotParseIsNotKept() {
        val map = MyMap(dir)
        map.keep("t.land", land("t.a"), "e1")
        assertEquals(emptySet<String>(), map.keep("t.land", "{not json", "e2"))
        assertEquals("e1", map.etag("t.land"))
        assertEquals(listOf("t.a"), map.land("t.land")?.subjects?.map { it.id })
    }

    @Test fun eachKeptLandIsListedLatestFirst() {
        val map = MyMap(dir)
        assertEquals(emptyList<Land>(), map.lands())
        map.keep("t.land", land("t.a"), "e1")
        map.keep("t.other", land("t.b"), "e1")
        File(dir, "lands/t.broken.json").writeText("{broken")
        File(dir, "lands/t.land.json").setLastModified(1_000)
        assertEquals(listOf("t.b", "t.a"), MyMap(dir).lands().map { it.subjects.single().id })
    }

    @Test fun starsAreKeptOnceAndStayAfterARestart() {
        val map = MyMap(dir)
        val subject = Land.parse(land("t.a"))!!.subjects.single()
        map.star(subject)
        map.star(subject)
        assertEquals(listOf(Star("t.a", "t.land", 3)), MyMap(dir).stars())
    }

    @Test fun brokenFilesGiveNullAndNoCrash() {
        val map = MyMap(dir)
        map.keep("t.land", land("t.a"), "e1")
        map.star(Land.parse(land("t.a"))!!.subjects.single())
        map.setGoal("t.land", "t.a")
        dir.walkTopDown().filter { it.isFile }.forEach { it.writeText("{broken") }
        val again = MyMap(dir)
        assertNull(again.land("t.land"))
        assertNull(again.etag("t.land"))
        assertEquals(emptyList<Star>(), again.stars())
        assertNull(again.goal("t.land"))
        assertNull(again.last)
        // A topic id that is no dotted id is never a file name.
        assertNull(again.land("../x"))
        assertEquals(emptySet<String>(), again.keep("../x", land("t.a"), "e1"))
        assertTrue(File(dir.parentFile, "x.json").exists().not())
    }

    @Test fun aGoalIsSetAndRemovedAndTheLastLandStays() {
        val map = MyMap(dir)
        map.setGoal("t.land", "t.a")
        map.last = "t.land"
        assertEquals("t.a", MyMap(dir).goal("t.land"))
        assertEquals("t.land", MyMap(dir).last)
        map.setGoal("t.land", null)
        assertNull(MyMap(dir).goal("t.land"))
    }

    @Test fun theWorldIsKeptWithItsTag() {
        val map = MyMap(dir)
        assertNull(map.world())
        map.keepWorld("""{"bands":[0,3],"areas":[]}""", "w1")
        assertEquals("""{"bands":[0,3],"areas":[]}""", MyMap(dir).world())
        assertEquals("w1", MyMap(dir).worldEtag())
    }
}
