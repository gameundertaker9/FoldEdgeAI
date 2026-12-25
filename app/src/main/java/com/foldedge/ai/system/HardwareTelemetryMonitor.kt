package com.foldedge.ai.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File

enum class ThermalLevel(val label: String, val severity: Int) {
    NONE("쾌적", 0),
    LIGHT("약간 따뜻함", 1),
    MODERATE("발열 주의", 2),
    SEVERE("스로틀링 구간", 3),
    CRITICAL("과열 위험", 4)
}

data class DeviceHardwareProfile(
    val deviceModel: String,
    val socModel: String,
    val socFriendlyName: String,
    val npuArchLabel: String,
    val gpuLabel: String,
    val cpuCores: Int,
    val totalRamGb: Double,
    val isFold8Class: Boolean,
    val bundledQnnLibs: List<String>
)

data class LiveTelemetrySnapshot(
    val ram: RamSnapshot,
    val thermalLevel: ThermalLevel,
    val batteryTempC: Float,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val cpuMaxFreqMhz: Int,
    val timestampMs: Long = System.currentTimeMillis()
)

class HardwareTelemetryMonitor(
    private val context: Context,
    private val memoryGuard: MemoryGuard
) {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    fun inspectHardwareProfile(): DeviceHardwareProfile {
        val socRaw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
        val socUpper = socRaw.uppercase()

        val (friendlySoc, npuArch, gpuLabel, isFold8) = when {
            socUpper.contains("SM8850") -> Quad(
                "Snapdragon 8 Elite Gen 5",
                "Hexagon v81 NPU (INT2/FP8/HMX)",
                "Adreno 840 (Vulkan 1.3 / OpenCL)",
                true
            )
            socUpper.contains("SM8750") -> Quad(
                "Snapdragon 8 Elite",
                "Hexagon v79 NPU (HMX/HVX)",
                "Adreno 830 (Vulkan 1.3 / OpenCL)",
                false
            )
            socUpper.contains("SM8650") -> Quad(
                "Snapdragon 8 Gen 3",
                "Hexagon v75 NPU",
                "Adreno 750",
                false
            )
            else -> Quad(
                socRaw,
                "Device NPU / DSP",
                "Vulkan / OpenCL GPU",
                false
            )
        }

        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val qnnLibs = nativeDir.listFiles()
            ?.map { it.name }
            ?.filter { it.contains("Qnn", ignoreCase = true) || it.contains("LiteRt", ignoreCase = true) || it.contains("foldedge", ignoreCase = true) }
            ?.sorted()
            .orEmpty()

        val ram = memoryGuard.readSnapshot()
        return DeviceHardwareProfile(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            socModel = socRaw,
            socFriendlyName = friendlySoc,
            npuArchLabel = npuArch,
            gpuLabel = gpuLabel,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            totalRamGb = ram.totalRamMb / 1024.0,
            isFold8Class = isFold8 || Build.MODEL.contains("F971", ignoreCase = true) || Build.MODEL.contains("F976", ignoreCase = true),
            bundledQnnLibs = qnnLibs
        )
    }

    fun readLiveSnapshot(): LiveTelemetrySnapshot {
        val ram = memoryGuard.readSnapshot()
        val thermal = when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NONE
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
            else -> ThermalLevel.CRITICAL
        }

        val battIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = battIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        return LiveTelemetrySnapshot(
            ram = ram,
            thermalLevel = thermal,
            batteryTempC = tempTenths / 10f,
            batteryPercent = pct,
            isCharging = charging,
            cpuMaxFreqMhz = readPeakCpuFreqMhz()
        )
    }

    fun observeTelemetry(intervalMs: Long = 1500L): Flow<LiveTelemetrySnapshot> = flow {
        while (true) {
            emit(readLiveSnapshot())
            delay(intervalMs)
        }
    }

    private fun readPeakCpuFreqMhz(): Int {
        var maxKhz = 0L
        for (cpu in 0 until Runtime.getRuntime().availableProcessors()) {
            val file = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_cur_freq")
            val khz = runCatching { file.readText().trim().toLong() }.getOrDefault(0L)
            if (khz > maxKhz) maxKhz = khz
        }
        return (maxKhz / 1000L).toInt()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
