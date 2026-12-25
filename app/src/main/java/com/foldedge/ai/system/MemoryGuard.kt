package com.foldedge.ai.system

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.KvCacheQuant
import java.io.File
import kotlin.math.max
import kotlin.math.roundToLong

enum class MemorySafetyLevel(val label: String) {
    SAFE("안전 (여유 충분)"),
    TIGHT("주의 (12GB 한계 근접)"),
    CRITICAL_OOM_RISK("위험 (LMKD 강제종료 우려)")
}

data class RamSnapshot(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val appPssMb: Long,
    val lowMemoryFlag: Boolean
) {
    val usedRamMb: Long get() = max(0L, totalRamMb - availableRamMb)
    val usageRatio: Float get() = if (totalRamMb > 0) (usedRamMb.toFloat() / totalRamMb.toFloat()).coerceIn(0f, 1f) else 0f
}

data class MemoryLoadAssessment(
    val safetyLevel: MemorySafetyLevel,
    val estimatedModelRamMb: Long,
    val estimatedKvCacheMb: Long,
    val estimatedTotalNeedMb: Long,
    val availableRamMb: Long,
    val recommendedMaxContext: Int,
    val recommendedKvQuant: KvCacheQuant,
    val advisoryMessage: String
)

/**
 * Pure, unit-testable RAM budget estimator tuned for Galaxy Z Fold 8 (12GB LPDDR5X + One UI 9).
 */
object MemoryBudgetCalculator {
    // Keep at least ~1.4GB untouched so One UI / Android LMKD does not kill the foreground process
    const val LMKD_SAFETY_HEADROOM_MB = 1400L

    fun estimateKvCacheMb(
        contextLength: Int,
        kvQuant: KvCacheQuant,
        modelWeightBytes: Long
    ): Long {
        val weightGb = modelWeightBytes / (1024.0 * 1024.0 * 1024.0)
        // Approximate layers * kv_heads * head_dim scaling by model size class (1B..8B GQA)
        val fp16MbPer1kCtx = when {
            weightGb <= 1.2 -> 18.0
            weightGb <= 2.8 -> 38.0
            weightGb <= 4.5 -> 64.0
            else -> 112.0
        }
        val quantScale = kvQuant.bytesPerElement / 2.0
        return ((contextLength / 1024.0) * fp16MbPer1kCtx * quantScale).roundToLong().coerceAtLeast(16L)
    }

