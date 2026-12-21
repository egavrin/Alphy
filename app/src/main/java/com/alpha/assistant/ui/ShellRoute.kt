package com.alpha.assistant.ui

import androidx.annotation.StringRes
import com.alpha.assistant.R

internal sealed interface ShellRoute {
    data object Desktop : ShellRoute
    data class Chat(val id: String) : ShellRoute
    data object NewChat : ShellRoute
    data object MiniAppLibrary : ShellRoute
    /** The trail of one land of the knowledge map (knowledge map plan, job 1). */
    data class Land(val topic: String) : ShellRoute
}

internal enum class ShellDestination(@StringRes val title: Int) : ShellRoute {
    Memory(R.string.res_memory), Workspace(R.string.res_workspace),
    Search(R.string.search), MiniApps(R.string.mini_apps), Automations(R.string.automations),
    Courses(R.string.course_learning), Settings(R.string.settings)
}
