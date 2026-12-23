package com.alpha.assistant.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.alpha.assistant.tools.three.blockedResponse
import java.io.File
import kotlin.math.roundToInt

/** A vector picture of an image slot: its stored SVG file and the size of its viewBox. */
internal class VectorPicture(val file: File, val width: Int, val height: Int)

/** The vector picture of an image handle of the shown app, or null for a bitmap picture. The app pane and the stage give it (MiniAppContent). */
internal val LocalVectorPictures = staticCompositionLocalOf<(String) -> VectorPicture?> { { null } }

/**
 * The view of an SVG picture, static or animated (SMIL and CSS animation). The SVG is untrusted text of the Content Store. A WebView with no
 * script, no network, and no file access shows it as the image of a host page, so the SVG runs no script and loads no other resource. The
 * 3D scene host cannot show it: that host needs script and a newer WebView build.
 */
internal object VectorPictures {
    const val MIME = "image/svg+xml"
    const val MAX_BYTES = 512L * 1024
    const val TAG = "vector_picture"
    private const val ORIGIN = "https://picture.invalid"
    private const val POLICY = "default-src 'none'; img-src 'self'; style-src 'unsafe-inline'"
    // The picture keeps its ratio inside the frame, and the frame shows through before the first paint. The empty icon stops the icon request.
    private const val PAGE = "<!doctype html><meta name=\"viewport\" content=\"width=device-width\"><style>html,body{margin:0;height:100%;background:transparent}" +
        "img{display:block;width:100%;height:100%;object-fit:contain}</style><link rel=\"icon\" href=\"data:,\"><img src=\"/picture.svg\" alt=\"\">"
    // The root element is svg, after an XML declaration, comments, and a DOCTYPE with no internal subset. Its viewBox has a positive size.
    // The group before the root is possessive: untrusted text with many comments and no viewBox gets no second way to match.
    private val BOX = Regex("^\\uFEFF?\\s*(?:<\\?[^>]*\\?>\\s*|<!--[\\s\\S]*?-->\\s*|<!DOCTYPE[^>\\[]*>\\s*)*+<svg\\s[^>]*?\\bviewBox\\s*=\\s*[\"']\\s*" +
        "[-+.\\d]+[\\s,]+[-+.\\d]+[\\s,]+(\\d+(?:\\.\\d+)?)[\\s,]+(\\d+(?:\\.\\d+)?)\\s*[\"']")

    /** The width and the height of the viewBox of the SVG [bytes], each 1 to 4096, or null for text that is no SVG with such a viewBox. */
    fun size(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size > MAX_BYTES) return null
        val (width, height) = BOX.find(bytes.decodeToString())?.destructured ?: return null
        return (width.toDouble().roundToInt() to height.toDouble().roundToInt()).takeIf { it.first in 1..4096 && it.second in 1..4096 }
    }

    /** The view of the SVG [file]. [blocked] gets each request that is not the host page or the picture. */
    @SuppressLint("ClickableViewAccessibility")
    fun view(context: Context, file: File, blocked: (Uri) -> Unit = {}): WebView = object : WebView(context) {
        // The picture takes no touch, so a drag that starts on it scrolls the screen.
        override fun onTouchEvent(event: MotionEvent) = false
    }.apply {
        // Without these the page gets no height inside a Compose layout, and the picture stays empty.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        isFocusable = false
        isLongClickable = false
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = false
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
        }
        setDownloadListener { _, _, _, _, _ -> }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = try {
                when (request.url.toString().takeIf { request.method == "GET" }) {
                    "$ORIGIN/" -> answer("text/html", PAGE.byteInputStream())
                    "$ORIGIN/picture.svg" -> answer(MIME, file.inputStream())
                    else -> blockedResponse().also { blocked(request.url) }
                }
            } catch (_: java.io.IOException) { blockedResponse() }

            // A picture that stops the renderer leaves an empty frame, and the app goes on.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = true
        }
        loadUrl("$ORIGIN/")
    }

    private fun answer(mime: String, body: java.io.InputStream) = WebResourceResponse(mime, "UTF-8", 200, "OK",
        mapOf("Content-Security-Policy" to POLICY, "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"), body)
}

/** [picture] in its view, with [description] as its accessible name. A device with no WebView shows an empty frame. */
@Composable internal fun VectorPictureView(picture: VectorPicture, description: String, modifier: Modifier = Modifier) {
    Box(modifier.clearAndSetSemantics { contentDescription = description; testTag = VectorPictures.TAG }) {
        key(picture.file) {
            AndroidView(factory = { context -> try { VectorPictures.view(context, picture.file) } catch (_: RuntimeException) { View(context) } },
                modifier = Modifier.matchParentSize(), onRelease = { (it as? WebView)?.destroy() })
        }
    }
}
