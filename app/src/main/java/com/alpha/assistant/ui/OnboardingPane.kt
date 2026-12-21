package com.alpha.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.cloud.Capability

private const val ONBOARDING_STEPS = 3

/** Example requests for a new user. A tap gives the request text to [pick]. */
@Composable internal fun ExampleRequests(pick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Glyph.Cart to R.string.desktop_example_list, Glyph.Check to R.string.desktop_example_habits,
            Glyph.Timer to R.string.desktop_example_timer).forEach { (glyph, id) ->
            val text = stringResource(id)
            SuggestionChip(onClick = { pick(text) }, label = { Text(text) },
                icon = { AlphaIcon(glyph, Modifier.size(18.dp), accent = true) })
        }
    }
}

/** Optional introduction from the privacy panel. */
@Composable internal fun OnboardingPane(model: ShellViewModel) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    BackHandler(step > 1) { step-- }
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.onboarding_step, step, ONBOARDING_STEPS),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(progress = { step.toFloat() / ONBOARDING_STEPS }, Modifier.fillMaxWidth())
            when (step) {
                1 -> {
                    WelcomeCard()
                    Feature(Glyph.Search, R.string.onboarding_feature_answers)
                    Feature(Glyph.Grid, R.string.onboarding_feature_apps)
                    Feature(Glyph.Photo, R.string.onboarding_feature_vision)
                    Feature(Glyph.Mic, R.string.onboarding_feature_voice)
                    Feature(Glyph.Repeat, R.string.onboarding_feature_more)
                    NameSettings(model)
                    AlphaButton(onClick = { step = 2 }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.onboarding_next)) }
                }
                2 -> {
                    StepTitle(R.string.onboarding_key_title)
                    Text(stringResource(R.string.onboarding_key_text), style = MaterialTheme.typography.bodyLarge.merge(RussianHyphenation))
                    AiKeyPanel(model, scroll)
                    val ready = model.keyStatus == KeyStatus.Ready
                    AlphaButton(onClick = { step = 3 }, Modifier.fillMaxWidth(), enabled = ready) { Text(stringResource(R.string.onboarding_next)) }
                    if (!ready) TextButton(onClick = { model.finishOnboarding() }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.onboarding_later))
                    }
                }
                else -> {
                    StepTitle(R.string.onboarding_ready_title)
                    Text(stringResource(R.string.onboarding_ready_text), style = MaterialTheme.typography.bodyLarge)
                    // The saved account decides the image line, so the step names only a function that is absent (spec 14.5).
                    model.accountProvider?.takeIf { Capability.IMAGES !in it.profile.capabilities }?.let {
                        Text(stringResource(R.string.onboarding_ready_no_images, it.displayName), style = MaterialTheme.typography.bodyLarge.merge(RussianHyphenation))
                    }
                    Text(stringResource(R.string.onboarding_ready_voice), style = MaterialTheme.typography.bodyLarge.merge(RussianHyphenation))
                    ExampleRequests { model.finishOnboarding(it) }
                    AlphaButton(onClick = { model.finishOnboarding() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.onboarding_start)) }
                }
            }
        }
    }
}

@Composable private fun WelcomeCard() {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showMark = maxWidth >= 320.dp && LocalDensity.current.fontScale < 1.5f
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (showMark) Resonance(Modifier.size(78.dp))
                Text(stringResource(R.string.onboarding_welcome_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium.merge(RussianHyphenation))
            }
        }
    }
}

@Composable private fun StepTitle(@StringRes title: Int) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium.merge(RussianHyphenation))
}

@Composable private fun Feature(glyph: Glyph, @StringRes text: Int) {
    Row(Modifier.heightIn(min = 40.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        AlphaIcon(glyph, accent = true)
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge.merge(RussianHyphenation))
    }
}

/** Suggestions put editable text in the same composer. Local actions need no provider. */
@Composable internal fun AssistantWelcome(model: ShellViewModel, connect: () -> Unit, ask: () -> Unit, note: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hasAccount = model.keyStatus == KeyStatus.Ready
    val name = model.snapshot.userName.trim()
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
        val short = maxHeight < 410.dp || scale > 1.4f
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Resonance(Modifier.size(if (short) 58.dp else 92.dp))
            if (name.isNotEmpty()) {
                val greeting = stringResource(greetingRes(java.time.LocalTime.now().hour))
                Text(stringResource(R.string.greeting_named, greeting, name), Modifier.padding(top = 12.dp),
                    style = AlphaStyle.heading, textAlign = TextAlign.Center)
            }
            Text(stringResource(R.string.desktop_prompt), Modifier.testTag("desktop_greeting").padding(top = 14.dp).semantics { heading() },
                style = AlphaStyle.readingTitle, textAlign = TextAlign.Center)
            Text(stringResource(if (hasAccount) R.string.res_ready_hint else R.string.res_local_hint),
                Modifier.widthIn(max = 350.dp).padding(top = 8.dp), color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            if (!hasAccount) TextButton(onClick = connect, modifier = Modifier.padding(top = 5.dp)) {
                Text(stringResource(R.string.res_connect))
            }
            Column(Modifier.widthIn(max = 420.dp).padding(top = if (short) 12.dp else 30.dp)) {
                @Composable fun Choice(label: Int, icon: Glyph, context: ResonanceContext, action: (() -> Unit)? = null) {
                    val text = stringResource(label)
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        if (action == null) model.addExample(text) else action()
                    }.heightIn(min = 58.dp).padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        AlphaIcon(icon, color = context.ink(isSystemInDarkTheme()))
                        Text(text, Modifier.weight(1f), style = AlphaStyle.body)
                        AlphaIcon(if (action == null) Glyph.Open else Glyph.Chevron, Modifier.size(18.dp))
                    }
                }
                if (hasAccount) {
                    Choice(R.string.res_try_plan, Glyph.Calendar, ResonanceContext.Control)
                    HorizontalDivider(color = colors.outlineVariant)
                    Choice(R.string.res_try_lesson, Glyph.Notebook, ResonanceContext.Learning)
                    HorizontalDivider(color = colors.outlineVariant)
                    Choice(R.string.res_try_create, Glyph.Grid, ResonanceContext.Creation)
                } else {
                    Choice(R.string.res_new_note, Glyph.Compose, ResonanceContext.Chat, note)
                    HorizontalDivider(color = colors.outlineVariant)
                    Choice(R.string.res_on_device_search, Glyph.Layers, ResonanceContext.Chat, ask)
                }
            }
        }
    }
}
