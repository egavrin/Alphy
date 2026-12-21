package com.alpha.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.data.Draft
import com.alpha.assistant.memory.MemoryRequestSelection

/** Only references to the exact reviewed revisions survive the dialog. No reusable authorization. */
internal class ApprovedRecords(val grant: com.alpha.assistant.memory.MemoryGrant, val credential: String) {
    val selection get() = grant.selection
}

internal data class MemoryReview(
    val draft: Draft,
    val chatId: String?,
    val provider: AiProvider,
    val credential: String,
    val loading: Boolean = true,
    val selection: MemoryRequestSelection? = null,
    val texts: List<String> = emptyList(),
    val requested: kotlinx.coroutines.CompletableDeferred<Set<String>?>? = null,
    val replyId: String? = null,
) {
    // Keep exclusions across an activity recreation without writing private IDs to a saved-state bundle.
    var keep by mutableStateOf(selection?.recordIds.orEmpty().toSet())
    override fun toString() = "MemoryReview(provider=${provider.id}, loading=$loading)"
}

@Composable internal fun MemoryReviewDialog(model: ShellViewModel, review: MemoryReview) {
    val ids = review.selection?.recordIds.orEmpty()
    val ready = ids.isNotEmpty() && ids.size == review.texts.size
    val keep = review.keep
    AlertDialog(
        onDismissRequest = model::dismissMemoryReview,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(if (ready) R.string.res_review_service else R.string.res_review_title,
                    review.provider.displayName))
                if (ready && ids.size > 1) Text(stringResource(R.string.cloud_selection_count, keep.size, ids.size),
                    PoliteLiveRegion, style = AlphaStyle.label, color = MaterialTheme.colorScheme.primary)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    review.loading -> Text(stringResource(R.string.res_review_search), PoliteLiveRegion)
                    review.selection == null -> Text(stringResource(R.string.res_review_failed), PoliteLiveRegion)
                    !ready -> Text(stringResource(R.string.res_review_empty), PoliteLiveRegion)
                    else -> {
                        if (review.requested == null) Text(stringResource(R.string.res_review_service_hint))
                        else Text(stringResource(R.string.cloud_request, review.provider.displayName))
                        Text(stringResource(R.string.res_review_sending), style = MaterialTheme.typography.labelLarge)
                        Text(review.draft.text)
                        Text(stringResource(R.string.res_review_title), style = MaterialTheme.typography.labelLarge)
                        review.texts.forEachIndexed { index, text ->
                            HorizontalDivider()
                            val id = ids[index]
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(id in keep, role = Role.Checkbox) { review.keep = if (it) keep + id else keep - id },
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(id in keep, onCheckedChange = null)
                                Text(text, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (ready) AlphaButton({ model.sendReviewedMemory(review.keep) }, enabled = keep.isNotEmpty()) { Text(stringResource(R.string.res_review_send)) }
        },
        dismissButton = {
            TextButton(onClick = model::dismissMemoryReview) { Text(stringResource(R.string.cancel)) }
        },
    )
}
