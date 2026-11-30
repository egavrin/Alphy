package com.alpha.assistant.tools

/**
 * The palette names that the theme node of the app format accepts, because the prompt names them. A palette colors nothing: every generated
 * screen takes the colors of the one style sheet (AlphaStyle, docs/superpowers/specs/2026-11-30-style-system-design.md, R4).
 */
internal object ToolPalettes {
    val names: List<String> = listOf("graphite", "blue", "teal", "green", "amber", "orange", "red", "pink", "purple", "indigo", "brown")
}
