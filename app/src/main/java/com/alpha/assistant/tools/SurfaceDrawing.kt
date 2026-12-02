package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.graphics.ColorUtils
import com.alpha.assistant.ui.AlphaLightColors
import com.alpha.assistant.ui.AlphaStyle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.WeakHashMap

internal fun surfaceLabels(commands: JSONArray,availableImages: Set<String> = emptySet(),
    unavailableImage: (String)->String = {"$it · image unavailable"}): String=buildString {
    fun visit(array: JSONArray) {
        repeat(array.length()) {index ->
            val command=array.getJSONObject(index)
            when(command.getString("type")) {
                "text" -> append(command.getString("text")).append(". ")
                "bitmap" -> {
                    val label=command.getString("label")
                    append(if(command.getString("resourceId") in availableImages) label else unavailableImage(label)).append(". ")
                }
                "group" -> visit(command.getJSONArray("children"))
            }
        }
    }
    visit(commands)
}

/** Where a text command draws: the left end of its baseline and its box, in surface coordinates. */
internal class SurfaceTextPlace(val x: Float,val baseline: Float,val box: RectF)

/**
 * The font of the texts of a drawing: Nunito, the font of the screen (AlphaStyle.font), at the weight of its small text, so the labels of a
 * drawing look as the texts of the screen do (the owner's word of 2026-12-02). AlphaTheme loads it before a screen draws.
 */
internal object DrawingFont {
    @Volatile var typeface: Typeface?=null
        private set
    fun load(fonts: FontFamily.Resolver) {
        if(typeface==null) typeface=fonts.resolve(AlphaStyle.font,AlphaStyle.small.fontWeight ?: FontWeight.Normal).value as? Typeface
    }
}

/**
 * Align moves the anchor x to the start, center, or end of the text. Baseline moves the anchor y. [paint] takes the text size and the font of a
 * drawing (DrawingFont), so each measure and each draw of a text of a drawing goes through here.
 */
internal fun surfaceTextPlace(c: JSONObject,paint: Paint): SurfaceTextPlace {
    // The text check measures the font of the screen: a check with the system font would pass texts that the phone draws wider.
    val font=DrawingFont.typeface
    check(font!=null || !TextRecord.on) {"the font of a drawing is not loaded"}
    paint.typeface=font
    paint.textSize=c.getDouble("size").toFloat()
    val width=paint.measureText(c.getString("text"))
    val x=c.getDouble("x").toFloat().let {when(c.optString("align")) {"center" -> it-width/2;"end" -> it-width;else -> it}}
    val y=c.getDouble("y").toFloat()
    val baseline=when(c.optString("baseline")) {"middle" -> y-(paint.ascent()+paint.descent())/2;"top" -> y-paint.ascent();else -> y}
    return SurfaceTextPlace(x,baseline,RectF(x,baseline+paint.ascent(),x+width,baseline+paint.descent()))
}

/** The boxes of the text commands outside transformed groups, in surface coordinates. */
internal fun surfaceTextBoxes(commands: JSONArray): List<RectF> = buildList {
    val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    fun visit(array: JSONArray) {
        repeat(array.length()) {index ->
            val command=array.getJSONObject(index)
            when(command.getString("type")) {
                "text" -> add(surfaceTextPlace(command,paint).box)
                "group" -> if(!command.has("transform")) visit(command.getJSONArray("children"))
            }
        }
    }
    visit(commands)
}

/** Each surface and group restores the native canvas. Each leaf shape owns its paint, and the images of one pass share one paint. */
internal fun drawSurfaceFrame(canvas: Canvas,surface: ToolSurface,commands: JSONArray,width: Float,height: Float,roleColors: Map<String,Int>,
    images: Map<String,Bitmap> = emptyMap(),clip: Boolean = true,record: TextCanvas? = null,ground: Int? = null,labels: SurfaceLabels.Memory? = null) =
    drawSurfaceLayers(canvas,surface,listOf(GlideLayer(commands,1f)),width,height,roleColors,images,Color.TRANSPARENT,clip,record,ground,labels)

/**
 * The layers of a glide frame (SurfaceGlide) in their order. A layer below alpha 1 draws in a layer of its alpha, and an opaque layer first
 * fills the surface with [background], so a cross-fade of a whole picture does not show the old picture through the new one.
 * With [clip] false a shape past the surface box shows too, and the view around the canvas clips it (the large stage picture, Stage A, AH3).
 * [ground] is the color of the canvas under the drawing when the caller knows it and [background] is clear: a text on no shape stands on it.
 */
