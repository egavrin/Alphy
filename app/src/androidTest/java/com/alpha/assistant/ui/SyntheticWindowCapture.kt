package com.alpha.assistant.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.alpha.assistant.CloudTestActivity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import org.junit.rules.ExternalResource

/** Real frames of this test activity only. Never copy a phone display, navigation apps, keyboard or notification overlays. */
internal object SyntheticWindow {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val restricted get() = instrumentation.targetContext.packageName.endsWith(".memoryqa") ||
        InstrumentationRegistry.getArguments().getString("windowOnly") == "true"

    fun capture(longSide: Int? = null): Bitmap? {
        val done = CountDownLatch(1)
        var picture: Bitmap? = null
        instrumentation.runOnMainSync {
            val current = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<CloudTestActivity>().singleOrNull() ?: return@runOnMainSync done.countDown()
            val window = current.window
            val view = window.decorView
            if (current.isFinishing || !view.isAttachedToWindow || view.width == 0 || view.height == 0)
                return@runOnMainSync done.countDown()
            if (longSide != null && InstrumentationRegistry.getArguments().getString("portrait") == "true" &&
                view.width > view.height) return@runOnMainSync done.countDown()
            val scale = longSide?.toFloat()?.div(maxOf(view.width, view.height))?.coerceAtMost(1f) ?: 1f
            val output = Bitmap.createBitmap((view.width * scale).roundToInt(), (view.height * scale).roundToInt(),
                Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(window, output, { status ->
                    if (status == PixelCopy.SUCCESS) picture = output else output.recycle()
                    done.countDown()
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                output.recycle()
                done.countDown()
            }
        }
        check(done.await(3, TimeUnit.SECONDS))
        return picture
    }
}

/** A frame manifest retains actual monotonic times through rotation and recreation. */
internal class SyntheticRecording : ExternalResource() {
    @Volatile private var recording = false
    private var worker: Thread? = null
    override fun before() {
        val id = InstrumentationRegistry.getArguments().getString("recordWindow") ?: return
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,60}")))
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "qa-capture-$id")
        check(dir.mkdir())
        recording = true
        worker = thread(name = "Memory-journey-capture") {
            val times = File(dir, "frames.tsv")
            var n = 0
            times.bufferedWriter().use { metadata ->
                while (recording) {
                    val start = SystemClock.elapsedRealtime()
                    SyntheticWindow.capture(1200)?.let { image ->
                        try {
                            val name = "frame-${n++}.jpg"
                            File(dir, name).outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
                            metadata.appendLine("$start\t$name")
                            metadata.flush()
                        } finally { image.recycle() }
                    }
                    SystemClock.sleep((150 - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(5))
                }
            }
        }
    }

    override fun after() {
        recording = false
        worker?.join(5_000)
        check(worker?.isAlive != true)
    }
}
