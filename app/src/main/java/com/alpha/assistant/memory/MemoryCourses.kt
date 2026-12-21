package com.alpha.assistant.memory

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.courses.CourseSnapshot
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.ui.AlphaCard
import com.alpha.assistant.ui.Glyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The course library retains ownership of content, attempts, progress and the player. */
@Composable internal fun MemoryCourses(store: CourseStore, open: (String) -> Unit) {
    var failed by remember(store) { mutableStateOf(false) }
    val courses by produceState<List<CourseSnapshot>?>(null, store) {
        try {
            value = withContext(Dispatchers.IO) { store.courses() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { failed = true }
    }
    when {
        failed -> MemoryNotice(R.string.vault_study_error)
        courses == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        !courses.isNullOrEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(R.string.vault_saved_courses)
            for (course in courses.orEmpty()) {
                val progress = course.progress
                val caption = stringResource(R.string.vault_study_steps, progress.completedSlides, progress.totalSlides)
                AlphaCard(Modifier.fillMaxWidth()) {
                    DirectoryRow(Glyph.Learn, course.setup.topic, caption) { open(course.id) }
                }
            }
        }
    }
}
