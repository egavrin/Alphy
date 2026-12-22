package com.alpha.assistant.cloud

import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import com.alpha.assistant.R
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.memory.CloudOffer
import com.alpha.assistant.memory.MEMORY_REQUEST_TTL_MS
import com.alpha.assistant.memory.MemoryGrant
import com.alpha.assistant.memory.MemoryProvenance
import com.alpha.assistant.memory.MemoryPurpose
import com.alpha.assistant.memory.MemoryRequestInvalidatedException
import com.alpha.assistant.memory.MemoryRequestSelection
import com.alpha.assistant.memory.MemoryStore
import java.io.StringReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal const val SEARCH_MEMORY = "search_memory"

/** One typed turn. Only the host chooses a provider, a scope, records, and permission to send. */
internal class CloudMemorySearch(
    private val store: MemoryStore,
    private val offer: CloudOffer,
    private val currentConsent: () -> String?,
    private val review: suspend (MemoryRequestSelection, List<String>) -> Set<String>?,
    private val bind: suspend (MemoryGrant) -> Unit,
) {
    private val started = AtomicBoolean()
    private val revoked = AtomicBoolean()
    val noMatches get() = store.app.getString(R.string.cloud_no_matches)
    private val created = SystemClock.elapsedRealtime()
    @Volatile private var grant: MemoryGrant? = null
    val inUse get() = started.get()
    val hasSources get() = grant != null

    fun available(request: CloudRequest, provider: AiProvider): Boolean {
        val turn = request.plainMemoryTurn() ?: return false
        return !revoked.get() && turn.text == offer.query && provider == offer.recipient.provider &&
            currentConsent() == offer.recipient.generation
    }

    /** Reject extra fields, duplicate keys, partial words and terms invented by the remote model. */
    fun validateCall(completion: Completion): ToolCall {
        val call = completion.calls.singleOrNull() ?: invalid()
        if (call.name != SEARCH_MEMORY || completion.text.isNotBlank() ||
            !callId.matches(call.id) || call.arguments.length > 2_048) invalid()
        val anchor = try {
            JsonReader(StringReader(call.arguments)).use { json ->
                json.beginObject()
                if (json.nextName() != "query" || json.peek() != JsonToken.STRING) invalid()
                val term = json.nextString().trim()
                json.endObject()
                if (json.peek() != JsonToken.END_DOCUMENT) invalid()
                term
            }
        } catch (_: Exception) { invalid() }
        if (anchor.length !in 2..256 || anchor.none(Char::isLetterOrDigit) ||
            !Regex("""(?<![\p{L}\p{N}])${Regex.escape(anchor)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
                .containsMatchIn(offer.query)) invalid()
        // Never echo raw, unvalidated provider JSON.
        return ToolCall(call.id, SEARCH_MEMORY, JSONObject().put("query", anchor).toString())
    }

    fun check(provider: AiProvider) {
        val now = SystemClock.elapsedRealtime()
        if (revoked.get() || provider != offer.recipient.provider || currentConsent() != offer.recipient.generation ||
            now < created || now - created >= MEMORY_REQUEST_TTL_MS) throw MemoryRequestInvalidatedException()
        store.validateOffer(offer)
        grant?.let { active ->
            active.check(offer.query, provider.id, currentConsent(), now)
            store.withRequestFacts(active.selection, MemoryPurpose.CHAT_ANSWER, MemoryProvenance.CLEAN) {
                if (it.texts.isEmpty()) throw MemoryRequestInvalidatedException()
            }
        }
    }

    suspend fun execute(call: ToolCall, provider: AiProvider, session: CloudSession): List<String> {
        if (!started.compareAndSet(false, true)) invalid()
        session.checkActive(currentCoroutineContext())
        check(provider)
        val query = JSONObject(call.arguments).getString("query")
        val selection = store.selectCloudRecords(offer.query, offer.recipient, tool = true, anchor = query, offer = offer)
        if (selection.recordIds.isEmpty()) return emptyList()
        val permitted = if (selection.needsReview) {
            val texts = store.withRequestFacts(selection, MemoryPurpose.CHAT_ANSWER, MemoryProvenance.CLEAN) { it.texts }
            check(provider)
            val remaining = created + MEMORY_REQUEST_TTL_MS - SystemClock.elapsedRealtime()
            val untilExpiry = selection.deadlines.values.minOrNull()?.let { it - System.currentTimeMillis() }
            val keep = withTimeoutOrNull(minOf(remaining, untilExpiry ?: remaining)) {
                review(selection, texts) ?: throw CloudFailure("cancelled", "Memory sharing cancelled.")
            } ?: throw MemoryRequestInvalidatedException()
            store.narrow(selection, keep)
        } else selection
        session.checkActive(currentCoroutineContext())
        check(provider)
        val approved = store.approve(permitted, offer.query, provider.id, offer.recipient.generation)
        grant = approved
        // Persist protected provenance before any bytes of the tool result can leave the phone.
        bind(approved)
        session.checkActive(currentCoroutineContext())
        check(provider)
        return store.withGrant(approved, offer.query, provider.id, currentConsent()) { it.texts }
    }

    fun revoke() {
        revoked.set(true)
        grant?.revoke()
    }

    private fun invalid(): Nothing = throw CloudFailure("tool_invalid", "Invalid memory search request.")
    private companion object {
        val callId = Regex("""[a-zA-Z0-9._:-]{1,256}""")
    }
}

internal fun CloudRequest.plainMemoryTurn(): CloudTurn? {
    val context = decisionContext ?: return null
    val turn = context.originalUserTurn
    return turn.takeIf {
        it.role == "user" && turns.lastOrNull() == it && it.images.isEmpty() &&
            chatDecision && !follow && context.reviewedMemory == null && context.inputProvenance == MessageProvenance.CLEAN &&
            spokenContext == null && !voiceScreen && shownScreen == null && screenContext == null && screenImages.isEmpty() &&
            selectedText.isEmpty() && !agentPlan && !scheduledAgent && generationStage == null
    }
}