internal fun drawSurfaceLayers(canvas: Canvas,surface: ToolSurface,layers: List<GlideLayer>,width: Float,height: Float,roleColors: Map<String,Int>,
    images: Map<String,Bitmap>,background: Int,clip: Boolean = true,record: TextCanvas? = null,ground: Int? = null,labels: SurfaceLabels.Memory? = null) {
    val saved=canvas.save()
    // The review of stage 7: one paint for each image draw pass, not one for each image.
    val imagePaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    try {
        canvas.scale(width/surface.width,height/surface.height)
        if(clip) canvas.clipRect(0f,0f,surface.width.toFloat(),surface.height.toFloat())
        // A picture with its own cover is lit by it, not by the card: no lift on the dark card (SurfaceStyle.ownCover).
        val lit=layers.any {SurfaceStyle.ownCover(surface,it.commands)}
        val fills=SurfaceFills(ground ?: background.takeIf {Color.alpha(it)==255})
        // S4: the host places the labels of the model first, and [record] takes the lines of an opaque layer (SurfaceLabels).
        for(layer in layers.map {GlideLayer(SurfaceLabels.placed(surface,it.commands,canvas,record.takeIf {_ -> it.alpha>=1f},labels),it.alpha,it.opaque)}) {
            // [record] takes the texts of an opaque layer only: a layer that fades in or out is not what the frame shows.
            if(layer.alpha>=1f) {drawSurface(canvas,layer.commands,roleColors,images,imagePaint,top=surface,lit=lit,fills=fills,record=record);continue}
            val alpha=Math.round(layer.alpha.coerceIn(0f,1f)*255)
            val layerSaved=if(clip) canvas.saveLayerAlpha(0f,0f,surface.width.toFloat(),surface.height.toFloat(),alpha) else canvas.saveLayerAlpha(null,alpha)
            try {
                if(layer.opaque) canvas.drawColor(background)
                drawSurface(canvas,layer.commands,roleColors,images,imagePaint,top=surface,lit=lit,fills=fills)
            } finally {canvas.restoreToCount(layerSaved)}
        }
    } finally {canvas.restoreToCount(saved)}
}
/** Compare the selected shapes and their contribution to a bounded reference rendering. */
internal data class SurfaceGeometry(val width: Int, val height: Int, val shape: List<String>, val visible: String, val hasInk: Boolean)

internal fun observeSurfaceGeometry(surface: ToolSurface, commands: JSONArray, selection: List<Int>): SurfaceGeometry? {
    fun group(command: JSONObject, children: JSONArray) =
        JSONObject().put("type", "group").put("children", children).apply {
            command.optJSONArray("transform")?.let { put("transform", it) }
        }
    fun partition(array: JSONArray, depth: Int): Pair<JSONArray, JSONArray>? {
        if (depth == selection.size) return array to JSONArray()
        val index = selection[depth]
        val command = array.optJSONObject(index) ?: return null
        val remainder = JSONArray()
        val selected = if (depth == selection.lastIndex) JSONArray().put(command) else {
            val children = command.optJSONArray("children") ?: return null
            val (inside, outside) = partition(children, depth + 1) ?: return null
            repeat(array.length()) { n -> remainder.put(if (n == index) group(command, outside) else array.getJSONObject(n)) }
            return JSONArray().put(group(command, inside)) to remainder
        }
        repeat(array.length()) { n -> if (n != index) remainder.put(array.getJSONObject(n)) }
        return selected to remainder
    }
    fun shapes(array: JSONArray, transforms: List<String>, output: MutableList<String>) {
        repeat(array.length()) { index ->
            val command = array.getJSONObject(index)
            when (command.getString("type")) {
                "text" -> Unit
                "group" -> shapes(command.getJSONArray("children"),
                    transforms + listOfNotNull(command.optJSONArray("transform")?.toString()), output)
                else -> output += transforms.toString() + command.keys().asSequence()
                    .filterNot { it in setOf("color", "gradient", "label", "resourceId") }.sorted()
                    .joinToString { key -> "$key=${command.get(key)}" }
            }
        }
    }
    fun withoutText(array: JSONArray): JSONArray = JSONArray().apply {
        repeat(array.length()) { index ->
            val command = array.getJSONObject(index)
            when (command.getString("type")) {
                "text" -> Unit
                "group" -> put(group(command, withoutText(command.getJSONArray("children"))))
                else -> put(command)
            }
        }
    }
    val (selected, remainder) = partition(commands, 0) ?: return null
    val shape = mutableListOf<String>().apply { shapes(selected, emptyList(), this); sort() }
    val width = minOf(surface.width, 512)
    val height = minOf(surface.height, 512)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val scheme = AlphaLightColors
    val background = scheme.surface.toArgb()
    val colors = scheme.drawingRoles(scheme.surface)
    try {
        val canvas = Canvas(bitmap)
        fun render(array: JSONArray, pixels: IntArray) {
            bitmap.eraseColor(background)
            drawSurfaceFrame(canvas, surface, withoutText(array), width.toFloat(), height.toFloat(), colors)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        }
        val complete = IntArray(width * height)
        val without = IntArray(complete.size)
        render(commands, complete)
        render(remainder, without)
        val bytes = ByteBuffer.allocate(complete.size * Int.SIZE_BYTES)
        val pixels = bytes.asIntBuffer()
        var hasInk = false
        for (index in complete.indices) {
            val difference = complete[index] xor without[index]
            if (difference != 0) hasInk = true
            pixels.put(difference)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes.array())
        return SurfaceGeometry(width, height, shape, Base64.encodeToString(digest, Base64.NO_WRAP), hasInk)
    } finally {
        bitmap.recycle()
    }
}

/**
 * [linear] is the turn and scale of the groups around the commands (a, b, c, d of GraphicsContract.frame). A shadow of the one style is in the
 * units of the surface, so a shadow inside a group takes its offset and its blur back through the group (SurfaceStyle). [top] is the surface
 * of top-level commands, where a shape that covers the box keeps its colors on a dark card (R11). A [lit] picture has its own cover: no lift.
 * [fills] takes the filled shapes of the frame, and [at] is the whole transform of the groups around the commands, or null for none.
 */
