package com.alpha.assistant.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A4 and A8: the parse of the contract, each rule of [PackCheck], and each rule of [RouteCheck]. The pack is about bridges, with invented ids. */
class PackCheckTest {
    private fun card(id: String, subject: String) =
        """{"id":"$id","subject":"$subject","text":"Card $id.","source":{"title":"Book","link":"https://example.org/$id"}}"""

    private fun step(id: String, cards: String, show: String = "null", ask: String = "null", wait: Boolean = false) =
        """{"id":"$id","idea":"Idea $id.","text":"Text $id.","cards":[$cards],"show":$show,"ask":$ask,"wait":$wait}"""

    private val pack = """
    {"subjects":[
      {"id":"eng.bridges.arch","title":"Арочный мост","line":"Арка держит груз сжатием.","score":0.7,"steps":[
        ${step("s1", "\"c1\"", """{"view":"eng.bridges.arch_scene","action":"load"}""")},
        ${step("s2", "\"c1\",\"c9\"")},
        ${step("s3", "\"c2\"", """{"view":"eng.bridges.arch_scene","action":"melt"}""")},
        ${step("s4", "\"c2\"", """{"view":"eng.bridges.ghost_view","action":null}""")},
        ${step("s5", "\"c2\"", """{"view":"eng.bridges.arch_picture","action":null}""", wait = true)},
        ${step("s6", "\"c2\"", """{"view":"eng.bridges.arch_scene","action":"load"}""", ask = """{"text":"Что держит арку?","answer":"Сжатие.","card":"c1"}""", wait = true)}
      ]},
      {"id":"eng.bridges.cable","title":"Вантовый мост","line":"Тросы держат пролёт.","score":null,"steps":[${step("s1", "\"c3\"")}]},
      {"id":"eng.bridges.empty","title":"Пустой","line":"Нет шагов.","score":null,"steps":[${step("s1", "\"c404\"")}]}
    ],
    "cards":[${card("c1", "eng.bridges.arch")},${card("c2", "eng.bridges.arch")},${card("c3", "eng.bridges.cable")}],
    "links":[
      {"id":"l1","from":"eng.bridges.arch","to":"eng.bridges.cable","kind":"needs","claim":"c3","claimSubject":"eng.bridges.cable"},
      {"id":"l2","from":"eng.bridges.arch","to":"eng.bridges.moon","kind":"inside","claim":"c1","claimSubject":"eng.bridges.arch"},
      {"id":"l3","from":"eng.bridges.arch","to":"eng.bridges.cable","kind":"feeds","claim":"c77","claimSubject":"eng.bridges.arch"},
      {"id":"l4","from":"eng.bridges.cable","to":"eng.bridges.empty","kind":"explains","claim":"c3","claimSubject":"eng.bridges.cable"}
    ],
    "views":[
      {"id":"eng.bridges.arch_scene","subject":"eng.bridges.arch","kind":"scene","names":{"ru":["арка в 3D"]},"line":{"ru":"Арка."},
       "actions":[{"id":"load","names":{"ru":"Груз"},"line":{"ru":"Кладёт груз."}}],"waits":"loaded",
       "files":[{"name":"scene.js","hash":"${"a".repeat(64)}","bytes":100},{"name":"stone.webp","hash":"${"b".repeat(64)}","bytes":200}],
       "scene":{"contract":1,"code":"scene.js","textures":[{"slot":"stone","file":"stone.webp","width":512,"height":256}],"data":[]}},
      {"id":"eng.bridges.arch_picture","subject":"eng.bridges.arch","kind":"picture","names":{"ru":["арка"]},"line":{"ru":"Рисунок арки."},
       "actions":[],"waits":null,"files":[{"name":"picture.webp","hash":"${"c".repeat(64)}","bytes":300}]}
    ]}
    """.trimIndent()

    @Test fun theContractParses() {
        val parsed = StorePack.parse(pack)
        assertEquals(3, parsed.subjects.size)
        assertEquals(0.7, parsed.subjects[0].score!!, 0.0)
        assertNull(parsed.subjects[1].score)
        val first = parsed.subjects[0].steps[0]
        assertEquals(StorePack.Show("eng.bridges.arch_scene", "load"), first.show)
        assertEquals("Что держит арку?", parsed.subjects[0].steps[5].ask?.text)
        assertEquals("https://example.org/c1", parsed.cards[0].source.link)
        val scene = parsed.views[0]
        assertEquals("loaded", scene.waits)
        assertEquals("Груз", scene.actions.single().names["ru"])
        assertEquals("stone", scene.scene!!.textures.single().slot)
        assertNull(parsed.views[1].scene)
        assertEquals("needs", parsed.links[0].kind)
    }

