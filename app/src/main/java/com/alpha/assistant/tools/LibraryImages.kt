package com.alpha.assistant.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.alpha.assistant.semantic.ContentBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The pictures of the content base (stage 6, I4, and content base plan, C1.3): the kit draws a picture entry as {type:"image", id, x, y, width,
 * height}, and the host draws the WebP file of the entry (ContentBase), with its own colors in both themes. The id of a moved object of Alpha 26,
 * such as body.heart, names its entry too, so a stored app draws as before.
 */
internal object LibraryImages {
    /** The id of an entry: AREA.TOPIC.NAME, or AREA.NAME of a stored app of Alpha 26. */
    val ID=Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*){1,2}")
    /** The most pictures of the library in one drawing. A scene holds a few objects (kit: 512 path segments in one reply). */
    const val MAX_IN_DRAWING=8
    /** The key of a picture in the image map of a drawing (drawSurfaceFrame images). */
    fun key(id: String)="library:$id"
    // About eight decoded pictures of 1024 x 768 pixels: the pictures of a scene stay decoded while the stage changes.
    private val decoded=object: LruCache<String,Bitmap>(8*1024*768*4) {
        override fun sizeOf(key: String,value: Bitmap)=value.allocationByteCount
    }

    /** The picture of [id], decoded once, or null when the base has no file for it. */
    fun load(base: ContentBase,id: String): Bitmap? = decoded.get(id) ?: (FilmKit.texture(id) ?: base.filePath(id))?.let(base::open)?.use(BitmapFactory::decodeStream)?.also {decoded.put(id,it)}
    fun load(context: Context,id: String): Bitmap? = load(ContentBase.get(context),id)

    /** The ids of the pictures of the library in the commands of each surface. */
    fun ids(surfaces: JSONObject): Set<String> = ArtifactProtocol.commandValues(surfaces,"image","id")

    /**
     * The point of the picture of [commands] that stays in view when it covers the large picture card (content base plan, C1.7), or null: only one
     * image command of an opaque photo that fills the whole box [width] x [height] covers the card. A cut-out stands in the box on the card tint.
     */
    fun cover(base: ContentBase,commands: JSONArray?,width: Int,height: Int): Pair<Float,Float>? {
        val only=commands?.takeIf {it.length()==1}?.optJSONObject(0)?.takeIf {it.optString("type")=="image"} ?: return null
        val fills=only.optDouble("x")==0.0 && only.optDouble("y")==0.0 && only.optDouble("width")==width.toDouble() && only.optDouble("height")==height.toDouble()
        return if(fills) base.cover(only.optString("id")) else null
    }
}

/** The pictures of the library that [surfaces] draw, by their key, decoded off the main thread. A picture that is not ready yet draws nothing. */
@Composable internal fun rememberLibraryImages(surfaces: JSONObject?): Map<String,Bitmap> {
    val context=LocalContext.current
    val ids=remember(surfaces) {surfaces?.let(LibraryImages::ids).orEmpty()}
    val images by produceState(emptyMap<String,Bitmap>(),ids) {
        value=withContext(Dispatchers.IO) {ids.mapNotNull {id -> LibraryImages.load(context,id)?.let {LibraryImages.key(id) to it}}.toMap()}
    }
    return images
}
