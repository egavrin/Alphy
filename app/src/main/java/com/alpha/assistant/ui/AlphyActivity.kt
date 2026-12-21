package com.alpha.assistant.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.tools.three.ThreeSceneForeground

/** Android owns the locale, font scale and window configuration across all Alphy activities. */
abstract class AlphyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceMode.read(this).applyTo(this)
    }

    override fun onStart() {
        super.onStart()
        SemanticRuntime.activityStarted()
    }

    override fun onResume() {
        super.onResume()
        ThreeSceneForeground.resumed(this)
    }

    override fun onPause() {
        ThreeSceneForeground.paused(this)
        super.onPause()
    }

    override fun onStop() {
        SemanticRuntime.activityStopped()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level != TRIM_MEMORY_UI_HIDDEN) SemanticRuntime.trim()
    }
}
