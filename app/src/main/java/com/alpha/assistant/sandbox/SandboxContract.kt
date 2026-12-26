package com.alpha.assistant.sandbox

import org.json.JSONObject

internal object SandboxContract {
    const val LIVE_INPUT_EVENT = "liveInput"
    const val MAX_BYTES = 64 * 1024
    const val MAX_SOURCE_BYTES = 64 * 1024
    const val MAX_RESULT_BYTES = 192 * 1024
    const val HEAP_BYTES = 16L * 1024 * 1024
    const val EVALUATION_MS = 500L

    fun objectFrom(json: String, maxBytes: Int = MAX_BYTES): JSONObject {
        require(json.toByteArray(Charsets.UTF_8).size <= maxBytes)
        StrictJson(json).validate()
        return JSONObject(json)
    }

    internal data class LeadingMember(val end: Int, val hasNext: Boolean, val text: String?)

    fun leadingMember(json: String, name: String): LeadingMember? =
        runCatching { StrictJson(json).leadingMember(name) }.getOrNull()

    /** Validate the strict grammar before Android's permissive parser can discard duplicate keys or comments. */
    private class StrictJson(private val input: String) {
        private var position=0
        private fun space() { while(position < input.length && input[position] in " \t\r\n") position++ }
        private fun take(char: Char): Boolean {
            space()
            if(position == input.length || input[position] != char) return false
            position++; return true
        }
        private fun string(): String {
            space(); val start=position
            require(position < input.length && input[position++] == '"') { "JSON strings need double quotes." }
            while(position < input.length) {
                val char=input[position++]
                if(char == '"') return org.json.JSONTokener(input.substring(start,position)).nextValue() as String
                require(char.code >= 32) { "Unescaped JSON control character." }
                if(char == '\\') {
                    require(position < input.length)
                    when(input[position++]) {
                        '"','\\','/','b','f','n','r','t' -> Unit
                        'u' -> { repeat(4) {require(position < input.length && input[position++].digitToIntOrNull(16) != null)} }
                        else -> error("Invalid JSON escape.")
                    }
                }
            }
            error("Unterminated JSON string.")
        }
        /** -?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)? by hand: a regular expression of Android copies the whole input for each number, 40 ms for a full picture. */
        private fun numberEnd(): Int {
            fun digits(from: Int): Int { var at=from; while(at < input.length && input[at] in '0'..'9') at++; return at }
            val start=if(input[position] == '-') position+1 else position
            var end=if(input.getOrNull(start) == '0') start+1 else digits(start)
            require(end > start) { "Invalid JSON value." }
            if(input.getOrNull(end) == '.') digits(end+1).let {if(it > end+1) end=it}
            if(input.getOrNull(end).let {it == 'e' || it == 'E'}) {
                val power=if(input.getOrNull(end+1).let {it == '+' || it == '-'}) end+2 else end+1
                digits(power).let {if(it > power) end=it}
            }
            return end
        }
        private fun value(depth: Int) {
            space(); require(position < input.length)
            when(input[position]) {
                '{' -> {
                    require(depth < 24) { "JSON exceeds nesting depth 24." }; position++
                    val keys=mutableSetOf<String>()
                    if(!take('}')) {
                        do {
                            require(keys.add(string())) { "Duplicate JSON key." }; require(take(':'))
                            value(depth+1)
                        } while(take(','))
                        require(take('}'))
                    }
                }
                '[' -> {
                    require(depth < 24) { "JSON exceeds nesting depth 24." }; position++
                    if(!take(']')) {
                        do {value(depth+1)} while(take(','))
                        require(take(']'))
                    }
                }
                '"' -> string()
                't','f','n' -> {
                    val literal=when(input[position]) { 't' -> "true"; 'f' -> "false"; else -> "null" }
                    require(input.startsWith(literal,position)); position+=literal.length
                }
                else -> {
                    position=numberEnd()
                }
            }
        }
        fun validate() { value(0); space(); require(position == input.length) { "Unexpected content after JSON." } }

        fun leadingMember(name: String): LeadingMember? {
            if (!take('{') || take('}') || string() != name) return null
            require(take(':'))
            space()
            val text = if (input.getOrNull(position) == '"') string() else {
                value(1)
                null
            }
            val hasNext = take(',')
            if (!hasNext) require(take('}'))
            return LeadingMember(position, hasNext, text)
        }
    }

