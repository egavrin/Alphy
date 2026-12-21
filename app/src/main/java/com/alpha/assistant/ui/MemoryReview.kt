package com.alpha.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
internal data class ApprovedRecords(val selection: MemoryRequestSelection, val credential: String)

internal data class MemoryReview(
    val draft: Draft,
    val chatId: String?,
    val provider: AiProvider,
    val credential: String,
    val loading: Boolean = true,
    val selection: MemoryRequestSelection? = null,
    val texts: List<String> = emptyList(),
)

@Composable internal fun MemoryReviewDialog(model: ShellViewModel, review: MemoryReview) {
    val ready = review.texts.isNotEmpty()
    AlertDialog(
        onDismissRequest = model::dismissMemoryReview,
        title = { Text(stringResource(if (ready) R.string.res_review_service else R.string.res_review_title,
            review.provider.displayName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    review.loading -> Text(stringResource(R.string.res_review_search), PoliteLiveRegion)
                    review.selection == null -> Text(stringResource(R.string.res_review_failed), PoliteLiveRegion)
                    !ready -> Text(stringResource(R.string.res_review_empty), PoliteLiveRegion)
                    else -> {
                        Text(stringResource(R.string.res_review_service_hint))
                        Text(stringResource(R.string.res_review_sending), style = MaterialTheme.typography.labelLarge)
                        Text(review.draft.text)
                        Text(stringResource(R.string.res_review_title), style = MaterialTheme.typography.labelLarge)
                        review.texts.forEach { text ->
                            HorizontalDivider()
                            Text(text)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (ready) Button(onClick = model::sendReviewedMemory) { Text(stringResource(R.string.res_review_send)) }
        },
        dismissButton = {
            TextButton(onClick = model::dismissMemoryReview) { Text(stringResource(R.string.cancel)) }
        },
    )
}