private fun drawSurface(canvas: Canvas,commands: JSONArray,roleColors: Map<String,Int>,images: Map<String,Bitmap>,imagePaint: Paint,
    linear: FloatArray=floatArrayOf(1f,0f,0f,1f),top: ToolSurface?=null,lit: Boolean=false,fills: SurfaceFills,at: Matrix?=null,record: TextCanvas?=null) {
    repeat(commands.length()) {index ->
        val c=commands.getJSONObject(index)
        if(c.getString("type")=="group") {
            val saved=canvas.save()
            try {
                var inside=at
                val next=c.optJSONArray("transform")?.let {m ->
                    val own=Matrix().apply {setValues(floatArrayOf(m.getDouble(0).toFloat(),m.getDouble(2).toFloat(),m.getDouble(4).toFloat(),m.getDouble(1).toFloat(),m.getDouble(3).toFloat(),m.getDouble(5).toFloat(),0f,0f,1f))}
                    canvas.concat(own)
                    inside=at?.let {Matrix(it).apply {preConcat(own)}} ?: own
                    val (a,b,cc,d)=FloatArray(4) {m.getDouble(it).toFloat()}.toList()
                    floatArrayOf(linear[0]*a+linear[2]*b,linear[1]*a+linear[3]*b,linear[0]*cc+linear[2]*d,linear[1]*cc+linear[3]*d)
                } ?: linear
                drawSurface(canvas,c.getJSONArray("children"),roleColors,images,imagePaint,next,lit=lit,fills=fills,at=inside,record=record)
            } finally {canvas.restoreToCount(saved)}
            return@repeat
        }
        val shadow=c.optJSONObject("shadow")?.let {surfaceShadow(it,linear,BACKDROP_ROLE in roleColors)}
        fun f(key: String)=c.getDouble(key).toFloat()
        if(c.getString("type")=="bitmap") {
            val destination=RectF(f("x"),f("y"),f("x")+f("width"),f("y")+f("height"))
            val image=images[c.getString("resourceId")]
            drawBitmapCommand(canvas,destination,image,roleColors["muted"] ?: Color.GRAY,imagePaint)
            if(image!=null && !image.isRecycled) fills.addPicture(c,at,image)
            return@repeat
        }
        // A picture of the library keeps its own colors in both themes. Until it is decoded, it draws nothing (LibraryImages).
        if(c.getString("type")=="image") {
            images[LibraryImages.key(c.getString("id"))]?.takeUnless(Bitmap::isRecycled)?.let {
                val destination=RectF(f("x"),f("y"),f("x")+f("width"),f("y")+f("height"))
                if(shadow!=null) PictureShadows.draw(canvas,it,destination,shadow)
                canvas.drawBitmap(it,null,destination,imagePaint)
                fills.addPicture(c,at,it)
            }
            return@repeat
        }
        // On a dark card, the sky and the ground of a template scene keep only this share of their own colors (NativeToolUi.drawingRoles), and
        // another dark hex color gets lighter until it shows on the card (R11). A shape that covers the box is the card of the drawing itself.
        val card=roleColors[BACKDROP_ROLE]
        // A text with no mark reads on the thing under it (the kit gives black or white by that thing): it keeps its color. A marked text stands on
        // the card, the sky, or a ground, and reads at 4.5:1 on the lightest color that its backdrop can mix with the card (SurfaceStyle).
        val text=c.getString("type")=="text"
        val lift=card!=null && !lit && !c.has("backdrop") && !text && (top==null || !SurfaceStyle.covers(top,c))
        fun tint(value: String)=drawingColor(value,roleColors).let {
            when {
                card==null || !value.startsWith("#") -> it
                text && c.has("backdrop") -> liftedOnCard(it,backdropMix(AlphaStyle.lightest,card,c.getDouble("backdrop").toFloat()),LEAST_TEXT_CONTRAST)
                c.has("backdrop") -> backdropMix(it,card,c.getDouble("backdrop").toFloat())
                lift -> liftedOnCard(it,card)
                else -> it
            }
        }
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style=Paint.Style.FILL
            GraphicsContract.gradientOf(c)?.let {shader=gradient(it,::tint)} ?: run {color=tint(c.getString("color"))}
            // Muted text keeps its readable ink. A muted shape is a light tint, so an empty track or a grid line stays in the background.
            if(c.optString("color")=="muted" && c.getString("type")!="text") alpha=MUTED_SHAPE_ALPHA
            if(c.has("cap")) {strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
            shadow?.let {setShadowLayer(it.blur,it.dx,it.dy,it.color)}
        }
        // A text in a shape reads there in both themes when one of the two colors is of a role (SurfaceFills). Hex on hex is the producer's choice.
        var edge: Int?=null
        if(text && paint.shader==null && SurfaceLabels.on) plateOnPicture(canvas,c,paint,at,fills,roleColors)
        if(text) {
            val own=!c.getString("color").startsWith("#")
            // A hex text in a frame with no shape of a role, such as a frame of a game, has nothing to decide.
            if(paint.shader==null && (own || fills.roles)) {
                val box=surfaceTextPlace(c,paint).box
                val whole=fills.under(box,at)
                if(whole!=null && (whole.second || own)) paint.color=readableOn(paint.color,whole.first,roleColors)
                // The kit gives a text the surface role for the shape under its anchor alone, so a small shape under the middle of a line made
                // the whole line light on the pale stage (the owner's picture of 2026-12-01). Such a text on no one shape takes the color that
                // reads on the ground under most of its letters.
                else if(whole==null && c.getString("color")==GraphicsContract.SURFACE_ROLE) fills.most(box,at)?.let {paint.color=readableOn(paint.color,it,roleColors)}
                // A text that also stands on another shape in part cannot take one color for both grounds: it gets an edge in the color of the
                // theme that differs most from its own (the owner's report of 2026-11-30: a light label on a pale part in the dark theme).
                if(fills.grounds(box,at).any {(ground,role) -> ground!=whole?.first && (role || own) && ColorUtils.calculateContrast(paint.color,ground)<LEAST_TEXT_CONTRAST}) {
                    val ink=ColorUtils.setAlphaComponent(paint.color,255)
                    edge=listOfNotNull(roleColors["default"],roleColors[GraphicsContract.SURFACE_ROLE]).maxByOrNull {ColorUtils.calculateContrast(it,ink)}
                }
            }
            // S4: a label that the text check would call faint, hex on hex too, takes a color that reads, and no edge (SurfaceLabels.readable).
            if(paint.shader==null && SurfaceLabels.on) SurfaceLabels.readable(c,paint,edge,roleColors,fills.ground,{fills.grounds(it,at,fills.ground).map {g -> g.first}}) {fills.most(it,at)}
        } else if(!c.has("stroke") && c.getString("type") in SurfaceFills.TYPES) {
            val own=GraphicsContract.gradientOf(c)?.getJSONArray("stops")
            if(own==null) fills.add(c,at,!c.getString("color").startsWith("#"),paint.color,null)
            else fills.add(c,at,(0 until own.length()).any {!own.getJSONObject(it).getString("color").startsWith("#")},0) {
                // The color of a shaded shape is the mean of its stops: the shading of the one style goes one step up and one step down.
                val colors=List(own.length()) {tint(own.getJSONObject(it).getString("color"))}
                Color.argb(colors.sumOf(Color::alpha)/colors.size,colors.sumOf(Color::red)/colors.size,colors.sumOf(Color::green)/colors.size,colors.sumOf(Color::blue)/colors.size)
            }
        }
        // The shadow layer of a paint with a shader takes the colors of the shader, so a light shape cast a glow on a dark card (look sheets of
        // 2026-11-30). A shaded shape casts its shadow from a solid copy in the shadow color under it.
        if(shadow!=null && paint.shader!=null) {
            drawShape(canvas,c,Paint(paint).apply {shader=null;color=shadow.color},::f)
            paint.clearShadowLayer()
        }
        edge?.let {color ->
            drawShape(canvas,c,Paint(paint).apply {style=Paint.Style.STROKE;strokeJoin=Paint.Join.ROUND;strokeWidth=c.getDouble("size").toFloat()*TEXT_EDGE;this.color=color;clearShadowLayer()},::f)
        }
        // The text check reads the color that the text takes and each color under its letters. A shaded text has no one color.
        if(text && record!=null && paint.shader==null) {
            val place=surfaceTextPlace(c,paint);val size=c.getDouble("size").toFloat()
            val ink=RectF(place.box.left,place.baseline-INK_UP*size,place.box.right,place.baseline+INK_DOWN*size)
            record.add(canvas,c.getString("text"),ink,paint.color,fills.grounds(ink,at,fills.ground).mapTo(HashSet()) {it.first},edge,fills.onPicture(ink,at))
        }
        drawShape(canvas,c,paint,::f)
    }
}

