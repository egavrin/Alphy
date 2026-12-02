package com.alpha.assistant.images

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.alpha.assistant.tools.three.ThreeSceneAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The most height of a generated image, or [Dp.Unspecified] for the full width. The stage of the voice mode sets it, so a square image on a
 * wide stage fits the stage and its top and bottom both show (the owner's fold, 2026-12-02).
 */
internal val LocalGeneratedImageMaxHeight = compositionLocalOf { Dp.Unspecified }

@Composable
internal fun GeneratedImageView(image: GeneratedImage, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, image.asset) {
        value = withContext(Dispatchers.IO) {
            runCatching { ThreeSceneAssets(context).generatedBitmap(image.asset)?.asImageBitmap() }.getOrNull()
        }
    }
    val ratio = image.width.toFloat() / image.height
    val maxHeight = LocalGeneratedImageMaxHeight.current
    bitmap?.let {
        if (maxHeight == Dp.Unspecified) Image(it, image.alt, modifier.fillMaxWidth().aspectRatio(ratio))
        // The height comes first, so a tall image keeps its ratio at the most height, in the middle of the width.
        else Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(it, image.alt, Modifier.heightIn(max = maxHeight).aspectRatio(ratio, matchHeightConstraintsFirst = true))
        }
    }
}
