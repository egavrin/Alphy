package com.alpha.assistant.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.alpha.assistant.R
import com.alpha.assistant.semantic.ContentBase
import org.json.JSONObject

@Composable internal fun StaticDraftDrawing(spec: ToolSpec, surfacesJson: String?, maxHeight: Dp, ids: List<String> = spec.surfaces.keys.toList(),
    label: String? = null, modifier: Modifier = Modifier) {
    if (spec.surfaces.isEmpty()) return
    if (surfacesJson == null) {
        Text(stringResource(R.string.tool_preview_drawing_unavailable), style = MaterialTheme.typography.bodySmall)
        return
    }

    val placements = remember(spec, ids) { surfacePlacements(spec.surfaces.values.filter { it.id in ids }) }
    val frames = remember(placements, surfacesJson) {
        val surfaces = JSONObject(surfacesJson)
        placements.mapNotNull { placement ->
            surfaces.optJSONObject(placement.surface.id)?.getJSONArray("commands")?.let { placement to it }
        }
    }
    val stageWidth = placements.maxOf { it.x + it.surface.width }
    val stageHeight = placements.maxOf { it.y + it.surface.height }
    val ratio = stageWidth.toFloat() / stageHeight
    val resources = LocalResources.current
    val labels = frames.joinToString("") { (_, commands) ->
        surfaceLabels(commands, unavailableImage = { label -> resources.getString(R.string.tool_image_unavailable, label) })
    }.trim()
    val drawingLabel = label ?: stringResource(R.string.tool_preview_drawing)
    val description = if (labels.isEmpty()) drawingLabel else "$drawingLabel. $labels"
    val scheme = MaterialTheme.colorScheme
    // As in the accepted app, the canvas takes the color of the card or page around it.
    val canvasBackground = LocalToolBackground.current.takeOrElse { scheme.surface }
    val roleColors = remember(scheme) { scheme.drawingRoles(canvasBackground) }
    val pictures = rememberLibraryImages(remember(surfacesJson) { JSONObject(surfacesJson) })
    // The shadow budget of each surface for its life on the screen (R8, SurfaceStyle.Budget).
    val budgets = remember { mutableMapOf<String, SurfaceStyle.Budget>() }
    val context = LocalContext.current

    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // A bound of the column also limits the drawing. In a fitted stage column the preview takes the size of the final picture (stage 6, F1),
        // and the large stage picture is drawn as NativeToolSurface draws it (Stage A, AH3).
        val stagePicture = LocalStagePicture.current
        val room = fittedPicture(constraints, if (stagePicture) Dp.Infinity else maxHeight)
        val large = stagePicture && room != null
        // The scene of a template in the stage of a chat card is open as the large picture is, as in NativeToolSurface.
        val open = large || LocalPreviewStage.current != null && spec.kitScene
        val clipBox = !open || frames.size > 1
        val width = minOf(maxWidth, (room ?: minOf(LocalPreviewStage.current ?: maxHeight, this.maxHeight)) * ratio)
        // A photo of the content base covers the large card, as in NativeToolSurface.
        val cover = if (large && frames.size == 1 && pictures.isNotEmpty())
            frames[0].let { (placement, commands) -> LibraryImages.cover(ContentBase.get(context), commands, placement.surface.width, placement.surface.height) } else null
        val canvasSize = if (large) largeCanvas(maxWidth, checkNotNull(room), ratio, cover) else Modifier.width(width).aspectRatio(ratio)
        Box(if (large) Modifier.fillMaxWidth().height(checkNotNull(room)).clipToBounds().background(canvasBackground).testTag(STAGE_PICTURE_TAG) else Modifier,
            contentAlignment = Alignment.Center) {
        Canvas(canvasSize
            .then(if (open) Modifier else Modifier.clip(MaterialTheme.shapes.medium))
            .background(canvasBackground).semantics { contentDescription = description }) {
            val canvas = drawContext.canvas.nativeCanvas
            val stage = canvas.save()
            try {
                canvas.scale(size.width / stageWidth, size.height / stageHeight)
                for ((placement, commands) in frames) {
                    val surface = placement.surface
                    val frame = canvas.save()
                    try {
                        canvas.translate(placement.x.toFloat(), placement.y.toFloat())
                        drawSurfaceFrame(canvas, surface, SurfaceStyle.styled(surface, commands, budgets.getOrPut(surface.id) { SurfaceStyle.Budget() }), surface.width.toFloat(), surface.height.toFloat(), roleColors, pictures, clipBox)
                    } finally {
                        canvas.restoreToCount(frame)
                    }
                }
            } finally {
                canvas.restoreToCount(stage)
            }
        }
        }
    }
}
