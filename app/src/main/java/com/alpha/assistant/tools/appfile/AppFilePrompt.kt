package com.alpha.assistant.tools.appfile

import android.content.Context
import com.alpha.assistant.semantic.LibraryEntry
import org.json.JSONObject

private const val PROMPT_ASSET="appfile/prompt.json"
private val GAME_HEAD = Regex("""^\s*(quiz|place)\s*\(""")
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
    /** The section Template library with its placeholder {{candidates}} (stage 6, S3). */ private val templateLibrary: String, val templateGame: String) {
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
    /** True for a form of the data family: compare, table, chart, or nodata. */
    fun isData(appFile: String)=dataHead.containsMatchIn(appFile.lineSequence().firstOrNull {it.isNotBlank()}.orEmpty())

    companion object {
        fun isGame(appFile: String) = GAME_HEAD.containsMatchIn(appFile.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty())
        @Volatile private var loaded: AppFilePrompt?=null
        /** The asset, read once. */
        fun load(context: Context): AppFilePrompt=loaded ?: JSONObject(context.assets.open(PROMPT_ASSET).use {it.readBytes().decodeToString()}).let {
            AppFilePrompt(it.getString("system"),it.getString("dialogue"),it.getString("repairTask"),it.getString("changeTask"),it.getString("template"),
                it.getString("templateRepairTask"),it.getString("templateChangeTask"),it.getString("templateRestTask"),it.getString("templateHead"),
                it.getString("templateData"),it.getString("dataHead"),it.getString("templateLibrary"),it.getString("templateGame"))
        }.also {loaded=it}
        // One pass, so a placeholder text inside a request or a plan is not filled again. The text of the lambda is no replacement pattern, so $/x stays.
        private fun fill(template: String,values: Map<String,String>)=PLACEHOLDER.replace(template) {values[it.groupValues[1]] ?: it.value}
    }
}
