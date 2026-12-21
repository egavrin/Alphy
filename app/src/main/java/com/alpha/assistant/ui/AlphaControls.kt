package com.alpha.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

@Composable
internal fun AlphaCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer, contentColor = scheme.onSurface)
    val border = BorderStroke(1.dp, scheme.outlineVariant)
    if (onClick == null) Card(modifier, shape = AlphaStyle.card, colors = colors, border = border, content = content)
    else Card(onClick, modifier, shape = AlphaStyle.card, colors = colors, border = border, content = content)
}

/** Standard actions keep Material's click handling, ripple, semantics and minimum touch target. */
@Composable
internal fun AlphaButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    outlined: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (outlined) AlphaStyle.block else AlphaStyle.pill
    val interactions = remember { MutableInteractionSource() }
    val focused = interactions.collectIsFocusedAsState()
    Button(
        onClick = onClick,
        modifier = modifier.drawBehind {
            if (focused.value) {
                // A 2 dp ring with a 3 dp gap, outside the button so focus never moves its neighbors.
                val outset = 4.dp.toPx()
                val bounds = Size(size.width + 2 * outset, size.height + 2 * outset)
                translate(-outset, -outset) {
                    drawOutline(shape.createOutline(bounds, layoutDirection, this), colors.primary, style = Stroke(2.dp.toPx()))
                }
            }
        },
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (outlined) colors.surfaceContainer else colors.primary,
            contentColor = if (outlined) colors.onSurface else colors.onPrimary,
            disabledContainerColor = colors.surfaceVariant,
            disabledContentColor = colors.onSurfaceVariant,
        ),
        border = if (outlined) BorderStroke(1.dp, colors.outlineVariant) else null,
        elevation = null,
        contentPadding = contentPadding,
        interactionSource = interactions,
        content = content,
    )
}
