package com.alpha.assistant.memory

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.semantic.SemanticIndex
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SemanticUnavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.UUID

/** Authoritative private store. Only the native host can choose a space or issue a review grant. */
class MemoryStore(context: Context, internal val name: String = "alpha-memory.db") : Closeable {
    init { require(name.isNotBlank() && '/' !in name && name != "." && name != "..") }

    internal val app = context.applicationContext
    private val helper = MemoryVault(app, name)
    private val lifecycleLock = Any()
    @Volatile private var closeRequested = false
    internal val closed get() = closeRequested
    private val issuer = Any()
    @Volatile internal var actionSession: String? = UUID.randomUUID().toString()
        private set

    /** Do not revive a prepared phone action when the user returns to the personal profile. */
    internal fun allowPersonalActions(enabled: Boolean) {
        if (enabled == (actionSession != null)) return
        actionSession = if (enabled) UUID.randomUUID().toString() else null
        revokeApprovals()
    }
    /** The connected account. Background work compares it with each agreement. */
    internal var connectedAccount: () -> MemoryRecipient? = {
        SecureKeyStore(app).run { provider()?.let { provider -> consentIdentity()?.let { MemoryRecipient(provider, it) } } }
    }
    /** The library of the mini-apps. A result of the kind APP is there, under the ID of the result. */
    internal var openTools: () -> ToolStore = { ToolStore(app) }
    private val approvalEpoch = java.util.concurrent.atomic.AtomicLong()
    internal fun revokeApprovals() { approvalEpoch.incrementAndGet() }
    internal val approvalGeneration get() = approvalEpoch.get()

    /** The optional search capability belongs to a single, already submitted typed question. */
    internal fun cloudOffer(query: String, account: MemoryRecipient, generation: Long): CloudOffer? {
        if (actionSession == null || query.isBlank() || generation != approvalEpoch.get() ||
            !app.getDatabasePath(name).exists()) return null
        val book = cloudRules()
        if (book.selectedAreas(account, tool = true).isEmpty()) return null
        return CloudOffer(query, account, generation, book.version)
    }

    internal fun validateOffer(offer: CloudOffer) {
        if (closeRequested || actionSession == null || offer.generation != approvalEpoch.get() ||
            read { cloudVersion() } != offer.version) throw MemoryRequestInvalidatedException()
    }

    /** Upgrade existing records without waiting for a visit to Memory. Retry old index cleanup on each launch. */
    internal suspend fun prepareExisting() = withContext(Dispatchers.IO) {
        if (!app.getDatabasePath(name).exists()) return@withContext
        try {
            SemanticIndex.get(app, "memory:$name").update({ emptyList() }) { _, _ -> false }
        } catch (_: SemanticUnavailable) {
            Log.w("AlphySemantic", "Could not remove the old memory search index.")
        }
        read { Unit }
    }

    /** Reject new operations immediately. Call close to release the database. */
    fun beginClose() { closeRequested = true }

    /** Finish the current operation and close this store permanently. */
    override fun close() {
        beginClose()
        synchronized(lifecycleLock) {
            helper.close()
            com.alpha.assistant.semantic.SessionVectors.forget(app.getDatabasePath(name).absolutePath)
        }
    }

    /**
     * The one order of locks: the plan of [MemoryJobs], the plan of [AgentJobs], the switch of the goals, and then the store. Each plan reads the
     * store, so a plan that starts inside a store call can wait for a thread that waits for the store.
     */
    internal fun <T> beforeStore(lock: Any, action: () -> T): T {
        check(Thread.holdsLock(lock) || !Thread.holdsLock(lifecycleLock)) { "A plan or the switch starts inside a store call." }
        return synchronized(lock, action)
    }

    private fun checkOpen() { check(!closeRequested) { "The memory store is closed." } }

    internal fun <T> read(action: VaultSession.() -> T): T {
        checkOpen()
        return synchronized(lifecycleLock) {
            checkOpen()
            helper.session().action()
        }
    }

    internal fun <T> transaction(action: VaultSession.() -> T): T = read {
        db.beginTransaction()
        try {
            val result = action()
            db.setTransactionSuccessful()
            result
        } finally { db.endTransaction() }
    }

    /** The caller must verify that the user issued an explicit save command. */
    fun saveExplicitFact(
        text: String,
        kind: MemoryKind = MemoryKind.PERSONAL,
        attachment: MemoryAttachment? = null,
        details: MemoryDetails = MemoryDetails.explicit(kind, attachment),
    ): MemoryFact = transaction {
        val fact = MemoryFact(UUID.randomUUID().toString(), text, MemorySource.EXPLICIT_SAVE_COMMAND,
            1, System.currentTimeMillis(), kind, attachment, details)
        if (details.space == SELF && attachment == null && details.origin in setOf(Origin.MESSAGE,Origin.STATEMENT))
            suppressSuggestion(text)
        write(fact, true)
    }

