package com.alpha.assistant.memory

import android.content.Context
import android.os.OutcomeReceiver
import android.os.PowerMonitor
import android.os.PowerMonitorReadings
import android.os.health.SystemHealthManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Device-wide counters. Keep modeled consumers separate from direct rail readings and never sum them. */
internal class MemoryPowerReadings(context: Context) {
    private val service = context.getSystemService(SystemHealthManager::class.java)
    private val monitors = try {
        val result = CompletableFuture<List<PowerMonitor>>()
        service.getSupportedPowerMonitors(context.mainExecutor) { result.complete(it) }
        result.get(4, TimeUnit.SECONDS)
    } catch (_: Exception) { emptyList() }
    private val callback = context.mainExecutor

    fun sample(): JSONObject {
        if (monitors.isEmpty()) return JSONObject().put("status", "no monitors available")
        return try {
            val result = CompletableFuture<PowerMonitorReadings>()
            service.getPowerMonitorReadings(monitors, callback, object : OutcomeReceiver<PowerMonitorReadings, RuntimeException> {
                override fun onResult(value: PowerMonitorReadings) { result.complete(value) }
                override fun onError(error: RuntimeException) { result.completeExceptionally(error) }
            })
            val readings = result.get(4, TimeUnit.SECONDS)
            val rows = JSONArray()
            monitors.forEach { monitor ->
                val energy = readings.getConsumedEnergy(monitor)
                rows.put(JSONObject().put("name", monitor.name)
                    .put("type", if (monitor.type == PowerMonitor.POWER_MONITOR_TYPE_MEASUREMENT) "rail" else "consumer")
                    .put("timestampMs", readings.getTimestampMillis(monitor))
                    .put("energyMicrojoules", if (energy >= 0L) energy else JSONObject.NULL))
            }
            JSONObject().put("status", "sampled").put("monitors", rows)
        } catch (error: Exception) {
            JSONObject().put("status", "no reading").put("error", error.javaClass.simpleName)
        }
    }
}
