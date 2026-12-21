package com.alpha.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.cloud.KEY_ERRORS
import com.alpha.assistant.cloud.validSourceUrl
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.Source

@Composable internal fun ChatMessageCard(
    message: Message,
    fragment: String?,
    publicUpdate: String?,
    weatherLocationBusy: Boolean,
    retry: (() -> Unit)?,
    retryEnabled: Boolean,
    cancelQueued: (() -> Unit)?,
    chooseRefinement: (String) -> Unit,
    share: () -> Unit,
    settings: () -> Unit,
    linkError: () -> Unit,
    // The text of the error box in place of the text of the message, such as a stage error (plan "one scene", decision 22).
    errorText: String? = null,
) {
    val user = message.role == "user"
    val body = publicUpdate ?: fragment ?: message.text
    val progress = when {
        user -> null
        message.status == "generating" -> null
        message.status !in listOf("pending", "streaming") -> null
        weatherLocationBusy -> R.string.chat_request_location
        message.searchStatus == "searching" -> R.string.chat_search_running
        body.isBlank() -> R.string.chat_request_responding
        else -> null
    }
    val mark = when {
        message.status == "generating" -> ResonanceState.Working
        message.status in listOf("pending", "streaming") -> if (weatherLocationBusy || message.searchStatus == "searching")
            ResonanceState.Working else ResonanceState.Preparing
        message.status == "error" -> ResonanceState.Unavailable
        else -> ResonanceState.Ready
    }
    @Composable fun ReplyMark() {
        Box(Modifier.size(32.dp).clip(AlphaStyle.pill).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center) {
            Resonance(Modifier.size(21.dp), mark,
                if (message.toolOperationId != null || message.toolId != null) ResonanceContext.Creation else ResonanceContext.Chat)
        }
    }
    if (progress != null && body.isBlank() && message.sources.isEmpty() && message.error.isBlank()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 5.dp).then(PoliteLiveRegion),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            ReplyMark()
            Text(stringResource(progress), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val accepted = user || message.status == "complete"
    val hasTextActions = accepted && message.text.isNotBlank()
    val sourceProblem = message.errorCode == "source_attribution"
    val emptyReply = message.errorCode == "empty_response"
    val hasMenu = hasTextActions || (retry != null && !sourceProblem && !emptyReply)
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val actionLabel = stringResource(R.string.chat_message_actions)
    val actions = if (hasMenu) Modifier
        .pointerInput(Unit) { detectTapGestures(onLongPress = { menuOpen = true }) }
        .semantics { onLongClick(actionLabel) { menuOpen = true; true } }
    else Modifier
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.spacedBy(4.dp)) {
        if (!user) ReplyMark()
        Box(if (user) Modifier else Modifier.weight(1f)) {
            Surface(
                modifier = actions,
                shape = AlphaStyle.card,
                // The question of the user is a bubble. The answer is plain text on the canvas, with no frame (targets `.me` and `.it`).
                color = if (user) colors.secondaryContainer else colors.background,
                contentColor = if (user) colors.onSecondaryContainer else colors.onSurface,
            ) {
                Column(if (user) Modifier.padding(horizontal = 14.dp, vertical = 10.dp) else Modifier.padding(horizontal = AlphaStyle.space1, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (message.errorCode == "memory_removed") {
                        Text(stringResource(R.string.res_source_deleted), color = colors.onSurfaceVariant, style = AlphaStyle.small)
                    }
                    if (message.spoken) Text(stringResource(R.string.chat_spoken_label), style = MaterialTheme.typography.labelSmall)
                    if (fragment != null || (!accepted && message.text.isNotBlank() && message.status in listOf("cancelled", "interrupted"))) {
                        Text(stringResource(R.string.chat_answer_incomplete), style = MaterialTheme.typography.labelSmall)
                    }
                    if (message.status == "generating" && publicUpdate.isNullOrBlank()) {
                        Text(stringResource(R.string.res_status_app), PoliteLiveRegion, style = AlphaStyle.label)
                    }
                    if (body.isNotEmpty()) {
                        val semantics = when {
                            fragment != null -> Modifier.semantics { hideFromAccessibility() }
                            publicUpdate != null -> PoliteLiveRegion
                            else -> Modifier
                        }
                        if (accepted) {
                            MarkdownText(body, semantics, announce = !user && fragment == null,
                                sources = if (user) emptyList() else message.sources.distinctBy { it.url }, linkError = linkError)
                        } else {
                            Text(body, semantics, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    message.screenContext?.let { screen ->
                        if (screen.withoutPage().nonempty() != null) {
                            Text(stringResource(R.string.assistant_screen_text), style = MaterialTheme.typography.bodySmall)
                        }
                        if (screen.pageText != null) {
                            Text(stringResource(R.string.assistant_page_text), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    message.attachments.forEach {
                        if (!user && it.mime == com.alpha.assistant.images.GeneratedImage.ATTACHMENT) {
                            val image = remember(it) { runCatching {
                                com.alpha.assistant.images.GeneratedImage.read(org.json.JSONObject(it.contextText.orEmpty()))
                            }.getOrNull() }
                            image?.let { com.alpha.assistant.images.GeneratedImageView(it) }
                        } else {
                            Text(stringResource(R.string.chat_attachment_history, it.name), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    progress?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall) }
                    if (message.sources.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            message.sources.distinctBy { it.url }.forEachIndexed { index, source -> SourceChip(source, index + 1, linkError) }
                        }
                    }
                    if (message.status == "cancelled") {
                        Text(stringResource(if (body.isBlank()) R.string.res_stopped else R.string.res_stopped_partial),
                            color = colors.onSurfaceVariant, style = AlphaStyle.small)
                        if (retry != null) TextButton(onClick = retry, enabled = retryEnabled) {
                            Text(stringResource(R.string.chat_message_retry))
                        }
                    } else if (message.error.isNotBlank()) {
                        val canRecover = sourceProblem || emptyReply
                        Surface(shape = AlphaStyle.block, color = if (canRecover) colors.secondaryContainer else colors.errorContainer,
                            contentColor = if (canRecover) colors.onSecondaryContainer else colors.onErrorContainer) {
                            val error = when {
                                errorText != null -> errorText
                                sourceProblem -> stringResource(R.string.chat_source_attribution)
                                emptyReply -> stringResource(R.string.chat_empty_answer)
                                message.errorCode == "interrupted" -> stringResource(R.string.res_interrupted)
                                else -> message.error
                            }
                            Text(error, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        if (message.errorCode !in KEY_ERRORS && retry != null) {
                            TextButton(onClick = retry, enabled = retryEnabled) { Text(stringResource(R.string.chat_message_retry)) }
                        }
                    }
                    if (!user && message.errorCode in KEY_ERRORS) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = settings) { Text(stringResource(R.string.open_settings)) }
                            if (retry != null) TextButton(onClick = retry, enabled = retryEnabled) { Text(stringResource(R.string.chat_message_retry)) }
                        }
                    }
                    if (message.status == "queued") Text(stringResource(R.string.chat_request_queued), style = MaterialTheme.typography.labelSmall)
                    if (cancelQueued != null) TextButton(onClick = cancelQueued, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.chat_cancel_queued))
                    }
                    message.refinementChoices.forEach { choice ->
                        TextButton(onClick = { chooseRefinement(choice.toolId) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(choice.title)
                        }
                    }
                }
            }
            if (hasMenu) {
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (hasTextActions) {
                        val appName = stringResource(R.string.app_name)
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_message_copy)) }, onClick = {
                            menuOpen = false
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard.setPrimaryClip(ClipData.newPlainText(appName, message.text))
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_message_note)) }, onClick = { menuOpen = false; share() })
                    }
                    if (retry != null && !sourceProblem && !emptyReply) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_message_retry)) },
                            onClick = { menuOpen = false; retry() }, enabled = retryEnabled)
                    }
                }
            }
        }
    }
}

@Composable private fun SourceChip(source: Source, number: Int, linkError: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val validUrl = remember(source.url) { validSourceUrl(source.url) }
    val site = source.siteName?.takeIf { it.isNotBlank() } ?: if (validUrl) Uri.parse(source.url).host.orEmpty() else ""
    val title = source.title.ifBlank { site.ifBlank { source.url } }
    val label = listOf(site, title).filter { it.isNotBlank() }.distinct().joinToString(". ")
    val description = stringResource(R.string.chat_source_description, number, label)
    val icon = rememberSourceIcon(source.siteIcon)
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = {
            if (validUrl) runCatching { uriHandler.openUri(source.url) }.onFailure { linkError() }
            else linkError()
        },
        modifier = Modifier.semantics { contentDescription = description },
        shape = AlphaStyle.block,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon == null) AlphaIcon(Glyph.Link, Modifier.size(16.dp).testTag("source-fallback-$number"), color = colors.onSecondaryContainer)
            else Image(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.chat_source_number, number), Modifier.semantics { hideFromAccessibility() },
                style = MaterialTheme.typography.labelMedium)
            Text(site.ifBlank { title }, Modifier.weight(1f, fill = false).semantics { hideFromAccessibility() },
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        }
    }
}