    internal fun spaces() = read { spaces() }
    internal fun createSpace(kind: SpaceKind, label: String) = transaction {
        MemorySpace(UUID.randomUUID().toString(), kind, label.trim()).also { addSpace(it) }
    }

    internal fun current(fact: MemoryFact): MemoryFact = read {
        requireRevision(fact.id, fact.revision).also { check(it.details.space == fact.details.space) }
    }

    internal data class SourceRevision(val revision: Long, val validUntil: Long?)

    /** Inspect only references held by encrypted replies. Expired records remain in the private library. */
    internal fun replySources(ids: Set<String>): Map<String, SourceRevision> {
        if (ids.isEmpty() || !app.getDatabasePath(name).exists()) return emptyMap()
        return read {
            val now = System.currentTimeMillis()
            buildMap {
                for (id in ids) {
                    val fact = read(id) ?: continue
                    if (fact.details.validAt(now)) put(id, SourceRevision(fact.revision, fact.details.validUntil))
                }
            }
        }
    }

    private val personalReview = MemoryAccess(areas = setOf(MemoryArea.ME), purpose = LocalPurpose.REVIEW)

    internal fun actionRevisions(): Map<String, Long> =
        if (!app.getDatabasePath(name).exists()) emptyMap()
        else records(personalReview).associate { it.id to it.revision }
    fun list(): List<MemoryFact> = records(MemoryAccess())
    internal fun records(access: MemoryAccess): List<MemoryFact> = read { records(access) }

    fun edit(
        id: String,
        expectedRevision: Long,
        text: String,
        kind: MemoryKind? = null,
        details: MemoryDetails? = null,
    ): MemoryFact = transaction {
        val current = requireRevision(id, expectedRevision)
        val data = details ?: if (kind != null && kind != current.kind) {
            MemoryDetails.explicit(kind, current.attachment).copy(disclosure = Disclosure.LOCAL_ONLY,
                origin = current.details.origin, space = current.details.space)
        } else current.details
        require(data.space == current.details.space && data.sourceId == current.details.sourceId)
        require(data.origin == current.details.origin && data.processing == current.details.processing)
        // Moving a sensitive record must not turn it into a new shareable statement.
        val protected = if (current.details.privateHistory || current.details.restrictedOrigin && data.area != current.details.area) {
            data.copy(privateHistory = true, disclosure = Disclosure.LOCAL_ONLY)
        } else data
        val next = if (details != null && protected != current.details) protected.copy(editedAt = System.currentTimeMillis()) else protected
        if (current.details.space == SELF && text != current.text && current.details.origin in setOf(Origin.MESSAGE, Origin.STATEMENT))
            suppressSuggestion(current.text)
        write(current.copy(text = text, kind = kind ?: details?.kind ?: current.kind, details = next,
            revision = Math.incrementExact(current.revision)), false).also {
            if (current.details.area != it.details.area) keepOnDevice(it)
        }
    }

    fun delete(id: String, expectedRevision: Long): Unit = transaction {
        rememberDeletion(requireRevision(id, expectedRevision))
    }

    /** Recheck a reviewed local action in the same transaction as the final read or mutation. */
    private fun <T> phoneAction(session: String?, block: VaultSession.() -> T): T = transaction {
        check(session != null && actionSession == session)
        val result = block()
        check(actionSession == session)
        result
    }

    internal fun readForAction(session: String?, references: List<Pair<String, Long>>): List<String> = phoneAction(session) {
        require(references.size <= 50)
        references.map { (id, revision) ->
            val record = requireRevision(id, revision)
            check(personalReview.permits(record))
            record.text
        }
    }

    internal fun writeForAction(session: String?, text: String, target: Pair<String, Long>?): MemoryFact = phoneAction(session) {
        if (target == null) saveExplicitFact(text, details = MemoryDetails(MemoryArea.ME, origin = Origin.MESSAGE, confirmed = true))
        else {
            val current = requireRevision(target.first, target.second)
            check(personalReview.permits(current))
            edit(current.id, current.revision, text, details = current.details.copy(disclosure = Disclosure.LOCAL_ONLY))
        }
    }

    /** Phone actions have no general vault search. Restrict candidates before local inference. */
    internal suspend fun search(query: String, cutoff: Float, limit: Int): List<MemoryFact> = withContext(Dispatchers.IO) {
        require(limit in 1..50)
        val session = actionSession ?: return@withContext emptyList()
        val rows = records(personalReview).matchingIdentifiers(query)
        val wordMatches = lexicalPassages(query, rows, limit).map { it.record }
        val candidates = (wordMatches + rows).distinctBy { it.id }
        val ranked = try {
            rankPrivate(query.take(220), candidates, 32).filter { it.score >= cutoff }.map { it.item }
        } catch (_: SemanticUnavailable) { wordMatches }
        read {
            check(session == actionSession)
            ranked.take(limit).mapNotNull { hit ->
                read(hit.id)?.takeIf { it.revision == hit.revision && personalReview.permits(it) }
            }
        }
    }