/** The width of the edge of a text that stands partly on a shape, as a share of its size. Half of it shows outside the letters. */
private const val TEXT_EDGE=0.24f

/**
 * A text with a picture under its letters stands on a plate: a pill in the surface color under the text in the accent color, as the name chip
 * of a part (kit/src/library.js chipOf). No one color of a text reads on all the colors of a picture (the owner's galaxy of 2026-12-02: a dark
 * label on the dark arms). The plate goes into [fills], so the color rules of the text and the text check read the plate.
 */
private fun plateOnPicture(canvas: Canvas,c: JSONObject,paint: Paint,at: Matrix?,fills: SurfaceFills,roleColors: Map<String,Int>) {
    val surface=roleColors[GraphicsContract.SURFACE_ROLE] ?: return
    // A faint text, such as a watermark, is faint on purpose (SurfaceLabels.readable).
    if(Color.alpha(paint.color)<128) return
    val place=surfaceTextPlace(c,paint);val size=c.getDouble("size").toFloat()
    val ink=RectF(place.box.left,place.baseline-INK_UP*size,place.box.right,place.baseline+INK_DOWN*size)
    if(!fills.onPicture(ink,at)) return
    val half=PLATE_HEIGHT*size/2;val pad=PLATE_PAD*size
    val plate=RectF(ink.left-pad,ink.centerY()-half,ink.right+pad,ink.centerY()+half)
    canvas.drawRoundRect(plate,half,half,Paint(Paint.ANTI_ALIAS_FLAG).apply {color=surface})
    fills.add(JSONObject().put("type","rect").put("x",plate.left).put("y",plate.top).put("width",plate.width()).put("height",plate.height()),at,true,surface,null)
    roleColors["accent"]?.let {paint.color=it}
}

/** The plate of a text on a picture as parts of the text size: the height and the side padding of the name chip of the kit (LABEL, 20 and 6 at 12). */
private const val PLATE_HEIGHT=20f/12
private const val PLATE_PAD=0.5f

/**
 * The filled boxes, disks, polygons, and free forms of one frame in the order of their draw, each with its color in the theme, so that a text in a shape
 * reads there in both themes. The kit gives a text on a shape one role for both themes (draw.js commandsOf), and a role changes its lightness
 * with the theme: the light label of a darker accent box was dark on dark (the dark scheme sheets of 2026-11-30).
 */
