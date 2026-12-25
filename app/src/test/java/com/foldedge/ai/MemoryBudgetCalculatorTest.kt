package com.foldedge.ai

import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.KvCacheQuant
import com.foldedge.ai.system.MemoryBudgetCalculator
import com.foldedge.ai.system.MemorySafetyLevel
import com.foldedge.ai.system.RamSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetCalculatorTest {

    private val fold8TypicalRam = RamSnapshot(
        totalRamMb = 12_288L,
        availableRamMb = 6_400L, // Typical Fold 8 12GB available RAM with One UI running
        appPssMb = 180L,
        lowMemoryFlag = false
    )

    @Test
    fun `4B Q4_K_M GGUF with Q8 KV cache is SAFE on 12GB Fold 8`() {
        val result = MemoryBudgetCalculator.assess(
            ram = fold8TypicalRam,
            modelFileBytes = 2_500_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            contextLength = 4096,
            kvQuant = KvCacheQuant.Q8_0,
            useMmap = true
        )
        assertEquals(MemorySafetyLevel.SAFE, result.safetyLevel)
        assertTrue(result.estimatedTotalNeedMb < fold8TypicalRam.availableRamMb - MemoryBudgetCalculator.LMKD_SAFETY_HEADROOM_MB)
    }

    @Test
    fun `8B Q4_K_M GGUF with 8K F16 KV cache triggers TIGHT warning and recommends Q8_0`() {
        val result = MemoryBudgetCalculator.assess(
            ram = fold8TypicalRam,
            modelFileBytes = 5_100_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            contextLength = 8192,
            kvQuant = KvCacheQuant.F16,
            useMmap = true
        )
        assertEquals(MemorySafetyLevel.TIGHT, result.safetyLevel)
        assertEquals(KvCacheQuant.Q8_0, result.recommendedKvQuant)
        assertTrue(result.recommendedMaxContext <= 4096)
    }

    @Test
    fun `14B Q4 model exceeds 12GB Fold 8 RAM and triggers CRITICAL_OOM_RISK`() {
        val result = MemoryBudgetCalculator.assess(
            ram = fold8TypicalRam,
            modelFileBytes = 8_600_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            contextLength = 4096,
            kvQuant = KvCacheQuant.Q8_0,
            useMmap = true
        )
        assertEquals(MemorySafetyLevel.CRITICAL_OOM_RISK, result.safetyLevel)
        assertEquals(KvCacheQuant.Q4_0, result.recommendedKvQuant)
    }

    @Test
    fun `Q4_0 KV cache uses substantially less RAM than F16`() {
        val f16 = MemoryBudgetCalculator.estimateKvCacheMb(8192, KvCacheQuant.F16, 4_000_000_000L)
        val q8 = MemoryBudgetCalculator.estimateKvCacheMb(8192, KvCacheQuant.Q8_0, 4_000_000_000L)
        val q4 = MemoryBudgetCalculator.estimateKvCacheMb(8192, KvCacheQuant.Q4_0, 4_000_000_000L)
        assertTrue(f16 > q8)
        assertTrue(q8 > q4)
    }

    @Test
    fun `Qwen4-35B-A3B 19_5GB GGUF is SAFE on 12GB Fold 8 with MoE Flash Streaming and CRITICAL without it`() {
        val withoutStreaming = MemoryBudgetCalculator.assess(
            ram = fold8TypicalRam,
            modelFileBytes = 19_500_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            contextLength = 4096,
            kvQuant = KvCacheQuant.Q4_0,
            useMmap = true,
            moeFlashStreaming = false
        )
        assertEquals(MemorySafetyLevel.CRITICAL_OOM_RISK, withoutStreaming.safetyLevel)

        val withStreaming = MemoryBudgetCalculator.assess(
            ram = fold8TypicalRam,
            modelFileBytes = 19_500_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            contextLength = 4096,
            kvQuant = KvCacheQuant.Q4_0,
            useMmap = true,
            moeFlashStreaming = true,
            moeCacheSizeMb = 2560
        )
        assertEquals(MemorySafetyLevel.SAFE, withStreaming.safetyLevel)
        assertTrue(withStreaming.estimatedTotalNeedMb < fold8TypicalRam.availableRamMb - MemoryBudgetCalculator.LMKD_SAFETY_HEADROOM_MB)
    }
}