    /** A selection can preview local text. It cannot authorize transport. */
    internal suspend fun selectForRequest(query: String, purpose: MemoryPurpose): MemoryRequestSelection {
        val family = purpose.requestFamily()
        val epoch = approvalEpoch.get()
        check(actionSession != null)
        val access = personalReview
        val matches = if (query.none(Char::isLetterOrDigit)) emptyList() else withContext(Dispatchers.IO) {
            val candidates = transaction {
                val rules = cloudRules()
                records(access).filter { rules.rule(it).mode != CloudMode.DEVICE }
            }
            matchForReview(query, candidates)
        }
        if (epoch != approvalEpoch.get()) throw MemoryRequestInvalidatedException()
        return SelectedFacts(issuer, epoch, family, query.trim(), matches.associate { it.id to it.revision },
            matches.mapNotNull { fact -> fact.details.validUntil?.let { fact.id to it } }.toMap())
    }

    private suspend fun matchForReview(query: String, allowed: List<MemoryFact>): List<MemoryFact> {
        if (query.none(Char::isLetterOrDigit) || allowed.isEmpty()) return emptyList()
        val candidates = allowed.matchingIdentifiers(query)
        val exact = candidates.filter { it.text.contains(query.trim(), true) }
        val lexical = lexicalPassages(query, candidates, 32).map { it.record }
        val hits = if (exact.size >= 5) emptyList() else try {
            val window = (lexical + candidates).distinctBy { it.id }
            rankPrivate(query.take(220), window).filter { it.score >= 0.82f }.map { it.item }
        } catch (_: SemanticUnavailable) { emptyList() }
        return (exact + hits.ifEmpty { lexical }).distinctBy { it.text.trim().lowercase() }.take(5)
    }

    /** Filter by local policy before ranking. A tool request cannot name a record, scope or provider. */
    internal suspend fun selectCloudRecords(
        query: String, recipient: MemoryRecipient, tool: Boolean, anchor: String = query, offer: CloudOffer? = null,
    ): MemoryRequestSelection = withContext(Dispatchers.IO) {
        if (offer != null) {
            if (query != offer.query || recipient != offer.recipient || !tool) throw MemoryRequestInvalidatedException()
            validateOffer(offer)
        }
        val epoch = approvalEpoch.get()
        if (actionSession == null) throw MemoryRequestInvalidatedException()
        val (book, candidates) = transaction {
            val rules = cloudRules()
            if (offer != null && offer.version != rules.version) throw MemoryRequestInvalidatedException()
            val access = MemoryAccess(areas = rules.selectedAreas(recipient, tool), purpose = LocalPurpose.CLOUD)
            rules to records(access).filter { rules.permitted(it, recipient, tool) }
        }
        val matches = if (tool) cloudMatches(query, anchor, candidates)
            else matchForReview(query, candidates)
        if (actionSession == null || epoch != approvalEpoch.get()) throw MemoryRequestInvalidatedException()
        SelectedFacts(issuer, epoch, RequestFamily.CHAT, query.trim(), matches.associate { it.id to it.revision },
            matches.mapNotNull { fact -> fact.details.validUntil?.let { fact.id to it } }.toMap(),
            CloudSelection(recipient, book.version, anchor.takeIf { tool }),
            needsReview = !tool || matches.any { book.mode(it, recipient) == CloudMode.ASK })
    }

    /** The user can exclude candidates. The UI cannot add to a selection or change its revisions. */
    internal fun narrow(value: MemoryRequestSelection, keep: Set<String>): MemoryRequestSelection {
        val selected = selection(value, MemoryPurpose.CHAT_ANSWER)
        require(keep.isNotEmpty() && selected.revisions.keys.containsAll(keep))
        return SelectedFacts(issuer, selected.epoch, selected.family, selected.query, selected.revisions.filterKeys { it in keep },
            selected.deadlines.filterKeys { it in keep }, selected.cloud, selected.needsReview, selected.homeOnly)
    }

    /** The external model starts from the single record on screen. It has no search capability. */
    internal fun reviewOne(fact: MemoryFact, query: String): MemoryRequestSelection {
        val epoch = approvalEpoch.get()
        check(actionSession != null)
        require(fact.reviewable && query.isNotBlank() && query.length <= 2_000)
        return SelectedFacts(issuer, epoch, RequestFamily.CHAT, query.trim(), mapOf(fact.id to fact.revision),
            fact.details.validUntil?.let { mapOf(fact.id to it) }.orEmpty(), homeOnly = true)
    }

