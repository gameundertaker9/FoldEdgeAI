package com.foldedge.ai.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.foldedge.ai.data.AppSettings
import com.foldedge.ai.data.ChatConversation
import com.foldedge.ai.data.StoredChatMessage
import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.EngineRuntimeStatus
import com.foldedge.ai.system.LiveTelemetrySnapshot
import com.foldedge.ai.system.ThermalLevel
import com.foldedge.ai.ui.PendingAttachment
import com.foldedge.ai.ui.theme.FoldEdgeColors
import java.io.File

@Composable
fun ChatWorkspaceScreen(
    isExpandedFoldable: Boolean,
    conversations: List<ChatConversation>,
    activeConversationId: String,
    engineStatus: EngineRuntimeStatus,
    telemetry: LiveTelemetrySnapshot,
    settings: AppSettings,
    pendingAttachments: List<PendingAttachment>,
    onSelectConversation: (String) -> Unit,
    onNewConversation: () -> Unit,
    onDeleteConversation: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onClearKvCache: () -> Unit,
    onUpdateSystemPrompt: (String) -> Unit,
    onUpdateTemperature: (Float) -> Unit,
    onUpdateTopP: (Float) -> Unit,
    onUpdateMaxTokens: (Int) -> Unit,
    onNavigateToModels: () -> Unit
) {
    val activeConversation = conversations.firstOrNull { it.id == activeConversationId } ?: conversations.first()
    var showTuningDrawer by remember { mutableStateOf(false) }

    Row(modifier = Modifier.fillMaxSize()) {
        // Unfolded Galaxy Z Fold 8 (4:3 7.6" main screen): Persistent Left History + Hardware Mini-HUD Pane
        if (isExpandedFoldable) {
            Column(
                modifier = Modifier
                    .width(268.dp)
                    .fillMaxHeight()
                    .background(FoldEdgeColors.SurfaceDark)
                    .border(width = 1.dp, color = FoldEdgeColors.BorderSubtle)
                    .padding(12.dp)
            ) {
                HardwareMiniHudCard(
                    engineStatus = engineStatus,
                    telemetry = telemetry,
                    onOpenModels = onNavigateToModels
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("대화 세션", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onNewConversation, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, contentDescription = "새 대화", tint = FoldEdgeColors.NpuCyan)
                    }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(conversations, key = { it.id }) { conv ->
                        val selected = conv.id == activeConversation.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) FoldEdgeColors.SurfaceCard else Color.Transparent)
                                .clickable { onSelectConversation(conv.id) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${conv.messages.size}개 메시지",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = FoldEdgeColors.TextSecondary
                                )
                            }
                            if (conversations.size > 1) {
                                IconButton(
                                    onClick = { onDeleteConversation(conv.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "삭제",
                                        tint = FoldEdgeColors.TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Main Chat Pane
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(FoldEdgeColors.Obsidian)
        ) {
            ChatTopStatusBar(
                isExpandedFoldable = isExpandedFoldable,
                engineStatus = engineStatus,
                telemetry = telemetry,
                showTuning = showTuningDrawer,
                onToggleTuning = { showTuningDrawer = !showTuningDrawer },
                onNewChat = onNewConversation,
                onClearKv = onClearKvCache,
                onOpenModels = onNavigateToModels
            )

            if (showTuningDrawer) {
                SamplingTuningPanel(
                    systemPrompt = activeConversation.systemPrompt,
                    settings = settings,
                    onUpdateSystemPrompt = onUpdateSystemPrompt,
                    onUpdateTemperature = onUpdateTemperature,
                    onUpdateTopP = onUpdateTopP,
                    onUpdateMaxTokens = onUpdateMaxTokens
                )
            }

            // Messages Stream
            val listState = rememberLazyListState()
            LaunchedEffect(activeConversation.messages.size, activeConversation.messages.lastOrNull()?.text?.length) {
                if (activeConversation.messages.isNotEmpty()) {
                    listState.animateScrollToItem(activeConversation.messages.lastIndex)
                }
            }

            if (activeConversation.messages.isEmpty()) {
                EmptyChatWelcome(
                    engineStatus = engineStatus,
                    onOpenModels = onNavigateToModels,
                    onQuickPrompt = onSendMessage,
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(activeConversation.messages, key = { it.id }) { msg ->
                        ChatMessageBubble(message = msg)
                    }
                }
            }

            // Attached VLM Images Preview Strip
            if (pendingAttachments.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(FoldEdgeColors.SurfaceDark)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(pendingAttachments, key = { it.id }) { att ->
                        val bmp = remember(att.id) {
                            BitmapFactory.decodeByteArray(att.jpegBytes, 0, att.jpegBytes.size)?.asImageBitmap()
                        }
                        Box(modifier = Modifier.size(64.dp)) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "첨부 이미지",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .border(1.dp, FoldEdgeColors.NpuCyan, RoundedCornerShape(10.dp))
                                )
                            }
                            IconButton(
                                onClick = { onRemoveAttachment(att.id) },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(20.dp)
                                    .background(Color.Black.copy(alpha = 0.7f), CircleShape)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "제거", tint = Color.White, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }
            }

            // Composer Bar
            ChatComposerBar(
                isGenerating = engineStatus is EngineRuntimeStatus.Generating,
                visionEnabled = (engineStatus as? EngineRuntimeStatus.Ready)?.state?.visionEnabled
                    ?: (engineStatus as? EngineRuntimeStatus.Generating)?.state?.visionEnabled
                    ?: true,
                onSend = onSendMessage,
                onStop = onStopGeneration,
                onPickImage = onPickImage,
                onCaptureCamera = onCaptureCamera
            )
        }
    }
}

@Composable
private fun HardwareMiniHudCard(
    engineStatus: EngineRuntimeStatus,
    telemetry: LiveTelemetrySnapshot,
    onOpenModels: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("FOLD8 ENGINE", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.NpuCyan)
                val thermalColor = when (telemetry.thermalLevel) {
                    ThermalLevel.NONE, ThermalLevel.LIGHT -> FoldEdgeColors.SafeGreen
                    ThermalLevel.MODERATE -> FoldEdgeColors.WarnOrange
                    ThermalLevel.SEVERE, ThermalLevel.CRITICAL -> FoldEdgeColors.DangerRed
                }
                Text(
                    "${"%.1f".format(telemetry.batteryTempC)}°C",
                    style = MaterialTheme.typography.labelSmall,
                    color = thermalColor
                )
            }

            when (engineStatus) {
                is EngineRuntimeStatus.Ready -> {
                    Text(
                        engineStatus.state.config.modelName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${engineStatus.state.resolvedBackend.label} · ${if (engineStatus.state.visionEnabled) "VLM" else "LLM"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = backendAccentColor(engineStatus.state.resolvedBackend)
                    )
                }
                is EngineRuntimeStatus.Generating -> {
                    Text(engineStatus.state.config.modelName, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text("추론 중 (${engineStatus.state.resolvedBackend.shortLabel})...", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.NpuCyan)
                }
                is EngineRuntimeStatus.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("모델 로딩 중...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                else -> {
                    Text("모델 미로드", style = MaterialTheme.typography.bodyMedium, color = FoldEdgeColors.TextSecondary)
                    TextButton(onClick = onOpenModels, contentPadding = PaddingValues(0.dp)) {
                        Text("모델 허브에서 불러오기 →", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // 12GB RAM Mini Gauge
            LinearProgressIndicator(
                progress = { telemetry.ram.usageRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = if (telemetry.ram.availableRamMb < 2000L) FoldEdgeColors.DangerRed else FoldEdgeColors.SafeGreen,
                trackColor = FoldEdgeColors.BorderSubtle
            )
            Text(
                "RAM 여유 ${"%.1f".format(telemetry.ram.availableRamMb / 1024.0)}GB / ${"%.0f".format(telemetry.ram.totalRamMb / 1024.0)}GB · App ${telemetry.ram.appPssMb}MB",
                style = MaterialTheme.typography.labelSmall,
                color = FoldEdgeColors.TextSecondary
            )
        }
    }
}

@Composable
private fun ChatTopStatusBar(
    isExpandedFoldable: Boolean,
    engineStatus: EngineRuntimeStatus,
    telemetry: LiveTelemetrySnapshot,
    showTuning: Boolean,
    onToggleTuning: () -> Unit,
    onNewChat: () -> Unit,
    onClearKv: () -> Unit,
    onOpenModels: () -> Unit
) {
    Surface(color = FoldEdgeColors.SurfaceDark, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenModels() }
            ) {
                val title = when (engineStatus) {
                    is EngineRuntimeStatus.Ready -> engineStatus.state.config.modelName
                    is EngineRuntimeStatus.Generating -> engineStatus.state.config.modelName
                    is EngineRuntimeStatus.Loading -> "로딩: ${engineStatus.modelName}"
                    is EngineRuntimeStatus.Error -> "엔진 오류"
                    EngineRuntimeStatus.Idle -> "모델 선택 필요 (탭하여 열기)"
                }
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when (engineStatus) {
                    is EngineRuntimeStatus.Ready ->
                        "${engineStatus.state.resolvedBackend.shortLabel} · ${engineStatus.state.config.engineKind.displayName}"
                    is EngineRuntimeStatus.Generating -> "토큰 스트리밍 생성 중..."
                    is EngineRuntimeStatus.Loading -> engineStatus.stage
                    is EngineRuntimeStatus.Error -> engineStatus.message
                    EngineRuntimeStatus.Idle ->
                        "RAM 여유 ${"%.1f".format(telemetry.ram.availableRamMb / 1024.0)}GB · ${"%.1f".format(telemetry.batteryTempC)}°C"
                }
                Text(sub, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.NpuCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            if (!isExpandedFoldable) {
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Default.Add, contentDescription = "새 대화")
                }
            }
            IconButton(onClick = onClearKv) {
                Icon(Icons.Default.Refresh, contentDescription = "KV 캐시 초기화")
            }
            IconButton(onClick = onToggleTuning) {
                Icon(
                    Icons.Default.Tune,
                    contentDescription = "샘플링 설정",
                    tint = if (showTuning) FoldEdgeColors.NpuCyan else FoldEdgeColors.TextSecondary
                )
            }
        }
    }
    HorizontalDivider(color = FoldEdgeColors.BorderSubtle)
}

@Composable
private fun SamplingTuningPanel(
    systemPrompt: String,
    settings: AppSettings,
    onUpdateSystemPrompt: (String) -> Unit,
    onUpdateTemperature: (Float) -> Unit,
    onUpdateTopP: (Float) -> Unit,
    onUpdateMaxTokens: (Int) -> Unit
) {
    var localPrompt by remember(systemPrompt) { mutableStateOf(systemPrompt) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(FoldEdgeColors.SurfaceElevated)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("추론 샘플링 & 시스템 프롬프트", style = MaterialTheme.typography.titleMedium, color = FoldEdgeColors.NpuCyan)
        OutlinedTextField(
            value = localPrompt,
            onValueChange = {
                localPrompt = it
                onUpdateSystemPrompt(it)
            },
            label = { Text("System Prompt") },
            maxLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Temp: ${"%.2f".format(settings.sampling.temperature)}", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = settings.sampling.temperature,
                    onValueChange = onUpdateTemperature,
                    valueRange = 0f..1.5f
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Top-P: ${"%.2f".format(settings.sampling.topP)}", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = settings.sampling.topP,
                    onValueChange = onUpdateTopP,
                    valueRange = 0.1f..1.0f
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Max Tok: ${settings.sampling.maxTokens}", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = settings.sampling.maxTokens.toFloat(),
                    onValueChange = { onUpdateMaxTokens(it.toInt().coerceIn(64, 4096)) },
                    valueRange = 64f..2048f
                )
            }
        }
    }
    HorizontalDivider(color = FoldEdgeColors.BorderSubtle)
}

@Composable
private fun EmptyChatWelcome(
    engineStatus: EngineRuntimeStatus,
    onOpenModels: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.Memory,
            contentDescription = null,
            tint = FoldEdgeColors.NpuCyan,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text("FoldEdge AI Engine", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(6.dp))
        Text(
            "Galaxy Z Fold 8 (12GB RAM · Snapdragon 8 Elite Gen 5)\nHexagon v81 NPU + Adreno 840 Vulkan 하이브리드 로컬 추론",
            style = MaterialTheme.typography.bodyMedium,
            color = FoldEdgeColors.TextSecondary
        )
        Spacer(Modifier.height(20.dp))
        if (engineStatus !is EngineRuntimeStatus.Ready) {
            Button(
                onClick = onOpenModels,
                colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.NpuCyan, contentColor = Color.Black)
            ) {
                Text("모델 허브에서 로컬 모델 받기 / 로드")
            }
        } else {
            val prompts = listOf(
                "갤럭시 Z 폴드8의 Hexagon NPU 장점을 3줄로 요약해줘",
                "오프라인 환경에서 쓸 수 있는 Kotlin 코루틴 예제 작성해줘",
                "오늘 할 일 우선순위를 정하는 프레임워크를 제안해줘"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                prompts.forEach { p ->
                    AssistChip(
                        onClick = { onQuickPrompt(p) },
                        label = { Text(p, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = AssistChipDefaults.assistChipColors(containerColor = FoldEdgeColors.SurfaceElevated)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(message: StoredChatMessage) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = if (isUser) FoldEdgeColors.SurfaceCard else FoldEdgeColors.SurfaceElevated,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            modifier = Modifier
                .widthIn(max = 680.dp)
                .border(
                    width = 1.dp,
                    color = if (isUser) FoldEdgeColors.NpuCyan.copy(alpha = 0.35f) else FoldEdgeColors.BorderSubtle,
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp
                    )
                )
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message.imagePaths.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(message.imagePaths) { path ->
                            val bmp = remember(path) {
                                File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }
                            }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "첨부 이미지",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(120.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                        }
                    }
                }
                Text(
                    text = message.text.ifEmpty { "생성 중..." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = FoldEdgeColors.TextPrimary
                )
                message.metrics?.let { m ->
                    Text(
                        text = "${m.activeBackend.shortLabel} · TTFT ${"%.0f".format(m.ttftMs)}ms · ${"%.1f".format(m.decodeTps)} tok/s · ${m.decodeTokens} tok",
                        style = MaterialTheme.typography.labelSmall,
                        color = backendAccentColor(m.activeBackend)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    isGenerating: Boolean,
    visionEnabled: Boolean,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    Surface(color = FoldEdgeColors.SurfaceDark, tonalElevation = 4.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (visionEnabled) {
                IconButton(onClick = onPickImage, enabled = !isGenerating) {
                    Icon(Icons.Default.Image, contentDescription = "갤러리 이미지 첨부", tint = FoldEdgeColors.GpuViolet)
                }
                IconButton(onClick = onCaptureCamera, enabled = !isGenerating) {
                    Icon(Icons.Default.CameraAlt, contentDescription = "카메라 VLM 촬영", tint = FoldEdgeColors.GpuViolet)
                }
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("온디바이스 모델에게 질문하거나 이미지를 첨부하세요...") },
                maxLines = 4,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            )
            if (isGenerating) {
                IconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .size(44.dp)
                        .background(FoldEdgeColors.DangerRed, CircleShape)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "중지", tint = Color.Black)
                }
            } else {
                IconButton(
                    onClick = {
                        val toSend = draft
                        draft = ""
                        onSend(toSend)
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .background(FoldEdgeColors.NpuCyan, CircleShape)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "전송", tint = Color.Black)
                }
            }
        }
    }
}

fun backendAccentColor(backend: ComputeBackend): Color = when (backend) {
    ComputeBackend.NPU -> FoldEdgeColors.NpuCyan
    ComputeBackend.GPU -> FoldEdgeColors.GpuViolet
    ComputeBackend.CPU -> FoldEdgeColors.CpuAmber
    ComputeBackend.AUTO -> FoldEdgeColors.SafeGreen
}
