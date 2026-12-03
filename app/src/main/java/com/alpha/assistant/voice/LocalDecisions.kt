package com.alpha.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.LongBuffer
import kotlin.math.exp

internal class SpecOption(val value: String, val text: String?)

/**
 * One question of the local model (tools/decisions/MODEL_JSON.md, "A question block"). Its block is in the row whenever its [needs] hold;
 * the phone takes its answer only when it is [local].
 */
internal class SpecQuestion(val name: String, val needs: Set<String>, val limit: Double, val head: String, val stepValues: Boolean,
    val options: List<SpecOption>, val local: Boolean)

/** One part of a row (MODEL_JSON.md, "Row parts"): a token, the question blocks, or a text with its cut. */
internal sealed interface RowPart {
    class Token(val name: String) : RowPart
    data object Questions : RowPart
    class Text(val templates: List<String>, val max: Int?, val end: String?) : RowPart
}

/** The model.json of the local decision model (tools/decisions/MODEL_JSON.md). The constructor fails on a form that it does not know. */
internal class ModelSpec(json: JSONObject) {
    val version: String = json.getString("version")
    val trained: Boolean = json.getBoolean("trained")
    val graph: String
    val tokenizer: String
    val tokens: Map<String, String>
    val replace: Map<String, String>
    val temperature: Double = json.getDouble("temperature")
    /** The longest row (`lengths.row`), or none. */
    val rowMax: Int?
    val hintChars: Int
    val parts: List<RowPart>
    val headEnd: String?
    val option: String
    val describedOption: String
    val inputs: Map<String, String>
    val qtype: Long
    val questions: List<SpecQuestion>

    init {
        check(json.getInt("format") == 1) { "format ${json.get("format")}" }
        val files = json.getJSONObject("files")
        graph = files.getString("graph"); tokenizer = files.getString("tokenizer")
        check(files.optText("id_map") == null) { "id_map" }
        tokens = json.getJSONObject("tokens").let { t -> t.keys().asSequence().associateWith { t.getString(it) } }
        replace = json.optJSONObject("text_replace")?.let { t -> t.keys().asSequence().associateWith { t.getString(it) } }.orEmpty()
        json.getString("packing").let { check(it == "one_row") { "packing $it" } }
        rowMax = json.optJSONObject("lengths")?.let { if (it.has("row") && !it.isNull("row")) it.getInt("row") else null }
        hintChars = json.optJSONObject("slots")?.optJSONObject("hint")?.optInt("max_chars", HINT_CHARS) ?: HINT_CHARS
        val list = json.getJSONArray("row")
        parts = List(list.length()) { i ->
            val part = list.getJSONObject(i)
            when {
                part.has("token") -> RowPart.Token(part.getString("token"))
                part.optBoolean("questions") -> RowPart.Questions
                part.has("text") -> {
                    val texts = part.getJSONArray("text")
                    RowPart.Text(List(texts.length()) { texts.getString(it) }, if (part.has("max")) part.getInt("max") else null, part.optText("end"))
                }
                else -> error("row part $i")
            }
        }
        check(parts.count { it == RowPart.Questions } == 1) { "one questions part" }
        val block = json.getJSONObject("block")
        headEnd = block.optText("head_end"); option = block.getString("option"); describedOption = block.getString("described_option")
        val g = json.getJSONObject("graph")
        inputs = listOf("input_ids", "attention_mask", "marker_pos", "marker_mask", "qtype", "logits").associateWith { g.getString(it) }
        qtype = g.optLong("qtype_value", 0)
        val asked = json.getJSONArray("questions")
        questions = List(asked.length()) { i ->
            val q = asked.getJSONObject(i)
            val needs = q.optJSONArray("needs")
            val options = q.getJSONArray("options")
            SpecQuestion(q.getString("name"), List(needs?.length() ?: 0) { needs!!.getString(it) }.toSet(), q.getDouble("limit"), q.getString("head"),
                q.optBoolean("step_values"), List(options.length()) { o -> options.getJSONObject(o).let { SpecOption(it.getString("value"), it.optText("text")) } },
                // A question with no "local": true stays in the cloud (fail closed).
                q.optBoolean("local", false))
        }
        check(questions.all { it.stepValues || it.options.size >= 2 }) { "a question needs two values" }
        (tokens.keys + listOfNotNull(headEnd) + parts.mapNotNull { (it as? RowPart.Token)?.name ?: (it as? RowPart.Text)?.end }).forEach { name ->
            check(name in tokens || name in tokens.values) { "token $name" }
        }
    }

