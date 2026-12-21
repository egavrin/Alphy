package com.alpha.assistant.memory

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

internal data class MemoryDraft(
    val original: MemoryFact? = null,
    val text: String = original?.text.orEmpty(),
    val kind: MemoryKind = original?.kind ?: MemoryKind.PERSONAL,
    val file: MemoryAttachment? = original?.attachment,
) {
    val hasChanges: Boolean get() = text != original?.text.orEmpty() || kind != (original?.kind ?: MemoryKind.PERSONAL) || file != original?.attachment
}

/** The shell retains this state and owns the store and the main-thread scope. */
internal class MemoryPageState(
    private val store: MemoryStore,
    private val scope: CoroutineScope,
    private val closeComposer: (ComposerState) -> Unit = ComposerState::deactivate,
    private val retireReplies: suspend (String) -> Boolean = { true },
) {
    init {
        scope.launch {
            try {
                store.prepareExisting()
            } catch (_: RuntimeException) {
                // A failed migration keeps the original database. The regular page read offers a retry.
            }
        }
    }

    private var selection by mutableStateOf<String?>(null)
    var selectedId: String?
        get() = selection
        set(value) {
            if (value != selection) notice = null
            selection = value
        }
    var query by mutableStateOf("")
    var filter by mutableStateOf<MemoryKind?>(null)
    var question by mutableStateOf<MemoryQuestion?>(null)
        private set
    var importing by mutableStateOf(false)
        private set
    private var importJob: Job? = null
    var exportTarget by mutableStateOf<MemoryFact?>(null)
    var exportWarning by mutableStateOf(false)

    fun startQuestion(fact: MemoryFact?) {
        endQuestion()
        question = MemoryQuestion(fact, store, scope)
    }

    fun endQuestion() {
        question?.let {
            it.cancel()
            closeComposer(it.composer)
        }
        question = null
    }

    fun changeKind(kind: MemoryKind) {
        if (!busy) draft = draft?.copy(kind = kind)
    }

    fun importDocument(uri: Uri) {
        if (!canOpenEditor) return
        busy = true
        importing = true
        notice = null
        importJob = scope.launch {
            try {
                val file = readMemoryDocument(store.app, uri)
                draft = MemoryDraft(text = file.summary, kind = MemoryKind.DOCUMENT,
                    file = MemoryAttachment(uri.toString(), file.name, file.mime, file.text, false))
            } catch (error: MemoryDocumentException) {
                notice = when (error.reason) {
                    MemoryDocumentError.UNSUPPORTED -> R.string.res_import_unsupported
                    MemoryDocumentError.UNREADABLE -> R.string.res_import_unreadable
                    MemoryDocumentError.TOO_LARGE -> R.string.res_import_large
                    MemoryDocumentError.NO_TEXT -> R.string.res_import_empty
                    MemoryDocumentError.PROTECTED_PDF -> R.string.res_import_password
                    MemoryDocumentError.TIMED_OUT -> R.string.res_import_time
                }
            } finally {
                importing = false
                busy = false
                importJob = null
            }
        }
    }

    fun cancelImport() { importJob?.cancel() }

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

    private fun saveNew(editing: MemoryDraft): MemoryFact {
        val file = editing.file ?: return store.saveExplicitFact(editing.text, editing.kind)
        val resolver = store.app.contentResolver
        val uri = file.uri.toUri()
        val existing = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        val acquire = !existing && runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        val owned = acquire || existing && store.list().any {
            it.attachment?.uri == file.uri && it.attachment.retainedAccess
        }
        return try {
            store.saveExplicitFact(editing.text, editing.kind, file.copy(retainedAccess = owned))
        } catch (error: Exception) {
            if (acquire) release(uri)
            throw error
        }
    }

    private fun release(uri: Uri) {
        try {
            store.app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Access was already revoked outside Alphy.
        }
    }

    fun openEditor(fact: MemoryFact? = null) {
        if (!canOpenEditor) return
        notice = null
        draft = MemoryDraft(fact)
    }

    internal val reviewingChatFact get() = draft != null && chatFact

    /** Open the exact user-authored text for review. */
    fun tryOpenPrefilledEditor(text: String): Boolean {
        if (!canOpenEditor || text.isBlank()) return false
        notice = null
        chatFact = true
        draft = MemoryDraft(text = text)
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
        draft = null
        discardDraft = false
        editRejection = null
        saveFailed = false
        chatFact = false
    }

    fun useCurrentRevision() {
        val current = currentRevision ?: return
        if (!busy && draftIssue == MemoryRejection.STALE_REVISION) {
            draft = draft?.copy(original = current)
            editRejection = null
        }
    }

    fun convertDraftToNewFact() {
        if (!busy && draftIssue == MemoryRejection.FACT_NOT_FOUND) {
            draft = draft?.copy(original = null)
            editRejection = null
        }
    }

    fun saveDraft() {
        val editing = draft ?: return
        if (!editing.hasChanges || editing.text.isBlank() || draftIssue != null) return
        run {
            saveFailed = false
            val result = storage {
                val original = editing.original
                if (original == null) saveNew(editing)
                else store.edit(original.id, original.revision, editing.text, editing.kind)
            }
            when (val error = result.exceptionOrNull()) {
                null -> {
                    selectedId = result.getOrThrow().id
                    query = ""
                    filter = null
                    if (editing.file != null && editing.original == null) notice = R.string.res_import_success
                    closeEditor()
                }
                is MemoryStoreException -> editRejection = error.reason
                else -> {
                    saveFailed = true
                    return@run
                }
            }
            readFacts()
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
                    if (file.retainedAccess && store.list().none { it.attachment?.uri == file.uri }) release(file.uri.toUri())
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
            readFacts()
        }
    }

    private suspend fun readFacts() {
        val result = storage(store::list)
        loadFailed = result.isFailure
        facts = result.getOrNull()
    }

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