    fun validateRequest(source: String, input: String) {
        require(source.isNotBlank() && source.toByteArray(Charsets.UTF_8).size <= MAX_SOURCE_BYTES)
        val json = objectFrom(input)
        require(json.getString("artifactId").length in 1..128)
        require(json.get("revision") is Int && json.getInt("revision") > 0)
        val event=json.getJSONObject("event")
        val type=event.getString("type")
        when(type) {
            "preview","render","open" -> require(event.keys().asSequence().toSet()==setOf("type"))
            "action" -> {
                val fields=event.keys().asSequence().toSet()
                val action=setOf("type","actionId","value")
                require(fields.containsAll(action))
                require(fields.all {it in setOf("type","actionId","value","calendar","medicine","navigation","video")})
                require(event.get("actionId") is String && event.getString("actionId").matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")))
                if(event.has("video")) {
                    require(fields==action+"video")
                    val video=event.getJSONObject("video")
                    require(video.keys().asSequence().toSet()==setOf("resourceId"))
                    val handle=video.get("resourceId")
                    require(handle is String && handle.matches(Regex("[0-9a-f]{64}")) && event.get("value")==handle)
                }
            }
            LIVE_INPUT_EVENT -> validateLiveInputEvent(event)
            "capabilityResults","recordResults" -> Unit
            else -> com.alpha.assistant.tools.GraphicsContract.validateEvent(event)
        }
        if(event.getString("type") == "capabilityResults") {
            require(event.keys().asSequence().toSet() == setOf("type","deliveryId","entries"))
            require(event.getString("deliveryId").matches(Regex("[0-9a-f-]{36}")))
            require(event.toString().toByteArray().size <= com.alpha.assistant.capabilities.CapabilityResultEvent.MAX_EVENT_BYTES)
            val entries=event.getJSONArray("entries")
            require(entries.length() in 1..3)
            repeat(entries.length()) {
                val entry=entries.getJSONObject(it)
                require(entry.keys().asSequence().toSet() == setOf("requestId","capability","status","data"))
                require(entry.getString("requestId").matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")))
                com.alpha.assistant.capabilities.CapabilityResultEvent.data(entry.getString("capability"),
                    com.alpha.assistant.capabilities.CapabilityResult(entry.getString("status"),"",entry.getJSONObject("data")))
            }
        }
        if(event.getString("type") == "recordResults") com.alpha.assistant.tools.ToolRecords.validateEvent(event)
        json.getJSONObject("state")
        val fields = setOf("artifactId", "revision", "event", "state")
        if (json.has("ports")) {
            require(json.keys().asSequence().toSet() == fields + "ports")
            val ports = json.getJSONObject("ports")
            require(ports.length() in 1..12 && ports.keys().asSequence().all { id ->
                id.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,23}")) &&
                    (ports.isNull(id) || (ports.opt(id) as? Number)?.toDouble()?.isFinite() == true)
            }) { "Invalid numeric input ports." }
        } else require(json.keys().asSequence().toSet() == fields)
    }

    fun validateLiveInputEvent(event: JSONObject) {
        require(event.keys().asSequence().toSet() == setOf("type", "actionId", "value") && event.get("type") == LIVE_INPUT_EVENT)
        val id=event.get("actionId")
        require(id is String && id.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,47}")))
        val value=event.get("value")
        val scalar=if(value is JSONObject) {
            require(value.keys().asSequence().toSet() == setOf("key", "value"))
            val key=value.get("key")
            require(key is String && key.isNotBlank() && key.length<=128)
            value.get("value")
        } else value
        require((scalar is String && scalar.length<=2048) || (scalar is Number && scalar.toDouble().isFinite()))
    }

    fun validateResult(result: String, liveInput: Boolean = false) {
        val json = objectFrom(result, MAX_RESULT_BYTES)
        val fields=if(liveInput) setOf("state", "ui", "surfaces")
            else setOf("state", "ui", "effects", "records", "surfaces", "frames", "timers", "playback")
        require(json.keys().asSequence().all { it in fields })
        json.getJSONObject("state")
        if (json.has("ui")) json.getJSONObject("ui")
        if(json.has("surfaces")) json.getJSONObject("surfaces")
        if(json.has("frames")) json.getJSONArray("frames")
        if(json.has("timers")) json.getJSONArray("timers")
        if(json.has("playback")) com.alpha.assistant.tools.ArtifactProtocol.validatePlayback(json.get("playback"))
        if(json.has("records")) com.alpha.assistant.tools.ToolRecords.validateOperations(json.getJSONArray("records"))
        if (json.has("effects")) {
            val effects = json.getJSONArray("effects")
            require(effects.length() <= 3)
            repeat(effects.length()) { com.alpha.assistant.capabilities.CapabilityCatalog.request(effects.getJSONObject(it)) }
        }
    }
}

/** Engine identity describes the implementation, not a proof of independent OS-process isolation. */
/** [reason] is for the painter of a lesson picture only (FilmKit): no person sees it. */
data class SandboxResult(val status: String,val json: String?=null,val engine: String="androidx.javascriptengine",val reason: String?=null) {
    val message: String get()=when(status) {
        "UNAVAILABLE" -> "JavaScript execution is unavailable. Update Android System WebView and reopen Alphy. Saved data is unchanged."
        "SANDBOX_DIED","MEMORY_LIMIT" -> "The JavaScript sandbox stopped. Other active mini-app sessions also stopped. Reopen the mini-app. Saved data is unchanged."
        "TIMEOUT" -> "The mini-app exceeded its execution deadline. Its session stopped. Saved data is unchanged."
        "BUSY" -> "Another mini-app operation uses this execution slot. Try again."
        else -> "The mini-app session stopped: $status. Saved data is unchanged."
    }
}
