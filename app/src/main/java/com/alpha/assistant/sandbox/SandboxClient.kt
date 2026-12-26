package com.alpha.assistant.sandbox

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

class SandboxClient internal constructor(context: Context,private val runtime: AndroidJsRuntime) {
    internal val context=context.applicationContext
    fun retainedSession(stepMs: Long = com.alpha.assistant.tools.GraphicsContract.EVALUATION_MS)=GraphicsSession(context,stepMs)
    constructor(context: Context): this(context,AndroidJsRuntime.get(context))
    suspend fun availability(): SandboxResult=runtime.availability()
    /** Generation owns only the transient slot. Closing this lease never replaces a foreground session. */
    internal suspend fun <T> disposable(block: suspend (suspend (String,String)->SandboxResult)->T): T {
        val isolate=runtime.acquire(retained=false,maxReturnBytes=SandboxContract.MAX_RESULT_BYTES)
        try {
            return block {source,input ->
                val valid=runCatching {SandboxContract.validateRequest(source,input)}.isSuccess
                if(!valid) SandboxResult("INVALID_REQUEST") else {
                    val type=JSONObject(input).getJSONObject("event").getString("type")
                    val deadline=if(type in setOf("frame","pointer","timer")) com.alpha.assistant.tools.GraphicsContract.EVALUATION_MS else SandboxContract.EVALUATION_MS
                    val result=isolate.evaluate(evaluationScript(source, input),deadline)
                    currentCoroutineContext().ensureActive()
                    if (result.hasValidOutput()) result else SandboxResult("INVALID_RESULT")
                }
            }
        } finally {isolate.close()}
    }
    suspend fun execute(source: String,input: String): SandboxResult {
        try {SandboxContract.validateRequest(source,input)}
        catch(_: Exception) {return SandboxResult("INVALID_REQUEST")}
        currentCoroutineContext().ensureActive()
        val isolate=try {runtime.acquire(retained=false,maxReturnBytes=SandboxContract.MAX_RESULT_BYTES)}
            catch(cancel: CancellationException) {throw cancel}
            catch(failure: RuntimeFailure) {return SandboxResult(failure.status)}
        try {
            val result=isolate.evaluate(evaluationScript(source, input),SandboxContract.EVALUATION_MS)
            if (!result.hasValidOutput()) return SandboxResult("INVALID_RESULT")
            currentCoroutineContext().ensureActive()
            return result
        } finally {isolate.close()}
    }
    /** A host script and one expression in a fresh isolate of the slot of [execute]. The app contract does not apply to either. */
    internal suspend fun evaluateScript(script: String,expression: String,deadlineMs: Long,maxReturnBytes: Int): SandboxResult {
        currentCoroutineContext().ensureActive()
        val isolate=try {runtime.acquire(retained=false,maxReturnBytes=maxReturnBytes)}
            catch(cancel: CancellationException) {throw cancel}
            catch(failure: RuntimeFailure) {return SandboxResult(failure.status)}
        try {
            val result=isolate.evaluate(script+"\n"+expression,deadlineMs)
            currentCoroutineContext().ensureActive()
            return result
        } finally {isolate.close()}
    }

    private fun evaluationScript(source: String, input: String): String =
        "JSON.stringify((function(input){'use strict';\n$source\n})(JSON.parse(${JSONObject.quote(input)})))"

    private fun SandboxResult.hasValidOutput(): Boolean =
        status != "OK" || runCatching { SandboxContract.validateResult(checkNotNull(json)) }.isSuccess
}
