package com.alpha.assistant.memory

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun DevicePanel(state: MemoryPageState) {
    val space = state.space
    var links by remember(space.id) { mutableStateOf<List<MemoryPeer>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(space, state.peerVersion) {
        try {
            val result = withContext(Dispatchers.IO) { state.store.peers(MemoryAccess(space.id)) }
            if (links != null && result.size > links.orEmpty().size) selected = result.last().id
            links = result
            failed = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(space.label.ifEmpty { stringResource(R.string.vault_personal) }, style = AlphaStyle.heading)
        Text(stringResource(R.string.vault_peer_intro))
        if (failed) MemoryNotice(R.string.vault_unavailable)
        else if (links == null || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        links.orEmpty().forEach { link ->
            key(link.id) {
                HorizontalDivider()
                DirectoryRow(link.area.icon, link.label, stringResource(link.area.label) + " · " +
                    stringResource(if (link.paired) R.string.vault_peer_active else R.string.vault_peer_pending),
                    accent = selected == link.id) {
                    if (!state.busy) selected = if (selected == link.id) null else link.id
                }
                if (selected == link.id) DeviceControls(link, state)
            }
        }
        AlphaButton({ add = true }, Modifier.fillMaxWidth(), outlined = links.orEmpty().isNotEmpty(),
            enabled = !state.busy && !failed && links != null) {
            AlphaIcon(Glyph.Plus)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.vault_peer_new))
        }
    }
    if (add) {
        val options = space.areas.filterNot { it == MemoryArea.INBOX }
        var area by remember { mutableStateOf(state.area?.takeIf { it in options } ?: options.first()) }
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { add = false }, title = { Text(stringResource(R.string.vault_peer_new)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.vault_peer_new_hint))
                    MemoryChoice(area, options, { stringResource(it.label) }, area.icon) { area = it }
                    AlphaField(name, { name = it.take(60) }, label = { Text(stringResource(R.string.vault_peer_label)) }, singleLine = true)
                }
            },
            dismissButton = { TextButton({ add = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton({
                add = false
                val access = MemoryAccess(space.id, setOf(area))
                state.deviceOperation { newPeer(access, name); null }
            }, enabled = name.isNotBlank() && !state.busy) { Text(stringResource(R.string.vault_peer_create)) } })
    }
    state.peerReview?.let { PeerReviewDialog(state, it) }
}

private fun MemoryStore.readPeerFile(uri: Uri, max: Int): ByteArray {
    require(uri.scheme == "content")
    val bytes = checkNotNull(app.contentResolver.openInputStream(uri)).use { it.readNBytes(max + 1) }
    require(bytes.size in 1..max)
    return bytes
}

private fun MemoryStore.writePeerFile(uri: Uri, bytes: ByteArray) {
    require(uri.scheme == "content")
    checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
}

