package com.alpha.assistant.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.tools.DIALOGUE_WIDE_DP
import com.alpha.assistant.tools.WebPhoto
import com.alpha.assistant.tools.photoBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * The photo card of one spoken screen request (photo card plan, R2): the web photos in the order in which they arrive, the shown photo, and
 * gone after a failed call or 8 s with no photo. [operationId] names the request; [toolId] names the screen once it is stored. Main thread only.
 * The state lives here, not in the composition, so the change from the preview to the stored screen keeps the photos and the shown photo.
 * [forced]: the card has the grant also for a thing of the base, by the view photos or the classifier (views plan O6, E2).
 */
internal class PhotoCard(val operationId: String, val forced: Boolean = false) {
    val photos = mutableStateListOf<WebPhoto>()
    var gone by mutableStateOf(false)
    var page by mutableIntStateOf(0)
    var toolId: String? = null
    var job: Job? = null
    /** True when the screen may show photos: a saved Exa key and no picture of the base in the request (photo skip, R1). The template call reads it. */
    val granted = CompletableDeferred<Boolean>()
    /**
     * The title of the screen of photos of the request, the thing that the model understood: the one Exa search waits for it and asks with it, so a
     * drawn screen asks Exa nothing (Alpha 39), and a misheard request asks with the understood thing, not with its raw words (2026-12-03).
     */
    val wanted = CompletableDeferred<String>()

    /** True for a preview of the request of this card: its key is the operation id, or the operation id and a suffix (ToolController). */
    fun owns(previewKey: String) = previewKey == operationId || previewKey.startsWith("$operationId:")
}

/** The card of the stored set [photos] of the screen [toolId], which no request fills (photo card plan, R3). */
internal fun storedCard(toolId: String, photos: List<WebPhoto>) = PhotoCard("").apply { this.toolId = toolId; this.photos += photos }

internal const val PHOTO_CARD_TAG = "photo_card"
internal const val PHOTO_WAIT_TAG = "photo_wait"
internal const val PHOTO_PILL_TAG = "photo_pill"
/** The height of the row of dots under the card, with its top padding. */
internal val PHOTO_DOTS_HEIGHT = 32.dp
/** The tag of dot [index] of the photo card. The shown photo has the selected dot. */
internal fun photoDotTag(index: Int) = "photo_dot_$index"

/**
 * The photo card in the place of the picture of a screen of photos (target evidence/carousel-target-2026-12-01, photo skip R4): «Ищу фото…» on
 * the stage color until the first photo, then a pager of the photos with the site pill on each photo and the dots under it. It is square on a
 * phone, and 4:3 and at most 500 dp wide on a wide stage, at most [cardHeight] high, in the center. A failed card draws nothing.
 * A tap on a pill opens the page of its photo with [openPage]; a tap on a photo does nothing.
 */
@Composable internal fun PhotoCardContent(card: PhotoCard, cardHeight: Dp, openPage: (String) -> Unit) {
    if (card.gone) return
    // The card takes its size from its width only: the height bound of a fitted stage column holds the stage mark (STAGE_FIT_MARK).
    BoxWithConstraints(Modifier.fillMaxWidth().layout { measurable, constraints ->
        val placeable = measurable.measure(Constraints(maxWidth = constraints.maxWidth))
        layout(constraints.maxWidth, placeable.height) { placeable.place((constraints.maxWidth - placeable.width) / 2, 0) }
    }.testTag(PHOTO_CARD_TAG), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= DIALOGUE_WIDE_DP.dp
        val ratio = if (wide) 4f / 3f else 1f
        val width = minOf(maxWidth, if (wide) 500.dp else maxWidth, cardHeight * ratio)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(width).aspectRatio(ratio)
                .clip(AlphaStyle.photo).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (card.photos.isEmpty()) Waiting() else Photos(card, with(LocalDensity.current) { IntSize(width.roundToPx(), (width / ratio).roundToPx()) }, openPage)
            }
            // The row keeps its height while the card waits, so nothing moves when the photos come.
            Row(Modifier.height(PHOTO_DOTS_HEIGHT).padding(top = 6.dp).semantics { hideFromAccessibility() }, horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (card.photos.size >= 2) repeat(card.photos.size) { index ->
                    val on = index == card.page
                    Box(Modifier.size(if (on) 20.dp else 7.dp, 7.dp).background(if (on) MaterialTheme.colorScheme.primary else dotColor(), AlphaStyle.pill)
                        .testTag(photoDotTag(index)).semantics { selected = on })
                }
            }
        }
    }
}

