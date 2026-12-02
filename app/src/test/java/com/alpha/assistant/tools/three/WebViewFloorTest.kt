package com.alpha.assistant.tools.three

import org.junit.Assert.assertEquals
import org.junit.Test

/** The WebView rule of a 3D scene (voice job, part 6): Google WebView 145.0.7632.218 or newer, by the four numbers of the version name. */
class WebViewFloorTest {
    @Test fun eachBuildFromTheFloorOnQualifies() {
        val cases = listOf("145.0.7632.217" to false, "145.0.7632.218" to true, "156.0.8078.47" to true, "157.0.8103.50" to true,
            "133.0.6943.137" to false, "157.0.8103" to false, "157.0.beta.50" to false, "" to false, null to false)
        assertEquals(cases, cases.map { (name, _) -> name to webViewQualifies(name) })
    }
}
