package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.GraphicsSession
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kit of the film look on a device: a full picture plays with no event over its limit, its picture changes, and its textures are there. */
class FilmKitTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val surface = ToolSurface("picture", 800, 600, null, null, "fixed", "flat")

    @Test fun aFullPicturePlaysInTime() = runBlocking {
        val directory = File(checkNotNull(context.getExternalFilesDir(null)), "film-kit").apply { mkdirs() }
        for ((name, source) in SLIDES) {
            val session = GraphicsSession(context)
            try {
                var result = session.open(FilmKit.source(context, source), "{\"t\":0,\"from\":-1}")
                assertEquals("$name ${result.message}", "OK", result.status)
                val times = mutableListOf<Long>()
                val sizes = mutableListOf<Int>()
                val checks = mutableListOf<Long>()
                val drawn = mutableListOf<Long>()
                val shots = mutableListOf<Bitmap>()
                repeat(EVENTS) { at ->
                    val state = JSONObject(checkNotNull(result.json)).getJSONObject("state").toString()
                    val start = SystemClock.elapsedRealtimeNanos()
                    result = session.event(JSONObject().put("type", "timer").put("timerId", "film"), state)
                    times += (SystemClock.elapsedRealtimeNanos() - start) / 1_000
                    assertEquals("$name event $at: ${result.message}", "OK", result.status)
                    val parse = SystemClock.elapsedRealtimeNanos()
                    com.alpha.assistant.sandbox.SandboxContract.validateResult(result.json!!, liveInput = false)
                    checks += (SystemClock.elapsedRealtimeNanos() - parse) / 1_000
                    val json = JSONObject(checkNotNull(result.json))
                    // The app checks each drawing with this rule: a picture that the kit gives is one that the app takes.
                    if (at == 0 || at == EVENTS - 1) ArtifactProtocol.validateSurfaces(json.getJSONObject("surfaces"))
                    val commands = json.getJSONObject("surfaces").getJSONObject("picture").getJSONArray("commands")
                    sizes += commands.toString().length
                    val shot = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
                    val images = LibraryImages.ids(json.getJSONObject("surfaces")).mapNotNull { id -> LibraryImages.load(context, id)?.let { LibraryImages.key(id) to it } }.toMap()
                    assertTrue("$name has its texture", LibraryImages.key(if ("table:true" in source) "look.film.linen" else "look.film.grain") in images)
                    val draw = SystemClock.elapsedRealtimeNanos()
                    drawSurfaceFrame(Canvas(shot), surface, commands, 800f, 600f, emptyMap(), images)
                    drawn += (SystemClock.elapsedRealtimeNanos() - draw) / 1_000
                    if (at == 25 || at == EVENTS - 1) shots += shot else shot.recycle()
                }
                shots.forEachIndexed { at, shot -> File(directory, "$name-$at.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                fun line(all: List<Long>) = all.sorted().let { "median ${it[it.size / 2]} p95 ${it[it.size * 95 / 100]} max ${it.last()}" }
                Log.i("AlphyFilmKit", "$name event us ${line(times)}; its checks us ${line(checks)}; draw us ${line(drawn)}; bytes ${sizes.min()}..${sizes.max()}")
                // The basket is drawn last. A full picture loses small marks, and never a thing.
                if (name == "full") for (shot in shots) assertTrue("the basket is there", shot.getPixel(250, 424).let { android.graphics.Color.red(it) > android.graphics.Color.green(it) + 20 })
                if (name == "sun") assertTrue("the sun of a near view stays under the icons of the player", shots[0].getPixel(720, 194).let { android.graphics.Color.red(it) > 150 })
                if (name == "air") assertTrue("the whole picture gets darker, also its ground", listOf(150 to 200, 300 to 420).all { (x, y) -> shots[1].getPixel(x, y).let { android.graphics.Color.green(it) } < shots[0].getPixel(x, y).let { android.graphics.Color.green(it) } - 10 })
                if (name == "near") {
                    fun light(x: Int, y: Int) = shots[0].getPixel(x, y).let { android.graphics.Color.red(it) > 150 && android.graphics.Color.blue(it) > 110 }
                    assertTrue("the place is near too", (120..280 step 20).any { y -> (260..540 step 20).any { x -> light(x, y) } })
                    assertTrue("no far house stands behind it", (370..430 step 10).none { y -> (600..700 step 10).any { x -> light(x, y) } })
                }
                assertTrue("$name changes", !shots[0].sameAs(shots[1]))
                assertTrue("$name: an event takes at most the 40 ms of its clock: ${line(times)}", times.sorted()[times.size / 2] < 40_000)
            } finally { session.close() }
        }
    }

    /** The strict reader of a result reads each number by hand. */
    @Test fun aResultHasTheNumbersOfJson() {
        fun reads(value: String) = runCatching { com.alpha.assistant.sandbox.SandboxContract.objectFrom("{\"n\":[$value,1]}") }.isSuccess
        for (value in listOf("0", "-0", "7", "-12.5", "0.25", "1e3", "1E+3", "-2.5e-10")) assertTrue(value, reads(value))
        for (value in listOf("01", "-", "+1", ".5", "1.", "1e", "1e+", "--1", "0x1", "1.2.3", "NaN", "")) assertTrue(value, !reads(value))
    }

    @Test fun onlyASlideOfTheFormGetsTheKit() {
        val other = "const getFilm=1; return {state:input.state};"
        assertEquals(other, FilmKit.source(context, other))
        assertTrue(FilmKit.source(context, "const f=Film(input,{});return f.done();").length > 20_000)
    }

    /** A slow phone plays a picture in fewer steps, and not slower: a touch of three seconds takes three seconds. */
    @Test fun aPictureKeepsTheTimeOfTheClock() = runBlocking {
        val session = GraphicsSession(context)
        try {
            var result = session.open(FilmKit.source(context, SLIDES.getValue("frost")), "{\"t\":0,\"from\":-1}")
            val start = SystemClock.elapsedRealtime()
            repeat(6) {
                if (it > 0) kotlinx.coroutines.delay(400)
                assertEquals(result.message, "OK", result.status)
                result = session.event(JSONObject().put("type", "timer").put("timerId", "film"), JSONObject(checkNotNull(result.json)).getJSONObject("state").toString())
            }
            val passed = (SystemClock.elapsedRealtime() - start) / 1_000.0
            assertEquals(passed, JSONObject(checkNotNull(result.json)).getJSONObject("state").getDouble("t"), .3)
        } finally { session.close() }
    }

    /** A slow phone needs more than the time of a game for a step now and then. A picture of a lesson goes on after it, and a step with no end still stops. */
    @Test fun aSlowStepDoesNotStopAPicture() = runBlocking {
        fun source(ms: Int) = "const s=input.state;if(input.event.type==='timer'){s.t+=1;const at=Date.now();while(Date.now()-at<$ms);}return {state:s};"
        for ((ms, expected) in listOf(220 to "OK", 2_000 to "TIMEOUT")) {
            val session = com.alpha.assistant.sandbox.SandboxClient(context).retainedSession(GraphicsContract.LESSON_STEP_MS)
            try {
                val state = JSONObject().put("t", 0)
                fun input(type: String) = JSONObject().put("artifactId", "a").put("revision", 1).put("state", state).put("event", JSONObject().put("type", type).apply { if (type == "timer") put("timerId", "film") })
                assertEquals("OK", session.open(source(ms), input("open"), waitForRetainedRelease = true) { true }.status)
                assertEquals("a step of $ms ms", expected, session.dispatch(input("timer")).status)
            } finally { session.close() }
        }
    }

    private companion object {
        const val EVENTS = 125
        const val PLACE = """const SHEET={"place":[["land",452,{"ink":"wood","floor":"green","deck":100}]],"child":{"hair":"buns","skin":"tan","top":"red"}};const s=input.state,f=Film(input,SHEET);"""
        /** The heaviest kinds of pictures that the prompt permits: a tree with a child and a lens, water with a cloud and rain, and a print that opens. */
        val SLIDES = mapOf(
            "lens" to PLACE + "const k=f.over(1,5);f.place();f.tree(240,424,360,{leaves:1-.5*k,ink:'amber'});f.child(500,446,170,{reach:[440,310],look:-1});" +
                "f.lens(600,186,116,[330,150],()=>{f.thing([{shape:'tube',points:[[-150,-96],[150,-44]],width:46,ink:'wood'}]);f.leaf(6-4*k,-34+36*k,132,{turn:3.14+.22*k,ink:'amber'});});return f.done();",
            "water" to PLACE + "const k=f.over(.6,4);f.land(412,{ink:'graphite',floor:'steel',deck:92,dip:{x:330,w:380,h:62}});f.pool(412,{x:330,w:380,h:62},{level:.2+.6*k});f.rain(330,190,290,425);f.cloud(330,164,430,{heavy:.9-.4*k});f.house(640,352,150);return f.done();",
            // A whole yard: what a story of a lesson can need in one picture.
            // A painter gives a look as a point, as it does for reach.
            "look" to PLACE + "f.land(440,{ink:'wood',floor:'green',deck:120});f.child(250,430,220,{look:[600,300],mood:'wonder'});f.adult(500,430,300,{look:'left'});f.thing([{shape:'tube',points:[[-40,0],[40,-20*f.over(0,3)]],ink:'brass'}],{at:[380,200]});return f.done();",
            "full" to PLACE + "f.land(440,{ink:'wood',floor:'green',deck:120});f.tree(150,430,330,{to:'amber',turned:.3+.4*f.over(0,3)});f.house(660,392,150);f.child(330,430,170,{reach:[380,300],mood:'wonder'});f.adult(450,430,250);f.animal(560,434,90,{kind:'cat'});f.bird(400,170,60,{pose:'fly',ink:'graphite'});f.thing([{shape:'oval',x:0,y:-14,w:60,h:34,ink:'wood'},{shape:'tube',points:[[-28,-16],[0,-56],[28,-16]],smooth:true,width:5,ink:'wood'}],{at:[250,436]});for(let i=0;i<3;i++)f.leaf(230+i*14,410,18,{turn:i});return f.done();",
            "air" to PLACE + "f.place();f.house(640,440,150);f.air({dark:f.over(1.5,2)});return f.done();",
            "frost" to PLACE + "f.place();f.house(640,440,150);f.air({cold:f.over(1.5,2)});return f.done();",
            "sun" to PLACE + "f.camera(400,420,1.6);f.place();f.sun(600,200,46);f.drop(400+40*f.over(1.5,2),420,40);return f.done();",
            // The camera comes after the place, as a painter writes it: the house of the place is there one time, near.
            "near" to PLACE.replace("\"deck\":100}]]", "\"deck\":100}],[\"house\",640,440,150]]") + "f.place();f.camera(640,440,2.5);f.drop(500+20*f.over(1.5,2),420,20);return f.done();",
            "living" to PLACE + "f.land(440,{ink:'wood',floor:'green',deck:120});f.tree(150,430,330,{to:['amber','red'],turned:f.over(0,3)});f.bird(330,190,90,{pose:'fly',tail:'fork',ink:'graphite'});f.bird(300,432,80,{ink:'brass'});f.animal(480,434,130,{kind:'cat',ink:'amber'});f.animal(660,434,130,{kind:'dog',ink:'wood',pose:'walk',flip:true});return f.done();",
            "cold" to PLACE + "f.land(440,{ink:'graphite',floor:'wood',deck:120});f.vessel(400,430,190,300,{level:.7,cold:f.over(.2,4)});return f.done();",
            "people" to PLACE.replace("\"top\":\"red\"}", "\"top\":\"red\"},\"adult\":{\"hair\":\"short\",\"skin\":\"fair\",\"top\":\"steel\",\"hairInk\":\"ivory\"}") +
                "f.place();f.tree(180,424,360,{ink:'leaf',to:'amber',turned:f.over(1,5)});f.adult(420,436,300,{reach:[230,260],look:-1});f.child(560,446,190,{look:-1,mood:'wonder'});return f.done();",
            "small" to "const s=input.state;if(1){return {state:s,surfaces:{picture:{commands:[{type:'image',id:'look.film.grain',x:0,y:0,width:800,height:600},{type:'circle',x:100+Math.random()*50,y:100,radius:30,color:'#FFFFFF'}]}},timers:[{id:'film',intervalMs:40}]}}Film(input,{});",
            "print" to PLACE + "const k=f.over(1,3);f.ground({table:true});f.print(400,300,560,420,{turn:-2,draw:()=>f.leaf(0,150,300)});f.ring(400,300,300,300,k);return f.done();",
        )
    }
}
