package com.alpha.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.CardChoice
import com.alpha.assistant.memory.CardKind
import com.alpha.assistant.memory.CloudMode
import com.alpha.assistant.memory.ItemKind
import com.alpha.assistant.memory.MemoryArea
import com.alpha.assistant.memory.MemoryPageState
import com.alpha.assistant.memory.MemorySource
import com.alpha.assistant.memory.SuggestionEntry
import com.alpha.assistant.memory.icon
import com.alpha.assistant.memory.label
import com.alpha.assistant.memory.personalAreas
import com.alpha.assistant.memory.savedRecords
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A question or a receipt of an item from the talk. A fact that waits for a review keeps its present card, which can change its text and area. */
internal val SuggestionEntry.fromTalk get() = if (record == null) kind != CardKind.SUGGESTION else record.source == MemorySource.TALK

/** The genitive form of the name of an area. */
@Composable internal fun areaOf(area: MemoryArea) = stringResource(when (area) {
    MemoryArea.INBOX, MemoryArea.ME -> R.string.talk_of_me
    MemoryArea.HEALTH -> R.string.talk_of_health
    MemoryArea.PEOPLE -> R.string.talk_of_people
    MemoryArea.LEARNING -> R.string.talk_of_learning
    MemoryArea.WORK -> R.string.talk_of_work
    MemoryArea.FINANCES -> R.string.talk_of_finances
    MemoryArea.LIFE -> R.string.talk_of_life
})

@Composable internal fun talkDay(day: LocalDate, weekday: Boolean = false): String =
    localPattern(day, stringResource(if (weekday) R.string.talk_day_full else R.string.talk_day))

@Composable private fun localPattern(day: LocalDate, pattern: String): String =
    day.format(java.time.format.DateTimeFormatter.ofPattern(pattern, LocalContext.current.resources.configuration.locales[0]))

@Composable internal fun talkTime(time: LocalTime): String =
    DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date.from(time.atDate(LocalDate.now()).atZone(java.time.ZoneId.systemDefault()).toInstant()))

@Composable internal fun Muted(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = AlphaStyle.small, textAlign = align)

/** The heading of a card: an accent tile with a glyph, a title, and one line of detail. */
@Composable internal fun CardHeading(glyph: Glyph, title: String, detail: String? = null) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, AlphaStyle.block), Alignment.Center) {
            AlphaIcon(glyph, Modifier.size(22.dp), accent = true)
        }
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, style = AlphaStyle.heading)
            if (!detail.isNullOrBlank()) Muted(detail)
        }
    }
}

@Composable internal fun TalkCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    AlphaCard(modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), content = content) }

/** The second choice of a question. Its line has the contrast of a control. */
@Composable internal fun SecondChoice(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, AlphaStyle.pill,
        ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface), border = BorderStroke(1.dp, colors.outline)) {
        Text(text, textAlign = TextAlign.Center)
    }
}

@Composable internal fun SwitchRow(label: String, on: Boolean, enabled: Boolean, modifier: Modifier = Modifier, hint: String? = null,
    icon: Glyph? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).then(modifier).heightIn(min = 48.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (icon != null) AlphaIcon(icon, Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(label, style = AlphaStyle.label)
            if (hint != null) Muted(hint)
        }
        Switch(on, null, enabled = enabled)
    }
}

/** The one tap that permits background work for an area. A voice never gives it. [saved] is null while the phone counts the records. */
@Composable internal fun AgreementCard(area: MemoryArea, title: String?, detail: String?, provider: String?, saved: Int?, enabled: Boolean,
    allow: (includeSaved: Boolean) -> Unit, choose: (() -> Unit)?, later: (() -> Unit)?) {
    var includeSaved by rememberSaveable(area, title) { mutableStateOf(false) }
    TalkCard {
        if (title != null) CardHeading(area.icon, title, detail)
        Text(stringResource(R.string.talk_allow_ask), style = AlphaStyle.body)
        Muted(if (provider == null) stringResource(R.string.talk_no_account)
            else stringResource(R.string.talk_allow_data, stringResource(area.label), provider))
        if (saved != null && saved > 0) SwitchRow(stringResource(R.string.talk_allow_saved, saved), includeSaved, enabled) { includeSaved = it }
        AlphaButton({ allow(includeSaved) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled && provider != null) {
            Text(stringResource(R.string.talk_allow, areaOf(area)), textAlign = TextAlign.Center)
        }
        if (choose != null && later != null) FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            TextButton(choose, enabled = enabled) { Text(stringResource(R.string.talk_choose)) }
            TextButton(later, enabled = enabled) { Text(stringResource(R.string.talk_later)) }
        }
    }
}

