package com.alpha.assistant.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import com.alpha.assistant.cloud.KeyCheck
import com.alpha.assistant.data.SecureKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The texts of one service key in «Сервис ИИ»: the panel and the results of its check. */
internal class ServiceKeyTexts(@StringRes val title: Int, @StringRes val ready: Int, @StringRes val missing: Int, @StringRes val label: Int,
    @StringRes val consent: Int, @StringRes val save: Int, @StringRes val delete: Int, @StringRes val format: Int, @StringRes val rejected: Int,
    @StringRes val noCredit: Int)

/**
 * A key of a service beside the AI key (the Exa key of spec 7.7, the Typesafe key of the split voice design, E11): whether it is stored, the
 * message of its last action, and its check, save with consent, and delete. The AI key and each service key are independent.
 */
internal class ServiceKey(private val store: SecureKeyStore, private val check: suspend (String) -> KeyCheck, private val scope: CoroutineScope,
    val texts: ServiceKeyTexts, private val text: (Int) -> String) {
    /** The key is stored, or null before the first read. An unreadable key counts as stored, so its delete shows. */
    var saved by mutableStateOf<Boolean?>(null); private set
    /** The failure or the notice of the last action. */
    var message by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set

    /**
     * Checks the key, then saves it with its consent. A rejected or unchecked key is not saved, and a key with no credit is saved with a notice,
     * as the AI key is.
     */
    fun save(value: String, done: (Boolean) -> Unit) {
        if (busy) return
        val key = value.trim()
        if (key.isEmpty() || key.any { it.isWhitespace() || it.isISOControl() }) { message = text(texts.format); done(false); return }
        busy = true
        message = null
        scope.launch {
            var saved = false
            try {
                // An exception text can hold the key, so it is not logged or shown.
                val result = try { check(key) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { KeyCheck.UNREACHABLE }
                message = when (result) {
                    KeyCheck.REJECTED -> text(texts.rejected)
                    KeyCheck.UNREACHABLE, KeyCheck.LIMITED -> text(R.string.key_unreachable)
                    else -> {
                        saved = withContext(Dispatchers.IO) { store.saveSearchKey(key) }.isSuccess
                        if (!saved) text(R.string.key_save_failed) else if (result == KeyCheck.NO_CREDIT) text(texts.noCredit) else null
                    }
                }
            } finally {
                refresh()
                busy = false
            }
            done(saved)
        }
    }

    /** Deletes this key only. */
    fun clear() {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            if (withContext(Dispatchers.IO) { store.clear() }.isFailure) message = text(R.string.key_delete_failed)
            refresh()
            busy = false
        }
    }

    suspend fun refresh() {
        saved = withContext(Dispatchers.IO) { store.read().let { it.isFailure || it.getOrNull() != null } }
    }
}