    private fun selection(value: MemoryRequestSelection, purpose: MemoryPurpose): SelectedFacts {
        val selected = value as SelectedFacts
        require(selected.issuer === issuer && selected.family == purpose.requestFamily()) {
            "The memory selection belongs to another request."
        }
        if (selected.epoch != approvalEpoch.get() || actionSession == null || closeRequested)
            throw MemoryRequestInvalidatedException()
        return selected
    }

    /** Validate every revision, including its access policy, in one transaction before serialization. */
    internal fun <T> withRequestFacts(
        selection: MemoryRequestSelection,
        purpose: MemoryPurpose,
        inheritedProvenance: MemoryProvenance,
        serialize: (MemoryRequestFacts) -> T,
    ): T {
        val selected = selection(selection, purpose)
        if (selected.revisions.isEmpty()) return serialize(MemoryRequestFacts(emptyList(), inheritedProvenance))
        return transaction {
            val cloud = selected.cloud
            val book = cloudRules()
            if (cloud != null && book.version != cloud.version) throw MemoryRequestInvalidatedException()
            val texts = selected.revisions.map { (id, revision) ->
                val fact = read(id)
                if (fact == null || fact.revision != revision) throw MemoryRequestInvalidatedException()
                if (cloud == null) {
                    if (!fact.reviewable || !selected.homeOnly && book.rule(fact).mode == CloudMode.DEVICE)
                        throw MemoryRequestInvalidatedException()
                    fact.text
                } else {
                    if (!book.permitted(fact, cloud.recipient, cloud.tool) ||
                        !selected.needsReview && !book.mode(fact, cloud.recipient).automatic)
                        throw MemoryRequestInvalidatedException()
                    // A legacy manual review was for the whole note. Keep the original budget check.
                    if (!cloud.tool && fact.manualChatReview && id !in book.records && fact.details.area !in book.areas)
                        fact.text else fact.cloudText(selected.query, cloud.anchor)
                }
            }
            if (selected.epoch != approvalEpoch.get()) throw MemoryRequestInvalidatedException()
            serialize(MemoryRequestFacts(texts, MemoryProvenance.MEMORY_DERIVED))
        }
    }

    internal fun approve(
        selection: MemoryRequestSelection, query: String, provider: String, credential: String,
        now: Long = SystemClock.elapsedRealtime(),
    ): MemoryGrant {
        val selected = selection(selection, MemoryPurpose.CHAT_ANSWER)
        require(selected.query == query.trim() && selected.revisions.isNotEmpty())
        require(provider.isNotBlank() && credential.isNotBlank())
        if (selected.homeOnly && !provider.startsWith("home:")) throw MemoryRequestInvalidatedException()
        selected.cloud?.let {
            if (provider != it.recipient.provider.id || credential != it.recipient.generation)
                throw MemoryRequestInvalidatedException()
        }
        return MemoryGrant(selected, query.trim(), provider, credential, now) {
            !closeRequested && selected.epoch == approvalEpoch.get()
        }
    }

    internal fun <T> withGrant(
        grant: MemoryGrant, query: String, provider: String, identity: String?,
        now: Long = SystemClock.elapsedRealtime(), serialize: (MemoryRequestFacts) -> T,
    ): T {
        grant.claim(query, provider, identity, now)
        return withRequestFacts(grant.selection, MemoryPurpose.CHAT_ANSWER, MemoryProvenance.CLEAN, serialize)
    }

    private enum class RequestFamily { CHAT, AGENT_PLAN }
    private class CloudSelection(val recipient: MemoryRecipient, val version: String, val anchor: String?) {
        val tool get() = anchor != null
    }
    private class SelectedFacts(
        val issuer: Any, val epoch: Long, val family: RequestFamily, val query: String, override val revisions: Map<String, Long>,
        override val deadlines: Map<String, Long>,
        val cloud: CloudSelection? = null, override val needsReview: Boolean = true, val homeOnly: Boolean = false,
    ) : MemoryRequestSelection {
        override val recordIds get() = revisions.keys.toList()
    }

    private fun MemoryPurpose.requestFamily(): RequestFamily = when (this) {
        MemoryPurpose.CHAT_DECISION, MemoryPurpose.CHAT_ANSWER -> RequestFamily.CHAT
        MemoryPurpose.AGENT_PLAN -> RequestFamily.AGENT_PLAN
        MemoryPurpose.MINI_APP_GENERATION, MemoryPurpose.LESSON, MemoryPurpose.AUTOMATION ->
            throw IllegalArgumentException("This request purpose cannot use memory.")
    }
}
