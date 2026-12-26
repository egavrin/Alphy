package com.alpha.assistant.tools

import com.alpha.assistant.sandbox.SandboxContract
import org.json.JSONArray
import org.json.JSONObject

/** Closed drawing data only. Generated code has no native bindings. */
/** A drawing surface. [style] is the one style of its drawing (SurfaceStyle): "scene", "shapes", "flat", or null for the scene rules with no sky and no hill. */
data class ToolSurface(val id: String,val width: Int,val height: Int,val x: Int?=null,val y: Int?=null,val sizing: String="fixed",val style: String?=null)
object GraphicsContract {
    /** A full picture of the film kit (assets/filmkit/film.js stops at 72000) and its envelope. An app is asked for 32 KiB (ArtifactProtocol.modelGuidance). */
    const val FRAME_BYTES=73728
    /** Asynchronous submission-to-result watchdog, not script CPU time or a frame-rate guarantee. */
    const val EVALUATION_MS=100L
    /** A step of a picture of a lesson. It is no game: one slow step on a loaded phone must not end it, and its time follows the clock. */
    const val LESSON_STEP_MS=500L
    /** The color role of a drawing that follows the theme. NativeToolUi.drawingRoles gives its color. */
    internal const val SURFACE_ROLE="surface"
    class Budget {
        internal var commands=0
        internal var pairs=0
        internal var chars=0
        internal var segments=0
        internal var stops=0
        internal var bytes=0
        internal val bitmapHandles=mutableSetOf<String>()
        internal val libraryImages=mutableSetOf<String>()
        /** The transformed extent of the drawn points, for the app agent's screen text. */
        internal var left=Double.POSITIVE_INFINITY
        internal var top=Double.POSITIVE_INFINITY
        internal var right=Double.NEGATIVE_INFINITY
        internal var bottom=Double.NEGATIVE_INFINITY
    }
    private fun keys(o: JSONObject)=o.keys().asSequence().toSet()
    private fun number(o: JSONObject,key: String,min: Double = -8192.0,max: Double = 8192.0): Double = scalar(o.get(key),min,max)
    private fun scalar(value: Any,min: Double = -8192.0,max: Double = 8192.0): Double {
        require(value is Number && value.toDouble().isFinite() && value.toDouble() in min..max) {"Drawing number exceeds its limit."}
        return value.toDouble()
    }
    fun declaration(o: JSONObject,schema: JSONObject): ToolSurface {
        val positioned=o.has("x") || o.has("y")
        require(keys(o)==setOf("id","width","height")+(if(positioned)setOf("x","y") else emptySet())+(if(o.has("sizing"))setOf("sizing") else emptySet())+(if(o.has("style"))setOf("style") else emptySet()))
        require(!o.has("sizing") || o.get("sizing") in setOf("fixed","viewport"))
        require(!o.has("style") || o.get("style") in SurfaceStyle.STYLES)
        require(o.get("id") is String && o.getString("id").matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")))
        require(o.get("width") is Int && o.get("height") is Int)
        require(o.getInt("width") in 64..2048 && o.getInt("height") in 64..2048)
        if(positioned) {
            require(o.get("x") is Int && o.get("y") is Int)
            require(o.getInt("x") in 0..4096-o.getInt("width") && o.getInt("y") in 0..4096-o.getInt("height"))
        }
        return ToolSurface(o.getString("id"),o.getInt("width"),o.getInt("height"),if(positioned)o.getInt("x") else null,if(positioned)o.getInt("y") else null,o.optString("sizing","fixed"),if(o.has("style"))o.getString("style") else null)
    }
    fun event(type: String,dt: Int = 0,x: Double = 0.0,y: Double = 0.0,phase: String = "move",pointer: Int = 0,surfaceId: String = "main"): JSONObject =
        JSONObject().put("type",type).apply {when(type) {
            "frame" -> {put("dt",dt);put("surfaceId",surfaceId)}
            "pointer" -> {put("surfaceId",surfaceId);put("x",x);put("y",y);put("phase",phase);put("pointer",pointer)}
            "start","pause","resume","restart","stop" -> put("surfaceId",surfaceId)
        }}.also(::validateEvent)
    /** One accelerometer sample in display-aligned m/s². */
    fun tilt(x: Double, y: Double, sequence: Long, timestampMillis: Long): JSONObject = JSONObject().put("type", "sensor")
        .put("sensor", "accelerometer").put("sequence", sequence).put("timestampMillis", timestampMillis)
        .put("x", x).put("y", y).put("z", 9.8).also(::validateEvent)
    fun viewport(surface: ToolSurface): JSONObject = JSONObject().put("type","viewport").put("surfaceId",surface.id)
        .put("width",surface.width).put("height",surface.height).also(::validateEvent)
    fun validateSurfaceEvent(event: JSONObject,surfaces: Map<String,ToolSurface>) {
        validateEvent(event)
        if(!event.has("surfaceId"))return
        val surface=requireNotNull(surfaces[event.getString("surfaceId")]) {"Unknown surface ID."}
        when(event.getString("type")) {
            "viewport" -> require(surface.sizing=="viewport") {"Only viewport surfaces accept viewport events."}
            "pointer" -> require(event.getDouble("x")<=surface.width && event.getDouble("y")<=surface.height) {"Pointer coordinates exceed the effective surface."}
        }
    }
    fun validateEvent(o: JSONObject) {
        require(o.get("type") is String)
        val expected=when(o.getString("type")) {
            "start","pause","resume","restart","stop" -> setOf("type","surfaceId")
            "viewport" -> {require(o.get("width") is Int && o.getInt("width") in 64..2048 && o.get("height") is Int && o.getInt("height") in 64..2048);setOf("type","surfaceId","width","height")}
            "frame" -> {require(o.get("dt") is Int);number(o,"dt",0.0,50.0);setOf("type","surfaceId","dt")}
            "pointer" -> {number(o,"x",0.0,2048.0);number(o,"y",0.0,2048.0);require(o.get("pointer") is Int && o.getInt("pointer") in 0..1);require(o.get("phase") in setOf("down","move","up","cancel"));setOf("type","surfaceId","x","y","phase","pointer")}
            "sensor" -> {
                require(o.get("sensor") == "accelerometer")
                for (key in listOf("sequence", "timestampMillis")) {
                    val value = o.get(key)
                    require((value is Int || value is Long) && (value as Number).toLong() > 0)
                }
                for (key in listOf("x", "y", "z")) number(o, key, -Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble())
                setOf("type", "sensor", "sequence", "timestampMillis", "x", "y", "z")
            }
            "timer" -> {require(o.get("timerId") is String && o.getString("timerId").matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")));setOf("type","timerId")}
            else -> error("Unsupported artifact event")
        }
        require(keys(o)==expected)
        if(o.has("surfaceId"))require(o.get("surfaceId") is String && o.getString("surfaceId").matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")))
    }
    private val hexColor=Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")
    private val bitmapHandle=Regex("[0-9a-f]{64}")
    /**
     * [orGradient] is true for a command color, which can also be a gradient object, and false for a gradient stop. The role surface of a
     * drawing (NativeToolUi.drawingRoles) passes too. The text of a fault leaves it out, so a prompt does not change (L1 item 6).
     */
    private fun color(value: Any,path: String,orGradient: Boolean) {
        if(value is String && (value in ToolUiCatalog.tones || value == SURFACE_ROLE || value.matches(hexColor) || toneOf(value) != null)) return
        val expected=ToolUiCatalog.tones.joinToString(", ")+", #RRGGBB, "+if(orGradient) "#AARRGGBB, or a gradient object" else "or #AARRGGBB"
        throw ToolValidationFailure(ToolValidationCategory.DRAWING,ToolValidationDetails("drawing.color",path,expected,"\"${value.toString().take(40)}\""))
    }
    /** A tone of a role (stage 6, L2): the role, a step of +1 to +3 (lighter) or -1 to -3 (darker), and an alpha in percent. */
    internal data class Tone(val role: String,val step: Int,val alpha: Int)
    private val tone=Regex("(${(ToolUiCatalog.tones+SURFACE_ROLE).joinToString("|")})([+-][123])?(?:@(\\d{1,3}))?")
    /** "accent+1", "accent-2", "accent@40", or "accent+1@40" as its tone. Null for a plain role, for each other text, and for an alpha above 100. */
    internal fun toneOf(value: String): Tone? = tone.matchEntire(value)?.takeIf { it.groupValues[2].isNotEmpty() || it.groupValues[3].isNotEmpty() }?.let {
        Tone(it.groupValues[1],it.groupValues[2].toIntOrNull() ?: 0,it.groupValues[3].toIntOrNull() ?: 100).takeIf { tone -> tone.alpha <= 100 }
    }
    /** The gradient of a drawing command: the `gradient` object, or a JSON object under `color`. Null for a solid color. */
    internal fun gradientOf(command: JSONObject): JSONObject? = command.optJSONObject("gradient") ?: command.optJSONObject("color")
    private val identity=doubleArrayOf(1.0,0.0,0.0,1.0,0.0,0.0)
    private fun transform(parent: DoubleArray,raw: JSONArray): DoubleArray {
        require(raw.length()==6)
        val m=DoubleArray(6) {scalar(raw.get(it),if(it<4)-1024.0 else -8192.0,if(it<4)1024.0 else 8192.0)}
        require(kotlin.math.abs(m[0]*m[3]-m[1]*m[2])>=0.00000001) {"Singular drawing transform."}
        val p=parent
        return doubleArrayOf(p[0]*m[0]+p[2]*m[1],p[1]*m[0]+p[3]*m[1],p[0]*m[2]+p[2]*m[3],p[1]*m[2]+p[3]*m[3],p[0]*m[4]+p[2]*m[5]+p[4],p[1]*m[4]+p[3]*m[5]+p[5]).also {a -> require(a.all(Double::isFinite) && a.take(4).all {it in -1024.0..1024.0}) {"Composed transform exceeds its limit."}}
    }
    fun frame(raw: String,eventType: String,budget: Budget=Budget(),surfacePath: String="$.surfaces[0]"): JSONObject {
        budget.bytes+=raw.toByteArray(Charsets.UTF_8).size
        require(budget.bytes<=FRAME_BYTES) {"The drawing has ${budget.bytes} bytes and the limit is $FRAME_BYTES. Draw fewer things."}
        val o=SandboxContract.objectFrom(raw)
        require(keys(o)==setOf("commands"))
        fun point(x: Double,y: Double,m: DoubleArray,count: Boolean=true) {
            if(count)require(++budget.pairs<=2048)
            val tx=m[0]*x+m[2]*y+m[4];val ty=m[1]*x+m[3]*y+m[5]
            require(tx.isFinite() && tx in -8192.0..8192.0)
            require(ty.isFinite() && ty in -8192.0..8192.0)
            budget.left=minOf(budget.left,tx);budget.right=maxOf(budget.right,tx)
            budget.top=minOf(budget.top,ty);budget.bottom=maxOf(budget.bottom,ty)
        }
        fun bounds(x: Double,y: Double,w: Double,h: Double,m: DoubleArray) {
            point(x,y,m);point(x+w,y,m,false);point(x,y+h,m,false);point(x+w,y+h,m,false)
        }
        fun paint(c: JSONObject,m: DoubleArray,path: String): Set<String> {
            require(c.has("color") xor c.has("gradient")) {"Use exactly one color or gradient."}
            // Read the gradient key explicitly, so a gradient that is not an object names that key.
            val g=if(c.has("gradient")) c.getJSONObject("gradient") else c.optJSONObject("color")
            if(g==null) {color(c.get("color"),"$path.color",true);return setOf("color")}
            val gradientPath=if(c.has("gradient")) "$path.gradient" else "$path.color"
            val x=number(g,"x");val y=number(g,"y");point(x,y,m)
            val fields=when(g.getString("type")) {
                "linear" -> {val x2=number(g,"x2");val y2=number(g,"y2");require(x.toFloat()!=x2.toFloat() || y.toFloat()!=y2.toFloat());point(x2,y2,m);setOf("x2","y2")}
                "radial" -> {val r=number(g,"radius",0.1,2048.0);bounds(x-r,y-r,r*2,r*2,m);setOf("radius")}
                else -> error("Unsupported gradient")
            }
            require(keys(g)==setOf("type","x","y","stops")+fields)
            val stops=g.getJSONArray("stops");require(stops.length() in 2..32)
            budget.stops+=stops.length();require(budget.stops<=128)
            var previous=-1.0
            repeat(stops.length()) {
                val stop=stops.getJSONObject(it);require(keys(stop)==setOf("offset","color"))
                val offset=number(stop,"offset",0.0,1.0);require(offset>previous);previous=offset;color(stop.get("color"),"$gradientPath.stops[$it].color",false)
            }
            require(stops.getJSONObject(0).getDouble("offset")==0.0 && previous==1.0)
            return setOf(if(c.has("gradient")) "gradient" else "color")
        }
        fun fields(command: JSONObject, expected: Set<String>, path: String) {
            val actual = keys(command)
            if (actual == expected) return
            val unexpectedStroke = "stroke" in actual && "stroke" !in expected
            throw ToolValidationFailure(ToolValidationCategory.DRAWING, ToolValidationDetails(
                "drawing.command_fields", if (unexpectedStroke) "$path.stroke" else path,
                if (unexpectedStroke) "no stroke field on this drawing command" else "the documented command fields",
                if (unexpectedStroke) "unsupported stroke field" else "missing or unsupported fields"))
        }
        /** flat: true keeps a command or a group, with its children, out of the one style (SurfaceStyle). */
        fun flat(c: JSONObject): Set<String> = if(c.has("flat")) {require(c.get("flat")==true) {"flat is true or absent."};setOf("flat")} else emptySet()
        /**
         * The one style of a drawing (SurfaceStyle; docs/superpowers/specs/2026-11-30-one-style-host-design.md): a soft
         * shadow {y, blur, color} in the units of the surface, round ends of a stroke, and the share of its colors that a dark card keeps.
         */
        fun style(c: JSONObject,path: String,image: Boolean=false): Set<String> = buildSet {
            if(c.has("shadow")) {
                val s=c.getJSONObject("shadow");require(keys(s)==setOf("y","blur","color"))
                number(s,"y",-64.0,64.0);number(s,"blur",0.1,64.0)
                val color=s.get("color");require(color is String && color.matches(hexColor)) {"A shadow needs a #RRGGBB or #AARRGGBB color."}
                add("shadow")
            }
            addAll(flat(c))
            if(image) return@buildSet
            if(c.has("cap")) {require(c.get("cap")=="round" && c.has("stroke")) {"Only a stroke has round ends."};add("cap")}
            if(c.has("backdrop")) {number(c,"backdrop",0.0,1.0);add("backdrop")}
        }
        fun visit(array: JSONArray,depth: Int,m: DoubleArray,path: String) {
            require(depth<=6 && array.length()<=512)
            repeat(array.length()) {i ->
                require(++budget.commands<=512)
                val c=array.getJSONObject(i);val type=c.getString("type")
                val commandPath = "$path[$i]"
                if(type=="group") {
                    fields(c,setOf("type","children")+(if(c.has("transform"))setOf("transform") else emptySet())+flat(c),commandPath)
                    val next=if(c.has("transform"))transform(m,c.getJSONArray("transform")) else m
                    point(0.0,0.0,next,false)
                    visit(c.getJSONArray("children"),depth+1,next,"$commandPath.children")
                    return@repeat
                }
                if(type=="bitmap") {
                    fields(c,setOf("type","resourceId","label","x","y","width","height"),commandPath)
                    val handle=c.get("resourceId")
                    require(handle is String && handle.matches(bitmapHandle)) {"Bitmap drawing needs an opaque image handle."}
                    budget.bitmapHandles.add(handle)
                    require(budget.bitmapHandles.size<=ToolUiCatalog.MAX_IMAGES) {"Drawing exceeds its image limit."}
                    val label=c.get("label")
                    require(label is String && label.isNotBlank()) {"Bitmap drawing needs an accessibility label."}
                    budget.chars+=label.length;require(budget.chars<=2048)
                    val width=number(c,"width",0.0);val height=number(c,"height",0.0)
                    require(width.toFloat()>0 && height.toFloat()>0)
                    bounds(number(c,"x"),number(c,"y"),width,height,m)
                    return@repeat
                }
                // The picture of a ready object of the library (stage 6, I4): the id of its entry, and its box. It has no color: the host
                // draws the image of its assets (LibraryImages).
                if(type=="image") {
                    fields(c,setOf("type","id","x","y","width","height")+style(c,commandPath,image=true),commandPath)
                    val id=c.get("id")
                    require(id is String && id.matches(LibraryImages.ID)) {"An image of the library needs the id of its entry."}
                    budget.libraryImages.add(id)
                    require(budget.libraryImages.size<=LibraryImages.MAX_IN_DRAWING) {"Drawing exceeds its image limit."}
                    val width=number(c,"width",0.0);val height=number(c,"height",0.0)
                    require(width.toFloat()>0 && height.toFloat()>0)
                    bounds(number(c,"x"),number(c,"y"),width,height,m)
                    return@repeat
                }
                val fields=when(type) {
                    "rect","roundRect","arc" -> {
                        bounds(number(c,"x"),number(c,"y"),number(c,"width",0.0),number(c,"height",0.0),m)
                        val extra=when(type) {
                            "roundRect" -> {number(c,"radius",0.0,1024.0);setOf("radius")}
                            "arc" -> {number(c,"start",-360.0,360.0);number(c,"sweep",-360.0,360.0);number(c,"stroke",0.1,128.0);setOf("start","sweep","stroke")}
                            else -> emptySet()
                        }
                        setOf("type","x","y","width","height")+extra
                    }
                    "circle" -> {val r=number(c,"radius",0.0,2048.0);bounds(number(c,"x")-r,number(c,"y")-r,r*2,r*2,m);setOf("type","x","y","radius")}
                    "line" -> {point(number(c,"x"),number(c,"y"),m);point(number(c,"x2"),number(c,"y2"),m);number(c,"stroke",0.1,128.0);setOf("type","x","y","x2","y2","stroke")}
                    "polyline","polygon" -> {
                        val points=c.getJSONArray("points");require(points.length() in (if(type=="polygon")3 else 2)..2048)
                        repeat(points.length()) {val p=points.getJSONArray(it);require(p.length()==2);point(scalar(p.get(0)),scalar(p.get(1)),m)}
                        if(type=="polyline")number(c,"stroke",0.1,128.0)
                        setOf("type","points")+(if(type=="polyline")setOf("stroke") else emptySet())
                    }
                    "path" -> {
                        val segments=c.getJSONArray("segments");require(segments.length() in 2..512)
                        budget.segments+=segments.length();require(budget.segments<=512)
                        var open=false
                        repeat(segments.length()) {n ->
                            val s=segments.getJSONObject(n);val segment=s.getString("type")
                            require(n!=0 || segment=="move")
                            fun p(x: String,y: String) {point(number(s,x),number(s,y),m)}
                            val expected=when(segment) {
                                "move" -> {p("x","y");open=true;setOf("x","y")}
                                "line" -> {require(open);p("x","y");setOf("x","y")}
                                "quad" -> {require(open);p("cx","cy");p("x","y");setOf("cx","cy","x","y")}
                                "cubic" -> {require(open);p("cx1","cy1");p("cx2","cy2");p("x","y");setOf("cx1","cy1","cx2","cy2","x","y")}
                                "close" -> {require(open);open=false;emptySet()}
                                else -> error("Unsupported path segment")
                            }
                            require(keys(s)==setOf("type")+expected)
                        }
                        if(c.has("stroke"))number(c,"stroke",0.1,128.0)
                        setOf("type","segments")+(if(c.has("stroke"))setOf("stroke") else emptySet())
                    }
                    "text" -> {point(number(c,"x"),number(c,"y"),m);number(c,"size",1.0,128.0);require(c.get("text") is String);budget.chars+=c.getString("text").length;require(budget.chars<=2048)
                        if(c.has("align"))require((c.get("align") as? String) in setOf("start","center","end"))
                        if(c.has("baseline"))require((c.get("baseline") as? String) in setOf("alphabetic","middle","top"))
                        setOf("type","x","y","size","text")+setOf("align","baseline").filter(c::has)}
                    else -> error("Unsupported drawing command")
                }
                fields(c,fields+paint(c,m,commandPath)+style(c,commandPath),commandPath)
            }
        }
        visit(o.getJSONArray("commands"),1,identity,"$surfacePath.commands")
        return o
    }
}
