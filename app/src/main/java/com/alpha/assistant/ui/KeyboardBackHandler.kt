package com.alpha.assistant.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner

/**
 * Back closes the keyboard first. Android asks the keyboard and the app with the same priority, and the last one that registers wins. A chat that
 * opens under the keyboard registers last, and the overlay handlers are always in front. This handler starts with the keyboard, so it is in front of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun KeyboardBackHandler() {
    if (!WindowInsets.isImeVisible) return
    // The insets call the keyboard visible until some frames after it is off the screen. A Back in that time is for the screen.
    // A floating keyboard never has a height, so only a keyboard that had one can close.
    val density = LocalDensity.current
    val docked = remember { booleanArrayOf(false) }
    if (WindowInsets.ime.getBottom(density) > 0) docked[0] = true
    if (docked[0] && WindowInsets.imeAnimationTarget.getBottom(density) == 0) return
    val keyboard = LocalSoftwareKeyboardController.current
    val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
    DisposableEffect(dispatcher, keyboard) {
        val back = object : NavigationEventHandler<NavigationEventInfo.None>(NavigationEventInfo.None, true) { override fun onBackCompleted() { keyboard?.hide() } }
        dispatcher.addHandler(back, NavigationEventDispatcher.PRIORITY_OVERLAY)
        onDispose { back.remove() }
    }
}
