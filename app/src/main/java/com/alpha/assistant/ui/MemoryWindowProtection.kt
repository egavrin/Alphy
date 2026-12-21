package com.alpha.assistant.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LifecycleStartEffect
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
    val activity = LocalActivity.current ?: return
    LifecycleStartEffect(activity) {
        val token = Any()
        AssistantCapture.protectWindow(token)
        onStopOrDispose { AssistantCapture.releaseWindow(token) }
    }
    DisposableEffect(activity) {
        activity.setRecentsScreenshotEnabled(false)
        onDispose { activity.setRecentsScreenshotEnabled(true) }
    }
    if (page.screenShield) DisposableEffect(activity) {
        val window = activity.window
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val alreadyProtected = window.attributes.flags and secure != 0
        if (!alreadyProtected) window.addFlags(secure)
        onDispose { if (!alreadyProtected) window.clearFlags(secure) }
    }
}
