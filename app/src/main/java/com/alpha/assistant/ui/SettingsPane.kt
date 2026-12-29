package com.alpha.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.tools.three.StoredScene
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.alpha.assistant.tools.agent.GenerationSettings
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.AccessSettings
import com.alpha.assistant.capabilities.AssistantSettingsRow
import com.alpha.assistant.capabilities.HealthSettings
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Capability
import com.alpha.assistant.cloud.ProviderProfile
import com.alpha.assistant.cloud.detectProvider
import com.alpha.assistant.images.ImageModel
import com.alpha.assistant.next.Event
import com.alpha.assistant.next.EventKind
import com.alpha.assistant.next.InterestProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

internal val SettingsSplitWidth = 700.dp
private val SettingsRailWidth = 260.dp
internal val SettingsDetailWidth = 740.dp

internal enum class SettingsSection(@StringRes val label: Int, val glyph: Glyph) {
    Ai(R.string.settings_ai, Glyph.Cloud),
    Voice(R.string.settings_voice, Glyph.Mic),
    Appearance(R.string.settings_appearance, Glyph.Screen),
    Access(R.string.access, Glyph.Shield),
    Health(R.string.health_title, Glyph.Bolt),
    /** Its row opens the settings of Memory, which are a page of Memory. */
    Memory(R.string.memory_title, Glyph.Notebook),
    Data(R.string.res_privacy, Glyph.Lock),
    Interests(R.string.interests_title, Glyph.Heart),
    Updates(R.string.update_title, Glyph.Refresh),
    Licenses(R.string.settings_licenses, Glyph.Info),
}

private val settingsGroups = listOf(
    R.string.settings_group_app to listOf(SettingsSection.Ai, SettingsSection.Voice, SettingsSection.Appearance),
    R.string.settings_group_data to listOf(SettingsSection.Access, SettingsSection.Health, SettingsSection.Memory, SettingsSection.Data, SettingsSection.Interests),
    R.string.settings_group_maintenance to listOf(SettingsSection.Updates, SettingsSection.Licenses),
)

@Composable
internal fun SettingsPane(
    model: ShellViewModel,
    selected: SettingsSection?,
    hinge: IntRange?,
    select: (SettingsSection?) -> Unit,
    openUpdateInstaller: () -> Unit,
    openAccess: () -> Unit,
    guide: () -> Unit,
    bar: Boolean,
    openMenu: () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        SettingsLayout(model, selected, hinge, select, openUpdateInstaller, openAccess, guide, bar, openMenu)
    }
}