/** The color of a dot that is not the shown photo, in the theme of the app (AlphaTheme). */
@Composable private fun dotColor() = AlphaStyle.colors(isSystemInDarkTheme()).dot

/** The wait for the first photo (the target `.wait`): the photo glyph and «Ищу фото…» on the stage color with a soft band of light. */
@Composable private fun Waiting() {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.3f to colors.surfaceVariant, 0.5f to colors.secondaryContainer,
        0.7f to colors.surfaceVariant)).testTag(PHOTO_WAIT_TAG), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        AlphaIcon(Glyph.Photo, Modifier.size(44.dp), color = colors.onSurfaceVariant.copy(alpha = 0.7f))
        // Implementation choice: the body style (15 sp, weight 500) of the five styles stands for the 15 px, weight 600 of the target.
        Text(stringResource(R.string.photo_card_wait), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * The pager of the photos: one photo at a time, read as a list, with its site pill. The photos that arrive later join its end. Only the shown
 * photo and the page that the pager composes ahead for a swipe decode, each at the [size] of the card in pixels: the others hold their JPEG only.
 */
@Composable private fun Photos(card: PhotoCard, size: IntSize, openPage: (String) -> Unit) {
    val count = card.photos.size
    val pager = rememberPagerState(initialPage = card.page.coerceIn(0, count - 1)) { card.photos.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { card.page = it } }
    HorizontalPager(pager, Modifier.fillMaxSize().semantics { collectionInfo = CollectionInfo(rowCount = 1, columnCount = count) }, key = { it }) { index ->
        val photo = card.photos[index]
        val description = stringResource(R.string.photo_card_photo, index + 1, count, photo.picture.site)
        Box(Modifier.fillMaxSize().semantics {
            contentDescription = description
            collectionItemInfo = CollectionItemInfo(rowIndex = 0, rowSpan = 1, columnIndex = index, columnSpan = 1)
        }) {
            val picture by produceState<ImageBitmap?>(null, photo, size) { value = withContext(Dispatchers.IO) { photoBitmap(photo, size.width, size.height)?.asImageBitmap() } }
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            SitePill(photo.picture.site, Modifier.align(Alignment.BottomStart)) { openPage(photo.picture.page) }
        }
    }
}

/**
 * The site of a photo in a dark pill with a link glyph (the target `.site`), 10 dp from the bottom left corner of the photo. Its touch area is
 * 48 dp high: the pill and the room above it. Implementation choice: the label style (13 sp, weight 700) stands for the 12.5 px of the target.
 */
@Composable private fun SitePill(site: String, modifier: Modifier, open: () -> Unit) {
    val label = stringResource(R.string.photo_card_open, site)
    Box(modifier.clickable(interactionSource = null, indication = null, onClickLabel = label, role = Role.Button, onClick = open)
        .semantics(mergeDescendants = true) { contentDescription = label }.testTag(PHOTO_PILL_TAG)
        .padding(start = 10.dp, end = 10.dp, top = 14.dp, bottom = 10.dp)) {
        Row(Modifier.background(AlphaStyle.photoPill, AlphaStyle.pill).padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            StrokeIcon(Glyph.Link.path, Modifier.size(13.dp), AlphaStyle.onPhoto)
            Text(site, color = AlphaStyle.onPhoto, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}
