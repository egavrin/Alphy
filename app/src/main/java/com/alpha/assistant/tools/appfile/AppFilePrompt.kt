package com.alpha.assistant.tools.appfile

import android.content.Context
import com.alpha.assistant.cloud.TellingWalk
import com.alpha.assistant.semantic.LibraryEntry
import org.json.JSONObject

private const val PROMPT_ASSET="appfile/prompt.json"
private val PLACEHOLDER=Regex("""\{\{(\w+)\}\}""")

/**
 * The prompt texts that kit/build.js writes from kit/prompt.md: the sections System and Dialogue, and the templates of a repair call and a change call.
 * [template] is the section Template, the instructions of each template call, with the templates of its repair call and its change call.
 */
internal class AppFilePrompt(val system: String,
    /** The voice path puts it in the plan prompt of a new screen. */ val dialogue: String,
    private val repairTask: String,private val changeTask: String,val template: String,
    private val templateRepairTask: String,private val templateChangeTask: String,private val templateRestTask: String,templateHead: String,
    /** The section Template data: the instructions of a template call of the data family (block 2 plan, D1). */ val templateData: String,
    dataHead: String,
    /** The section Template library with its placeholder {{candidates}} (stage 6, S3). */ private val templateLibrary: String,
    /** The section Template photos: the host line that offers the template photos when the screen can show web photos (photo skip, R2). */
    val templatePhotos: String,
    /** The level text of a picture for each mode: simple and medium (kit/prompt.js LEVELS). */ private val pictureLevels: Map<String,String>,
    /** The rules of telling for each listener key (kit/prompt.js tellingText): one shared text with the part of the listener (T6). */
    private val tellings: Map<String,String>,
    /** The rules of telling of a template call for each listener key, with the walk of that listener (kit/prompt.js templateTellingText). */
    private val templateTellings: Map<String,String>,
    /** The walk of each listener key (kit/src/form-base.js WALKS): the host checks a spoken answer with no screen by it (TellingCheck). */
    private val walks: Map<String,TellingWalk>) {
    /** TEMPLATE_HEAD of kit/src/ready.js. */
    private val head=Regex(templateHead)
    /** DATA_HEAD of kit/src/ready.js. */
    private val dataHead=Regex(dataHead)
    /** The text of a repair call, as repairText of kit/prompt.js builds it. */
    fun repairText(task: String,plan: String,faults: List<String>)=fill(repairTask,mapOf("task" to task,"plan" to plan.trimEnd(),"faults" to faults.joinToString("\n- ")))
    /** The text of a change call, as changeText of kit/prompt.js builds it. */
    fun changeText(request: String,plan: String)=fill(changeTask,mapOf("request" to request,"plan" to plan.trimEnd()))
    /** The text of a template repair call, as templateRepairText of kit/prompt.js builds it. */
    fun templateRepairText(task: String,plan: String,faults: List<String>)=
        fill(templateRepairTask,mapOf("task" to task,"plan" to plan.trimEnd(),"faults" to faults.joinToString("\n- ")))
    /**
     * The host line of a template call with the entries of the content base that may fit its request, as candidatesText of kit/prompt.js builds
     * it: one line for each, with its id, its kind, its line, its parts, and "It has a sound" for a picture that names a sound. A sound entry
     * gets no line (content base plan, C2.4). No candidates give no text, so the call has the elements of its section only (S4).
     */
    fun candidatesText(candidates: List<LibraryEntry>)=candidates.filter {it.kind!="sound"}.let {lines -> if(lines.isEmpty()) "" else
        fill(templateLibrary,mapOf("candidates" to lines.joinToString("\n") {
            "- ${it.id} (${it.kind}): ${it.line}${if(it.parts.isEmpty()) "" else ". Parts: ${it.parts.joinToString(", ")}"}${if(it.sound.isEmpty()) "" else ". It has a sound"}"
        }))}
    /** The text of a template change call, as templateChangeText of kit/prompt.js builds it. */
    fun templateChangeText(request: String,plan: String)=fill(templateChangeTask,mapOf("request" to request,"plan" to plan.trimEnd()))
    /** The text of the call for the missing lines of a template call that stopped, as templateRestText of kit/prompt.js builds it. */
    fun templateRestText(task: String,plan: String)=fill(templateRestTask,mapOf("task" to task,"plan" to plan.trimEnd()))
    /** True for a template file, as isTemplateFile of kit/src/template.js tests it: on the first line that is not empty. */
    fun isTemplate(appFile: String)=head.containsMatchIn(appFile.lineSequence().firstOrNull {it.isNotBlank()}.orEmpty())
    /**
     * The host line with the level of drawing of a picture, which stands under the request of a template call as taskText of kit/prompt.js
     * puts it: simple for a spoken request, so its picture comes fast, and medium for a typed one (the owner's settings of 2026-11-30).
     */
    fun pictureLevel(spoken: Boolean)=pictureLevels.getValue(if(spoken) "simple" else "medium")
    /**
     * The rules of telling of the listener [key] (voice/VoiceSettings.kt Listener): the voice session, the routing step, the grounded decision,
     * the answer step, and the idea call of a spoken request get them (the telling plan of 2026-12-02, T2).
     */
    fun telling(key: String)=tellings.getValue(key)
    /** The host line of a template call with the rules of telling of the listener [key] and its walk, which the kit checks (T5). */
    fun templateTelling(key: String)=templateTellings.getValue(key)
    /** The walk of the listener [key], as the kit checks a walk of a screen of that listener (the telling rules of 2026-12-04, G9). */
    fun walk(key: String)=walks.getValue(key)
    /**
     * The listener key of the template task [task]: the key whose [templateTelling] the task holds, or null. The kit checks a new screen
     * against the walk that its call was told, so the limits and the text never differ.
     */
    fun listenerIn(task: String)=templateTellings.entries.firstOrNull {it.value in task}?.key
    /** True for a form of the data family: compare, table, chart, plot, or nodata. */
    fun isData(appFile: String)=dataHead.containsMatchIn(appFile.lineSequence().firstOrNull {it.isNotBlank()}.orEmpty())

    companion object {
        @Volatile private var loaded: AppFilePrompt?=null
        /** The asset, read once. */
        fun load(context: Context): AppFilePrompt=loaded ?: JSONObject(context.assets.open(PROMPT_ASSET).use {it.readBytes().decodeToString()}).let {
            AppFilePrompt(it.getString("system"),it.getString("dialogue"),it.getString("repairTask"),it.getString("changeTask"),it.getString("template"),
                it.getString("templateRepairTask"),it.getString("templateChangeTask"),it.getString("templateRestTask"),it.getString("templateHead"),
                it.getString("templateData"),it.getString("dataHead"),it.getString("templateLibrary"),it.getString("templatePhotos"),
                texts(it.getJSONObject("pictureLevels")),texts(it.getJSONObject("telling")),texts(it.getJSONObject("templateTelling")),
                it.getJSONObject("walks").let {walks -> walks.keys().asSequence().associateWith {key -> TellingWalk.of(walks.getJSONObject(key))}})
        }.also {loaded=it}
        /** The texts of a JSON object of texts by key. */
        private fun texts(json: JSONObject)=json.keys().asSequence().associateWith(json::getString)
        /** The first line of a screen of web photos (kit/templates/photos.js): the host shows its photos in the place of the picture (photo skip, R3). */
        private val PHOTOS_HEAD=Regex("""^\s*photos\s*\(""")
        /** True for a screen of web photos: [appFile] is a template file of the template photos. */
        fun isPhotos(appFile: String?)=appFile?.lineSequence()?.firstOrNull {it.isNotBlank()}?.let(PHOTOS_HEAD::containsMatchIn)==true
        private val PHOTOS_TITLE=Regex("""^\s*photos\s*\(\s*"((?:[^"\\]|\\.)*)"""")
        /** The title of a screen of web photos, the thing that the model understood, such as «Вомбат»; null for another file or a blank title. */
        fun photosTitle(appFile: String?)=appFile?.lineSequence()?.firstOrNull {it.isNotBlank()}?.let(PHOTOS_TITLE::find)
            ?.groupValues?.get(1)?.replace(Regex("""\\(.)"""),"$1")?.trim()?.takeIf {it.isNotEmpty()}
        /** The host lines of a task text, one on each line, with no empty line. */
        fun hostLines(vararg lines: String)=lines.filter {it.isNotEmpty()}.joinToString("\n")
        // One pass, so a placeholder text inside a request or a plan is not filled again. The text of the lambda is no replacement pattern, so $/x stays.
        private fun fill(template: String,values: Map<String,String>)=PLACEHOLDER.replace(template) {values[it.groupValues[1]] ?: it.value}
    }
}