private class SurfaceFills(val ground: Int?=null) {
    /** One shape: its color is [solid], or what [shaded] gives for a gradient. [bounds] are its left, top, right, and bottom, read at the first search. */
    private class Fill(val c: JSONObject,val at: Matrix?,val role: Boolean,val solid: Int,val shaded: (() -> Int)?,val picture: Bitmap?=null) {
        var bounds: FloatArray?=null
        /** The area of a free form in units of 1/[REGION_SCALE], made at the first point inside its bounds. */
        var region: Region?=null
        /** The matrix from the space of the frame to the space of the shape, or null when [at] has no inverse. */
        val back: Matrix? by lazy {at?.let {own -> Matrix().takeIf(own::invert)}}
        /**
         * The color as the eye sees it, or null for a faint shape: that is a tint of what is under it, so a text reads on the shape below. A
         * picture has no one color: the color rules read what is under it, and [onPicture] reads its pixels.
         */
        val seen: Int? get()=if(picture!=null) null else (shaded?.invoke() ?: solid).takeIf {Color.alpha(it)>=128}?.let {ColorUtils.setAlphaComponent(it,255)}
    }
    private val fills=ArrayList<Fill>()
    private val local=FloatArray(2)
    /** True when a shape of the frame has a role color. */
    var roles=false
        private set

    fun add(c: JSONObject,at: Matrix?,role: Boolean,solid: Int,shaded: (() -> Int)?) {fills+=Fill(c,at,role,solid,shaded);roles=roles || role}
    /** A picture of an image or a bitmap command [c] in its order of draw. */
    fun addPicture(c: JSONObject,at: Matrix?,picture: Bitmap) {fills+=Fill(c,at,false,0,null,picture)}

    /**
     * True when a picture shows at a point of the grid of [grounds] in [box]: the thing on top there is an opaque pixel of a picture. A clear
     * pixel of a picture, such as a corner around a round thing, shows what is under it.
     */
    fun onPicture(box: RectF,at: Matrix?): Boolean {
        val points=grid(box,at)
        for(point in 0 until points.size/2) for(index in fills.indices.reversed()) {
            val fill=fills[index]
            if(!holds(fill,points[2*point],points[2*point+1])) continue
            val picture=fill.picture
            if(picture==null) {if(fill.seen!=null) break else continue}
            // [holds] left the point in the space of the picture command. A hardware bitmap has no pixels to read: it counts as opaque.
            val c=fill.c
            val x=((local[0]-c.getDouble("x"))/c.getDouble("width")*picture.width).toInt().coerceIn(0,picture.width-1)
            val y=((local[1]-c.getDouble("y"))/c.getDouble("height")*picture.height).toInt().coerceIn(0,picture.height-1)
            if(picture.config==Bitmap.Config.HARDWARE || Color.alpha(picture.getPixel(x,y))>=128) return true
        }
        return false
    }

    /**
     * The color of the last opaque shape that holds the whole [box] of a text inside groups of [at], and true when that color is of a role.
     * Null with no such shape: a text larger than the shape under it, such as a label over a thin rod, keeps the color that reads on what is
     * around that shape, and gets an edge when its letters do not read on the shape ([grounds]).
     */
    fun under(box: RectF,at: Matrix?): Pair<Int,Boolean>? {
        val corners=floatArrayOf(box.left,box.top,box.right,box.top,box.left,box.bottom,box.right,box.bottom)
        at?.mapPoints(corners)
        for(index in fills.indices.reversed()) {
            val fill=fills[index]
            if((0 until 4).all {holds(fill,corners[2*it],corners[2*it+1])}) fill.seen?.let {return it to fill.role}
        }
        return null
    }

    /**
     * The colors that show under a text of [box]: the opaque shape on top at each point of a grid of three rows and of columns half the
     * height of the box apart, each with true for a color of a role. A narrow part under the middle of a word, such as a wall of a
     * cylinder, stands between the corners. A point on no shape adds nothing: there the text stands on the surface. With [bare], such a
     * point adds [bare], the color of that surface, for the text check (TextRecord).
     */
    fun grounds(box: RectF,at: Matrix?,bare: Int?=null): Set<Pair<Int,Boolean>> = tops(box,at).mapNotNullTo(LinkedHashSet()) {it ?: bare?.let {color -> color to false}}

    /**
     * The color under most of a text of [box]: the opaque shape on top, or the [ground] of the canvas, at the most points of the grid of
     * [grounds]. Null when most points stand on no shape and the ground is not known.
     */
    fun most(box: RectF,at: Matrix?): Int? = tops(box,at).groupingBy {it?.first ?: ground}.eachCount().maxByOrNull {it.value}?.key

    /** The opaque shape on top at each point of the grid of [grounds], with true for a color of a role, or null at a point on no shape. */
    private fun tops(box: RectF,at: Matrix?): List<Pair<Int,Boolean>?> {
        val points=grid(box,at)
        return List(points.size/2) {point ->
            var top: Pair<Int,Boolean>?=null
            for(index in fills.indices.reversed()) {
                val fill=fills[index]
                if(holds(fill,points[2*point],points[2*point+1])) {top=fill.seen?.let {it to fill.role} ?: continue;break}
            }
            top
        }
    }

    /** The points of the grid of [grounds] in [box], in the space of the frame, as x and y in turn. */
    private fun grid(box: RectF,at: Matrix?): FloatArray {
        val columns=(box.width()/(box.height()/2)).toInt().coerceIn(2,GROUND_COLUMNS-1)
        val points=FloatArray(2*3*(columns+1)) {
            val point=it/2
            if(it%2==0) box.left+box.width()*(point%(columns+1))/columns else box.top+box.height()*(point/(columns+1))/2
        }
        at?.mapPoints(points)
        return points
    }

