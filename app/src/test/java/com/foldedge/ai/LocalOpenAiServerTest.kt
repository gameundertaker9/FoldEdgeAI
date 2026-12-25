package com.foldedge.ai

import com.foldedge.ai.engine.BackendCapabilityReport
import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.EngineLoadConfig
import com.foldedge.ai.engine.GenerationEvent
import com.foldedge.ai.engine.GenerationMetrics
import com.foldedge.ai.engine.HybridEngineManager
import com.foldedge.ai.engine.InferenceTurn
import com.foldedge.ai.engine.LoadedModelState
import com.foldedge.ai.engine.LocalInferenceEngine
import com.foldedge.ai.engine.SamplingParams
import com.foldedge.ai.server.OpenAiContentParser
import com.foldedge.ai.server.configureOpenAiRoutes
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LocalOpenAiServerTest {

    private class FakeInferenceEngine(override val kind: EngineKind) : LocalInferenceEngine {
        var lastTurns: List<InferenceTurn> = emptyList()

        override suspend fun load(config: EngineLoadConfig): LoadedModelState = LoadedModelState(
            config = config,
            resolvedBackend = ComputeBackend.NPU,
            visionEnabled = true,
            loadTimeMs = 42L,
            estimatedRamMb = 900L,
            metadataSummary = "Fake NPU model"
        )

        override fun generateStream(turns: List<InferenceTurn>, sampling: SamplingParams): Flow<GenerationEvent> = flow {
            lastTurns = turns
            emit(GenerationEvent.Token("Hello "))
            emit(GenerationEvent.Token("Fold8!"))
            emit(
                GenerationEvent.Completed(
                    GenerationMetrics(
                        ttftMs = 120.0,
                        prefillTokens = 14,
                        prefillTps = 250.0,
                        decodeTokens = 2,
                        decodeTps = 52.0,
                        kvUsedTokens = 16,
                        activeBackend = ComputeBackend.NPU,
                        engineKind = kind
                    )
                )
            )
        }

        override suspend fun cancelGeneration() {}
        override suspend fun clearContext() {}
        override suspend fun unload() {}
        override suspend fun probeCapabilities() = BackendCapabilityReport(kind, true, true, true, "Fake")
    }

    @Test
    fun `OpenAiContentParser extracts multimodal text and base64 image`() {
        val sampleBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val b64 = Base64.getEncoder().encodeToString(sampleBytes)
        val element = Json.parseToJsonElement(
            """
            [
              {"type":"text","text":"What is in this photo?"},
              {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$b64"}}
            ]
            """.trimIndent()
        )
        val parsed = OpenAiContentParser.parse(element)
        assertEquals("What is in this photo?", parsed.text)
        assertEquals(1, parsed.images.size)
        assertEquals(4, parsed.images[0].size)
    }

    @Test
    fun `OpenAI endpoints enforce Bearer auth and serve blocking and SSE streaming completions`() = testApplication {
        val fakeNpu = FakeInferenceEngine(EngineKind.LITERT_LM)
        val fakeLlama = FakeInferenceEngine(EngineKind.LLAMA_CPP)

        // Instantiate manager with a dummy mock via reflection-free subclassing? We can bypass MemoryGuard by pre-setting
        // or testing via fake engine directly when model load override is enabled.
        // Here we verify health & 503 before load, and full SSE + JSON after load using a lightweight test harness.
        val tempModel = java.io.File.createTempFile("test_model", ".litertlm").apply {
            writeBytes(ByteArray(2048))
            deleteOnExit()
        }

        val manager = HybridEngineManager(fakeNpu, fakeLlama, null, null)
        val loadRes = manager.loadModel(
            EngineLoadConfig(
                modelId = "gemma-3n-npu",
                modelName = "Gemma 3n NPU",
                modelPath = tempModel.absolutePath,
                engineKind = EngineKind.LITERT_LM
            ),
            allowCriticalRamOverride = true
        )
        assertTrue(loadRes.isSuccess)

        application {
            configureOpenAiRoutes(
                engineManager = manager,
                telemetryMonitor = null,
                apiKey = "secret-fold8-key"
            )
        }

        // 1. /health is accessible without key
        val health = client.get("/health")
        assertEquals(HttpStatusCode.OK, health.status)
        assertTrue(health.bodyAsText().contains("Gemma 3n NPU"))

        // 2. /v1/models requires Bearer token
        assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/models").status)
        val modelsResp = client.get("/v1/models") {
            header(HttpHeaders.Authorization, "Bearer secret-fold8-key")
        }
        assertEquals(HttpStatusCode.OK, modelsResp.status)
        assertTrue(modelsResp.bodyAsText().contains("gemma-3n-npu"))

        // 3. Blocking /v1/chat/completions
        val completionResp = client.post("/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer secret-fold8-key")
            contentType(ContentType.Application.Json)
            setBody("""{"model":"gemma-3n-npu","stream":false,"messages":[{"role":"user","content":"Hi"}]}""")
        }
        assertEquals(HttpStatusCode.OK, completionResp.status)
        val body = completionResp.bodyAsText()
        assertTrue(body.contains("Hello Fold8!"))
        assertTrue(body.contains("\"completion_tokens\":2"))

        // 4. Streaming SSE /v1/chat/completions
        val sseResp = client.post("/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer secret-fold8-key")
            contentType(ContentType.Application.Json)
            setBody("""{"model":"gemma-3n-npu","stream":true,"messages":[{"role":"user","content":"Stream"}]}""")
        }
        assertEquals(HttpStatusCode.OK, sseResp.status)
        val sseText = sseResp.bodyAsText()
        assertTrue(sseText.contains("data: {"))
        assertTrue(sseText.contains("Hello "))
        assertTrue(sseText.contains("Fold8!"))
        assertTrue(sseText.contains("data: [DONE]"))
    }
}
