package com.foldedge.ai.models

import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.KvCacheQuant
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
enum class RamFitTier(val badge: String) {
    IDEAL_12GB("12GB 최적"),
    COMFORTABLE_12GB("12GB 쾌적"),
    MAX_12GB("12GB 상한 (Q8/Q4 KV 권장)"),
    MOE_FLASH_STREAM("MoE UFS 스트리밍 (DirectIO+Lazy)")
}

@Serializable
data class CuratedModelPreset(
    val id: String,
    val name: String,
    val repoId: String,
    val filename: String,
    val mmprojFilename: String? = null,
    val downloadUrl: String,
    val mmprojDownloadUrl: String? = null,
    val sizeBytes: Long,
    val mmprojSizeBytes: Long = 0L,
    val engineKind: EngineKind,
    val recommendedBackend: ComputeBackend,
    val supportsVision: Boolean,
    val quantization: String,
    val recommendedContext: Int,
    val recommendedKvQuant: KvCacheQuant,
    val ramFitTier: RamFitTier,
    val requiresHfToken: Boolean = false,
    val description: String
)

@Serializable
data class LocalModelEntry(
    val id: String,
    val name: String,
    val filePath: String,
    val mmprojPath: String? = null,
    val sizeBytes: Long,
    val engineKind: EngineKind,
    val supportsVision: Boolean,
    val quantization: String,
    val sourceRepo: String? = null,
    val addedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class HfModelSummary(
    val repoId: String,
    val downloads: Int = 0,
    val likes: Int = 0,
    val tags: List<String> = emptyList(),
    val gated: Boolean = false
)

@Serializable
data class HfModelFile(
    val repoId: String,
    val path: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val engineKind: EngineKind,
    val isMmproj: Boolean,
    val quantizationTag: String
)

/**
 * Curated models specifically vetted for Samsung Galaxy Z Fold 8 (12GB RAM, SM8850 Hexagon v81 NPU + Adreno 840 GPU).
 */
object Fold8ModelCatalog {
    val presets: List<CuratedModelPreset> = listOf(
        CuratedModelPreset(
            id = "litert-gemma3-1b-it",
            name = "Gemma 3 1B IT (LiteRT-LM)",
            repoId = "litert-community/Gemma3-1B-IT",
            filename = "Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.litertlm",
            sizeBytes = 584_000_000L,
            engineKind = EngineKind.LITERT_LM,
            recommendedBackend = ComputeBackend.NPU,
            supportsVision = false,
            quantization = "INT4 (QNN NPU)",
            recommendedContext = 2048,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.IDEAL_12GB,
            requiresHfToken = true,
            description = "폴드8 Hexagon v81 NPU 초고속 테스트용 경량 모델 (~0.6GB). 즉각적인 TTFT와 초저전력 구동."
        ),
        CuratedModelPreset(
            id = "litert-gemma3n-e2b-it",
            name = "Gemma 3n E2B IT Multimodal (LiteRT-LM)",
            repoId = "google/gemma-3n-E2B-it-litert-lm",
            filename = "gemma-3n-E2B-it-int4.litertlm",
            downloadUrl = "https://huggingface.co/google/gemma-3n-E2B-it-litert-lm/resolve/main/gemma-3n-E2B-it-int4.litertlm",
            sizeBytes = 3_100_000_000L,
            engineKind = EngineKind.LITERT_LM,
            recommendedBackend = ComputeBackend.NPU,
            supportsVision = true,
            quantization = "INT4 Multimodal",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.IDEAL_12GB,
            requiresHfToken = true,
            description = "텍스트 + 이미지 분석을 네이티브로 지원하는 모바일 특화 멀티모달 모델 (~3.1GB)."
        ),
        CuratedModelPreset(
            id = "litert-qwen25-1.5b",
            name = "Qwen 2.5 1.5B Instruct (LiteRT-LM)",
            repoId = "litert-community/Qwen2.5-1.5B-Instruct",
            filename = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.litertlm",
            sizeBytes = 1_650_000_000L,
            engineKind = EngineKind.LITERT_LM,
            recommendedBackend = ComputeBackend.NPU,
            supportsVision = false,
            quantization = "INT8 (Open)",
            recommendedContext = 2048,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.IDEAL_12GB,
            requiresHfToken = false,
            description = "토큰 없이 즉시 다운로드 가능한 한국어 우수 오픈 LiteRT-LM 모델 (~1.6GB)."
        ),
        CuratedModelPreset(
            id = "gguf-qwen3-4b-q4km",
            name = "Qwen 3 4B Instruct (GGUF Q4_K_M)",
            repoId = "Qwen/Qwen3-4B-GGUF",
            filename = "Qwen3-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            sizeBytes = 2_500_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = false,
            quantization = "Q4_K_M",
            recommendedContext = 8192,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.IDEAL_12GB,
            requiresHfToken = false,
            description = "12GB 폴드8 데일리 주력 추천! 한국어·코딩·추론 균형 최상, Vulkan GPU + Q8 KV 8K 컨텍스트 여유 구동."
        ),
        CuratedModelPreset(
            id = "gguf-smolvlm2-2.2b",
            name = "SmolVLM2 2.2B Instruct (GGUF VLM)",
            repoId = "ggml-org/SmolVLM2-2.2B-Instruct-GGUF",
            filename = "SmolVLM2-2.2B-Instruct-Q4_K_M.gguf",
            mmprojFilename = "mmproj-SmolVLM2-2.2B-Instruct-f16.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/SmolVLM2-2.2B-Instruct-GGUF/resolve/main/SmolVLM2-2.2B-Instruct-Q4_K_M.gguf",
            mmprojDownloadUrl = "https://huggingface.co/ggml-org/SmolVLM2-2.2B-Instruct-GGUF/resolve/main/mmproj-SmolVLM2-2.2B-Instruct-f16.gguf",
            sizeBytes = 1_120_000_000L,
            mmprojSizeBytes = 860_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = true,
            quantization = "Q4_K_M + mmproj",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.IDEAL_12GB,
            requiresHfToken = false,
            description = "카메라·사진 분석(VLM)을 토큰 없이 바로 테스트할 수 있는 경량 libmtmd GGUF 비전 모델 (~2.0GB)."
        ),
        CuratedModelPreset(
            id = "gguf-qwen25-vl-3b",
            name = "Qwen 2.5 VL 3B Instruct (GGUF VLM)",
            repoId = "ggml-org/Qwen2.5-VL-3B-Instruct-GGUF",
            filename = "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            mmprojFilename = "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            mmprojDownloadUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
            sizeBytes = 1_930_000_000L,
            mmprojSizeBytes = 710_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = true,
            quantization = "Q4_K_M + Q8 mmproj",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q8_0,
            ramFitTier = RamFitTier.COMFORTABLE_12GB,
            requiresHfToken = false,
            description = "한국어 OCR·문서·사진 이해력이 뛰어난 멀티모달 GGUF VLM (~2.6GB)."
        ),
        CuratedModelPreset(
            id = "gguf-qwen3-8b-q4km",
            name = "Qwen 3 8B Instruct (GGUF Q4_K_M)",
            repoId = "Qwen/Qwen3-8B-GGUF",
            filename = "Qwen3-8B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen3-8B-GGUF/resolve/main/Qwen3-8B-Q4_K_M.gguf",
            sizeBytes = 5_030_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = false,
            quantization = "Q4_K_M",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q4_0,
            ramFitTier = RamFitTier.MAX_12GB,
            requiresHfToken = false,
            description = "12GB 폴드8에서 상주 구동 가능한 최대급 밀집 모델 (~5.0GB). mmap + Q4_0 KV 캐시 권장."
        ),
        CuratedModelPreset(
            id = "gguf-qwen4-35b-a3b-iq2xxs",
            name = "Qwen4-35B-A3B MoE + 20B Engram (UFS 스트리밍)",
            repoId = "unsloth/Qwen4-35B-A3B-GGUF",
            filename = "Qwen4-35B-A3B-UD-IQ2_XXS.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF/resolve/main/Qwen4-35B-A3B-UD-IQ2_XXS.gguf",
            sizeBytes = 19_500_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = false,
            quantization = "IQ2_XXS + Lazy Engram",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q4_0,
            ramFitTier = RamFitTier.MOE_FLASH_STREAM,
            requiresHfToken = false,
            description = "35B MoE + 20B Engram 테이블(총 57B, 활성 3.8B). Direct I/O + Lazy Engram 모드로 20B 테이블을 UFS에서 직접 조회해 12GB 폴드8에서 구동."
        ),
        CuratedModelPreset(
            id = "gguf-qwen35-35b-a3b-iq3xxs",
            name = "Qwen3.5-35B-A3B MoE (UFS 스트리밍)",
            repoId = "unsloth/Qwen3.5-35B-A3B-GGUF",
            filename = "Qwen3.5-35B-A3B-UD-IQ3_XXS.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-35B-A3B-GGUF/resolve/main/Qwen3.5-35B-A3B-UD-IQ3_XXS.gguf",
            sizeBytes = 15_200_000_000L,
            engineKind = EngineKind.LLAMA_CPP,
            recommendedBackend = ComputeBackend.GPU,
            supportsVision = false,
            quantization = "IQ3_XXS MoE",
            recommendedContext = 4096,
            recommendedKvQuant = KvCacheQuant.Q4_0,
            ramFitTier = RamFitTier.MOE_FLASH_STREAM,
            requiresHfToken = false,
            description = "35B MoE (활성 3B). Hot Expert RAM 캐시 + UFS Direct I/O 스트리밍으로 12GB 폴드8에서 대용량 코딩 모델 실행."
        )
    )

    fun detectQuantizationTag(filename: String): String {
        val regex = Regex("(Q[2-8]_[0-9A-Z_]+|IQ[1-4]_[A-Z]+|INT4|INT8|F16|BF16|FP16)", RegexOption.IGNORE_CASE)
        return regex.find(filename)?.value?.uppercase() ?: "QUANT"
    }

    fun inferEngineKind(filename: String): EngineKind {
        val lower = filename.lowercase()
        return if (lower.endsWith(".litertlm") || lower.endsWith(".task")) {
            EngineKind.LITERT_LM
        } else {
            EngineKind.LLAMA_CPP
        }
    }

    fun scanLocalModels(modelsDir: File): List<LocalModelEntry> {
        if (!modelsDir.exists()) return emptyList()
        val files = modelsDir.listFiles()?.filter { it.isFile && it.length() > 1024 } ?: return emptyList()
        val mmprojMap = files
            .filter { it.name.lowercase().contains("mmproj") && it.name.lowercase().endsWith(".gguf") }
            .associateBy { it.name.lowercase() }

        return files
            .filter { f ->
                val n = f.name.lowercase()
                !n.endsWith(".part") &&
                    !n.contains("mmproj") &&
                    (n.endsWith(".gguf") || n.endsWith(".litertlm") || n.endsWith(".task"))
            }
            .map { f ->
                val kind = inferEngineKind(f.name)
                val matchedPreset = presets.firstOrNull { it.filename.equals(f.name, ignoreCase = true) }
                val matchedMmproj = matchedPreset?.mmprojFilename?.let { File(modelsDir, it) }
                    ?.takeIf { it.exists() }
                    ?: mmprojMap.values.firstOrNull { mp ->
                        val base = f.nameWithoutExtension.lowercase().take(12)
                        mp.name.lowercase().contains(base)
                    }

                LocalModelEntry(
                    id = matchedPreset?.id ?: f.name,
                    name = matchedPreset?.name ?: f.nameWithoutExtension,
                    filePath = f.absolutePath,
                    mmprojPath = matchedMmproj?.absolutePath,
                    sizeBytes = f.length(),
                    engineKind = kind,
                    supportsVision = matchedPreset?.supportsVision ?: (matchedMmproj != null || f.name.lowercase().contains("vl")),
                    quantization = matchedPreset?.quantization ?: detectQuantizationTag(f.name),
                    sourceRepo = matchedPreset?.repoId,
                    addedAtMs = f.lastModified()
                )
            }
            .sortedByDescending { it.addedAtMs }
    }
}