    fun assess(
        ram: RamSnapshot,
        modelFileBytes: Long,
        mmprojFileBytes: Long = 0L,
        engineKind: EngineKind,
        contextLength: Int,
        kvQuant: KvCacheQuant,
        useMmap: Boolean,
        moeFlashStreaming: Boolean = false,
        moeCacheSizeMb: Int = 0
    ): MemoryLoadAssessment {
        val weightMb = modelFileBytes / (1024L * 1024L)
        val mmprojMb = mmprojFileBytes / (1024L * 1024L)

        // When MoE Flash Streaming + Lazy Engram is active, only active backbone (~1.6GB) + Hot Expert cache
        // stay resident in 12GB RAM while Engram/inactive experts stream on-demand from UFS via Direct I/O.
        val effectiveWeightMb = when {
            engineKind == EngineKind.LLAMA_CPP && moeFlashStreaming -> {
                val activeBackboneMb = minOf(weightMb, 1650L)
                val hotExpertCacheMb = moeCacheSizeMb.coerceAtLeast(1536).toLong()
                activeBackboneMb + hotExpertCacheMb
            }
            engineKind == EngineKind.LLAMA_CPP -> if (useMmap) (weightMb * 0.92).roundToLong() else (weightMb * 1.08).roundToLong()
            else -> (weightMb * 1.12).roundToLong()
        }
        val kvMb = estimateKvCacheMb(contextLength, kvQuant, if (moeFlashStreaming) 3_500_000_000L else modelFileBytes)
        val scratchMb = if (mmprojMb > 0L) 384L else 256L
        val totalNeedMb = effectiveWeightMb + mmprojMb + kvMb + scratchMb

        val usableBudgetMb = max(0L, ram.availableRamMb - LMKD_SAFETY_HEADROOM_MB)

        val level = when {
            ram.lowMemoryFlag || totalNeedMb > ram.availableRamMb - 512L -> MemorySafetyLevel.CRITICAL_OOM_RISK
            totalNeedMb > usableBudgetMb -> MemorySafetyLevel.TIGHT
            else -> MemorySafetyLevel.SAFE
        }

        val recKv = when {
            level == MemorySafetyLevel.CRITICAL_OOM_RISK -> KvCacheQuant.Q4_0
            level == MemorySafetyLevel.TIGHT && kvQuant == KvCacheQuant.F16 -> KvCacheQuant.Q8_0
            else -> kvQuant
        }

        val recCtx = when {
            level == MemorySafetyLevel.CRITICAL_OOM_RISK -> contextLength.coerceAtMost(2048)
            level == MemorySafetyLevel.TIGHT -> contextLength.coerceAtMost(4096)
            else -> contextLength
        }

        val modePrefix = if (moeFlashStreaming) "[MoE Flash Streaming · DirectIO+Lazy Engram] " else ""
        val advisory = when (level) {
            MemorySafetyLevel.SAFE ->
                "${modePrefix}12GB RAM 기준 안정적 실행 가능 (상주 예상 ${totalNeedMb}MB / 가용 ${ram.availableRamMb}MB)"
            MemorySafetyLevel.TIGHT ->
                "${modePrefix}메모리 여유가 빡빡합니다 (상주 예상 ${totalNeedMb}MB / 가용 ${ram.availableRamMb}MB). KV 캐시 ${recKv.cliValue} 및 컨텍스트 ${recCtx} 이하를 권장합니다."
            MemorySafetyLevel.CRITICAL_OOM_RISK ->
                "${modePrefix}OOM 위험! 예상 ${totalNeedMb}MB가 현재 가용 RAM(${ram.availableRamMb}MB)을 초과합니다. MoE 캐시를 줄이거나 4B 이하 모델을 선택하세요."
        }

        return MemoryLoadAssessment(
            safetyLevel = level,
            estimatedModelRamMb = effectiveWeightMb + mmprojMb,
            estimatedKvCacheMb = kvMb,
            estimatedTotalNeedMb = totalNeedMb,
            availableRamMb = ram.availableRamMb,
            recommendedMaxContext = recCtx,
            recommendedKvQuant = recKv,
            advisoryMessage = advisory
        )
    }
}

class MemoryGuard(private val context: Context) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    fun readSnapshot(): RamSnapshot {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val procInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(procInfo)
        val appPssMb = procInfo.totalPss.toLong() / 1024L

        return RamSnapshot(
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            appPssMb = appPssMb,
            lowMemoryFlag = memInfo.lowMemory
        )
    }

    fun assessModelLoad(
        modelPath: String,
        mmprojPath: String?,
        engineKind: EngineKind,
        contextLength: Int,
        kvQuant: KvCacheQuant,
        useMmap: Boolean,
        moeFlashStreaming: Boolean = false,
        moeCacheSizeMb: Int = 0
    ): MemoryLoadAssessment {
        val modelBytes = File(modelPath).takeIf { it.exists() }?.length() ?: 0L
        val mmprojBytes = mmprojPath?.let { File(it).takeIf { f -> f.exists() }?.length() } ?: 0L
        return MemoryBudgetCalculator.assess(
            ram = readSnapshot(),
            modelFileBytes = modelBytes,
            mmprojFileBytes = mmprojBytes,
            engineKind = engineKind,
            contextLength = contextLength,
            kvQuant = kvQuant,
            useMmap = useMmap,
            moeFlashStreaming = moeFlashStreaming,
            moeCacheSizeMb = moeCacheSizeMb
        )
    }
}
