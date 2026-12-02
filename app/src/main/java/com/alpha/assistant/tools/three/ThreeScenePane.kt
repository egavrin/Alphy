package com.alpha.assistant.tools.three

import android.graphics.Outline
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.alpha.assistant.R
import com.alpha.assistant.tools.ImmersiveSystemBars
import com.alpha.assistant.tools.LocalMiniAppControlsLanguage
import com.alpha.assistant.tools.InlineToolViewportCornerRadius
import com.alpha.assistant.tools.ToolContent
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.ToolPlaybackControls
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.ToolStageLayout
import com.alpha.assistant.tools.ToolSurface
import com.alpha.assistant.tools.ToolUiCatalog
import com.alpha.assistant.tools.drawSurfaceFrame
import com.alpha.assistant.tools.surfaceLabels
import com.alpha.assistant.tools.drawingRoles
import com.alpha.assistant.tools.miniAppString
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.Glyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun ThreeScenePane(
    controller: ToolController,
    tool: ToolRecord,
    spec: ToolSpec,
    inlineHeight: Dp,
    availableHeight: Dp?,
    enabled: Boolean,
    presses: kotlinx.coroutines.flow.Flow<com.alpha.assistant.tools.VoicePress>? = null,
) {
    // A stored scene of the content base has no button row: the voice runs its actions (views spec 7.4 and 7.5).
    val stored = spec.storedScene
    val context = LocalContext.current
    val inlineCornerRadius = with(LocalDensity.current) { InlineToolViewportCornerRadius.toPx() }
    val inlineOutline = remember(inlineCornerRadius) {
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, inlineCornerRadius)
            }
        }
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = enabled && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    var session by remember(tool.id, tool.revision) { mutableStateOf<ThreeSceneSession?>(null) }
    var snapshot by remember(tool.id, tool.revision) { mutableStateOf(ThreeSceneSnapshot(tool.state, tool.ui)) }
    var error by remember(tool.id, tool.revision) { mutableStateOf<String?>(null) }
    var paused by rememberSaveable(tool.id, tool.revision) { mutableStateOf(false) }
    var retry by remember(tool.id, tool.revision) { mutableStateOf(0) }
    // An immersive scene, such as a 3D game, opens across the whole window. After the user leaves it, it stays inline.
    var immersiveExited by rememberSaveable(tool.id, tool.revision) { mutableStateOf(false) }
    var fullscreen by remember(visible, session) { mutableStateOf(spec.presentation == "immersive" && !immersiveExited) }
    val events = remember(tool.id, tool.revision, visible, retry) { Channel<JSONObject>(32) }
    val moves = remember(events) { linkedMapOf<Int, JSONObject>() }
    val pointers = remember(events) { linkedMapOf<Int, JSONObject>() }
    var viewportPending by remember(events) { mutableStateOf(false) }
    // A stored scene whose first frame failed while the shell waited for it: the drawn screen of the request comes, so the stage shows work.
    var replaced by remember(tool.id, tool.revision) { mutableStateOf(false) }
    fun firstFrame(shows: Boolean) {
        if (stored != null) StoredScene.firstFrames.remove(tool.id)?.let { if (!shows) replaced = true; it.complete(shows) }
    }

    LaunchedEffect(controller, tool.id, tool.revision, visible, retry) {
        if (!visible) return@LaunchedEffect
        controller.threeSceneLifetime.withLock {
            error = null
            var current: ToolRecord
            val active = try {
                current = controller.loadThreeScene(tool)
                // A newer version of the entry of a stored scene is a new revision, and the stage opens that one.
                if (stored != null && controller.refreshStoredScene(current, spec) != null) return@LaunchedEffect
                snapshot = ThreeSceneSnapshot(current.state, current.ui)
                ThreeSceneSession(context, spec, current.id, current.revision, current.state, current.ui, awaitAudio = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.message ?: "The 3D scene is unavailable."
                firstFrame(false)
                return@LaunchedEffect
            }
            session = active
            fun enqueue(input: JSONObject) {
                if (events.trySend(input).isFailure) error = "The scene input queue is full."
            }
            fun flushMoves() {
                moves.values.forEach(::enqueue)
                moves.clear()
            }
            active.web.view.setOnTouchListener { view, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                if (viewportPending) return@setOnTouchListener true
                if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
                for (input in active.pointerEvents(event)) {
                    val id = input.getInt("pointerId")
                    when (input.getString("type")) {
                        "pointerdown" -> {
                            flushMoves()
                            pointers[id] = input
                            enqueue(input)
                        }
                        "pointermove" -> if (id in pointers) {
                            pointers[id] = input
                            moves[id] = input
                        }
                        else -> if (pointers.remove(id) != null) {
                            flushMoves()
                            enqueue(input)
                        }
                    }
                }
                true
            }
            active.web.view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) viewportPending = true
            }
            try {
                while (active.web.view.width == 0 || active.web.view.height == 0) delay(16)
                active.start()
                if (stored != null && StoredScene.firstFrames.containsKey(tool.id)) {
                    val shows = ThreeSceneForeground.activeActivity()?.window?.let { firstFrameShows(active, it) } == true
                    firstFrame(shows)
                    if (!shows) throw ThreeSceneFailure(ThreeSceneProblem.BLANK_FRAME)
                }
                if (paused) active.event(JSONObject().put("type", "pause"))
                var lastFrame = SystemClock.uptimeMillis()
                var lastSave = lastFrame
                while (error == null) {
                    val next = events.tryReceive().getOrNull()
                    if (next != null) {
                        when (val type = next.getString("type")) {
                            // An action of a stored scene is in its entry, not in a UI catalog (StoredScene.actions).
                            "action" -> if (stored != null) active.event(next)
                                else active.action(next.getString("actionId"), next.opt("value").takeUnless { it == JSONObject.NULL })
                            else -> {
                                active.event(next)
                                if (type == "pause") paused = true
                                if (type == "resume" || type == "restart") paused = false
                            }
                        }
                    } else if (viewportPending) {
                        if (!active.web.view.isAttachedToWindow || active.web.view.width == 0 || active.web.view.height == 0) {
                            delay(16)
                            continue
                        }
                        viewportPending = false
                        for (pointer in pointers.values) active.event(JSONObject(pointer.toString()).put("type", "pointercancel"))
                        pointers.clear()
                        moves.clear()
                        active.viewport()
                    } else if (moves.isNotEmpty()) {
                        val id = moves.keys.first()
                        active.event(checkNotNull(moves.remove(id)))
                    } else {
                        delay(16)
                        val now = SystemClock.uptimeMillis()
                        if (!paused) active.frame((now - lastFrame).coerceIn(1, 50).toInt())
                        lastFrame = now
                    }
                    if (snapshot != active.snapshot) snapshot = active.snapshot
                    val now = SystemClock.uptimeMillis()
                    if ((now - lastSave >= 1000 || next != null) &&
                        (current.state != snapshot.state || current.ui != snapshot.ui)) {
                        withContext(NonCancellable) { current = controller.saveThreeScene(current, snapshot) }
                        lastSave = now
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.message ?: "The 3D scene stopped."
                firstFrame(false)
            } finally {
                if (session === active) session = null
                withContext(NonCancellable) {
                    runCatching { active.finish() }
                    if (current.state != active.snapshot.state || current.ui != active.snapshot.ui) {
                        runCatching { controller.saveThreeScene(current, active.snapshot) }
                    }
                }
            }
        }
    }

    // A press by voice of an action of a stored scene goes to the scene as its action event (views spec 7.5).
    if (stored != null && presses != null) LaunchedEffect(presses, events) {
        presses.collect { press ->
            val action = press.control.actionId
            val ran = !press.ran.isCompleted && session != null && stored.actions.any { it.id == action } &&
                events.trySend(JSONObject().put("type", "action").put("actionId", action).put("value", JSONObject.NULL)).isSuccess
            press.ran.complete(ran)
        }
    }

    val playback: @Composable () -> Unit = {
        ToolPlaybackControls(if (paused) "resume" else "pause", appLanguage = spec.appLanguage) { event ->
            events.trySend(JSONObject().put("type", event))
        }
    }
    val wideControls = remember(snapshot.ui) { ToolUiCatalog.isSceneChoice(JSONObject(snapshot.ui)) }
    val controlsUi = remember(snapshot.ui) { withoutLiveMode(snapshot.ui) }
    val sceneControls: @Composable (String?) -> Unit = { heading ->
        val width = if (wideControls) Modifier else Modifier.widthIn(max = 640.dp)
        Box(width.fillMaxWidth()) {
            ToolContent(controlsUi, snapshot.state, session != null && visible, heading = heading, embedded = true,
                appLanguage = spec.appLanguage) { id, value ->
                events.trySend(JSONObject().put("type", "action").put("actionId", id).put("value", value ?: JSONObject.NULL))
            }
        }
    }
    val active = session
    if (active != null) key(active) {
        val view = active.web.view
        val inline = remember { FrameLayout(context) }
        ToolStageLayout(availableHeight, stage = {
            Box(Modifier.fillMaxWidth().then(if (availableHeight == null) Modifier.height(inlineHeight) else Modifier.fillMaxSize())) {
                AndroidView(factory = {
                    inline.apply {
                        clipToOutline = true
                        attachSceneView(view)
                    }
                }, modifier = Modifier.fillMaxSize(), update = { container ->
                    if (container.outlineProvider !== inlineOutline) container.outlineProvider = inlineOutline
                })
                snapshot.hud?.let { ThreeSceneHud(it, spec.title) }
                if (!fullscreen) SceneOverlay(paused, expanded = false, spec.appLanguage, onFullscreen = { fullscreen = true })
            }
        }, controls = {
            if (stored == null) {
                sceneControls(spec.title)
                playback()
            }
        })
        if (fullscreen) {
            Dialog(onDismissRequest = { fullscreen = false; immersiveExited = true },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                ImmersiveSystemBars(enabled = true)
                val expanded = remember { FrameLayout(context) }
                DisposableEffect(expanded) {
                    onDispose {
                        if (view.parent === expanded) {
                            expanded.removeView(view)
                            if (session === active && inline.isAttachedToWindow) {
                                viewportPending = true
                                inline.attachSceneView(view)
                            }
                        }
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val controlHeight = minOf(180.dp, maxHeight / 3)
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                AndroidView(factory = {
                                    viewportPending = true
                                    expanded.apply { attachSceneView(view) }
                                }, modifier = Modifier.fillMaxSize())
                                snapshot.hud?.let { ThreeSceneHud(it, spec.title) }
                                SceneOverlay(paused, expanded = true, spec.appLanguage, onFullscreen = { fullscreen = false; immersiveExited = true })
                            }
                            Column(Modifier.fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                                .padding(horizontal = 12.dp)) {
                                if (stored == null) {
                                    Column(Modifier.fillMaxWidth().heightIn(max = controlHeight)
                                        .verticalScroll(rememberScrollState())) {
                                        sceneControls(null)
                                    }
                                    playback()
                                }
                            }
                        }
                    }
                }
            }
        }
    } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (visible && (error == null || replaced)) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.takeUnless { replaced }?.let { message ->
            Text(message)
            TextButton(onClick = { retry++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
        }
        if (stored == null) sceneControls(spec.title)
    }
}

