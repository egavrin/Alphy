package com.alpha.assistant.memory

import android.content.Context
import com.alpha.assistant.R
import com.alpha.assistant.tools.ToolUiCatalog
import org.json.JSONArray
import org.json.JSONObject

internal class GoalBenchmark(val ui: String, val state: String) {
    override fun toString() = "GoalBenchmark"
}

internal object BenchmarkGoals {
    private const val KEY = "benchmark"
    private val LIMITS = mapOf("baseline" to 80, "candidate" to 80, "notes" to 500)
    private val CHECKS = setOf("inputsReady", "criteriaReady")
    private val STATUSES = listOf(
        listOf("Baseline · Not run", "Candidate · Not run"),
        listOf("Базовый вариант · Не запущен", "Кандидат · Не запущен"),
    )
    private val CODE_REVIEW = Regex(
        """code[- ]?review|код[- ]?ревью|""" +
            """review(?:s|ing)? (?:(?:of|the|my|our|your|source|kotlin|java|python|android) ){0,3}code(?:base)?(?!\p{L})|""" +
            """(?:ревью|провер\p{L}*|рецензи\p{L}*) (?:(?:моего|нашего|своего|мой|наш|свой|исходного|kotlin|java|python|android)[- ]){0,3}код(?:а|ов)?(?!\p{L})""")
    private val AI = Regex("""(?<!\p{L})(?:ai|llms?|ии|models?|модел\p{L}*|нейросет\p{L}*)(?!\p{L})""")

    fun prepare(ledger: JSONObject, context: Context, intent: String) {
        guarded {
            if (ledger.has(KEY)) {
                read(ledger)
            } else {
                val state = JSONObject()
                LIMITS.keys.forEach { state.put(it, "") }
                CHECKS.forEach { state.put(it, false) }
                val data = JSONObject().put("version", 1).put("ui", template(context, intent)).put("state", state)
                verify(data)
                ledger.put(KEY, data)
            }
        }
    }

    fun result(ledger: JSONObject): GoalBenchmark = guarded {
        val data = read(ledger)
        GoalBenchmark(data.getJSONObject("ui").toString(), data.getJSONObject("state").toString())
    }

    fun update(ledger: JSONObject, action: String, value: Any?) {
        guarded {
            val data = JSONObject(read(ledger).toString())
            val state = data.getJSONObject("state")
            val limit = LIMITS[action]
            require(if (limit != null) value is String && value.length <= limit else action in CHECKS && value is Boolean)
            ToolUiCatalog.validateAction(data.getJSONObject("ui"), action, value, state)
            state.put(action, value)
            verify(data)
            ledger.put(KEY, data)
        }
    }

    fun canFinish(ledger: JSONObject): Boolean = guarded {
        isComplete(read(ledger).getJSONObject("state"))
    }

    /** The native button and the commit check use the same rule on their own state snapshots. */
    fun isComplete(plan: GoalBenchmark): Boolean = guarded { isComplete(JSONObject(plan.state)) }

    private fun isComplete(state: JSONObject): Boolean {
        val baseline = state.getString("baseline").trim()
        val candidate = state.getString("candidate").trim()
        return baseline.isNotEmpty() && candidate.isNotEmpty() && !baseline.equals(candidate, ignoreCase = true) &&
            CHECKS.all { state.getBoolean(it) }
    }

    private fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        throw IllegalArgumentException("Invalid benchmark tracker")
    }

    private fun lines(key: String) = if (key == "notes") 5 else 1

    private fun read(ledger: JSONObject) = ledger.getJSONObject(KEY).also { verify(it) }

    private fun verify(data: JSONObject) {
        require(data.keys().asSequence().toSet() == setOf("version", "ui", "state") && data.opt("version") == 1)
        val ui = data.getJSONObject("ui")
        val state = data.getJSONObject("state")
        require(state.keys().asSequence().toSet() == LIMITS.keys + CHECKS)
        val fields = JSONObject()
        LIMITS.forEach { (key, limit) ->
            val value = state.opt(key)
            require(value is String && value.length <= limit)
            fields.put(key, "string")
        }
        CHECKS.forEach {
            require(state.opt(it) is Boolean)
            fields.put(it, "boolean")
        }
        val binds = mutableListOf<String>()
        val texts = mutableListOf<String>()
        inspect(ui, 0, binds, texts)
        require(binds.sorted() == (LIMITS.keys + CHECKS).sorted())
        require(STATUSES.any { pair -> pair.all { status -> texts.count { it == status } == 1 } })
        ToolUiCatalog.validate(ui, fields, state, null, emptySet())
    }

    private fun inspect(node: JSONObject, depth: Int, binds: MutableList<String>, texts: MutableList<String>) {
        val keys = node.keys().asSequence().toSet()
        val label = node.opt("text")
        require("text" !in keys || label is String && label.length in 1..300)
        val type = node.opt("type") as? String ?: error("Missing tracker control")
        when (type) {
            "column", "card" -> {
                if (type == "column") require(depth == 0 && keys == setOf("type", "children"))
                else require(depth == 1 && keys == setOf("type", "text", "children"))
                val children = node.getJSONArray("children")
                require(children.length() in 1..8)
                for (i in 0 until children.length()) inspect(children.getJSONObject(i), depth + 1, binds, texts)
            }
            "text" -> {
                require(depth == 2 && keys == setOf("type", "text"))
                texts.add(node.getString("text"))
            }
            "input", "checkbox" -> {
                val bind = node.opt("bind")
                require(depth == 2 && bind is String && node.opt("action") == bind)
                val base = setOf("type", "text", "bind", "action")
                if (type == "input") {
                    require(keys == base + "maxLength" + "maxLines")
                    require(node.opt("maxLength") == LIMITS[bind] && node.opt("maxLines") == lines(bind))
                } else require(keys == base && bind in CHECKS)
                binds.add(bind)
            }
            else -> error("Unsupported tracker control")
        }
    }

    private fun template(context: Context, intent: String): JSONObject {
        fun node(type: String, label: String) = JSONObject().put("type", type).put("text", label)
        fun array(nodes: List<JSONObject>) = JSONArray().also { out -> nodes.forEach { out.put(it) } }
        fun card(title: String, nodes: List<JSONObject>) = node("card", title).put("children", array(nodes))
        fun control(type: String, key: String, label: Int) =
            node(type, context.getString(label)).put("bind", key).put("action", key)
        fun input(key: String, label: Int) =
            control("input", key, label).put("maxLength", LIMITS.getValue(key)).put("maxLines", lines(key))
        val text = intent.lowercase().replace('ё', 'е')
        val code = CODE_REVIEW.containsMatchIn(text) && AI.containsMatchIn(text)
        val plan = context.resources.getStringArray(if (code) R.array.bp_code else R.array.bp_generic)
        val status = listOf(R.string.bp_baseline_status, R.string.bp_candidate_status, R.string.bp_unmeasured)
        val cards = listOf(
            card(context.getString(R.string.bp_results), status.map { node("text", context.getString(it)) }),
            card(context.getString(R.string.bp_tracker), listOf(
                input("baseline", R.string.bp_baseline_name),
                input("candidate", R.string.bp_candidate_name),
                control("checkbox", "inputsReady", R.string.bp_inputs_ready),
                control("checkbox", "criteriaReady", R.string.bp_criteria_ready),
                input("notes", R.string.bp_notes),
            )),
            card(plan[0], plan.drop(1).map { node("text", it) }),
        )
        return JSONObject().put("type", "column").put("children", array(cards))
    }
}