    /** True when the shape of [fill] holds the point ([frameX], [frameY]) of the frame: its bounds first, then the disk, the polygon, or the free form itself. */
    private fun holds(fill: Fill,frameX: Float,frameY: Float): Boolean {
        local[0]=frameX;local[1]=frameY
        if(fill.at!=null) (fill.back ?: return false).mapPoints(local)
        val x=local[0];val y=local[1]
        val c=fill.c;val type=c.getString("type")
        fun n(key: String)=c.getDouble(key).toFloat()
        val bounds=fill.bounds ?: when(type) {
            "circle" -> floatArrayOf(n("x")-n("radius"),n("y")-n("radius"),n("x")+n("radius"),n("y")+n("radius"))
            "polygon" -> c.getJSONArray("points").let {p ->
                val xs=List(p.length()) {p.getJSONArray(it).getDouble(0).toFloat()};val ys=List(p.length()) {p.getJSONArray(it).getDouble(1).toFloat()}
                floatArrayOf(xs.min(),ys.min(),xs.max(),ys.max())
            }
            "path" -> RectF().also {surfacePath(c).computeBounds(it,true)}.let {floatArrayOf(it.left,it.top,it.right,it.bottom)}
            else -> floatArrayOf(n("x"),n("y"),n("x")+n("width"),n("y")+n("height"))
        }.also {fill.bounds=it}
        if(x<bounds[0] || y<bounds[1] || x>bounds[2] || y>bounds[3]) return false
        if(type=="circle") return (x-n("x"))*(x-n("x"))+(y-n("y"))*(y-n("y"))<=n("radius")*n("radius")
        if(type=="polygon") {
            // The even-odd rule: a ray to the right crosses the edges an odd count of times.
            val points=c.getJSONArray("points");var inside=false;var last=points.getJSONArray(points.length()-1)
            repeat(points.length()) {
                val next=points.getJSONArray(it)
                val x1=last.getDouble(0);val y1=last.getDouble(1);val x2=next.getDouble(0);val y2=next.getDouble(1)
                if((y1>y)!=(y2>y) && x<(x2-x1)*(y-y1)/(y2-y1)+x1) inside=!inside
                last=next
            }
            return inside
        }
        if(type=="path") {
            val region=fill.region ?: Region().also {made ->
                val path=surfacePath(c).apply {transform(Matrix().apply {setScale(REGION_SCALE,REGION_SCALE)})}
                made.setPath(path,Region((bounds[0]*REGION_SCALE).toInt()-1,(bounds[1]*REGION_SCALE).toInt()-1,(bounds[2]*REGION_SCALE).toInt()+1,(bounds[3]*REGION_SCALE).toInt()+1))
                fill.region=made
            }
            return region.contains((x*REGION_SCALE).toInt(),(y*REGION_SCALE).toInt())
        }
        return true
    }

    companion object {
        val TYPES=setOf("rect","roundRect","circle","polygon","path")
        /** The most columns of the grid of [grounds]: a long line of text is read at this count of places. */
        const val GROUND_COLUMNS=16
        /** A region has whole units: a free form is read at a quarter of a unit of the frame. */
        const val REGION_SCALE=4f
    }
}

/**
 * The color of a text in a shape of the color [under], in the theme of [roleColors]: its own [color] while it reads at [LEAST_TEXT_CONTRAST]
 * to 1, else the one of its own color, the ink, and the surface of the theme that reads best there.
 */
internal fun readableOn(color: Int,under: Int,roleColors: Map<String,Int>): Int {
    fun reads(one: Int)=ColorUtils.calculateContrast(one,under)
    if(reads(color)>=LEAST_TEXT_CONTRAST) return color
    return listOfNotNull(color,roleColors["default"],roleColors[GraphicsContract.SURFACE_ROLE]).maxBy(::reads)
}

/** One shape command [c] with [paint]: [f] reads a number of the command. */
/** The path of the free form [c] from its segments. */
private fun surfacePath(c: JSONObject): Path {
    val path=Path();val segments=c.getJSONArray("segments")
    repeat(segments.length()) {
        val s=segments.getJSONObject(it)
        fun p(k: String)=s.getDouble(k).toFloat()
        when(s.getString("type")) {
            "move" -> path.moveTo(p("x"),p("y"))
            "line" -> path.lineTo(p("x"),p("y"))
            "quad" -> path.quadTo(p("cx"),p("cy"),p("x"),p("y"))
            "cubic" -> path.cubicTo(p("cx1"),p("cy1"),p("cx2"),p("cy2"),p("x"),p("y"))
            "close" -> path.close()
        }
    }
    return path
}

private fun drawShape(canvas: Canvas,c: JSONObject,paint: Paint,f: (String) -> Float) {
    when(c.getString("type")) {
        "rect" -> canvas.drawRect(f("x"),f("y"),f("x")+f("width"),f("y")+f("height"),paint)
        "roundRect" -> canvas.drawRoundRect(f("x"),f("y"),f("x")+f("width"),f("y")+f("height"),f("radius"),f("radius"),paint)
        "circle" -> canvas.drawCircle(f("x"),f("y"),f("radius"),paint)
        "line" -> {paint.strokeWidth=f("stroke");canvas.drawLine(f("x"),f("y"),f("x2"),f("y2"),paint)}
        "arc" -> {paint.style=Paint.Style.STROKE;paint.strokeWidth=f("stroke");canvas.drawArc(f("x"),f("y"),f("x")+f("width"),f("y")+f("height"),f("start"),f("sweep"),false,paint)}
        "polyline","polygon" -> {
            val points=c.getJSONArray("points");val path=Path()
            repeat(points.length()) {val p=points.getJSONArray(it);if(it==0)path.moveTo(p.getDouble(0).toFloat(),p.getDouble(1).toFloat())else path.lineTo(p.getDouble(0).toFloat(),p.getDouble(1).toFloat())}
            if(c.getString("type")=="polygon")path.close() else {paint.style=Paint.Style.STROKE;paint.strokeWidth=f("stroke")}
            canvas.drawPath(path,paint)
        }
        "path" -> {
            if(c.has("stroke")) {paint.style=Paint.Style.STROKE;paint.strokeWidth=f("stroke")}
            canvas.drawPath(surfacePath(c),paint)
        }
        "text" -> {val place=surfaceTextPlace(c,paint);canvas.drawText(c.getString("text"),place.x,place.baseline,paint)}
    }
}

