package com.alpha.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.GoalAction
import com.alpha.assistant.memory.GoalCapability
import com.alpha.assistant.memory.GoalStatus
import com.alpha.assistant.memory.GoalView

@Composable
internal fun GoalLesson(view: GoalView, busy: Boolean, onAction: (GoalAction, String) -> Unit, onBack: () -> Unit) {
    val scroll = key(view.fact.id, view.artifact, view.cursor) { rememberScrollState() }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AlphaButton(onClick = onBack, outlined = true) { Text(stringResource(R.string.goal_back)) }
        val plan = view.lesson
        val step = plan?.steps?.getOrNull(view.cursor)
        if (plan != null && step != null) {
            val live = !busy && view.status == GoalStatus.READY
            val label = if (view.capability == GoalCapability.COURSE) R.string.saved_course_practice
                else if (view.review) R.string.goal_review else R.string.goal_lesson
            Text(stringResource(label), style = AlphaStyle.label)
            Text(plan.title, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
            LinearProgressIndicator(progress = { (view.cursor + 1f) / plan.steps.size }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.goal_step, view.cursor + 1, plan.steps.size), style = AlphaStyle.small)
            Text(step.text, style = AlphaStyle.body)
            if (view.capability == GoalCapability.LESSON) LessonValues(step.text)
            step.question?.let { question ->
                Text(question, style = AlphaStyle.readingSection)
                step.choices.forEach { choice ->
                    AlphaButton(
                        onClick = { onAction(GoalAction.ANSWER, choice) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = live && !view.correct,
                        outlined = true,
                    ) { Text(choice, style = AlphaStyle.body) }
                }
            }
            view.feedback?.let { feedback ->
                AlphaCard(Modifier.fillMaxWidth()) { Text(feedback, Modifier.padding(16.dp).then(PoliteLiveRegion), style = AlphaStyle.body) }
            }
            if (view.correct && step.source.isNotEmpty()) Text(step.source, style = AlphaStyle.small)
            if (step.question == null || view.correct) {
                AlphaButton(onClick = { onAction(GoalAction.NEXT, "") }, modifier = Modifier.fillMaxWidth(), enabled = live) {
                    Text(stringResource(if (view.cursor == plan.steps.lastIndex) R.string.goal_finish else R.string.goal_next))
                }
            }
        }
    }
}

/** The checked lesson remains the sole source for the chart and its accessible equivalent. */
@Composable private fun LessonValues(text: String) {
    val values = remember(text) {
        Regex("""(\p{L}+) (?:— )?(0[.,]\d)\b""").findAll(text).map {
            it.groupValues[1] to it.groupValues[2].replace(',', '.').toFloat()
        }.toList()
    }
    if (values.size !in 3..4) return
    AlphaCard(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val scale = values.maxOf { it.first.length }.coerceAtLeast(3)
            values.forEach { (label, score) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(label, Modifier.weight(scale / 10f), style = AlphaStyle.label)
                    Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.secondaryContainer, AlphaStyle.pill)) {
                        Box(Modifier.fillMaxWidth(score).height(10.dp).background(MaterialTheme.colorScheme.primary, AlphaStyle.pill))
                    }
                    Text("${(score * 100).toInt()}%", style = AlphaStyle.label)
                }
            }
        }
    }
}
