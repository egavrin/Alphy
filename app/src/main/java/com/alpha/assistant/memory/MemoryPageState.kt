package com.alpha.assistant.memory

import androidx.core.content.edit
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import com.alpha.assistant.ui.ComposerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.alpha.assistant.memory.connectors.ConnectorSnapshot
import com.alpha.assistant.memory.connectors.ConnectorSource

internal enum class MemoryPanel { LIBRARY, UPCOMING, CONNECTORS, VIEWS, BACKUP, DEVICES, SETTINGS, ACCESS, RUNS, OWN_RULES, REMEMBER, DEVELOPER }
internal enum class MemoryCapture { AUDIO, CAMERA }

/** The shell retains this state and owns the store and the main-thread scope. */
internal class MemoryPageState(
    internal val store: MemoryStore,
    private val scope: CoroutineScope,
    private val closeComposer: (ComposerState) -> Unit = ComposerState::deactivate,
    private val retireReplies: suspend (String) -> Boolean = { true },
    private val cancelReviews: () -> Unit = {},
    private val currentRecipient: () -> MemoryRecipient? = { null },
    /** Saves the choice "Chat without Memory" of the owner in the open chat. */
    private val saveTemporary: (Boolean) -> Unit = {},
    /** The saved choice of the open chat, or null when no chat is open. */
    private val chatTemporary: () -> Boolean? = { null },
) {
    var cloudRules by mutableStateOf(CloudRules(""))
        private set
    val recipient get() = currentRecipient()
    val suggestions = SuggestionState(this,scope)

    init {
        scope.launch {
            try {
                store.prepareExisting()
                if (store.app.getDatabasePath(store.name).exists()) {
                    val existing = withContext(Dispatchers.IO) { store.cloudRules() }
                    if (cloudRules.version.isEmpty() && space.id == SELF) cloudRules = existing
                    withContext(Dispatchers.IO) { MemoryJobs.reschedule(store) }
                }
            } catch (_: RuntimeException) {
                // A failed migration keeps the original database. The regular page read offers a retry.
            }
        }
    }

    /** One tap of the owner for [areas]. The store refuses it when the page shows old rules. */
    fun changeAccess(areas: Set<MemoryArea>, mode: CloudMode, includeSaved: Boolean = false) {
        if (space.id != SELF || temporary || busy || areas.isEmpty()) return
        val version = cloudRules.version
        val account = recipient
        updateCloudRules {
            if (mode == CloudMode.PROACTIVE) store.agree(areas, requireNotNull(account), includeSaved, System.currentTimeMillis(), version)
            else store.changeAreas(version, areas, CloudRule(mode, account.takeIf { mode.automatic }), account)
        }
    }

    /** The one rule that the owner gives to a record: private, or the rule of its area. */
    fun keepFromAi(fact: MemoryFact, private: Boolean) {
        if (space.id != SELF || temporary || busy) return
        val version = cloudRules.version
        val account = recipient
        updateCloudRules { store.changeCloudRule(version, fact.details.area, fact, CloudRule.device.takeIf { private }, account) }
    }

    /** Works in a pause and with no key. */
    fun closeAccess() {
        if (space.id != SELF || busy) return
        val version = cloudRules.version
        updateCloudRules { store.disableCloudRules(version) }
    }

    private fun updateCloudRules(save: () -> CloudRules) {
        // Stop an older request at once, even if a different writer has already changed the policy.
        store.revokeApprovals()
        cancelReviews()
        run {
            val result = storage(save)
            if (result.isSuccess) {
                cloudRules = result.getOrThrow()
                // Each change can start or stop the background work.
                storage { AgentJobs.plan(store); MemoryJobs.reschedule(store) }
            } else { notice = R.string.res_review_changed; readFacts() }
        }
    }

    private var selection by mutableStateOf<String?>(null)
    var selectedPage by mutableStateOf<Int?>(null)
        private set
    var selectedId: String?
        get() = selection
        set(value) {
            if (value != selection) { notice = null; selectedPage = null }
            selection = value
        }
    var query by mutableStateOf("")
    var area by mutableStateOf<MemoryArea?>(null)
        private set
    var space by mutableStateOf(MemorySpace.owner)
        private set
    var spaces by mutableStateOf(listOf(MemorySpace.owner))
        private set
    var panel by mutableStateOf(MemoryPanel.LIBRARY)
        private set
    /** The pages below [panel]. Back opens the last of them. */
    private var trail = emptyList<MemoryPanel>()
    var captureMode by mutableStateOf<MemoryCapture?>(null)
    var captureMenu by mutableStateOf(false)
    private var savedViews by mutableStateOf<List<SavedMemoryView>>(emptyList())
    val views get() = savedViews.filter { area == null || it.binding.area == area }
    var openedView by mutableStateOf<CurrentMemoryView?>(null)
        private set
    private var viewId: String? = null
    private val processing = mutableMapOf<String, Job>()
    private var readGeneration = 0L
    private var restoreSpace: String? = null
    private val settings = store.preferences
    var grouping by mutableStateOf(settings.getBoolean("grouping", false))
        private set
    var reminders by mutableStateOf(settings.getBoolean("reminders", false))
        private set
    var followUpsEnabled by mutableStateOf(store.followUpsEnabled(SELF))
        private set
    var followUpVersion by mutableStateOf(0)
        private set
    var screenShield by mutableStateOf(settings.getBoolean("screen-shield", false))
        private set
    fun changeShield(enabled: Boolean) {
        screenShield = enabled
        settings.edit { putBoolean("screen-shield", enabled) }
    }

    var temporary by mutableStateOf(false)
        private set
    var homeModel by mutableStateOf<HomeModel?>(null)
        private set

    fun configureHome(endpoint: HomeEndpoint?) {
        homeModel?.close()
        homeModel = if (endpoint != null && !temporary && space.id == SELF && endpoint.permitted(store.app))
            HomeModel(store, endpoint) else null
    }

    var forgotten by mutableStateOf(false)
        private set
    private var retrySource: (() -> Unit)? = null
    val currentAccess get() = MemoryAccess(space.id, area?.let(::setOf) ?: space.areas)
    private val browseAccess get() = MemoryAccess(space.id, space.areas)
    val canGoBack get() = selectedId != null || query.isNotEmpty() || area != null || panel != MemoryPanel.LIBRARY || openedView != null

    fun navigation() = listOf(space.id, area?.name.orEmpty(), selectedId.orEmpty(), (trail + panel).joinToString("/") { it.name }, viewId.orEmpty(), temporary.toString())

    fun restoreNavigation(saved: List<String>) {
        if (saved.size !in 5..6 || facts != null) return
        restoreSpace = saved[0]
        temporary = chatTemporary() ?: (saved.getOrNull(5) == "true")
        if (saved[0] != SELF || temporary) store.allowPersonalActions(false)
        area = MemoryArea.entries.firstOrNull { it.name == saved[1] }
        selectedId = saved[2].ifBlank { null }
        val pages = saved[3].split('/').map { name -> MemoryPanel.entries.firstOrNull { it.name == name } ?: MemoryPanel.LIBRARY }
        trail = pages.dropLast(1)
        panel = pages.last()
        viewId = saved[4].ifBlank { null }
    }

    fun showArea(target: MemoryArea?) {
        if (busy) return
        if (space.kind != SpaceKind.PERSONAL && target !in space.areas) {
            selectSpace(MemorySpace.owner, target)
            return
        }
        area = target
        showPanel(MemoryPanel.LIBRARY)
    }

    fun browseArea(target: MemoryArea) {
        if (space.id != SELF) selectSpace(MemorySpace.owner, target) else showArea(target)
    }

    /** Another screen of Alphy opens a page of the Memory of the owner. */
    fun openPage(target: MemoryPanel) {
        if (space.id != SELF) selectSpace(MemorySpace.owner)
        showPanel(MemoryPanel.LIBRARY)
        showPanel(target)
    }

    fun showPanel(target: MemoryPanel) = show(target, if (target == MemoryPanel.LIBRARY) emptyList() else (trail + panel) - target)

    private fun show(target: MemoryPanel, below: List<MemoryPanel>) {
        suggestions.close()
        peerReview = null
        restoreResult = null
        endQuestion()
        trail = below
        panel = target
        query = ""
        selectedId = null
        notice = null
        viewId = null
        openedView = null
    }

    fun back() {
        when {
            selectedId != null -> selectedId = null
            query.isNotEmpty() -> query = ""
            viewId != null -> { viewId = null; openedView = null }
            panel != MemoryPanel.LIBRARY -> show(trail.lastOrNull() ?: MemoryPanel.LIBRARY, trail.dropLast(1))
            // Back also works while the page loads.
            space.kind == SpaceKind.PERSONAL -> { area = null; showPanel(MemoryPanel.LIBRARY) }
            else -> showArea(null)
        }
    }

    fun selectSpace(target: MemorySpace, destination: MemoryArea? = target.areas.singleOrNull()) {
        if (!canOpenEditor) return
        require(destination == null || destination in target.areas)
        suggestions.invalidate()
        store.allowPersonalActions(target.id == SELF && !temporary)
        configureHome(null)
        store.revokeApprovals()
        cancelReviews()
        showPanel(MemoryPanel.LIBRARY)
        facts = null
        savedViews = emptyList()
        area = destination
        space = target
        refresh()
    }

    fun createSpace(kind: SpaceKind, label: String) = run {
        val result = storage { store.createSpace(kind, label) }.getOrNull()
        if (result == null) { notice = R.string.memory_save_failed; return@run }
        suggestions.invalidate()
        store.allowPersonalActions(false)
        configureHome(null)
        store.revokeApprovals()
        cancelReviews()
        showPanel(MemoryPanel.LIBRARY)
        facts = null
        space = result
        area = result.areas.single()
        readFacts()
    }

    fun openOwnerRecord(id: String) {
        if (space.id != SELF) selectSpace(MemorySpace.owner)
        area = null
        showPanel(MemoryPanel.LIBRARY)
        selectedId = id
    }

    fun changeGrouping(enabled: Boolean) {
        grouping = enabled
        settings.edit { putBoolean("grouping", enabled) }
    }

    fun changeFollowUps(enabled: Boolean) = run {
        val current = space.id
        val result = storage { store.enableFollowUps(current, enabled) }
        if (result.isFailure) notice = R.string.memory_save_failed
        else if (current == space.id) followUpsEnabled = enabled
    }

    fun hideFollowUp(prompt: MemoryFollowUp, once: Boolean) = run {
        val access = currentAccess
        if (!temporary && storage { store.hideFollowUp(access, prompt, once) }.isFailure)
            notice = R.string.res_local_changed
        followUpVersion++
    }

    fun changeReminders(enabled: Boolean) {
        reminders = enabled
        settings.edit { putBoolean("reminders", enabled) }
        schedule()
    }

    fun changeTemporary(enabled: Boolean) {
        showChat(enabled)
        saveTemporary(enabled)
    }

    /** Another chat is open. [enabled] is its own choice. */
    internal fun showChat(enabled: Boolean) {
        if (enabled == temporary) return
        temporary = enabled
        store.allowPersonalActions(!enabled && space.id == SELF && restoreSpace == null)
        if (enabled) {
            suggestions.invalidate()
            configureHome(null)
            store.revokeApprovals()
            cancelReviews()
            endQuestion()
        }
    }

    fun checkTime(now: Long = System.currentTimeMillis()) {
        question?.checkTime()
        val open = openedView ?: return
        val start = open.view.binding.days?.let { now - it * MemoryAgenda.DAY }
        val active = open.records.filter { it.details.validAt(now) && (start == null || it.eventTime in start..now) }
        if (active.size != open.records.size) {
            openedView = open.copy(records = active)
            if (active.none { it.id == selectedId }) selectedId = null
        }
    }

    fun showView(id: String) {
        if (busy || views.none { it.id == id }) return
        panel = MemoryPanel.VIEWS
        viewId = id
        query = ""
        selectedId = null
        openedView = null
        refresh()
    }

    fun saveView(binding: ViewBinding) = run {
        val access = currentAccess
        val saved = storage { store.saveView(binding.json(), access) }.getOrNull()
        if (saved == null) notice = R.string.vault_unavailable
        else { panel = MemoryPanel.VIEWS; viewId = saved.id }
        readFacts()
    }

    fun removeView(view: SavedMemoryView) = run {
        val access = currentAccess
        if (storage { store.removeView(view.id, access) }.isFailure) notice = R.string.vault_unavailable
        viewId = null
        openedView = null
        readFacts()
    }

    var question by mutableStateOf<MemoryQuestion?>(null)
        private set
    var importing by mutableStateOf(false)
        private set
    private var importJob: Job? = null
    var exportTarget by mutableStateOf<MemoryFact?>(null)
    var exportWarning by mutableStateOf(false)

    fun startQuestion(fact: MemoryFact?) {
        endQuestion()
        if (temporary) return
        val access = if (fact == null) {
            // A question from an open area reads that area. A question from the home page reads all of them.
            MemoryAccess(space.id, area?.takeUnless { it == MemoryArea.INBOX }?.let(::setOf) ?: (space.areas - MemoryArea.INBOX))
        } else MemoryAccess(fact.details.space, setOf(fact.details.area))
        if (fact != null && fact.details.space != space.id) return
        question = MemoryQuestion(fact, store, scope, access)
    }

    fun openQuestionResult(fact: MemoryFact) {
        val current = question ?: return
        if (current.passages.none { it.record == fact } || fact.details.space != space.id) return
        if (area != null && area != fact.details.area) showArea(fact.details.area)
        selectedId = fact.id
        selectedPage = current.passages.find { it.record == fact }?.page
    }

    fun endQuestion() {
        question?.let {
            it.cancel()
            closeComposer(it.composer)
        }
        question = null
    }

    fun updateDraft(next: MemoryDraft) {
        if (!busy) {
            draft = next
            saveFailed = false
        }
    }

    fun importDocument(uri: Uri) {
        if (!canOpenEditor) return
        busy = true
        importing = true
        notice = null
        importJob = scope.launch {
            try {
                val selected = selectDocument(store.app, uri)
                val file = extractDocument(store.app, selected)
                draft = MemoryDraft(text = file.summary, sourceBytes = selected.bytes,
                    seed = MemoryDetails(area ?: MemoryArea.INBOX, RecordType.DOCUMENT, space.id, origin = Origin.DOCUMENT),
                    file = MemoryAttachment(uri.toString(), file.name, file.mime, file.text, false, file.pages))
            } catch (error: MemoryDocumentException) {
                notice = error.messageId
            } finally {
                importing = false
                busy = false
                importJob = null
            }
        }
    }

    fun cancelImport() { importJob?.cancel() }


    fun saveDocument(uri: Uri) {
        if (!canOpenEditor) return
        val access = currentAccess
        importing = true
        busy = true
        notice = null
        importJob = scope.launch {
            try {
                persistSource(selectDocument(store.app, uri), access, false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: MemoryDocumentException) {
                notice = error.messageId
            } catch (_: Exception) {
                notice = R.string.memory_save_failed
            } finally {
                importing = false
                busy = false
                importJob = null
            }
        }
    }

    fun acceptCapture(mime: String, data: ByteArray) {
        captureMode = null
        val access = currentAccess
        val filename = if (mime == "audio/wav") R.string.vault_audio else R.string.vault_photo
        val file = SelectedDocument(store.app.getString(filename), mime, data)
        run { persistSource(file, access, false) }
    }

    fun reAddSource() {
        val retry = retrySource
        cancelReAdd()
        retry?.invoke()
    }

    fun cancelReAdd() {
        retrySource = null
        forgotten = false
    }

    private suspend fun persistSource(file: SelectedDocument, access: MemoryAccess, reAdd: Boolean) {
        val result = storage { store.capture(file.name, file.mime, file.bytes, access, reAdd) }
        val record = result.getOrNull()
        if (record == null) {
            if (result.exceptionOrNull() is ForgottenSource) {
                forgotten = true
                retrySource = { run { persistSource(file, access, true) } }
            } else notice = R.string.memory_save_failed
            return
        }
        if (record.details.processing == Processing.PENDING) {
            storage { MemoryJobs.recoverPending(store) }
        }
        if (space.id == access.space) {
            selectedId = record.id
            query = ""
            notice = R.string.res_import_success
            readFacts()
        }
    }

    private fun process(fact: MemoryFact) {
        if (processing.containsKey(fact.id)) return
        processing[fact.id] = scope.launch {
            try {
                MemoryJobs.process(store, fact)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: MemoryStoreException) {
                // A competing edit, retry or worker already won the revision.
            } catch (_: Exception) {
                storage { store.setProcessing(fact, Processing.UNAVAILABLE) }
            } finally {
                if (processing[fact.id] === coroutineContext[Job]) processing.remove(fact.id)
            }
            if (space.id == fact.details.space) readFacts()
        }
    }

    fun processing(fact: MemoryFact, retry: Boolean) = run {
        val next = if (retry) Processing.PENDING else Processing.STOPPED
        val result = storage { store.setProcessing(fact, next) }
        if (result.isSuccess && !retry) processing.remove(fact.id)?.cancel()
        if (result.isSuccess && retry) storage { MemoryJobs.recoverPending(store) }
        if (result.isFailure) notice = R.string.res_local_changed
        readFacts()
    }

    fun saveSnapshot(snapshot: ConnectorSnapshot) {
        if (space.id != SELF) return
        val expected = facts?.singleOrNull { it.connectorSource() == snapshot.source }
        run {
            val result = storage { store.acceptSnapshot(snapshot, expected) }
            if (result.isFailure) notice = R.string.memory_save_failed
            else {
                val row = result.getOrThrow()
                if (expected != null && expected.revision != row.revision) retireReplies(row.id)
                notice = R.string.res_import_success
            }
            readFacts()
            schedule()
        }
    }

    fun removeSnapshot(source: ConnectorSource) {
        if (space.id != SELF || busy) return
        val target = facts?.singleOrNull { it.connectorSource() == source } ?: return
        // The connector has already displayed its missing-source confirmation.
        deleteTarget = target
        confirmDelete()
    }

    fun feedback(fact: MemoryFact, action: AgendaResponse) = revise(fact) { store.respond(fact, action) }

    fun toggleStep(fact: MemoryFact, index: Int) = revise(fact) {
        val steps = fact.details.steps.toMutableList()
        steps[index] = steps[index].copy(done = !steps[index].done)
        store.edit(fact.id, fact.revision, fact.text, details = fact.details.copy(steps = steps))
    }

    private fun revise(fact: MemoryFact, edit: () -> MemoryFact) = run {
        if (space.id != fact.details.space) return@run
        val result = storage(edit)
        notice = when {
            result.isFailure -> R.string.res_local_changed
            !retireReplies(fact.id) -> R.string.res_cleanup_failed
            else -> null
        }
        endQuestion()
        readFacts()
        schedule()
    }

    var peerReview by mutableStateOf<PeerPreview?>(null)
        private set
    var peerVersion by mutableStateOf(0)
        private set

    fun clearPeerReview() { peerReview = null }

    fun deviceOperation(message: Int? = null, failure: Int = R.string.vault_peer_error,
        task: MemoryStore.() -> PeerPreview?) = run {
        val requested = space.id
        notice = null
        val status = storage { store.task() }
        if (space.id == requested && panel == MemoryPanel.DEVICES) {
            notice = if (status.isSuccess) message else failure
            peerReview = status.getOrNull()
            peerVersion++
        }
    }

    fun applyPeerReview(review: PeerPreview, acceptIncoming: Set<String>) = run {
        if (review !== peerReview) return@run
        peerReview = null
        val result = storage { store.applyChanges(review, acceptIncoming) }
        val changed = result.getOrNull()
        if (changed == null) { notice = R.string.vault_peer_error; return@run }
        configureHome(null)
        store.revokeApprovals()
        cancelReviews()
        endQuestion()
        var clean = true
        for (fact in changed) {
            processing.remove(fact.id)?.cancel()
            if (!retireReplies(fact.id)) clean = false
        }
        for (fact in review.removed) {
            val file = fact.attachment ?: continue
            if (file.retainedAccess) storage { releaseUnused(file.uri) }
        }
        notice = if (clean) R.string.vault_peer_applied else R.string.res_cleanup_failed
        peerVersion++
        readFacts()
        schedule()
    }

    var restoreResult by mutableStateOf<RestoreResult?>(null)
        private set

    fun archive(uri: Uri, password: CharArray, restore: Boolean) {
        if (busy) { password.fill('\u0000'); return }
        val access = browseAccess
        run {
            restoreResult = null
            notice = null
            try {
                val status = storage {
                    val resolver = store.app.contentResolver
                    if (restore) {
                        val bytes = checkNotNull(resolver.openInputStream(uri)).use { it.readNBytes(MAX_ARCHIVE_BYTES + 1) }
                        store.restore(bytes, password)
                    } else {
                        val bytes = store.backup(password, access)
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                        null
                    }
                }
                when {
                    status.isFailure -> notice = R.string.vault_archive_failed
                    restore -> { restoreResult = status.getOrNull(); readFacts(); schedule() }
                    else -> notice = R.string.res_export_done
                }
            } finally { password.fill('\u0000') }
        }
    }

    fun export(fact: MemoryFact, uri: Uri) {
        exportTarget = null
        run {
            val result = storage {
                val current = store.current(fact)
                val output = checkNotNull(store.app.contentResolver.openOutputStream(uri, "wt"))
                output.bufferedWriter().use { writer ->
                    writer.appendLine(current.text)
                    current.attachment?.let { writer.appendLine().appendLine(it.name).append(it.text) }
                }
            }
            notice = if (result.isSuccess) R.string.res_export_done else R.string.res_export_failed
        }
    }

    fun originalUnavailable() { notice = R.string.res_open_failed }

    var facts by mutableStateOf<List<MemoryFact>?>(null)
        private set
    /** The day of each goal that has one. */
    var goalDays by mutableStateOf<Map<String, java.time.LocalDate>>(emptyMap())
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var draft by mutableStateOf<MemoryDraft?>(null)
        private set
    var discardDraft by mutableStateOf(false)
        private set
    var deleteTarget by mutableStateOf<MemoryFact?>(null)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set
    var saveFailed by mutableStateOf(false)
        private set
    private var editRejection by mutableStateOf<MemoryRejection?>(null)
    private var chatFact by mutableStateOf(false)

    val canOpenEditor: Boolean get() = !busy && draft == null && deleteTarget == null

    val currentRevision: MemoryFact?
        get() = facts?.find { it.id == draft?.original?.id }

    val draftIssue: MemoryRejection?
        get() = if (editRejection == MemoryRejection.STALE_REVISION && facts != null && currentRevision == null) {
            MemoryRejection.FACT_NOT_FOUND
        } else {
            editRejection
        }

    fun refresh() = run { readFacts() }

    private fun saveNew(editing: MemoryDraft, details: MemoryDetails, reAdd: Boolean): MemoryFact {
        val file = editing.file ?: return store.saveExplicitFact(editing.text, details.kind, details = details)
        val resolver = store.app.contentResolver
        val uri = file.uri.toUri()
        val existing = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        val acquire = !existing && runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        val owned = acquire || existing && store.spaces().any { space ->
            store.records(MemoryAccess(space.id)).any { it.attachment?.uri == file.uri && it.attachment.retainedAccess }
        }
        return try {
            val result = store.capture(file.name, file.mime, requireNotNull(editing.sourceBytes),
                MemoryAccess(details.space, setOf(details.area)), reAdd,
                ReviewedDocument(editing.text, file.copy(retainedAccess = owned), details))
            if (acquire && result.attachment?.uri != file.uri) release(uri)
            result
        } catch (error: Exception) {
            if (acquire) release(uri)
            throw error
        }
    }

    private fun releaseUnused(uri: String) {
        if (uri.isNotEmpty() && store.spaces().none { owner ->
            store.records(MemoryAccess(owner.id)).any { it.attachment?.uri == uri }
        }) release(uri.toUri())
    }

    private fun release(uri: Uri) {
        try {
            store.app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Access was already revoked outside Alphy.
        }
    }

    fun openEditor(fact: MemoryFact? = null, type: RecordType? = null, text: String = "") {
        if (!canOpenEditor) return
        notice = null
        val target = area ?: MemoryArea.INBOX
        draft = if (fact != null) MemoryDraft(fact) else MemoryDraft(text = text,
            seed = MemoryDetails(target, type ?: target.types.first(), space.id))
    }

    fun logPractice(skill: MemoryFact, label: String) {
        if (!canOpenEditor || skill !in facts.orEmpty() || skill.details.space != space.id ||
            skill.details.type != RecordType.SKILL || skill.details.inferred || skill.details.entityId == null ||
            !skill.details.validAt(System.currentTimeMillis())) return
        notice = null
        draft = MemoryDraft(text = label, seed = MemoryDetails(MemoryArea.LEARNING, RecordType.ASSESSMENT,
            space.id, entityId = skill.details.entityId))
    }

    internal val reviewingChatFact get() = draft != null && chatFact

    /** Open the exact user-authored text for review. */
    fun tryOpenPrefilledEditor(text: String): Boolean {
        if (!canOpenEditor || text.isBlank() || temporary || space.id != SELF) return false
        notice = null
        chatFact = true
        draft = MemoryDraft(text = text, seed = MemoryDetails(MemoryArea.INBOX, origin = Origin.MESSAGE))
        return true
    }

    fun changeDraft(text: String) {
        if (!busy) draft = draft?.copy(text = text)
    }

    fun cancelEditor() {
        if (busy) return
        if (draft?.hasChanges == true) discardDraft = true else closeEditor()
    }

    fun cancelDiscard() {
        discardDraft = false
    }

    fun closeEditor() {
        if (forgotten) cancelReAdd()
        draft = null
        discardDraft = false
        editRejection = null
        saveFailed = false
        chatFact = false
    }

    fun useCurrentRevision() {
        val current = currentRevision ?: return
        if (!busy && draftIssue == MemoryRejection.STALE_REVISION) {
            draft = draft?.copy(original = current, seed = current.details, file = current.attachment)
            editRejection = null
        }
    }

    fun convertDraftToNewFact() {
        if (!busy && draftIssue == MemoryRejection.FACT_NOT_FOUND) {
            draft = draft?.let { MemoryDraft(text = it.text, seed = MemoryDetails(it.area, RecordType.FACT, it.seed.space)) }
            editRejection = null
        }
    }

    fun saveDraft() = persistDraft(reAdd = false)

    private fun persistDraft(reAdd: Boolean) {
        val editing = draft ?: return
        if (!editing.hasChanges || editing.text.isBlank() || draftIssue != null) return
        run {
            saveFailed = false
            val result = storage {
                val original = editing.original
                val details = editing.details(grouping)
                if (original == null) saveNew(editing, details, reAdd)
                else {
                    val revision = if (editing.text != original.text && original.details.confirmed)
                        details.copy(editedAt = System.currentTimeMillis()) else details
                    store.edit(original.id, original.revision, editing.text, details = revision)
                }
            }
            when (val error = result.exceptionOrNull()) {
                null -> {
                    val saved = result.getOrThrow()
                    if (area != null && saved.details.area != area) area = saved.details.area
                    if (editing.original != null) {
                        endQuestion()
                        if (!retireReplies(saved.id)) notice = R.string.res_cleanup_failed
                    }
                    selectedId = saved.id
                    query = ""
                    if (editing.file != null && editing.original == null) notice = R.string.res_import_success
                    closeEditor()
                }
                is ForgottenSource -> {
                    forgotten = true
                    retrySource = { if (editing === draft && editing.seed.space == space.id) persistDraft(reAdd = true) }
                }
                is MemoryStoreException -> editRejection = error.reason
                else -> {
                    saveFailed = true
                    return@run
                }
            }
            readFacts()
            schedule()
        }
    }

    fun requestDelete(fact: MemoryFact) {
        if (!busy) {
            notice = null
            deleteTarget = fact
        }
    }

    fun cancelDelete() {
        if (!busy) deleteTarget = null
    }

    fun confirmDelete() {
        val target = deleteTarget ?: return
        run {
            val result = storage {
                store.delete(target.id, target.revision)
                target.attachment?.let { file ->
                    if (file.retainedAccess) releaseUnused(file.uri)
                }
            }
            deleteTarget = null
            notice = when (val error = result.exceptionOrNull()) {
                null -> {
                    if (selectedId == target.id) selectedId = null
                    query = ""
                    endQuestion()
                    if (retireReplies(target.id)) null else R.string.res_cleanup_failed
                }
                is MemoryStoreException -> when (error.reason) {
                    MemoryRejection.FACT_NOT_FOUND -> R.string.memory_missing_delete
                    MemoryRejection.STALE_REVISION -> R.string.memory_stale_delete
                }
                else -> R.string.memory_delete_failed
            }
            processing.remove(target.id)?.cancel()
            readFacts()
            schedule()
        }
    }

    private fun schedule() {
        scope.launch { if (storage { MemoryJobs.reschedule(store) }.isFailure) notice = R.string.vault_schedule_error }
    }

    private suspend fun readFacts() {
        val ticket = ++readGeneration
        val requested = restoreSpace ?: space.id
        val requestedView = viewId
        val requestedArea = area
        val result = storage {
            val available = store.spaces()
            val active = requireNotNull(available.find { it.id == requested })
            val access = MemoryAccess(active.id, active.areas)
            val rows = store.records(access)
            val saved = store.savedViews(access)
            val rendered = requestedView?.let { id ->
                val permitted = requestedArea?.let { access.copy(areas = setOf(it)) } ?: access
                if (saved.none { it.id == id && it.binding.area in permitted.areas }) null else store.openView(id, permitted)
            }
            LibrarySnapshot(available, active, rows, saved, rendered, if (active.id == SELF) store.cloudRules() else CloudRules(""),
                if (active.id == SELF) store.goalDays() else emptyMap())
        }
        if (ticket != readGeneration) return
        loadFailed = result.isFailure
        val page = result.getOrNull()
        if (page == null) {
            facts = null
            openedView = null
            savedViews = emptyList()
            return
        }
        restoreSpace = null
        cloudRules = page.rules
        spaces = page.spaces
        space = page.space
        followUpsEnabled = store.followUpsEnabled(space.id)
        store.allowPersonalActions(space.id == SELF && !temporary)
        area = area?.takeIf { it in space.areas } ?: space.areas.singleOrNull()
        facts = page.facts
        goalDays = page.days
        savedViews = page.views
        if (requestedView == viewId) {
            openedView = page.rendered
            if (viewId != null && openedView == null) { viewId = null; notice = R.string.vault_unavailable }
        }
        if (page.facts.none { it.id == selectedId }) selectedId = null
        checkTime()
        page.facts.filter { it.details.processing == Processing.PENDING }.forEach(::process)
        if (space.id == SELF) suggestions.restore()
    }

    private data class LibrarySnapshot(
        val spaces: List<MemorySpace>, val space: MemorySpace, val facts: List<MemoryFact>,
        val views: List<SavedMemoryView>, val rendered: CurrentMemoryView?, val rules: CloudRules,
        val days: Map<String, java.time.LocalDate>,
    )

    private fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } finally {
                busy = false
            }
        }
    }

    private suspend fun <T> storage(action: () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(action())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}

private val MemoryDocumentException.messageId get() = when (reason) {
            MemoryDocumentError.UNSUPPORTED -> R.string.res_import_unsupported
            MemoryDocumentError.UNREADABLE -> R.string.res_import_unreadable
            MemoryDocumentError.TOO_LARGE -> R.string.res_import_large
            MemoryDocumentError.NO_TEXT -> R.string.res_import_empty
            MemoryDocumentError.PROTECTED_PDF -> R.string.res_import_password
            MemoryDocumentError.TIMED_OUT -> R.string.res_import_time
        }