private fun drawBitmapCommand(canvas: Canvas,destination: RectF,image: Bitmap?,ink: Int,imagePaint: Paint) {
    if(image!=null && !image.isRecycled) {
        canvas.drawBitmap(image,null,destination,imagePaint)
    } else {
        // The mark of a missing image changes the color of its paint, so it keeps a paint of its own.
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        val saved=canvas.save()
        try {
            canvas.clipRect(destination)
            paint.color=ink;paint.alpha=48
            canvas.drawRect(destination,paint)
            paint.alpha=255;paint.strokeWidth=1f
            canvas.drawLine(destination.left,destination.top,destination.right,destination.bottom,paint)
            canvas.drawLine(destination.right,destination.top,destination.left,destination.bottom,paint)
        } finally {canvas.restoreToCount(saved)}
    }
}
private fun gradient(g: JSONObject,color: (String)->Int): Shader {
    val stops=g.getJSONArray("stops")
    val colors=IntArray(stops.length()) {color(stops.getJSONObject(it).getString("color"))}
    val positions=FloatArray(stops.length()) {stops.getJSONObject(it).getDouble("offset").toFloat()}
    fun f(key: String)=g.getDouble(key).toFloat()
    return if(g.getString("type")=="linear")LinearGradient(f("x"),f("y"),f("x2"),f("y2"),colors,positions,Shader.TileMode.CLAMP)
    else RadialGradient(f("x"),f("y"),f("radius"),colors,positions,Shader.TileMode.CLAMP)
}

/** The role of the dark card color, which NativeToolUi.drawingRoles gives only on a dark card. No command color names it (GraphicsContract.color). */
internal const val BACKDROP_ROLE = "backdrop"

/** The least contrast of a dark hex color with a dark card (R11), as WCAG counts it. */
internal const val LEAST_CARD_CONTRAST = 1.6
/** The least contrast of a hex text that stands on the card, the sky, or a ground in the dark theme, and of a text in a shape of a role, as WCAG counts it (body text). */
internal const val LEAST_TEXT_CONTRAST = 4.5

/**
 * [color] mixed toward white until its contrast with [card] is [LEAST_CARD_CONTRAST], with its own alpha. A color under half opacity is a tint
 * of the card, and it stays as it is.
 */
internal fun liftedOnCard(color: Int,card: Int,least: Double=LEAST_CARD_CONTRAST): Int {
    fun contrast(one: Int)=ColorUtils.calculateContrast(ColorUtils.compositeColors(one,card),card)
    if(Color.alpha(color)<128 || contrast(color)>=least) return color
    fun mixed(share: Float)=Color.argb(Color.alpha(color),Math.round(Color.red(color)+(255-Color.red(color))*share),
        Math.round(Color.green(color)+(255-Color.green(color))*share),Math.round(Color.blue(color)+(255-Color.blue(color))*share))
    var low=0f;var high=1f
    repeat(12) {val middle=(low+high)/2;if(contrast(mixed(middle))>=least) high=middle else low=middle}
    return mixed(high)
}

/** [color] with [keep] of its own share and the rest of [card], and its own alpha. */
internal fun backdropMix(color: Int,card: Int,keep: Float): Int {
    fun mix(own: Int,under: Int)=Math.round(under+(own-under)*keep)
    return Color.argb(Color.alpha(color),mix(Color.red(color),Color.red(card)),mix(Color.green(color),Color.green(card)),mix(Color.blue(color),Color.blue(card)))
}

/** A soft shadow in the units of the drawing inside its groups: the offset and blur that the groups turn and scale to the shadow of the surface. */
internal class SurfaceShadow(val dx: Float,val dy: Float,val blur: Float,val color: Int)

/**
 * The shadow of [s] under the turn and scale [linear] of its groups: its offset straight down by y and its blur go back through the groups.
 * On a [dark] card the same alpha moved the card by 4 levels (dark look sheets of 2026-11-30), so there it takes [DARK_SHADOW] times its alpha.
 */
internal fun surfaceShadow(s: JSONObject,linear: FloatArray,dark: Boolean=false): SurfaceShadow {
    val (a,b,c,d)=linear.toList();val det=a*d-b*c;val y=s.getDouble("y").toFloat()
    val color=Color.parseColor(s.getString("color")).let {if(dark) Color.argb(Math.round(Color.alpha(it)*DARK_SHADOW).coerceAtMost(255),Color.red(it),Color.green(it),Color.blue(it)) else it}
    return SurfaceShadow(-c*y/det,a*y/det,s.getDouble("blur").toFloat()/Math.sqrt(Math.abs(det).toDouble()).toFloat(),color)
}

internal const val DARK_SHADOW = 2.5f

/**
 * The shadow of a picture of the library: its alpha, blurred on the CPU at a small size, in the shadow color. On the hardware canvas a shadow
 * layer or a blur mask of a bitmap draws nothing (SurfaceStyleWorkflowTest). One blur stays for each picture until the picture goes.
 */