/** The week of a day in words, or its weekday. Two readings of one weekday differ only in the week. */
@Composable private fun dayChoice(day: LocalDate, today: LocalDate): String {
    val week = WeekFields.ISO.dayOfWeek()
    return when (ChronoUnit.WEEKS.between(today.with(week, 1), day.with(week, 1))) {
        0L -> stringResource(R.string.talk_day_this_week, talkDay(day))
        1L -> stringResource(R.string.talk_day_next_week, talkDay(day))
        else -> talkDay(day, weekday = true)
    }
}

@Composable internal fun DateCard(days: List<LocalDate>, today: LocalDate, enabled: Boolean, pick: (LocalDate) -> Unit, drop: () -> Unit) {
    val weekday = days.map { it.dayOfWeek }.distinct().singleOrNull()
    TalkCard {
        CardHeading(Glyph.Calendar, if (weekday == null || days.size < 2) stringResource(R.string.talk_which_date)
            else stringArrayResource(R.array.talk_which_day)[weekday.value - 1])
        for (day in days) SecondChoice(if (weekday == null) talkDay(day, weekday = true) else dayChoice(day, today),
            Modifier.fillMaxWidth(), enabled) { pick(day) }
        TextButton(drop, Modifier.align(Alignment.CenterHorizontally), enabled) { Text(stringResource(R.string.talk_day_drop)) }
    }
}

/** A question about one item with two answers: «Это про вас?», or a guess of Alphy. */
@Composable internal fun ConfirmCard(glyph: Glyph, title: String, detail: String, note: String, yes: String, enabled: Boolean, answer: (Boolean) -> Unit) {
    TalkCard {
        CardHeading(glyph, title, detail)
        Muted(note)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            AlphaButton({ answer(true) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled) { Text(yes, textAlign = TextAlign.Center) }
            SecondChoice(stringResource(R.string.talk_no), Modifier.weight(1f), enabled) { answer(false) }
        }
    }
}

/** What Alphy did, with Undo. It stays in the chat. */
@Composable internal fun ReceiptRow(text: String, enabled: Boolean, undo: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AlphaIcon(Glyph.Check, Modifier.size(20.dp), color = AlphaStyle.colors(isSystemInDarkTheme()).success.ink)
        Text(text, Modifier.weight(1f).then(PoliteLiveRegion), style = AlphaStyle.label)
        TextButton(undo, enabled = enabled) { Text(stringResource(R.string.talk_undo)) }
    }
}

/** The page «Выбрать разделы». It covers the screen that has the card. [counts] has the saved records of each area. */
@Composable internal fun AreaPage(own: MemoryArea, provider: String?, counts: Map<MemoryArea, Int>, enabled: Boolean,
    allow: (CardChoice.Allow) -> Unit, later: () -> Unit, close: () -> Unit) {
    var on by rememberSaveable(own) { mutableStateOf(setOf(own)) }
    var includeSaved by rememberSaveable(own) { mutableStateOf(false) }
    val title = stringResource(R.string.talk_areas_title)
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize().testTag("talk_areas").semantics { paneTitle = title }) {
        Column(Modifier.safeDrawingPadding().fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.Back, stringResource(R.string.goal_back), onClick = close)
            }
            Column(Modifier.widthIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                AlphaCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(title, Modifier.semantics { heading() }, style = AlphaStyle.heading)
                        Muted(if (provider == null) stringResource(R.string.talk_no_account) else stringResource(R.string.talk_areas_data, provider))
                        for (area in personalAreas) SwitchRow(stringResource(area.label), area in on, enabled) { on = if (it) on + area else on - area }
                        val saved = on.sumOf { counts[it] ?: 0 }
                        if (saved > 0) {
                            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchRow(stringResource(R.string.talk_allow_saved, saved), includeSaved, enabled) { includeSaved = it }
                        }
                        AlphaButton({ allow(CardChoice.Allow(on, includeSaved && saved > 0)) }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                            enabled && provider != null && on.isNotEmpty()) {
                            Text(pluralStringResource(R.plurals.talk_allow_count, on.size, on.size), textAlign = TextAlign.Center)
                        }
                        TextButton(later, Modifier.align(Alignment.CenterHorizontally), enabled) { Text(stringResource(R.string.talk_later)) }
                    }
                }
            }
        }
    }
}

