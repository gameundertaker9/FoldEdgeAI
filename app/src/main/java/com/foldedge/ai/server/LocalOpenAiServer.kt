package com.foldedge.ai.server

import com.foldedge.ai.engine.GenerationEvent
import com.foldedge.ai.engine.GenerationMetrics
import com.foldedge.ai.engine.HybridEngineManager
import com.foldedge.ai.engine.InferenceTurn
import com.foldedge.ai.engine.SamplingParams
import com.foldedge.ai.system.HardwareTelemetryMonitor
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.cacheControl
import io.ktor.server.response.respond
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 11434,
    val apiKey: String = ""
)

data class ServerRequestLog(
    val timestampMs: Long,
    val method: String,
    val path: String,
    val statusCode: Int,
    val summary: String
)

data class LocalServerStatus(
    val isRunning: Boolean = false,
    val config: ServerConfig = ServerConfig(),
    val error: String? = null
)

class LocalOpenAiServer(
    private val engineManager: HybridEngineManager,
    private val telemetryMonitor: HardwareTelemetryMonitor
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private var server: EmbeddedServer<*, *>? = null

    private val _status = MutableStateFlow(LocalServerStatus())
    val status: StateFlow<LocalServerStatus> = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<ServerRequestLog>>(emptyList())
    val logs: StateFlow<List<ServerRequestLog>> = _logs.asStateFlow()

    @Synchronized
    fun start(config: ServerConfig): Result<Unit> = runCatching {
        stop()
        val instance = embeddedServer(CIO, host = config.host, port = config.port) {
            configureOpenAiRoutes(
                engineManager = engineManager,
                telemetryMonitor = telemetryMonitor,
                apiKey = config.apiKey,
                json = json,
                onLog = ::appendLog
            )
        }
        instance.start(wait = false)
        server = instance
        _status.value = LocalServerStatus(isRunning = true, config = config, error = null)
        appendLog("SYS", "http://${config.host}:${config.port}", 200, "로컬 OpenAI 호환 API 서버 시작됨")
    }.onFailure { err ->
        _status.value = LocalServerStatus(isRunning = false, config = config, error = err.message)
    }

    @Synchronized
    fun stop() {
        val current = server
        server = null
        if (current != null) {
            runCatching { current.stop(gracePeriodMillis = 400, timeoutMillis = 1500) }
            appendLog("SYS", "/shutdown", 200, "로컬 API 서버 중지됨")
        }
        _status.update { it.copy(isRunning = false, error = null) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun appendLog(method: String, path: String, statusCode: Int, summary: String) {
        _logs.update { prev ->
            (listOf(ServerRequestLog(System.currentTimeMillis(), method, path, statusCode, summary)) + prev).take(50)
        }
    }
}

/**
 * Reusable Ktor module builder so both live CIO server and Ktor testApplication share identical routes.
 */
fun Application.configureOpenAiRoutes(
    engineManager: HybridEngineManager,
    telemetryMonitor: HardwareTelemetryMonitor?,
    apiKey: String,
    json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false },
    onLog: (String, String, Int, String) -> Unit = { _, _, _, _ -> }
) {
    install(ContentNegotiation) {
        json(json)
    }
    install(CORS) {
        anyHost()
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.Authorization)
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Options)
    }

    routing {
        get("/health") {
            val loaded = engineManager.currentLoadedState()
            call.respond(
                mapOf(
                    "status" to "ok",
                    "modelLoaded" to (loaded != null).toString(),
                    "activeModel" to (loaded?.config?.modelName ?: "none")
                )
            )
        }

        get("/v1/telemetry") {
            val loaded = engineManager.currentLoadedState()
            val live = telemetryMonitor?.readLiveSnapshot()
            val last = engineManager.lastMetrics.value
            val resp = TelemetryApiResponse(
                status = if (loaded != null) "ready" else "idle",
                activeModel = loaded?.config?.modelName,
                engine = loaded?.config?.engineKind?.displayName,
                backend = loaded?.resolvedBackend?.label,
                visionEnabled = loaded?.visionEnabled ?: false,
                ramTotalMb = live?.ram?.totalRamMb ?: 12288L,
                ramAvailableMb = live?.ram?.availableRamMb ?: 0L,
                appPssMb = live?.ram?.appPssMb ?: 0L,
                thermalStatus = live?.thermalLevel?.label ?: "Unknown",
                batteryTempC = live?.batteryTempC ?: 0f,
                lastTtftMs = last?.ttftMs,
                lastDecodeTps = last?.decodeTps
            )
            onLog("GET", "/v1/telemetry", 200, "RAM ${resp.ramAvailableMb}MB free")
            call.respond(resp)
        }

        get("/v1/models") {
            if (apiKey.isNotBlank() && call.request.header(HttpHeaders.Authorization) != "Bearer $apiKey") {
                onLog("GET", "/v1/models", 401, "Unauthorized")
                call.respond(HttpStatusCode.Unauthorized, OpenAiErrorEnvelope(OpenAiErrorDetail("Invalid API key")))
                return@get
            }
            val loaded = engineManager.currentLoadedState()
            val models = if (loaded != null) {
                listOf(
                    OpenAiModelObject(
                        id = loaded.config.modelId,
                        created = System.currentTimeMillis() / 1000L
                    )
                )
            } else {
                emptyList()
            }
            onLog("GET", "/v1/models", 200, "${models.size} active model(s)")
            call.respond(OpenAiModelListResponse(data = models))
        }

        post("/v1/chat/completions") {
            if (apiKey.isNotBlank() && call.request.header(HttpHeaders.Authorization) != "Bearer $apiKey") {
                onLog("POST", "/v1/chat/completions", 401, "Unauthorized")
                call.respond(HttpStatusCode.Unauthorized, OpenAiErrorEnvelope(OpenAiErrorDetail("Invalid API key")))
                return@post
            }

            val loaded = engineManager.currentLoadedState()
            if (loaded == null) {
                onLog("POST", "/v1/chat/completions", 503, "No model loaded")
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    OpenAiErrorEnvelope(OpenAiErrorDetail("No local model is currently loaded in FoldEdge AI.", "engine_not_ready"))
                )
                return@post
            }

            val request = runCatching { call.receive<OpenAiChatRequest>() }.getOrElse { err ->
                onLog("POST", "/v1/chat/completions", 400, "Malformed JSON: ${err.message}")
                call.respond(
                    HttpStatusCode.BadRequest,
                    OpenAiErrorEnvelope(OpenAiErrorDetail("Invalid request body: ${err.message}"))
                )
                return@post
            }

            val turns = request.messages.map { msg ->
                val parsed = OpenAiContentParser.parse(msg.content)
                InferenceTurn(role = msg.role, text = parsed.text, imageBytesList = parsed.images)
            }
            val sampling = SamplingParams(
                temperature = request.temperature ?: 0.7f,
                topP = request.topP ?: 0.9f,
                maxTokens = request.maxTokens ?: 1024,
                seed = request.seed ?: -1
            )

            val completionId = "chatcmpl-${UUID.randomUUID().toString().take(12)}"
            val createdSec = System.currentTimeMillis() / 1000L
            val modelId = loaded.config.modelId

            if (request.stream) {
                call.response.cacheControl(CacheControl.NoCache(null))
                call.respondTextWriter(contentType = ContentType.Text.EventStream) {
                    val roleChunk = OpenAiChatChunk(
                        id = completionId,
                        created = createdSec,
                        model = modelId,
                        choices = listOf(OpenAiChunkChoice(delta = OpenAiDelta(role = "assistant")))
                    )
                    write("data: ${json.encodeToString(roleChunk)}\n\n")
                    flush()

                    var finalMetrics: GenerationMetrics? = null
                    engineManager.generateStream(turns, sampling).collect { ev ->
                        when (ev) {
                            is GenerationEvent.Token -> {
                                val chunk = OpenAiChatChunk(
                                    id = completionId,
                                    created = createdSec,
                                    model = modelId,
                                    choices = listOf(OpenAiChunkChoice(delta = OpenAiDelta(content = ev.text)))
                                )
                                write("data: ${json.encodeToString(chunk)}\n\n")
                                flush()
                            }
                            is GenerationEvent.Completed -> {
                                finalMetrics = ev.metrics
                            }
                            is GenerationEvent.Error -> {
                                val errChunk = OpenAiChatChunk(
                                    id = completionId,
                                    created = createdSec,
                                    model = modelId,
                                    choices = listOf(OpenAiChunkChoice(delta = OpenAiDelta(content = "\n[Error: ${ev.message}]"), finishReason = "stop"))
                                )
                                write("data: ${json.encodeToString(errChunk)}\n\n")
                                flush()
                            }
                        }
                    }

                    val doneChunk = OpenAiChatChunk(
                        id = completionId,
                        created = createdSec,
                        model = modelId,
                        choices = listOf(OpenAiChunkChoice(delta = OpenAiDelta(), finishReason = "stop"))
                    )
                    write("data: ${json.encodeToString(doneChunk)}\n\n")
                    write("data: [DONE]\n\n")
                    flush()

                    onLog(
                        "POST",
                        "/v1/chat/completions (SSE)",
                        200,
                        "${finalMetrics?.decodeTokens ?: 0} tok · ${"%.1f".format(finalMetrics?.decodeTps ?: 0.0)} tok/s"
                    )
                }
            } else {
                val sb = StringBuilder()
                var finalMetrics: GenerationMetrics? = null
                var errorMessage: String? = null
                engineManager.generateStream(turns, sampling).collect { ev ->
                    when (ev) {
                        is GenerationEvent.Token -> sb.append(ev.text)
                        is GenerationEvent.Completed -> finalMetrics = ev.metrics
                        is GenerationEvent.Error -> errorMessage = ev.message
                    }
                }

                if (errorMessage != null) {
                    onLog("POST", "/v1/chat/completions", 500, errorMessage ?: "Inference error")
                    call.respond(
                        HttpStatusCode.InternalServerError,
                        OpenAiErrorEnvelope(OpenAiErrorDetail(errorMessage ?: "Inference error", "server_error"))
                    )
                    return@post
                }

                val promptTok = finalMetrics?.prefillTokens ?: 0
                val compTok = finalMetrics?.decodeTokens ?: 0
                val response = OpenAiChatCompletionResponse(
                    id = completionId,
                    created = createdSec,
                    model = modelId,
                    choices = listOf(
                        OpenAiChoice(
                            message = OpenAiResponseMessage(content = sb.toString()),
                            finishReason = "stop"
                        )
                    ),
                    usage = OpenAiUsage(
                        promptTokens = promptTok,
                        completionTokens = compTok,
                        totalTokens = promptTok + compTok
                    )
                )
                onLog(
                    "POST",
                    "/v1/chat/completions",
                    200,
                    "$compTok tok · ${"%.1f".format(finalMetrics?.decodeTps ?: 0.0)} tok/s"
                )
                call.respond(response)
            }
        }
    }
}