private object PictureShadows {
    private const val SIDE=128
    private class Shade(val blur: Float,val alpha: Bitmap,val left: Int,val top: Int,val width: Int,val height: Int)
    // Two blurs for each picture: the same picture at two sizes on one screen does not blur again on each frame.
    private val made=WeakHashMap<Bitmap,List<Shade>>()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    @Synchronized fun draw(canvas: Canvas,image: Bitmap,destination: RectF,shadow: SurfaceShadow) {
        val scale=minOf(1f,SIDE.toFloat()/maxOf(image.width,image.height))
        val width=maxOf(1,Math.round(image.width*scale));val height=maxOf(1,Math.round(image.height*scale))
        // The blur in the pixels of the small alpha, rounded to a half pixel so a picture that does not change size blurs once.
        val blur=Math.round(shadow.blur*width/destination.width()*2).coerceIn(1,128)/2f
        val shades=made[image].orEmpty()
        val shade=shades.firstOrNull {it.blur==blur} ?: run {
            val small=Bitmap.createScaledBitmap(image,width,height,true)
            val offset=IntArray(2)
            val alpha=small.extractAlpha(Paint().apply {maskFilter=BlurMaskFilter(blur,BlurMaskFilter.Blur.NORMAL)},offset)
            if(small!==image) small.recycle()
            Shade(blur,alpha,offset[0],offset[1],width,height).also {made[image]=listOf(it)+shades.take(1)}
        }
        val kx=destination.width()/shade.width;val ky=destination.height()/shade.height
        val left=destination.left+shadow.dx+shade.left*kx;val top=destination.top+shadow.dy+shade.top*ky
        paint.color=shadow.color
        canvas.drawBitmap(shade.alpha,null,RectF(left,top,left+shade.alpha.width*kx,top+shade.alpha.height*ky),paint)
    }
}

/** At 64, the default ink on a muted shape fell to 4.36 on some dark cards. At 56 it keeps 4.5 on each canvas (L1 item 6). */
internal const val MUTED_SHAPE_ALPHA = 56

private fun drawingColor(value: String,roleColors: Map<String,Int>) = roleColors[value] ?: GraphicsContract.toneOf(value)?.let { tone ->
    // A step mixes the color of the role in the theme with white (30 % for each step) or with black (25 % for each step), so it follows the theme.
    val base=roleColors[tone.role] ?: Color.GRAY
    val share=if(tone.step>0) 0.3f*tone.step else -0.25f*tone.step
    fun mix(channel: Int)=Math.round(channel+((if(tone.step>0) 255 else 0)-channel)*share)
    Color.argb(Math.round(Color.alpha(base)*tone.alpha/100f),mix(Color.red(base)),mix(Color.green(base)),mix(Color.blue(base)))
} ?: android.graphics.Color.parseColor(value)

/** One shared byte budget covers drawing pixels and in-progress decodes across all hosts. */
internal class SurfaceBitmapMemory(private val limit: Int = ToolUiCatalog.MAX_IMAGE_BYTES) {
    private var used=0
    val ownedBytes get()=synchronized(this) {used}

    @Synchronized fun reserve(): Lease? {
        val remaining=limit-used
        if(remaining<4) return null
        used+=remaining
        return Lease(remaining)
    }

    inner class Lease internal constructor(val capacity: Int) {
        private var bytes=capacity

        fun keep(size: Int): Boolean = synchronized(this@SurfaceBitmapMemory) {
            if(size !in 1..bytes) return false
            used-=bytes-size
            bytes=size
            true
        }

        fun release() = synchronized(this@SurfaceBitmapMemory) {
            used-=bytes
            bytes=0
        }
    }

    companion object {val shared=SurfaceBitmapMemory()}
}

/** Cache ownership is local to one host generation. Call from its single native lifecycle coroutine. */
internal class SurfaceBitmapCache(private val memory: SurfaceBitmapMemory = SurfaceBitmapMemory.shared) {
    private val leases=mutableMapOf<String,SurfaceBitmapMemory.Lease>()
    private val failed=mutableSetOf<String>()
    private var closed=false
    var images by mutableStateOf<Map<String,Bitmap>>(emptyMap())
        private set

    suspend fun refresh(handles: Set<String>,available: suspend (String)->Boolean,load: suspend (String,Int)->Bitmap?,
        stillRequested: (String)->Boolean = {true}) {
        if(closed) return
        leases.keys.filter {it !in handles}.forEach(::drop)
        failed.retainAll(handles)
        for(handle in handles) {
            if(closed || !stillRequested(handle)) continue
            val permitted=available(handle)
            if(closed || !stillRequested(handle)) continue
            if(!permitted) {
                drop(handle);failed.remove(handle)
                continue
            }
            if(handle in leases || handle in failed) continue
            val lease=memory.reserve() ?: continue
            var decoded: Bitmap?=null
            var installed=false
            try {
                decoded=try {load(handle,lease.capacity)} catch(cancel: CancellationException) {throw cancel} catch(_: Exception) {null}
                currentCoroutineContext().ensureActive()
                if(!available(handle) || closed || !stillRequested(handle)) continue
                val image=decoded
                if(image==null || image.isRecycled || image.width !in 1..ToolUiCatalog.MAX_IMAGE_EDGE ||
                    image.height !in 1..ToolUiCatalog.MAX_IMAGE_EDGE || !lease.keep(image.allocationByteCount)) {
                    failed.add(handle)
                    continue
                }
                leases[handle]=lease
                images=images+(handle to image)
                installed=true
            } finally {
                if(!installed) {
                    decoded?.takeUnless(Bitmap::isRecycled)?.recycle()
                    lease.release()
                }
            }
        }
    }

    private fun drop(handle: String) {
        // A hardware display list may still own a reference to published pixels.
        images=images-handle
        leases.remove(handle)?.release()
    }

    fun close() {
        closed=true
        clear()
    }

    fun clear() {
        images=emptyMap()
        leases.values.forEach(SurfaceBitmapMemory.Lease::release)
        leases.clear();failed.clear()
    }
}
