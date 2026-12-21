package com.alpha.assistant.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResonanceIconTest {
    @Test fun markHasFourStrokesAndNoOpaqueCorners() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mark = checkNotNull(context.getDrawable(R.drawable.ic_alpha))
        val bitmap = Bitmap.createBitmap(120, 112, Bitmap.Config.ARGB_8888)
        mark.setBounds(0, 0, bitmap.width, bitmap.height)
        mark.draw(Canvas(bitmap))
        fun ink(x: Int, y: Int) = Color.alpha(bitmap.getPixel(x, y)) > 127
        for (x in listOf(0, 119)) for (y in listOf(0, 111)) assertTrue(!ink(x, y))
        assertEquals(4, (1..119).count { !ink(it - 1, 76) && ink(it, 76) })
        assertTrue("Detached thought particle", (94..117).any { ink(it, 23) })
    }
}
