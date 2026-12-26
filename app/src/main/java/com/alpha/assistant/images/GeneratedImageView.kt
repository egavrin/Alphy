package com.alpha.assistant.images

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.alpha.assistant.tools.StoredPictureFrame
import com.alpha.assistant.tools.VectorPicture
import com.alpha.assistant.tools.VectorPictureView
import com.alpha.assistant.tools.VectorPictures
import com.alpha.assistant.tools.three.ThreeSceneAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The most height of a generated image, or [Dp.Unspecified] for the full width. The stage of the voice mode sets it, so a square image on a
 * wide stage fits the stage and its top and bottom both show (the owner's fold, 2026-12-02).
 */
internal val LocalGeneratedImageMaxHeight = compositionLocalOf { Dp.Unspecified }

@Composable
internal fun GeneratedImageView(image: GeneratedImage, modifier: Modifier = Modifier, height: Dp = LocalGeneratedImageMaxHeight.current, framed: Boolean = true) {
    val context = LocalContext.current
    if (image.asset.mime == VectorPictures.MIME) {
        val file = remember(image.asset) { ThreeSceneAssets(context).vectorFile(image.asset) } ?: return
        // The place of the picture has its own size, and the picture stays whole in it.
        if (!framed) VectorPictureView(VectorPicture(file, image.width, image.height), image.alt, modifier.fillMaxWidth().height(height))
        else StoredPictureFrame(modifier, image.width, image.height) { VectorPictureView(VectorPicture(file, image.width, image.height), image.alt, it) }
        return
    }
    val bitmap by produceState<ImageBitmap?>(null, image.asset) {
        value = withContext(Dispatchers.IO) {
            runCatching { ThreeSceneAssets(context).generatedBitmap(image.asset)?.asImageBitmap() }.getOrNull()
        }
    }
    val ratio = image.width.toFloat() / image.height
    bitmap?.let {
        if (height == Dp.Unspecified) Image(it, image.alt, modifier.fillMaxWidth().aspectRatio(ratio))
        // The height comes first, so a tall image keeps its ratio at the most height, in the middle of the width.
        else Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(it, image.alt, Modifier.heightIn(max = height).aspectRatio(ratio, matchHeightConstraintsFirst = true))
        }
    }
}