/** The first agreement also turns the private notices on. Then Android asks for its permission, one time. */
@Composable internal fun rememberAgreement(page: MemoryPageState, allow: (CardChoice.Allow) -> Unit): (CardChoice.Allow) -> Unit {
    val context = LocalContext.current
    val current by rememberUpdatedState(allow)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) page.changeReminders(true) }
    return remember(page, context) {
        { choice ->
            val first = page.cloudRules.areas.values.none { it.mode == CloudMode.PROACTIVE }
            current(choice)
            if (first) {
                page.changeReminders(true)
                if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

/** The number of records that an agreement would add with its switch on. Null while the phone counts. */
@Composable internal fun savedCounts(page: MemoryPageState, areas: Set<MemoryArea>): Map<MemoryArea, Int>? {
    val counts by produceState<Map<MemoryArea, Int>?>(null, page.facts, page.cloudRules.version, areas) {
        value = withContext(Dispatchers.IO) { runCatching { page.store.savedRecords(areas) }.getOrNull() }
    }
    return counts
}

/** The card of the open chat that waits for a tap in the voice mode. */
internal fun ShellViewModel.openCard() = stageEntry(snapshot.selectedId)?.takeIf { it.record == null }

/** A child can speak in the talk and can tap its screen, so the question whose words they are waits for its end. */
private fun ShellViewModel.stageEntry(chat: String?) = talkEntry(chat)?.takeUnless { it.kind == CardKind.IS_IT_YOU && it.record == null }

/** The entry that the talk shows now: a card or a receipt of the chat, or the one guess of the day. */
internal fun ShellViewModel.talkEntry(chat: String?): SuggestionEntry? {
    // The review card of a fact is the one card of the chat, so the guess waits for it.
    memoryPage.suggestions.inChat(chat)?.let { return it.takeIf { entry -> entry.fromTalk } }
    return talkGuess?.takeIf { (inside) -> inside == chat && memoryPage.suggestions.available }?.second
}

/** Shows the card of [chat] in the chat or, with [onStage], in the voice mode. Only a tap on it answers it. */
@Composable internal fun TalkCardView(model: ShellViewModel, chat: String?, onStage: Boolean) {
    val page = model.memoryPage
    val entry = if (onStage) model.stageEntry(chat) else model.talkEntry(chat)
    val answers = model.snapshot.conversations.find { it.id == chat }?.messages.orEmpty().count { it.role == "assistant" && it.status == "complete" }
    val before = remember(chat) { answers }
    LaunchedEffect(chat, answers) { if (chat != null && answers > before && entry == null) model.askGuess(chat) }
    if (entry == null) return
    val enabled = !page.suggestions.busy
    val answer = { choice: CardChoice -> model.answerCard(entry, choice) }
    val provider = page.recipient?.provider?.displayName
    val item = entry.item
    val detail = item?.date?.let { day ->
        val text = talkDay(day, weekday = true)
        item.time?.let { stringResource(R.string.talk_date_time, text, talkTime(it)) } ?: text
    } ?: stringResource(entry.area.label)
    @Composable fun Card() {
        if (entry.record != null) ReceiptRow(stringResource(when (item?.kind) {
            ItemKind.GOAL -> R.string.talk_receipt_goal
            ItemKind.CHANGE, ItemKind.STOP -> R.string.talk_receipt_changed
            else -> R.string.talk_receipt_saved
        }, entry.text), enabled) { model.undoCard(entry) }
        else when (entry.kind) {
            CardKind.AGREEMENT -> {
                val allow = rememberAgreement(page, answer)
                AgreementCard(entry.area, entry.text, detail, provider, savedCounts(page, setOf(entry.area))?.get(entry.area), enabled,
                    { allow(CardChoice.Allow(setOf(entry.area), it)) }, { model.areaCard = entry }) { answer(CardChoice.NotNow) }
            }
            CardKind.DATE -> DateCard(listOfNotNull(item?.date, item?.otherDate), LocalDate.now(), enabled, { answer(CardChoice.Day(it)) }) { answer(CardChoice.No) }
            CardKind.IS_IT_YOU -> ConfirmCard(Glyph.Profile, stringResource(R.string.talk_you), "${entry.text} · $detail",
                stringResource(R.string.talk_you_note), stringResource(R.string.talk_you_yes), enabled) { answer(if (it) CardChoice.Yes else CardChoice.No) }
            CardKind.SUGGESTION -> Unit
            CardKind.GUESS -> ConfirmCard(entry.area.icon, stringResource(R.string.talk_guess), entry.text,
                stringResource(R.string.talk_guess_note), stringResource(R.string.talk_yes), enabled) { answer(if (it) CardChoice.Yes else CardChoice.No) }
        }
    }
    if (!onStage) { Card(); return }
    // A small window or a large font keeps a part of the stage, and the card scrolls.
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 620.dp).heightIn(max = height * 0.56f).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            if (entry.kind == CardKind.AGREEMENT && entry.record == null)
                Muted("«" + stringResource(R.string.talk_voice_allow) + "»", Modifier.fillMaxWidth(), TextAlign.Center)
            Card()
        }
    }
}

/** The area page of the open card. The host draws it over its own content. */
@Composable internal fun TalkAreaPage(model: ShellViewModel) {
    val card = model.areaCard?.takeIf { it in model.memoryPage.suggestions.book.pending } ?: return
    val page = model.memoryPage
    fun close() { model.areaCard = null }
    val allow = rememberAgreement(page) { model.answerCard(card, it); close() }
    AreaPage(card.area, page.recipient?.provider?.displayName, savedCounts(page, personalAreas.toSet()).orEmpty(), !page.suggestions.busy, allow,
        { model.answerCard(card, CardChoice.NotNow); close() }, ::close)
}