    @Test fun anEmptyAnswerParsesAndABrokenOneThrows() {
        assertTrue(StorePack.parse("""{"subjects":[],"cards":[],"links":[],"views":[]}""").subjects.isEmpty())
        for (bad in listOf("", "[]", "{", """{"subjects":[{"id":1}],"cards":[],"links":[],"views":[]}""", """{"subjects":"x"}"""))
            assertTrue(bad, runCatching { StorePack.parse(bad) }.isFailure)
    }

    @Test fun packCheckKeepsOnlyWhatIsConsistent() {
        val (checked, dropped) = PackCheck.check(StorePack.parse(pack))
        val arch = checked.subjects.single { it.id == "eng.bridges.arch" }
        // s2 names the absent card c9: the step goes.
        assertEquals(listOf("s1", "s3", "s4", "s5", "s6"), arch.steps.map { it.id })
        // s3 names an action that its view does not have, and s4 a view that the pack does not have: the show goes, the step stays.
        assertNull(arch.steps.single { it.id == "s3" }.show)
        assertNull(arch.steps.single { it.id == "s4" }.show)
        // s5 waits on a picture with no waits field: the wait goes. s6 waits on the scene with waits: the wait stays.
        assertFalse(arch.steps.single { it.id == "s5" }.wait)
        assertTrue(arch.steps.single { it.id == "s6" }.wait)
        // The subject with no step left goes.
        assertFalse(checked.subjects.any { it.id == "eng.bridges.empty" })
        // l2 names an absent subject, l3 an absent claim, and l4 a subject that has no step left.
        assertEquals(listOf("l1"), checked.links.map { it.id })
        assertEquals(PackCheck.Dropped(steps = 2, shows = 2, links = 3, waits = 1, subjects = 1), dropped)
    }

    @Test fun routeCheckNamesEachFault() {
        val (checked, _) = PackCheck.check(StorePack.parse(pack))
        val arch = "eng.bridges.arch"
        val cable = "eng.bridges.cable"
        fun faults(vararg route: Pair<String, String?>) = RouteCheck.faults(route.map { RouteCheck.Item(it.first, it.second) }, checked)
        assertEquals(emptyList<String>(), faults(arch to null, cable to "l1"))
        // The link joins its two subjects in either order.
        assertEquals(emptyList<String>(), faults(cable to null, arch to "l1"))
        assertEquals(listOf("the route has 1 subjects, and a route has 2 to 6"), faults(arch to null))
        assertEquals(listOf("the first subject eng.bridges.arch has a via"), faults(arch to "l1", cable to "l1"))
        assertEquals(listOf("subject eng.bridges.moon is not in the pack"), faults(arch to null, "eng.bridges.moon" to "l1"))
        assertEquals(listOf("link l2 is not in the pack"), faults(arch to null, cable to "l2"))
        assertEquals(listOf("subject eng.bridges.cable has no via"), faults(arch to null, cable to null))
        assertEquals(listOf("subject eng.bridges.arch is twice in the route"), faults(arch to null, cable to "l1", arch to "l1"))
        val long = (1..7).map { if (it == 1) arch to null else if (it % 2 == 0) cable to "l1" else arch to "l1" }
        assertTrue(faults(*long.toTypedArray()).contains("the route has 7 subjects, and a route has 2 to 6"))
    }

    @Test fun aLinkThatDoesNotJoinThePairIsAFault() {
        val extra = pack.replace(""""views":[""", """"views":[""").replace(
            """{"id":"l1","from":"eng.bridges.arch""", """{"id":"l9","from":"eng.bridges.cable","to":"eng.bridges.cable","kind":"needs","claim":"c3","claimSubject":"x"},{"id":"l1","from":"eng.bridges.arch""")
        val checked = StorePack.parse(extra)
        val faults = RouteCheck.faults(listOf(RouteCheck.Item("eng.bridges.arch", null), RouteCheck.Item("eng.bridges.cable", "l9")), checked)
        assertEquals(listOf("link l9 does not join eng.bridges.arch and eng.bridges.cable"), faults)
    }

    @Test fun aRouteParsesFromTheModelAnswer() {
        assertEquals(listOf(RouteCheck.Item("a.b.c", null), RouteCheck.Item("d.e.f", "l1")),
            RouteCheck.parse("""{"route":[{"subject":"a.b.c","via":null},{"subject":"d.e.f","via":"l1"}]}"""))
        assertNull(RouteCheck.parse("not json"))
        assertNull(RouteCheck.parse("""{"route":[{"via":null}]}"""))
    }
}