    companion object {
        const val FOLDER = "decisions"
        private const val HINT_CHARS = 200

        /** The model.json of [folder] in the assets, or null when it is missing or of a form that this app does not know. */
        fun read(context: Context, folder: String = FOLDER): ModelSpec? = try {
            ModelSpec(JSONObject(context.assets.open("$folder/model.json").use { it.readBytes().decodeToString() }))
        } catch (error: Exception) {
            Log.w(VOICE_LOG, "local decisions off: ${error.javaClass.simpleName}")
            null
        }
    }
}

/**
 * A model on the phone that answers some decision questions: [limits] gives each question that the phone may take and its limit. Its
 * [decide] may also give answers of other questions of its row, which the phone does not take.
 */
internal interface LocalModel : DecisionSource {
    /** The proof of the phone is stored under this name, so a new model starts its proof again. */
    val version: String
    val trained: Boolean
    val limits: Map<String, Double>
    /** The questions of [limits] in [questions] that the model asks: their slots have values. */
    fun asks(questions: PhraseQuestions): Set<String>
}

/** One packed row: the token ids and the marker positions. */
internal class PackedRow(val ids: IntArray, val markers: IntArray)

/** The answer slots of one question in a row: the slot of its first marker and its values. */
private class Block(val name: String, val first: Int, val values: List<String>)
private class Row(val packed: PackedRow, val blocks: List<Block>)

/**
 * The local decision model (local decision model, L2): the tokenizer of [BpeTokenizer] and the graph on the ONNX Runtime of the app, with
 * all that can change read from [spec]. [open] loads both on one worker and [close] releases them there; each run is on that worker too.
 * Until the load ends, [decide] gives null at once, so the start of the voice mode does not wait for it.
 */
