package com.alpha.assistant.tools.three

import com.alpha.assistant.images.GeneratedImage
import com.alpha.assistant.images.ImageAspect
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.validAppLanguageTag
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * A stored scene of the content base (content/GUIDE.md "A scene", views spec 7.4): the host builds its app from the entry with no model call.
 * The app keeps a copy of the code and the textures, with the [id] and the [hash] of the entry, so a removed entry leaves the last copy.
 * The [actions] have no buttons: the routing step gets them as the controls of the shown screen (ShownScreen), and the stage sends the event.
 */
internal data class StoredScene(val id: String, val hash: String, val textures: List<Texture>, val actions: List<Action>) {
    data class Texture(val slot: String, val asset: ThreeSceneAssetRef, val width: Int, val height: Int)
    data class Action(val id: String, val name: String)
    /** The credit of a texture: [photo] marks a real map, whose source says that some areas of some planets are invented terrain. */
    data class Credit(val credit: String, val link: String, val photo: Boolean)

    /** The textures as the worker list takes them (ThreeSceneWebView): a map of 2 x 1 wraps around a sphere. */
    val images: List<GeneratedImage> get() = textures.map {
        GeneratedImage(it.slot, it.slot, if (it.width == 2 * it.height) ImageAspect.EQUIRECTANGULAR else ImageAspect.LANDSCAPE,
            it.asset, it.width, it.height, MADE)
    }

    fun json(): JSONObject = JSONObject().put("id", id).put("hash", hash)
        .put("textures", JSONArray(textures.map { it.asset.json().put("slot", it.slot).put("width", it.width).put("height", it.height) }))
        .put("actions", JSONArray(actions.map { JSONObject().put("id", it.id).put("name", it.name) }))