@Composable
private fun SettingsLayout(
    model: ShellViewModel,
    selected: SettingsSection?,
    hinge: IntRange?,
    select: (SettingsSection?) -> Unit,
    openUpdateInstaller: () -> Unit,
    openAccess: () -> Unit,
    guide: () -> Unit,
    bar: Boolean,
    openMenu: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).testTag("settings-pane")) {
        val split = maxWidth >= SettingsSplitWidth
        val section = selected ?: SettingsSection.Ai.takeIf { split }
        val density = LocalDensity.current
        val railWidth = if (hinge == null) SettingsRailWidth else with(density) { hinge.first.toDp() }
        val hingeWidth = if (hinge == null) 1.dp else with(density) { (hinge.last - hinge.first).toDp() }
        val back = { select(null) }
        // A page that stands alone goes to the list first, however the person opened it.
        BackHandler(!split && section != null, back)
        Column(Modifier.fillMaxSize()) {
            if (bar && (split || section == null)) ShellTopBar(stringResource(R.string.settings), openMenu, onNewChat = null, tab = false)
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (split || section == null) {
                    SettingsMenu(
                        model, section, select, split,
                        if (split) Modifier.width(railWidth).fillMaxHeight() else Modifier.fillMaxSize(),
                    )
                }
                if (split) Spacer(Modifier.width(hingeWidth).fillMaxHeight().background(colors.outlineVariant))
                if (section != null) {
                    Column(Modifier.weight(1f).fillMaxHeight().testTag("settings-detail")) {
                        if (bar) SettingsPageBar(section.label, back.takeUnless { split })
                        key(section) {
                            when (section) {
                                SettingsSection.Ai -> AiSettings(model)
                                SettingsSection.Voice -> SettingsDetail { SettingsPanel { VoiceSettingsScreen(model) } }
                                SettingsSection.Appearance -> SettingsDetail { AppearanceSettings() }
                                SettingsSection.Access -> SettingsDetail { AccessSettings(model.tools.networkAccessHost, model.tools::hidden) }
                                SettingsSection.Health -> SettingsDetail { HealthSettings() }
                                SettingsSection.Memory -> Unit
                                SettingsSection.Data -> SettingsDetail { DataSettings(model, openAccess, guide) }
                                SettingsSection.Interests -> SettingsDetail { InterestsSettings(model.interests) }
                                SettingsSection.Updates -> SettingsDetail { SettingsPanel { UpdateSettings(model.updates, openUpdateInstaller) } }
                                SettingsSection.Licenses -> SettingsDetail { LicenseSettings() }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The title of a page of Settings. A page beside the list has no arrow, because the list stays in view. */
@Composable
private fun SettingsPageBar(@StringRes title: Int, back: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) GlyphButton(Glyph.Back, stringResource(R.string.goal_back), onClick = back)
        Text(stringResource(title), Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge, maxLines = 2)
    }
}

@Composable
private fun SettingsMenu(model: ShellViewModel, selected: SettingsSection?, select: (SettingsSection) -> Unit, split: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.testTag("settings-menu")
            .background(if (split) colors.surfaceContainerLow else colors.background)
            .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NameSettings(model)
        SettingsPanel { AssistantSettingsRow() }
        for ((title, sections) in settingsGroups) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(title), Modifier.padding(start = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Column(Modifier.clip(AlphaStyle.block).background(if (split) Color.Transparent else colors.surface)) {
                    for (section in sections) {
                        if (!split && section != sections.first()) HorizontalDivider(color = colors.outlineVariant)
                        val active = selected == section
                        val shape = AlphaStyle.block
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = if (split) 54.dp else 59.dp)
                                .clip(shape).background(if (active) colors.primaryContainer else Color.Transparent)
                                .selectable(active, role = Role.Button) { select(section) }.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val foreground = if (active) colors.primary else colors.onSurface
                            AlphaIcon(section.glyph, color = foreground)
                            Text(stringResource(section.label), Modifier.weight(1f), color = foreground)
                            AlphaIcon(Glyph.Chevron)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDetail(
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = SettingsDetailWidth + 40.dp).fillMaxWidth()
                .verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
        }
    }
}

/** P3 of the next-step plan: the events of the profile of interests, newest first, and the delete of all of them. */
@Composable
private fun InterestsSettings(profile: InterestProfile) {
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    val events by produceState<List<Event>?>(null, version) { value = profile.events(renew = false).asReversed() }
    var confirm by remember { mutableStateOf(false) }
    Text(stringResource(R.string.interests_intro))
    val list = events ?: return
    if (list.isEmpty()) Text(stringResource(R.string.interests_empty))
    for (event in list.take(INTEREST_ROWS)) Text(stringResource(R.string.interests_event, stringResource(kindLabel(event.kind)), event.text))
    if (list.isNotEmpty()) TextButton({ confirm = true }) { Text(stringResource(R.string.interests_delete)) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(stringResource(R.string.interests_delete_title)) },
        text = { Text(stringResource(R.string.interests_delete_text)) },
        confirmButton = {
            TextButton(onClick = { confirm = false; scope.launch { profile.clear(); version++ } }) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } })
}

/** The newest events that the page lists. */
private const val INTEREST_ROWS = 200

@StringRes
private fun kindLabel(kind: EventKind) = when (kind) {
    EventKind.QUESTION -> R.string.interests_question
    EventKind.OFFER -> R.string.interests_offer
    EventKind.TAKEN -> R.string.interests_taken
    EventKind.REFUSED -> R.string.interests_refused
    EventKind.NO_ANSWER -> R.string.interests_no_answer
    EventKind.LOST -> R.string.interests_lost
    EventKind.VIEW -> R.string.interests_view
    EventKind.ACTION -> R.string.interests_action
}

/**
 * The licences of the content of the app (views plan R8): the credit of the textures of the stored scenes of the content base, and the
 * licence of three.js (assets/threejs/THREE-LICENSE.txt), the Silero voice, GigaAM, Silero VAD, ONNX Runtime, mmBERT-small, and Laya (assets/licenses). CC BY 4.0 and CC BY-NC-SA 4.0
 * need a visible credit.
 */
@Composable
private fun LicenseSettings() {
    val context = LocalContext.current
    val credits by produceState(emptyList<StoredScene.Credit>()) {
        value = withContext(Dispatchers.IO) { StoredScene.credits(ContentBase.get(context)) }
    }
    val three by produceState("") {
        value = withContext(Dispatchers.IO) { context.assets.open("threejs/THREE-LICENSE.txt").use { it.readBytes().decodeToString() } }
    }
    SettingsPanel {
        Text(stringResource(R.string.settings_licenses_textures), style = MaterialTheme.typography.titleSmall)
        for (credit in credits) Text(if (credit.photo) stringResource(R.string.settings_licenses_credit_invented, credit.credit, credit.link)
            else stringResource(R.string.settings_licenses_credit, credit.credit, credit.link))
    }
    SettingsPanel {
        Text(stringResource(R.string.settings_licenses_three), style = MaterialTheme.typography.titleSmall)
        Text(three, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // The Silero voice (CC BY-NC-SA 4.0 needs the credit and the licence), the speech recognition models (MIT), and their runtime.
    for ((title, file) in listOf(R.string.settings_licenses_silero to "licenses/silero-models.txt", R.string.settings_licenses_gigaam to "licenses/gigaam.txt",
        R.string.settings_licenses_silero_vad to "licenses/silero-vad.txt", R.string.settings_licenses_onnx to "licenses/onnxruntime.txt",
        R.string.settings_licenses_mmbert to "licenses/mmbert.txt", R.string.settings_licenses_laya to "licenses/laya.txt")) {
        val license by produceState("", file) {
            value = withContext(Dispatchers.IO) { context.assets.open(file).use { it.readBytes().decodeToString() } }
        }
        SettingsPanel {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AppearanceSettings() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var mode by remember(context) { mutableStateOf(AppearanceMode.read(context)) }
    SettingsPanel {
        SettingsHeading(R.string.settings_theme)
        Column(Modifier.selectableGroup()) {
            AppearanceMode.entries.forEach { option ->
                val selected = mode == option
                val label = when (option) {
                    AppearanceMode.System -> R.string.settings_theme_system
                    AppearanceMode.Light -> R.string.settings_theme_light
                    AppearanceMode.Dark -> R.string.settings_theme_dark
                }
                SettingsRadioRow(selected, {
                    option.select(context)
                    mode = option
                }) {
                    Text(stringResource(label))
                    if (option == AppearanceMode.System) {
                        Text(stringResource(R.string.settings_theme_system_description),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** One row of a selectableGroup: a 48 dp radio target that TalkBack reads with its text. A tap on the selected row does nothing. */
@Composable
private fun SettingsRadioRow(selected: Boolean, select: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton) { if (!selected) select() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Column(content = content)
    }
}

@Composable
internal fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    AlphaCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AlphaStyle.space3), verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2), content = content)
    }
}

@Composable
internal fun SettingsHeading(
    @StringRes label: Int,
    style: TextStyle = MaterialTheme.typography.titleMedium,
) {
    Text(stringResource(label), Modifier.semantics { heading() }, style = style)
}

@Composable
internal fun SettingsDisclosure(@StringRes label: Int, content: @Composable () -> Unit) =
    SettingsDisclosure(stringResource(label), content = content)

@Composable
internal fun SettingsDisclosure(label: String, detail: String? = null, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        HorizontalDivider()
        TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(label)
                if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            AlphaIcon(Glyph.Chevron, Modifier.rotate(if (expanded) -90f else 90f), accent = true)
        }
        if (expanded) content()
    }
}

@Composable
internal fun NameSettings(model: ShellViewModel) {
    val label = stringResource(R.string.settings_name_label)
    AlphaField(value = model.snapshot.userName, onValueChange = model::setUserName, label = { Text(label) },
        supportingText = { Text(stringResource(R.string.settings_name_hint)) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label })
}

@Composable
private fun AiSettings(model: ShellViewModel) {
    val scroll = rememberScrollState()
    SettingsDetail(scroll) {
        AiKeyPanel(model, scroll)
        ModelSettings(model)
        GenerationPanel(model.accountProvider)
    }
}

/** «Модели»: the curated models of the account provider (spec 14.8). Only «Настройки» shows it, not the first-run flow (spec 14.1). */
@Composable
private fun ModelSettings(model: ShellViewModel) {
    val provider = model.accountProvider ?: return
    val capabilities = provider.profile.capabilities
    val models = model.models
    val images = model.imageGeneration.settings
    SettingsDisclosure(R.string.ai_models) {
        // A key of a different provider resets the choices (spec 6.7), so the rows read the store again for each provider.
        key(provider) {
            // The start padding of the title button, so the groups align under «Модели».
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                var chat by remember { mutableStateOf(models.chat(provider)) }
                SettingsChoice(R.string.ai_models_chat, provider.profile.chatModels, chat, { it }) {
                    models.selectChat(provider, it)
                    chat = it
                }
                if (Capability.IMAGES in capabilities) {
                    // From the known provider, so the composition reads no key.
                    var image by remember { mutableStateOf(images.model(provider)) }
                    SettingsChoice(R.string.ai_models_images, images.models(provider), image, ImageModel::title) {
                        images.select(it)
                        image = it
                    }
                }
            }
        }
    }
}

/** One group of radio choices, such as a group of «Модели». A single option is text, because it offers no choice. */
@Composable
internal fun <T> SettingsChoice(@StringRes title: Int, options: List<T>, selected: T?, label: (T) -> String, select: (T) -> Unit) {
    Column {
        SettingsHeading(title, MaterialTheme.typography.titleSmall)
        if (options.size == 1) Text(label(options.single()), Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
        else Column(Modifier.selectableGroup()) {
            for (option in options) SettingsRadioRow(option == selected, { select(option) }) { Text(label(option)) }
        }
    }
}

/**
 * The screenshot review is off by default, because it adds one model step to each new app.
 * The plan step row shows only for an OpenAI account, the provider that the plan step was measured with.
 */
@Composable
private fun GenerationPanel(provider: AiProvider?) {
    val context = LocalContext.current
    val settings = remember(context) { GenerationSettings(context) }
    SettingsPanel {
        SettingsSwitch(R.string.settings_screenshot_review, R.string.settings_screenshot_review_hint, settings.screenshotReview) {
            settings.screenshotReview = it
        }
        if (provider == AiProvider.OPENAI) SettingsSwitch(R.string.settings_plan_step, R.string.settings_plan_step_hint, settings.planStep(AiProvider.OPENAI)) {
            settings.setPlanStep(AiProvider.OPENAI, it)
        }
    }
}

/** A switch row and one line of text under it. The row shows [stored] when it enters the screen, and [store] keeps each change. */
@Composable
private fun SettingsSwitch(@StringRes title: Int, @StringRes hint: Int, stored: Boolean, store: (Boolean) -> Unit) {
    var enabled by remember { mutableStateOf(stored) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(enabled, role = Role.Switch) { value ->
        store(value)
        enabled = value
    }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = null)
    }
    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The key status, entry, provider, consent text, functions, and actions. «Настройки» and the first-run flow show the same panel. */
@Composable
internal fun AiKeyPanel(model: ShellViewModel, scroll: ScrollState) {
    val status = model.keyStatus
    val colors = MaterialTheme.colorScheme
    // remember, not rememberSaveable, so a recreation clears the typed key.
    var key by remember { mutableStateOf("") }
    // The provider for the typed key: the prefix guess or the user's choice (spec 6.4).
    var typedProvider by remember { mutableStateOf<AiProvider?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var helpFailed by remember { mutableStateOf<String?>(null) }
    var shownStatus by remember { mutableStateOf(status) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(status) {
        // A failed check returns to the same status, so the message under the button stays in view.
        if (status == KeyStatus.Verifying) return@LaunchedEffect
        val previous = shownStatus
        shownStatus = status
        if (previous != KeyStatus.Checking && previous != status) scroll.animateScrollTo(0)
    }
    // «Использовать» on a found-key card gives the old key and the provider of its store one time (decision 2).
    val legacyEntry = model.legacyEntry
    val saveInView = remember { BringIntoViewRequester() }
    var saveSize by remember { mutableStateOf(IntSize.Zero) }
    // The gap under the button comes into view too, so the button does not touch the edge of the scroll area.
    val saveGap = with(LocalDensity.current) { 12.dp.toPx() }
    LaunchedEffect(legacyEntry) {
        if (legacyEntry == null) return@LaunchedEffect
        key = legacyEntry.key
        typedProvider = legacyEntry.provider
        model.takeLegacyEntry()
        scope.launch {
            // One frame composes the provider field and the open consent, and the next starts after their layout.
            repeat(2) { withFrameNanos {} }
            // The save button comes into view with the end of the consent above it, as a save brings the status line into view.
            saveInView.bringIntoView(Rect(0f, 0f, saveSize.width.toFloat(), saveSize.height + saveGap))
        }
    }
    val verifying = status == KeyStatus.Verifying
    val entry = status == KeyStatus.Missing || status == KeyStatus.Ready || verifying
    val typing = entry && key.isNotBlank()
    val provider = if (typing) typedProvider else model.accountProvider
    LegacyKeyCard(model)
    SettingsPanel {
        when (status) {
            KeyStatus.Ready -> StatusLine(Glyph.Check, colors.primary, stringResource(R.string.key_ready), PoliteLiveRegion)
            KeyStatus.Unreadable -> StatusLine(Glyph.Close, colors.error, stringResource(R.string.key_unreadable), PoliteLiveRegion)
            else -> StatusLine(Glyph.Cloud, colors.onSurfaceVariant, stringResource(when (status) {
                KeyStatus.Missing -> R.string.key_missing
                KeyStatus.Verifying -> R.string.key_verifying
                else -> R.string.key_checking
            }), PoliteLiveRegion)
        }
        model.keyNotice?.let { StatusLine(Glyph.Cloud, colors.onSurfaceVariant, it, PoliteLiveRegion) }
        if (entry) {
            val label = stringResource(R.string.key_label)
            AlphaField(value = key, onValueChange = { value ->
                // Only a changed guess replaces the provider, so a choice that the user made stays through edits (spec 6.4).
                val guess = detectProvider(key)
                val next = detectProvider(value)
                if (next != guess) typedProvider = next ?: typedProvider.takeIf { it != guess }
                key = value
            }, label = { Text(label) }, placeholder = { Text(stringResource(R.string.key_placeholder)) },
                supportingText = { Text(stringResource(R.string.key_supporting)) }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, enabled = !verifying,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label })
            if (typing) ProviderChoice(typedProvider, enabled = !verifying) { typedProvider = it }
            // The person consents with the button, so one line above it says who gets what. The disclosure under the button has all of it.
            if (typing || status != KeyStatus.Ready) Text(stringResource(R.string.consent_short, provider?.displayName ?: stringResource(R.string.settings_ai)),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (status != KeyStatus.Checking) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val idle = !model.keyBusy
            when (status) {
                KeyStatus.Unreadable -> AlphaButton(onClick = { confirmDelete = true }, enabled = idle) { Text(stringResource(R.string.key_delete)) }
                else -> {
                    val chosen = typedProvider
                    val save = {
                        if (chosen != null) model.saveKey(key, chosen) { saved ->
                            if (!saved) return@saveKey
                            key = ""
                            typedProvider = null
                            // A replaced key keeps the Ready status, so the save itself shows the status line and its notice.
                            scope.launch { scroll.animateScrollTo(0) }
                        }
                    }
                    // A disabled button names its reason for TalkBack. The same text shows on screen.
                    val reason = when {
                        verifying -> stringResource(R.string.key_verifying)
                        typing && chosen == null -> stringResource(R.string.key_provider_choose)
                        else -> null
                    }
                    val modifier = Modifier.bringIntoViewRequester(saveInView).onSizeChanged { saveSize = it }.semantics { reason?.let { stateDescription = it } }
                    val enabled = idle && typing && chosen != null
                    val text = @Composable { Text(stringResource(R.string.consent_and_save)) }
                    if (model.accountProvider == null) AlphaButton(onClick = save, modifier, enabled = enabled) { text() }
                    else AlphaButton(onClick = save, modifier, enabled = enabled, outlined = true) { text() }
                }
            }
        }
        model.keyFailure?.let { StatusLine(Glyph.Close, colors.error, it, PoliteLiveRegion) }
        if (provider != null) SettingsDisclosure(stringResource(R.string.ai_disclosure, provider.displayName)) { ConsentText(provider) }
        if (entry && model.accountProvider == null) {
            KeyGuide { helpFailed = it }
            helpFailed?.let { StatusLine(Glyph.Close, colors.error, stringResource(R.string.key_help_failed, it), PoliteLiveRegion) }
        }
        if (provider != null) AvailableFunctions(model, provider)
        if (model.accountProvider != null) TextButton(onClick = { confirmDelete = true }, enabled = !model.keyBusy) { Text(stringResource(R.string.key_delete)) }
    }
    SettingsPanel {
        SettingsHeading(R.string.ai_other_services)
        for (service in listOf(model.exaKey, model.typesafeKey, model.elevenKey)) ServiceKeyRow(service)
    }
    SettingsPanel {
        SettingsHeading(R.string.store_title)
        StoreAddressField(model)
        ServiceKeyRow(model.storeKey)
    }
    val dismissDelete = { confirmDelete = false }
    if (confirmDelete) AlertDialog(onDismissRequest = dismissDelete, title = { Text(stringResource(R.string.key_delete_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.key_delete_text)) } },
        confirmButton = {
            TextButton(onClick = {
                model.clearKey()
                dismissDelete()
            }) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = dismissDelete) { Text(stringResource(R.string.cancel)) } })
}

/**
 * «Адрес хранилища» (A1): the base URL of the Content Store. The field keeps what the person types, and an address that the store rule refuses
 * says why under the field. The next spoken request takes it.
 */
@Composable
private fun StoreAddressField(model: ShellViewModel) {
    val settings = model.voice.settings
    var text by remember(settings) { mutableStateOf(settings.storeAddress) }
    val label = stringResource(R.string.store_address)
    val wrong = text.isNotBlank() && com.alpha.assistant.store.StoreAddress.base(text) == null
    AlphaField(value = text, onValueChange = { text = it; settings.storeAddress = it }, label = { Text(label) }, singleLine = true, isError = wrong,
        supportingText = { Text(stringResource(if (wrong) R.string.store_address_invalid else R.string.store_address_hint)) },
        modifier = Modifier.fillMaxWidth().testTag("store_address").semantics { contentDescription = label })
}

/**
 * A service key beside the AI key (the Exa key of the web search, spec 7.7, and the Typesafe key of Jev, E11): one row with its state, which
 * opens its field with the consent line, and its save and delete actions. The field never shows the stored key. The AI key and each service key are independent.
 */
@Composable
private fun ServiceKeyRow(key: ServiceKey) {
    val colors = MaterialTheme.colorScheme
    val texts = key.texts
    // remember, not rememberSaveable, so a recreation clears the typed key.
    var value by remember { mutableStateOf("") }
    val saved = key.saved ?: return
    val idle = !key.busy
    SettingsDisclosure(stringResource(texts.title), detail = stringResource(if (saved) R.string.service_key_added else R.string.service_key_absent)) {
        Column(verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2)) {
            if (saved) StatusLine(Glyph.Check, colors.primary, stringResource(texts.ready), PoliteLiveRegion)
            else StatusLine(Glyph.Cloud, colors.onSurfaceVariant, stringResource(texts.missing), PoliteLiveRegion)
            val label = stringResource(texts.label)
            AlphaField(value = value, onValueChange = { value = it }, label = { Text(label) }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, enabled = idle,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label })
            Text(stringResource(texts.consent), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlphaButton(onClick = { key.save(value) { if (it) value = "" } }, enabled = idle && value.isNotBlank(), outlined = true) {
                    Text(stringResource(texts.save))
                }
                if (saved) TextButton(onClick = key::clear, enabled = idle) { Text(stringResource(texts.delete)) }
            }
            key.message?.let { StatusLine(Glyph.Close, colors.error, it, PoliteLiveRegion) }
        }
    }
}

/** A card for each old key store that holds a key, DeepSeek first (spec 14.6). «Удалить» always shows, so an old key never stays out of sight. */
@Composable
internal fun LegacyKeyCard(model: ShellViewModel) {
    val found = model.legacyKeys
    val texts = mapOf(
        AiProvider.DEEPSEEK to (R.string.legacy_deepseek to R.string.legacy_deepseek_use),
        AiProvider.OPENROUTER to (R.string.legacy_openrouter to R.string.legacy_openrouter_use),
    )
    // An unreadable account also hides the key field, so the old key could not go into it.
    val usable = model.accountProvider == null && model.keyStatus != KeyStatus.Unreadable
    val idle = !model.keyBusy
    for (provider in found) SettingsPanel {
        val (title, use) = texts.getValue(provider)
        SettingsHeading(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (usable) AlphaButton(onClick = { model.useLegacyKey(provider) }, enabled = idle) { Text(stringResource(use)) }
            AlphaButton(onClick = { model.clearLegacyKey(provider) }, enabled = idle, outlined = true) { Text(stringResource(R.string.legacy_delete)) }
        }
    }
    model.legacyFailure?.let { StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, it, PoliteLiveRegion) }
}

@Composable
private fun ProviderChoice(selected: AiProvider?, enabled: Boolean, select: (AiProvider) -> Unit) =
    // Four segments wrap their labels at 360 dp, so the control is a menu (spec 18).
    MenuChoice(stringResource(R.string.key_provider), AiProvider.entries, selected, { it.displayName }, enabled, "ai-provider",
        stringResource(R.string.key_provider_choose).takeIf { selected == null }, select = select)

/**
 * One settings row that shows its [label] and the chosen value, and opens a Material 3 menu of [options]. A screen reader hears the label,
 * the role of a drop-down list, and the value as its state (Alpha 51, R5). An option that is not [usable] shows disabled in the menu.
 */
@Composable
internal fun <T> MenuChoice(label: String, options: List<T>, selected: T?, text: (T) -> String, enabled: Boolean, tag: String,
    supporting: String? = null, usable: (T) -> Boolean = { true }, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val value = selected?.let(text).orEmpty()
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it }) {
        AlphaField(value = value, onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded && enabled) },
            supportingText = supporting?.let { { Text(it) } },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled).fillMaxWidth().testTag(tag)
                .semantics {
                    contentDescription = label
                    role = Role.DropdownList
                    if (value.isNotEmpty()) stateDescription = value
                })
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) }, enabled = usable(option), contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding, onClick = {
                    select(option)
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun ConsentText(provider: AiProvider) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val style = MaterialTheme.typography.bodyMedium
        Text(stringResource(R.string.consent_text, provider.displayName, stringResource(R.string.access_title)), style = style)
        if (provider == AiProvider.OPENROUTER) Text(stringResource(R.string.consent_openrouter), style = style)
        // The voice mode exists only with OpenAI, and GPT-Live hears the microphone.
        if (provider == AiProvider.OPENAI) Text(stringResource(R.string.consent_voice_input), style = style)
    }
}

