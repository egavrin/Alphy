package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.RussianHyphenation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** True when [text] holds an emoji: a pictograph, a flag, or a keycap (C5 of docs/superpowers/specs/2026-11-30-style-system-design.md). */
internal fun hasEmoji(text: String): Boolean = text.codePoints().anyMatch {
    UCharacter.hasBinaryProperty(it, UProperty.EXTENDED_PICTOGRAPHIC) || UCharacter.hasBinaryProperty(it, UProperty.REGIONAL_INDICATOR) || it == KEYCAP || it == EMOJI_FORM
}
private const val KEYCAP = 0x20E3
private const val EMOJI_FORM = 0xFE0F

/**
 * The sign of a thing of a list or a comparison (C5): the id of the ready picture of the base by its [name], or null, and the text that stands
 * for it: its [sign] when it holds no emoji, else [fallback] (the number of the item, or the first letter of the name). The base finds the
 * picture in its index with no search call.
 */
internal fun thingSign(base: ContentBase, name: String, sign: String, fallback: String): Pair<String?, String> =
    base.pictureNamed(name) to (sign.trim().takeUnless { it.isEmpty() || hasEmoji(it) } ?: fallback)

/**
 * The signs of the things of one list or one comparison, each as (name, sign, fallback), in one kind for the whole list: a list never mixes
 * pictures and chips. The ready pictures show when each thing has one and no thing has a text sign of its own. A text sign of the model, such
 * as a year, is information, so a picture never takes its place (the dates list of the stage 3 sheets, where two of four items lost their year).
 */
internal fun thingSigns(base: ContentBase, things: List<Triple<String, String, String>>): List<Pair<String?, String>> {
    val signs = things.map { (name, sign, fallback) -> thingSign(base, name, sign, fallback) }
    val own = things.any { (_, sign, fallback) -> sign.trim().let { it.isNotEmpty() && !hasEmoji(it) && it != fallback } }
    return if (own || signs.any { it.first == null }) signs.map { null to it.second } else signs
}

/** The ready picture [id] of the base in a box of [side], decoded off the main thread. The box keeps its size while the picture loads. */
@Composable internal fun ThingPicture(id: String, side: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, id) { value = withContext(Dispatchers.IO) { LibraryImages.load(context, id) } }
    Box(modifier.size(side).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.size(side), contentScale = ContentScale.Fit) }
    }
}

/** The narrowest card of a list: a label of 12 letters in the small label style still fits it on one line. */
private val ITEM_CARD = 88.dp
/** The side of a ready picture on a card of a list. */
private val ITEM_PICTURE = 40.dp
/** The side of the sign chip of a card (target `.step .k`: 24 px high). */
private val SIGN_CHIP = 24.dp

/**
 * The fill and the text color of the sign chip of a card of a list, chosen ([on]) or not: opaque role pairs that read at 4.5 to 1 in both themes
 * (StyleSheetTest). The chip of a chosen card was the label color at 22 % on the accent, 3.96 to 1 in the light theme (Alpha 54, S3).
 */
internal fun signChipColors(scheme: ColorScheme, on: Boolean): Pair<Color, Color> =
    if (on) scheme.primaryContainer to scheme.onPrimaryContainer else scheme.surfaceVariant to scheme.onSurfaceVariant

/**
 * The cards of a list (the kit form items, C4): every item is a card with its ready picture or its sign (C5) over its label. The cards stand in
 * one row when the width of the control holds them all, else in rows of near-equal counts, so 4 cards are 2 + 2 and 6 cards are 3 + 3 on a phone.
 * The chosen card is filled with the accent. The caption under the control shows the text of the chosen item.
 */
@Composable internal fun NativeItemCards(label: String, options: List<JSONObject>, signs: JSONArray?, enabled: Boolean, modifier: Modifier,
    selected: (Any) -> Boolean, choose: (Any) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val shown = remember(options, signs) {
        val base = ContentBase.get(context)
        thingSigns(base, options.mapIndexed { index, option -> Triple(option.getString("text"), signs?.optString(index).orEmpty(), "${index + 1}") })
    }
    // A list with a ready picture gives each sign the room of a picture, so the labels of a row stand on one line.
    val signRoom = if (shown.any { it.first != null }) ITEM_PICTURE else SIGN_CHIP
    // More than four cards take the small label (target `.steps.many`).
    val labelStyle = if (options.size > 4) MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.labelLarge
    BoxWithConstraints(modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = label; isTraversalGroup = true }) {
        val gap = AlphaStyle.space1
        val fit = ((maxWidth + gap) / (ITEM_CARD + gap)).toInt().coerceIn(1, options.size.coerceAtLeast(1))
        val rows = (options.size + fit - 1) / fit
        val columns = (options.size + rows - 1) / rows.coerceAtLeast(1)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            options.indices.chunked(columns.coerceAtLeast(1)).forEach { row ->
                // The cards of a row take the height of the highest one.
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { index ->
                        val option = options[index]
                        val value = option.get("value")
                        val on = selected(value)
                        val (picture, sign) = shown[index]
                        val ink = (if (on) scheme.onPrimary else scheme.onSurface).let { if (enabled) it else it.copy(alpha = 0.38f) }
                        Surface(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).selectable(on, enabled = enabled, role = Role.RadioButton) { choose(value) },
                            shape = AlphaStyle.block, color = if (on) scheme.primary else scheme.surfaceContainer, contentColor = ink,
                            border = BorderStroke(1.dp, if (on) scheme.primary else scheme.outlineVariant)) {
                            Column(Modifier.padding(PaddingValues(horizontal = if (options.size > 4) 2.dp else 6.dp, vertical = 10.dp)),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (picture != null) ThingPicture(picture, ITEM_PICTURE)
                                else Box(Modifier.heightIn(min = signRoom), contentAlignment = Alignment.Center) {
                                    val (chip, chipInk) = signChipColors(scheme, on)
                                    Box(Modifier.heightIn(min = SIGN_CHIP).widthIn(min = SIGN_CHIP)
                                        .background(chip, AlphaStyle.pill)
                                        .padding(horizontal = AlphaStyle.space1).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                                        // A long sign gets smaller down to the floor, then takes a second line at a space: no cut (the text check at 360 dp).
                                        Text(sign, style = MaterialTheme.typography.labelSmall, color = if (on && !enabled) chipInk.copy(alpha = 0.38f) else chipInk, maxLines = 2,
                                            textAlign = TextAlign.Center,
                                            overflow = TextOverflow.Ellipsis, autoSize = WholeWordAutoSize(AlphaStyle.fitFloor, MaterialTheme.typography.labelSmall.fontSize, oneLineFirst = true))
                                    }
                                }
                                Text(option.getString("text"), style = labelStyle.merge(RussianHyphenation), color = ink, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
