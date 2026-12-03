package com.darkvex.labu.ai.gf.core.telemetry

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

@Immutable
data class SystemTelemetry(
    val cpuPercent: Int = 2,
    val cpuHistory: List<Float> = listOf(0.15f, 0.2f, 0.18f, 0.25f, 0.22f, 0.2f),
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val storageFreeGb: Int = 0,
    val storageTotalGb: Int = 0,
    val isSecure: Boolean = true
) {
    val ramLabel: String
        get() = if (ramTotalGb > 0f) {
            String.format(Locale.US, "%.1f/%.1fG", ramUsedGb, ramTotalGb)
        } else {
            "--"
        }

    val ramFraction: Float
        get() = if (ramTotalGb > 0f) (ramUsedGb / ramTotalGb).coerceIn(0f, 1f) else 0f

    val storageFraction: Float
        get() = if (storageTotalGb > 0) {
            ((storageTotalGb - storageFreeGb).toFloat() / storageTotalGb.toFloat()).coerceIn(0f, 1f)
        } else {
            0.35f
        }
}

/**
 * Polls lightweight system metrics (process CPU load, device RAM, internal storage) on Dispatchers.IO.
 */
class SystemTelemetryMonitor(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _telemetry = MutableStateFlow(SystemTelemetry())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    private var lastCpuMs = Process.getElapsedCpuTime()
    private var lastWallMs = SystemClock.elapsedRealtime()

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                _telemetry.value = sample()
                delay(2_000L)
            }
        }
    }

    private fun sample(): SystemTelemetry {
        val nowCpuMs = Process.getElapsedCpuTime()
        val nowWallMs = SystemClock.elapsedRealtime()
        val dCpu = (nowCpuMs - lastCpuMs).coerceAtLeast(0L)
        val dWall = (nowWallMs - lastWallMs).coerceAtLeast(1L)
        lastCpuMs = nowCpuMs
        lastWallMs = nowWallMs

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuPct = ((dCpu.toFloat() / (dWall.toFloat() * cores)) * 100f)
            .toInt()
            .coerceIn(1, 99)

        val prevHistory = _telemetry.value.cpuHistory
        val nextHistory = (prevHistory.drop(1) + (cpuPct / 100f).coerceIn(0.05f, 1f))

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalGb = memInfo.totalMem.toFloat() / (1024f * 1024f * 1024f)
        val availGb = memInfo.availMem.toFloat() / (1024f * 1024f * 1024f)
        val usedGb = (totalGb - availGb).coerceAtLeast(0f)

        val stat = StatFs(context.filesDir.path)
        val freeGb = (stat.availableBytes / (1024L * 1024L * 1024L)).toInt()
        val totalStorageGb = (stat.totalBytes / (1024L * 1024L * 1024L)).toInt()

        return SystemTelemetry(
            cpuPercent = cpuPct,
            cpuHistory = nextHistory,
            ramUsedGb = usedGb,
            ramTotalGb = totalGb,
            storageFreeGb = freeGb,
            storageTotalGb = totalStorageGb,
            isSecure = true
        )
    }
}
