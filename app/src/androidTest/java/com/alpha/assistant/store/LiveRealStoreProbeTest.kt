package com.alpha.assistant.store

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * A probe of a real Content Store (argument `storeAddress`, optional `storeKey` and `storeQuestion`): the time, the failure, and the size of three packs
 * through the client and the check, in the log tag AlphyStoreProbe. With no address the test is skipped.
 */
class LiveRealStoreProbeTest {
    @Test fun pack() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val address = arguments.getString("storeAddress")
        assumeTrue(address != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = ContentStoreClient(checkNotNull(StoreAddress.base(checkNotNull(address))), File(context.cacheDir, "store-probe")) { arguments.getString("storeKey") }
        repeat(3) {
            val start = SystemClock.elapsedRealtime()
            val result = try {
                client.pack(arguments.getString("storeQuestion") ?: "Почему небо голубое?", "ru")?.let(PackCheck::check)
            } catch (failure: Throwable) {
                android.util.Log.w("AlphyStoreProbe", "threw", failure)
                null
            }
            android.util.Log.i("AlphyStoreProbe", "pack ${SystemClock.elapsedRealtime() - start} ms failure=${client.lastFailure} " +
                "subjects=${result?.first?.subjects?.size} views=${result?.first?.views?.size} links=${result?.first?.links?.size} dropped=${result?.second}")
        }
    }
}
