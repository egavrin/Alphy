package com.alpha.assistant.store

import android.graphics.BitmapFactory
import com.alpha.assistant.images.GeneratedImage
import com.alpha.assistant.images.ImageAspect
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.VectorPictures
import com.alpha.assistant.tools.three.StoredScene
import com.alpha.assistant.tools.three.ThreeSceneAssetRef
import com.alpha.assistant.tools.three.ThreeSceneAssets
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The apps of the views of a pack, built with no model call (A5): a picture as a native app with one image, and a scene as a stored scene of the
 * scene contract (content/GUIDE.md "A scene"), from the files that the store client verified by hash. [import] puts a file into the scene asset
 * store. A view that does not build throws, and its step is told with no view.
 */
internal object StoreViews {
    private val PICTURES = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "svg" to VectorPictures.MIME)

    /** The title of [view] in [language]: its first name, else the title of its subject. */
    fun title(view: StorePack.View, subject: StorePack.Subject?, language: String): String =
        (view.names[language]?.firstOrNull() ?: subject?.title ?: view.names.values.firstOrNull()?.firstOrNull() ?: view.id)
            .replaceFirstChar { it.titlecase() }.take(100)

    suspend fun spec(view: StorePack.View, subject: StorePack.Subject?, language: String, files: List<File>,
        import: suspend (ByteArray, String, String) -> ThreeSceneAssetRef): ToolSpec = when (view.kind) {
        "picture" -> picture(view, subject, language, files.single(), import)
        "scene" -> scene(view, subject, language, files, import)
        else -> error("The view kind ${view.kind} is not known")
    }

    private suspend fun picture(view: StorePack.View, subject: StorePack.Subject?, language: String, file: File,
        import: suspend (ByteArray, String, String) -> ThreeSceneAssetRef): ToolSpec {
        val title = title(view, subject, language)
        val image = image(file.readBytes(), view.files.single().name, title, import)
        val definition = JSONObject().put("formatVersion", 3).put("title", title).put("description", (view.line[language] ?: subject?.line).orEmpty().take(500))
            .put("capabilities", JSONArray()).put("stateSchema", JSONObject().put("ready", "boolean")).put("initialState", JSONObject().put("ready", true))
            .put("ui", JSONObject().put("type", "column").put("children", JSONArray().put(JSONObject().put("type", "image").put("assetSlot", SLOT)
                .put("text", title).put("fit", "width"))))
            .put("source", "return {state:input.state};").put("appLanguage", language)
            .put(GeneratedImage.FIELD, JSONArray().put(image.json()))
        return ToolSpec.parsePersisted(definition.toString())
    }

    /** True for a file [name] of a format that a picture view shows. */
    fun isPicture(name: String) = name.substringAfterLast('.', "").lowercase() in PICTURES

    /** The picture [bytes] of the file [name] as a host image with [title] as its accessible name. Throws for a file that does not show. */
    suspend fun image(bytes: ByteArray, name: String, title: String, import: suspend (ByteArray, String, String) -> ThreeSceneAssetRef): GeneratedImage {
        val mime = checkNotNull(PICTURES[name.substringAfterLast('.').lowercase()]) { "The picture format is not shown" }
        // An SVG picture, static or animated, has the size of its viewBox, and the image node draws it in the picture view with no script.
        val (width, height) = if (mime == VectorPictures.MIME) checkNotNull(VectorPictures.size(bytes)) { "The vector picture has no viewBox" } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "The picture does not decode" }
            bounds.outWidth to bounds.outHeight
        }
        val asset = import(bytes, name, mime)
        return GeneratedImage(SLOT, title, if (width >= height * 3 / 2) ImageAspect.LANDSCAPE else ImageAspect.SQUARE, asset, width, height, MADE)
    }

    private suspend fun scene(view: StorePack.View, subject: StorePack.Subject?, language: String, files: List<File>,
        import: suspend (ByteArray, String, String) -> ThreeSceneAssetRef): ToolSpec {
        val scene = checkNotNull(view.scene) { "A scene view has no scene" }
        require(scene.contract == 1) { "The scene contract is not 1" }
        fun bytes(name: String) = files[view.files.indexOfFirst { it.name == name }.also { require(it >= 0) { "No file $name" } }].readBytes()
        val textures = scene.textures.map { texture ->
            StoredScene.Texture(texture.slot, import(bytes(texture.file), "${texture.slot}.webp", "image/webp"), texture.width, texture.height)
        }
        val data = scene.data.map { name -> import(bytes(name), name.substringAfterLast('/'), ThreeSceneAssets.JSON) }
        val actions = view.actions.map { StoredScene.Action(it.id, (it.names[language] ?: it.names.values.firstOrNull() ?: it.id).take(40)) }
        // The contract has no hash of a whole scene, so the hash of its file hashes stands for it.
        val stored = StoredScene(view.id, ContentStoreClient.sha256(view.files.joinToString("") { it.hash }.toByteArray()), textures, actions)
        return StoredScene.spec(stored, title(view, subject, language), (view.line[language] ?: subject?.line).orEmpty(), bytes(scene.code).decodeToString(),
            data, language, view.waits)
    }

    private const val SLOT = "picture"
    private const val MADE = "content store"
}