    companion object {
        const val FIELD = "storedScene"
        const val KIND = "scene"
        private const val MADE = "content base"
        private val NAME = Regex("[a-z][a-z0-9_]{0,39}")
        private val ID = Regex("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*")
        private val HASH = Regex("[0-9a-f]{64}")

        /**
         * The first frame of each stored scene that the stage opens, by the id of its app: true when it shows content, false for a failure
         * (views spec 7.4). The shell waits for it before the message of the view completes. ThreeScenePane completes it.
         */
        val firstFrames = ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
        /** The longest wait of the shell for the first frame of a stored scene: the start of the scene WebView, its textures, and the check. */
        const val FIRST_FRAME_WAIT_MS = 8_000L

        /** The stored scene of a persisted definition. Each texture must be one of [assets], the scene assets of the app. */
        fun read(value: JSONObject, assets: List<ThreeSceneAssetRef>): StoredScene {
            require(value.keys().asSequence().toSet() == setOf("id", "hash", "textures", "actions"))
            val id = value.getString("id").also { require(ID.matches(it) && it.length <= 120) }
            val hash = value.getString("hash").also { require(HASH.matches(it)) }
            val textureList = value.getJSONArray("textures")
            require(textureList.length() <= 16)
            val textures = List(textureList.length()) { index ->
                val one = textureList.getJSONObject(index)
                require(one.keys().asSequence().toSet() == setOf("id", "name", "mime", "size", "slot", "width", "height"))
                val asset = ThreeSceneAssetRef(one.getString("id"), one.getString("name"), one.getString("mime"), one.getLong("size"))
                require(asset in assets && asset.mime == "image/webp")
                Texture(one.getString("slot").also { require(NAME.matches(it)) }, asset,
                    one.getInt("width").also { require(it in 1..2048) }, one.getInt("height").also { require(it in 1..2048) })
            }
            require(textures.distinctBy { it.slot }.size == textures.size)
            val actionList = value.getJSONArray("actions")
            require(actionList.length() <= 6)
            val actions = List(actionList.length()) { index ->
                val one = actionList.getJSONObject(index)
                require(one.keys().asSequence().toSet() == setOf("id", "name"))
                Action(one.getString("id").also { require(NAME.matches(it)) }, one.getString("name").also { require(it.isNotBlank() && it.length <= 40) })
            }
            require(actions.distinctBy { it.id }.size == actions.size)
            return StoredScene(id, hash, textures, actions)
        }

        /** The hash of the checked scene entry [id] in [base], or null when the base has no such scene (content/build.js). */
        fun hashIn(base: ContentBase, id: String): String? =
            base.entry(id)?.takeIf { it.optString("kind") == KIND }?.optString("hash")?.takeIf(HASH::matches)

        /**
         * The app of the scene entry [id] of [base], with its title in the language [talk] of the talk (an entry with no name in it uses en). [import] puts each
         * texture and each data file into the scene asset store, one time by its hash, with its name and type. An entry with `code` has the file of the
         * named scene in its index item, and its own data files, which the code reads by their names (paths design 6.5). Throws when the base has no
         * such scene or a file does not match the index.
         */
        suspend fun build(base: ContentBase, id: String, talk: String,
            import: suspend (ByteArray, String, String) -> ThreeSceneAssetRef): ToolSpec {
            val entry = requireNotNull(base.entry(id)?.takeIf { it.optString("kind") == KIND && it.optInt("contract") == 1 }) { "No stored scene $id" }
            val names = entry.getJSONObject("names")
            val language = talk.takeIf { names.has(it) && validAppLanguageTag(it) } ?: "en"
            fun text(value: JSONObject?): String? = value?.let { it.optString(language).ifEmpty { it.optString("en") } }?.takeIf(String::isNotEmpty)
            fun file(json: JSONObject): ByteArray {
                val bytes = requireNotNull(base.open("content/" + json.getString("path"))) { "The scene file does not open" }.use { it.readBytes() }
                require(sha256(bytes) == json.getString("sha256")) { "The scene file does not match its hash" }
                return bytes
            }
            val name = names.getJSONArray(language).getString(0)
            val source = file(entry.getJSONObject("file")).decodeToString()
            val textureList = entry.getJSONArray("textures")
            val textures = List(textureList.length()) { index ->
                val one = textureList.getJSONObject(index)
                val json = one.getJSONObject("file")
                val slot = one.getString("slot")
                Texture(slot, import(file(json), "$slot.webp", "image/webp"), json.getInt("width"), json.getInt("height"))
            }
            val dataList = entry.optJSONArray("data") ?: JSONArray()
            val data = List(dataList.length()) { index ->
                val json = dataList.getJSONObject(index).getJSONObject("file")
                import(file(json), json.getString("path").substringAfterLast('/'), ThreeSceneAssets.JSON)
            }
            val actionList = entry.getJSONArray("actions")
            val actions = List(actionList.length()) { index ->
                val one = actionList.getJSONObject(index)
                Action(one.getString("id"), checkNotNull(text(one.getJSONObject("names"))))
            }
            val scene = StoredScene(id, entry.getString("hash"), textures, actions)
            val title = name.replaceFirstChar { it.titlecase() }
            return spec(scene, title.take(100), text(entry.optJSONObject("line")).orEmpty(), source, data, language)
        }

        /**
         * The app of the stored scene [scene] with the code [source]: the one form for a scene of the content base and a scene of the Content
         * Store. The contract of a scene (content/GUIDE.md): the state is the field `ready`, and the scene returns it unchanged. [waits] adds the
         * state field that the scene sets when the learner did its action (the store contract, step.wait).
         */
        fun spec(scene: StoredScene, title: String, description: String, source: String, data: List<ThreeSceneAssetRef>, language: String,
            waits: String? = null): ToolSpec {
            val schema = JSONObject().put("ready", "boolean").also { schema -> waits?.let { schema.put(it, "boolean") } }
            val initial = JSONObject().put("ready", true).also { state -> waits?.let { state.put(it, false) } }
            val definition = JSONObject().put("formatVersion", 3).put("title", title)
                .put("description", description.take(500))
                .put("capabilities", JSONArray()).put("stateSchema", schema).put("initialState", initial)
                .put("ui", JSONObject().put("type", "text").put("text", title))
                .put("source", source)
                .put("runtime", JSONObject().put("kind", "threejs-worker").put("version", 1))
                .put("threeLibrary", ToolSpec.THREE_LIBRARY)
                .put("sceneAssets", JSONArray((scene.textures.map { it.asset } + data).map { it.json() }.distinctBy { it.getString("id") }))
                .put("appLanguage", language)
                .put(FIELD, scene.json())
            return ToolSpec.parsePersisted(definition.toString())
        }

        /** The credit of each texture of the stored scenes of [base], once each (settings «Лицензии», views plan R8). */
        fun credits(base: ContentBase): List<Credit> = base.entries.filter { it.optString("kind") == KIND }.flatMap { entry ->
            val list = entry.optJSONArray("textures") ?: JSONArray()
            List(list.length()) { list.getJSONObject(it).getJSONObject("source") }
        }.map { Credit(it.getString("credit"), it.optString("link"), it.optString("made") == "photo") }.distinct()

        private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