internal class LocalDecisions(private val context: Context, private val spec: ModelSpec, private val folder: String = ModelSpec.FOLDER) : LocalModel {
    private class Loaded(val tokenizer: BpeTokenizer, val session: OrtSession)

    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + worker)
    @Volatile private var loaded: Loaded? = null

    override val version get() = spec.version
    override val trained get() = spec.trained
    override val limits: Map<String, Double> = spec.questions.filter { it.local }.associate { it.name to it.limit }

    override fun asks(questions: PhraseQuestions): Set<String> {
        val slots = slots(questions)
        val names = questions.names
        return spec.questions.filter { q -> q.local && q.name in names && q.needs.all { slots[it] != null } &&
            (!q.stepValues || steps(questions.scene).isNotEmpty()) }
            .map { it.name }.toSet()
    }

    override fun open() {
        scope.launch {
            if (loaded != null) return@launch
            loaded = try { load() } catch (error: Throwable) { Log.w(VOICE_LOG, "local decisions load failed: ${error.javaClass.simpleName}: ${error.message}"); null }
        }
    }

    override fun close() { scope.launch { loaded?.session?.close(); loaded = null } }

    /** Waits for an [open] that was called before, and tells whether the model is ready. */
    suspend fun awaitReady(): Boolean = withContext(worker) { loaded != null }

    private fun load(): Loaded {
        val tokens = context.assets.open("$folder/${spec.tokenizer}").use { BpeTokenizer.read(it) }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(THREADS)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return Loaded(tokens, OrtEnvironment.getEnvironment().assetSession(context, "$folder/${spec.graph}", options))
    }

    /** The packed row of [questions] (T2 compares it with the reference), or null with no question. Needs a loaded model. */
    fun pack(questions: PhraseQuestions): PackedRow? = row(checkNotNull(loaded).tokenizer, questions)?.packed

    /** The answers of every question in the row of [questions]: also those that the app does not ask, and those that are not local. */
    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
        if (loaded == null) return null
        return withContext(worker) {
            val model = loaded ?: return@withContext null
            val row = row(model.tokenizer, questions) ?: return@withContext emptyList()
            run(model, row)
        }
    }

    private fun run(model: Loaded, row: Row): List<ClassifierAnswer> {
        val env = OrtEnvironment.getEnvironment()
        val ids = row.packed.ids
        val markers = row.packed.markers
        val names = spec.inputs
        val shape = longArrayOf(1, ids.size.toLong())
        val tensors = listOf(
            names.getValue("input_ids") to OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), shape),
            names.getValue("attention_mask") to OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape),
            names.getValue("marker_pos") to OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(markers.size) { markers[it].toLong() }),
                longArrayOf(1, markers.size.toLong())),
            names.getValue("marker_mask") to OnnxTensor.createTensor(env, arrayOf(BooleanArray(markers.size) { true })),
            names.getValue("qtype") to OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(spec.qtype)), longArrayOf(1)))
        try {
            model.session.run(tensors.toMap(), setOf(names.getValue("logits"))).use { result ->
                @Suppress("UNCHECKED_CAST")
                val logits = (result.get(0).value as Array<FloatArray>)[0]
                return row.blocks.map { block ->
                    val z = DoubleArray(block.values.size) { logits[block.first + it] / spec.temperature }
                    val top = z.max()
                    val p = DoubleArray(z.size) { exp(z[it] - top) }
                    val sum = p.sum()
                    val best = p.indices.maxBy { p[it] }
                    ClassifierAnswer(block.name, block.values[best], p[best] / sum)
                }
            }
        } finally { tensors.forEach { it.second.close() } }
    }

    /**
     * The one row of [questions] (MODEL_JSON.md, "Row parts"): the blocks of every question whose slots have values, in the order of
     * model.json, whatever the app asks, as the model was trained. Null when no question has a marker in the row.
     */
    private fun row(tokenizer: BpeTokenizer, questions: PhraseQuestions): Row? {
        val slots = slots(questions)
        val steps = steps(questions.scene)
        fun ids(text: String) = tokenizer.encode(spec.replace.entries.fold(text) { t, (from, to) -> t.replace(from, to) }).toList()
        fun token(name: String) = tokenizer.id(spec.tokens[name] ?: name)
        val seq = ArrayList<Int>()
        val markers = ArrayList<Int>()
        val blocks = ArrayList<Block>()
        for (part in spec.parts) when (part) {
            is RowPart.Token -> seq += token(part.name)
            RowPart.Questions -> for (q in spec.questions) {
                if (!q.needs.all { slots[it] != null }) continue
                val values = (if (q.stepValues) steps.indices.map { SpecOption("${it + 1}", null) } else emptyList()) + q.options
                blocks += Block(q.name, markers.size, values.map { it.value })
                seq += ids(q.head)
                spec.headEnd?.let { seq += token(it) }
                for (option in values) {
                    markers += seq.size
                    seq += token("mask")
                    seq += ids(option.text?.let { spec.describedOption.replace("{value}", option.value).replace("{text}", it) }
                        ?: spec.option.replace("{value}", option.value))
                }
            }
            is RowPart.Text -> {
                val text = part.templates.firstNotNullOfOrNull { fill(it, slots) } ?: continue
                val taken = ids(text).let { all -> part.max?.let { all.take(it) } ?: all }
                if (taken.isEmpty()) continue
                seq += taken
                part.end?.let { seq += token(it) }
            }
        }
        val cut = spec.rowMax?.let { seq.take(it) } ?: seq
        // A question with a marker past the cut cannot run: it is not asked.
        val kept = blocks.filter { block -> (block.first until block.first + block.values.size).all { markers[it] < cut.size } }
        if (kept.isEmpty()) return null
        val keptMarkers = kept.flatMap { block -> (block.first until block.first + block.values.size).map { markers[it] } }
        var at = 0
        return Row(PackedRow(cut.toIntArray(), keptMarkers.toIntArray()), kept.map { block -> Block(block.name, at, block.values).also { at += block.values.size } })
    }

    /** The slots of MODEL_JSON.md for [questions]: a missing value is null. */
    private fun slots(questions: PhraseQuestions): Map<String, String?> {
        val steps = steps(questions.scene)
        return mapOf("words" to questions.words.ifEmpty { null }, "scene" to questions.scene?.ifEmpty { null },
            "hint" to questions.hint?.ifEmpty { null }?.let { LiveProtocol.spoken(it, spec.hintChars) },
            "step_labels" to steps.takeIf { it.isNotEmpty() }?.mapIndexed { i, (label, _) -> "${i + 1}. $label" }?.joinToString(" "),
            "step_lines" to steps.takeIf { it.isNotEmpty() }?.mapIndexed { i, (label, line) -> "${i + 1}. $label: $line" }?.joinToString(" "))
    }

    private companion object {
        const val THREADS = 4
        val SLOT = Regex("\\{(\\w+)\\}")
        val STEP = Regex("^(\\d+)\\. (.*?)(?:: (.*))?$")

        /** [template] with each slot filled, or null when a slot has no value. */
        fun fill(template: String, slots: Map<String, String?>): String? {
            var missing = false
            val text = SLOT.replace(template) { match -> slots[match.groupValues[1]] ?: run { missing = true; "" } }
            return if (missing) null else text
        }

        /** The steps of a scene text of the bridge: the label and the sentence of each line after the first. */
        fun steps(scene: String?): List<Pair<String, String>> =
            scene?.split("\n")?.drop(1)?.mapNotNull { line -> STEP.find(line)?.let { it.groupValues[2] to it.groupValues[3] } }.orEmpty()
    }
}

private fun JSONObject.optText(name: String): String? = if (!has(name) || isNull(name)) null else getString(name)