/** Draws the scene hud over the viewport and adds its text to the viewport description. Touches pass to the scene. */
@Composable
internal fun ThreeSceneHud(hud: String, label: String) {
    val drawing = remember(hud) { JSONObject(hud) }
    val surface = remember(drawing) { ToolSurface("hud", drawing.getInt("width"), drawing.getInt("height")) }
    val text = remember(drawing) { surfaceLabels(drawing.getJSONArray("commands")) { it }.trim() }
    val scheme = MaterialTheme.colorScheme
    val roleColors = remember(scheme) { scheme.drawingRoles(scheme.surface) }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = if (text.isEmpty()) label else "$label. $text" }) {
        val scale = minOf(size.width / surface.width, size.height / surface.height)
        val canvas = drawContext.canvas.nativeCanvas
        val saved = canvas.save()
        try {
            canvas.translate((size.width - surface.width * scale) / 2, (size.height - surface.height * scale) / 2)
            drawSurfaceFrame(canvas, surface, drawing.getJSONArray("commands"), surface.width * scale, surface.height * scale, roleColors)
        } finally {
            canvas.restoreToCount(saved)
        }
    }
}

@Composable
private fun BoxScope.SceneOverlay(paused: Boolean, expanded: Boolean, appLanguage: String?, onFullscreen: () -> Unit) {
    val insets = if (expanded) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier
    val colors = MaterialTheme.colorScheme
    if (paused) Surface(Modifier.align(Alignment.TopStart).then(insets).padding(8.dp),
        color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
        CompositionLocalProvider(LocalMiniAppControlsLanguage provides appLanguage) {
            Text(miniAppString(R.string.tool_scene_paused), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge)
        }
    }
    val fullscreenLabel = stringResource(if (expanded) R.string.tool_full_screen_exit else R.string.tool_full_screen_enter)
    Surface(Modifier.align(Alignment.TopEnd).then(insets).padding(8.dp),
        color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
        IconButton(onFullscreen, Modifier.size(48.dp).semantics { contentDescription = fullscreenLabel }) {
            AlphaIcon(if (expanded) Glyph.Close else Glyph.Fullscreen)
        }
    }
}

private fun FrameLayout.attachSceneView(view: View) {
    (view.parent as? ViewGroup)?.removeView(view)
    addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
}

/**
 * The scene host has no live input channel, so a live control here edits a draft and sends its value with Apply.
 * The session still delivers that value to the scene as a liveInput event.
 */
private fun withoutLiveMode(ui: String): String {
    fun visit(value: Any?) {
        when (value) {
            is JSONObject -> {
                if (value.opt("inputMode") == "live") value.remove("inputMode")
                value.keys().forEach { visit(value.opt(it)) }
            }
            is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index))
        }
    }
    return JSONObject(ui).also(::visit).toString()
}