/** «Что доступно»: the rows come from the provider capabilities, so they show before the key check (spec 14.3). */
@Composable
private fun AvailableFunctions(model: ShellViewModel, provider: AiProvider) {
    val capabilities = provider.profile.capabilities
    HorizontalDivider()
    SettingsHeading(R.string.ai_available)
    Column {
        if (Capability.CHAT in capabilities) FunctionRow(R.string.ai_feature_chat, available = true)
        if (Capability.VISION in capabilities) FunctionRow(R.string.ai_feature_vision, stringResource(R.string.ai_feature_vision_detail), available = true)
        // The search runs through Exa for each provider, so its key decides.
        val search = model.exaKey.saved
        if (Capability.SEARCH in capabilities) FunctionRow(R.string.ai_feature_search,
            stringResource(R.string.ai_feature_search_key).takeIf { search == false }, available = search == true)
        if (Capability.IMAGES in capabilities) ImageSwitchRow(model, provider)
        else FunctionRow(R.string.ai_feature_images, stringResource(R.string.ai_feature_images_unavailable, provider.displayName))
        // The composer microphone: GigaAM recognizes the speech on the phone for every provider (the voice screen decision of 2026-12-03).
        FunctionRow(R.string.capability_voice_input, stringResource(R.string.capability_voice_input_phone), available = true)
    }
}

