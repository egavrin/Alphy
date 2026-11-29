package com.alpha.assistant.semantic

import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException

/**
 * The test base of the kit (kit/test/fixtures/content, job C1): the catalog of the test assets lists the entries of content/ and the six test
 * pictures. The files of the test pictures come from the test assets, and the files of content/ from the app assets. [files] can refuse a path.
 */
internal fun testContentBase(files: (String) -> Boolean = { true }): ContentBase {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val test = instrumentation.context.assets
    val app = instrumentation.targetContext.assets
    return ContentBase(test.open("content/catalog.json").use { it.readBytes().decodeToString() }) { path ->
        if (!files(path)) throw IOException("the test refuses $path")
        try { test.open(path) } catch (_: IOException) { app.open(path) }
    }
}
