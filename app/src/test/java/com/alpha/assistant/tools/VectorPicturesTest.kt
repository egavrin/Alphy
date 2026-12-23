package com.alpha.assistant.tools

import org.junit.Assert.assertEquals
import org.junit.Test

/** The check of an SVG picture of the Content Store before its import: the root element is svg, and its viewBox gives the size. */
class VectorPicturesTest {
    private val table = listOf(
        """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 600"><rect/></svg>""" to (800 to 600),
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- a picture -->\n<!DOCTYPE svg>\n<svg viewBox='0,0,400.4,299.6' width=\"10\"></svg>" to (400 to 300),
        "\uFEFF  <svg\n  width=\"100\" viewBox = \" -10 -10 120 90 \"></svg>" to (120 to 90),
        // No viewBox, an empty or a too large one, and a viewBox of an inner element.
        """<svg xmlns="http://www.w3.org/2000/svg" width="800" height="600"></svg>""" to null,
        """<svg viewBox="0 0 0 600"></svg>""" to null,
        """<svg viewBox="0 0 5000 600"></svg>""" to null,
        """<svg><svg viewBox="0 0 800 600"/></svg>""" to null,
        // Another root element, text before the root, and a DOCTYPE with an internal subset (entities).
        """<html><svg viewBox="0 0 800 600"></svg></html>""" to null,
        """<svgx viewBox="0 0 800 600"></svgx>""" to null,
        """text <svg viewBox="0 0 800 600"></svg>""" to null,
        """<!DOCTYPE svg [<!ENTITY a "aaaa">]><svg viewBox="0 0 800 600"></svg>""" to null,
        "" to null,
        // Many comments before a root with no viewBox.
        "<!-- a -->".repeat(40) + "<svg width=\"8\"></svg>" to null,
        "<!-- a -->".repeat(40) + "<svg viewBox=\"0 0 8 6\"></svg>" to (8 to 6),
    )

    @Test fun theSizeIsTheViewBoxOfTheRoot() = table.forEach { (text, size) -> assertEquals(text, size, VectorPictures.size(text.toByteArray())) }

    @Test fun aLargeFileHasNoSize() {
        val text = """<svg viewBox="0 0 800 600">""" + "<g/>".repeat(140_000) + "</svg>"
        assertEquals(null, VectorPictures.size(text.toByteArray()))
    }
}