@Composable
private fun FunctionRow(@StringRes title: Int, detail: String? = null, available: Boolean = false, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title))
            if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (available) AlphaIcon(Glyph.Check, accent = true)
        trailing()
    }
}

/** The image switch of spec 11.4. Only the saved account generates images, so the switch of a typed key stays off. */
@Composable
private fun ImageSwitchRow(model: ShellViewModel, provider: AiProvider) {
    val settings = model.imageGeneration.settings
    val scope = rememberCoroutineScope()
    val account = provider == model.accountProvider
    var enabled by remember(account) { mutableStateOf(account && settings.enabled) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    val label = stringResource(R.string.image_enable)
    FunctionRow(R.string.ai_feature_images, stringResource(R.string.ai_feature_images_paid)) {
        Switch(checked = enabled, enabled = account && !busy, modifier = Modifier.semantics { contentDescription = label }, onCheckedChange = { value ->
            busy = true
            failure = false
            scope.launch {
                try {
                    val (result, on) = withContext(Dispatchers.IO) { settings.setEnabled(value).let { it to (settings.enabled && settings.available) } }
                    enabled = on
                    failure = result.isFailure
                } finally { busy = false }
            }
        })
    }
    if (failure) Text(stringResource(R.string.key_save_failed), color = MaterialTheme.colorScheme.error)
}

private val KEY_GUIDE_ORDER = listOf(AiProvider.OPENROUTER, AiProvider.OPENAI, AiProvider.DEEPSEEK, AiProvider.ANTHROPIC)

/** «Где взять ключ»: each provider name links to its key page and is followed by the functions that it lacks (spec 14.10). */
@Composable
internal fun KeyGuide(onOpenFailed: (url: String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val linkStyles = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    Column {
        Text(stringResource(R.string.key_help), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        for (provider in KEY_GUIDE_ORDER) {
            val page = provider.profile.keyPage
            val gap = keyGuideGaps(provider.profile).firstOrNull()?.let { stringResource(R.string.key_guide_without_one, stringResource(it)) }
                ?: stringResource(R.string.key_guide_all)
            val open = { if (runCatching { uriHandler.openUri(page) }.isFailure) onOpenFailed(page) }
            // The whole row opens the link, so its touch target is at least 48 dp (decision 5). TalkBack reads the row with the provider name.
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = open).padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart) {
                // A large font has no room for the gap text beside the name, so it goes to the next line.
                FlowRow {
                    Text(buildAnnotatedString {
                        withLink(LinkAnnotation.Url(page, linkStyles) { open() }) { append(provider.displayName) }
                        append(" — ")
                    }, Modifier.alignByBaseline())
                    Text(gap, Modifier.alignByBaseline())
                }
            }
        }
    }
}

/** The string IDs of the functions that a provider lacks, in guide order. */
internal fun keyGuideGaps(profile: ProviderProfile): List<Int> = listOfNotNull(
    R.string.key_guide_images.takeIf { Capability.IMAGES !in profile.capabilities },
)