@Composable private fun DeviceControls(peer: MemoryPeer, state: MemoryPageState) {
    var code by remember(peer.id) { mutableStateOf("") }
    var revoke by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    val write = ActivityResultContracts.CreateDocument("application/octet-stream")
    val card = rememberLauncherForActivityResult(write) { uri ->
        if (uri != null) state.deviceOperation(R.string.res_export_done, R.string.vault_peer_write_error) {
            writePeerFile(uri, peerCard(peer.id))
            null
        }
    }
    val packet = rememberLauncherForActivityResult(write) { uri ->
        if (uri != null) state.deviceOperation(R.string.res_export_done, R.string.vault_peer_write_error) {
            writePeerFile(uri, sendChanges(peer.id))
            null
        }
    }
    val connect = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val entered = code
        code = ""
        if (uri != null) state.deviceOperation(R.string.vault_peer_linked) {
            pairPeer(peer.id, readPeerFile(uri, MAX_CARD_BYTES), entered)
            null
        }
    }
    val inspect = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) state.deviceOperation { previewChanges(peer.id, readPeerFile(uri, MAX_EXCHANGE_BYTES)) }
    }
    val active = !state.busy
    val enabledText = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.vault_peer_local_code), style = AlphaStyle.small, color = enabledText)
        Text(peer.code, style = AlphaStyle.heading)
        if (!peer.paired) Text(stringResource(R.string.vault_peer_steps))
        AlphaButton({ card.launch("Alphy.alphycard") }, Modifier.fillMaxWidth(), outlined = true, enabled = active) {
            Text(stringResource(R.string.vault_peer_card))
        }
        if (!peer.paired) {
            AlphaField(code, { code = it.uppercase().filter { c -> c in "0123456789ABCDEF" }.take(20) },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.vault_peer_other_code)) },
                enabled = active, singleLine = true)
            AlphaButton({ connect.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = active && code.length == 20) {
                Text(stringResource(R.string.vault_peer_trust))
            }
        } else {
            Text(stringResource(R.string.vault_peer_limit), style = AlphaStyle.small, color = enabledText)
            AlphaButton({ share = true }, Modifier.fillMaxWidth(), enabled = active) {
                Text(stringResource(R.string.vault_peer_transfer))
            }
            AlphaButton({ inspect.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), outlined = true, enabled = active) {
                Text(stringResource(R.string.vault_peer_incoming))
            }
        }
        TextButton({ revoke = true }, enabled = active) {
            Text(stringResource(R.string.vault_peer_revocation), color = MaterialTheme.colorScheme.error)
        }
    }
    if (share) AlertDialog(onDismissRequest = { share = false },
        title = { Text(stringResource(R.string.vault_peer_confirm, stringResource(peer.area.label), peer.label)) },
        text = { Text(stringResource(R.string.vault_peer_share_text)) },
        dismissButton = { TextButton({ share = false }) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton({ share = false; packet.launch("Alphy.alphychanges") }) {
            Text(stringResource(R.string.vault_peer_share))
        } })
    if (revoke) AlertDialog(onDismissRequest = { revoke = false }, title = { Text(peer.label) },
        text = { Text(stringResource(R.string.vault_peer_revoke_hint)) },
        dismissButton = { TextButton({ revoke = false }) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton({
            revoke = false
            state.deviceOperation(R.string.vault_peer_revoked) { revokePeer(peer.id); null }
        }) { Text(stringResource(R.string.vault_peer_revocation), color = MaterialTheme.colorScheme.error) } })
}

@Composable private fun PeerReviewDialog(state: MemoryPageState, review: PeerPreview) {
    var incoming by remember(review) { mutableStateOf(emptySet<String>()) }
    AlertDialog(onDismissRequest = state::clearPeerReview,
        title = { Text(stringResource(R.string.vault_peer_incoming)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.vault_peer_counts, review.added, review.updated, review.removed.size, review.skipped))
            if (review.removed.isNotEmpty()) {
                Text(stringResource(R.string.vault_peer_forget), style = AlphaStyle.heading)
                review.removed.forEach { Text(it.title) }
            }
            review.conflicts.forEach { conflict ->
                val id = conflict.local.id
                HorizontalDivider()
                Text(stringResource(R.string.vault_peer_conflict), style = AlphaStyle.heading)
                ConflictText(R.string.vault_peer_current, conflict.local)
                ConflictText(R.string.vault_peer_other, conflict.incoming)
                OptionRow(R.string.vault_peer_use, id in incoming, R.string.vault_peer_keep) {
                    incoming = if (it) incoming + id else incoming - id
                }
            }
        } },
        dismissButton = { TextButton(state::clearPeerReview) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton({ state.applyPeerReview(review, incoming) }) { Text(stringResource(R.string.vault_peer_apply)) } })
}

@Composable private fun ConflictText(title: Int, fact: MemoryFact) {
    Text(stringResource(title), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(fact.text)
    Text(listOfNotNull(stringResource(fact.details.type.label), fact.details.subject.takeIf(String::isNotBlank),
        fact.details.value?.display(), fact.details.commitment?.dueAt?.let { localDate(it, true) }).joinToString(" · "))
}
