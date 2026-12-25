package com.foldedge.ai

import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.models.Fold8ModelCatalog
import com.foldedge.ai.models.HuggingFaceClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogAndHfParserTest {

    @Test
    fun `engine kind routing distinguishes LiteRT-LM and GGUF accurately`() {
        assertEquals(EngineKind.LITERT_LM, Fold8ModelCatalog.inferEngineKind("gemma-3n-E2B-it-int4.litertlm"))
        assertEquals(EngineKind.LITERT_LM, Fold8ModelCatalog.inferEngineKind("gemma3-1b.task"))
        assertEquals(EngineKind.LLAMA_CPP, Fold8ModelCatalog.inferEngineKind("Qwen3-4B-Q4_K_M.gguf"))
    }

    @Test
    fun `quantization tag parser extracts common GGUF and LiteRT quant strings`() {
        assertEquals("Q4_K_M", Fold8ModelCatalog.detectQuantizationTag("Qwen3-4B-Q4_K_M.gguf"))
        assertEquals("IQ4_XS", Fold8ModelCatalog.detectQuantizationTag("model-IQ4_XS.gguf"))
        assertEquals("INT4", Fold8ModelCatalog.detectQuantizationTag("gemma-3n-E2B-it-int4.litertlm"))
    }

    @Test
    fun `HuggingFaceClient parses search and repo tree JSON`() {
        val client = HuggingFaceClient()
        val searchJson = """
            [
              {"id":"Qwen/Qwen3-4B-GGUF","downloads":125000,"likes":420,"tags":["gguf","qwen3"],"gated":false},
              {"id":"google/gemma-3n-E2B-it-litert-lm","downloads":88000,"likes":310,"tags":["litert"],"gated":"manual"}
            ]
        """.trimIndent()
        val parsed = client.parseSearchResponse(searchJson)
        assertEquals(2, parsed.size)
        assertEquals("Qwen/Qwen3-4B-GGUF", parsed[0].repoId)
        assertFalse(parsed[0].gated)
        assertTrue(parsed[1].gated)

        val treeJson = """
            [
              {"path":"README.md","size":2048},
              {"path":"Qwen2.5-VL-3B-Q4_K_M.gguf","lfs":{"size":1930000000}},
              {"path":"mmproj-Qwen2.5-VL-3B-Q8_0.gguf","lfs":{"size":710000000}},
              {"path":"model-int4.litertlm","size":600000000}
            ]
        """.trimIndent()
        val files = client.parseTreeResponse("demo/repo", treeJson)
        assertEquals(3, files.size)
        assertTrue(files.any { it.isMmproj && it.quantizationTag == "Q8_0" })
        assertTrue(files.any { it.engineKind == EngineKind.LITERT_LM })
        assertTrue(files.any { it.engineKind == EngineKind.LLAMA_CPP && !it.isMmproj })
    }
}
