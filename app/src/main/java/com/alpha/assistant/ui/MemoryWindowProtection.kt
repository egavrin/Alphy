package com.alpha.assistant.ui

import android.content.ContextWrapper
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleStartEffect
import com.alpha.assistant.R
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.surfaces.AssistantCapture

/** Recents and the system assistant have no grant to collect private records from an Alphy window. */
@Composable internal fun MemoryWindowProtection(model: ShellViewModel, library: Boolean, chat: Boolean) {
    val page = model.memoryPage
    val showing = library || page.question != null || page.draft != null || model.memoryReview != null ||
        page.suggestions.editing != null || page.suggestions.testing ||
        chat && (page.suggestions.inChat(model.snapshot.selectedId) != null || model.snapshot.selected?.messages?.any { it.provenance == MessageProvenance.MEMORY_DERIVED } == true ||
            model.agent.plan?.usesMemory == true)
    if (!showing) return
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LifecycleStartEffect(key1 = activity) {
        val token = Any()
        AssistantCapture.protectWindow(token)
        onStopOrDispose { AssistantCapture.releaseWindow(token) }
    }
    val background = MaterialTheme.colorScheme.background.copy(alpha = 1f).toArgb()
    val foreground = MaterialTheme.colorScheme.onBackground.toArgb()
    DisposableEffect(activity, page.screenShield, background, foreground) {
        val curtain = PrivacyCurtain.of(activity)
        curtain.hold(page.screenShield, background, foreground)
        onDispose { curtain.release() }
    }
}

/**
 * Recents can show the live surface of a resumed activity. This guard covers it without recomposition.
 * After release, it stays until the activity is in use, because a stopped window retains private pixels.
 */
private class PrivacyCurtain private constructor(private val activity: ComponentActivity) :
    LifecycleEventObserver, ViewTreeObserver.OnWindowFocusChangeListener {
    private val decor = activity.window.decorView as ViewGroup
    private val label = TextView(activity).apply {
        setText(R.string.app_name)
        textSize = AlphaStyle.title.fontSize.value
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        visibility = View.INVISIBLE
    }
    private val dialogs = mutableSetOf<View>()
    private val hidden = mutableMapOf<View, Pair<Int, Drawable?>>()
    private var holders = 0
    private var shade = 0
    private var ownsSecure = false
    private val retire = Runnable {
        if (label.parent != null && holders == 0 && inUse()) {
            detach()
            reveal()
            decor.removeView(label)
            secure(false)
            activity.setRecentsScreenshotEnabled(true)
        }
    }

    init { label.tag = this }

    fun hold(shield: Boolean, background: Int, foreground: Int) {
        holders++
        shade = background
        label.setBackgroundColor(background)
        label.setTextColor(foreground)
        activity.setRecentsScreenshotEnabled(false)
        secure(shield)
        if (label.parent == null) {
            decor.addView(label, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            decor.viewTreeObserver.addOnWindowFocusChangeListener(this)
            activity.lifecycle.addObserver(this)
        }
        update()
    }

    fun release() {
        holders--
        update()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) = update()

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        if (event != Lifecycle.Event.ON_DESTROY) return update()
        // The activity record survives a relaunch or a system destroy. A new instance must not inherit the disabled snapshot.
        if (!activity.isFinishing) activity.setRecentsScreenshotEnabled(true)
        detach()
    }

    /** Also watches new dialog and popup windows of this activity. */
    private fun inUse(): Boolean {
        dialogs.removeAll { !it.isAttachedToWindow }
        WindowInspector.getGlobalWindowViews().forEach { root ->
            val owned = generateSequence(root.context) { (it as? ContextWrapper)?.baseContext }.any { it === activity }
            if (owned && root !== decor && dialogs.add(root)) root.viewTreeObserver.addOnWindowFocusChangeListener(this)
        }
        return activity.lifecycle.currentState == Lifecycle.State.RESUMED &&
            (decor.hasWindowFocus() || dialogs.any { it.hasWindowFocus() })
    }

    private fun update() {
        val state = activity.lifecycle.currentState
        if (state == Lifecycle.State.DESTROYED) return
        val active = inUse()
        if (active) reveal() else cover()
        if (active && holders == 0) decor.postOnAnimation(retire)
    }

    private fun cover() {
        label.visibility = View.VISIBLE
        label.bringToFront()
        hide(activity.findViewById(android.R.id.content), null)
        dialogs.forEach { hide(it, shade.toDrawable().apply { setBounds(0, 0, 1 shl 16, 1 shl 16) }) }
    }

    private fun hide(target: View, mask: Drawable?) {
        if (target in hidden) return
        hidden[target] = target.importantForAccessibility to mask
        target.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        mask?.let { target.overlay.add(it) }
    }

    private fun reveal() {
        label.visibility = View.INVISIBLE
        hidden.forEach { (target, saved) ->
            target.importantForAccessibility = saved.first
            saved.second?.let { target.overlay.remove(it) }
        }
        hidden.clear()
    }

    private fun secure(on: Boolean) {
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (on && window.attributes.flags and flag == 0) {
            window.addFlags(flag)
            ownsSecure = true
        } else if (!on && ownsSecure) {
            window.clearFlags(flag)
            ownsSecure = false
        }
    }

    private fun detach() {
        activity.lifecycle.removeObserver(this)
        (dialogs + decor).forEach { it.viewTreeObserver.removeOnWindowFocusChangeListener(this) }
    }

    companion object {
        fun of(activity: ComponentActivity): PrivacyCurtain {
            val decor = activity.window.decorView as ViewGroup
            val current = (0 until decor.childCount).firstNotNullOfOrNull { decor.getChildAt(it).tag as? PrivacyCurtain }
            return current?.takeIf { it.activity === activity } ?: PrivacyCurtain(activity)
        }
    }
}
