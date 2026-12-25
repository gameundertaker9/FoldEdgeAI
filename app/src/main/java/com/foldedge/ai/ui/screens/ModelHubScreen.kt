package com.foldedge.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.foldedge.ai.data.AppSettings
import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.EngineRuntimeStatus
import com.foldedge.ai.engine.KvCacheQuant
import com.foldedge.ai.models.CuratedModelPreset
import com.foldedge.ai.models.DownloadStatus
import com.foldedge.ai.models.DownloadTaskState
import com.foldedge.ai.models.Fold8ModelCatalog
import com.foldedge.ai.models.HfModelFile
import com.foldedge.ai.models.LocalModelEntry
import com.foldedge.ai.models.RamFitTier
import com.foldedge.ai.system.MemoryLoadAssessment
import com.foldedge.ai.system.MemorySafetyLevel
import com.foldedge.ai.ui.HfBrowserState
import com.foldedge.ai.ui.theme.FoldEdgeColors

@Composable
fun ModelHubScreen(
    localModels: List<LocalModelEntry>,
    downloads: Map<String, DownloadTaskState>,
    engineStatus: EngineRuntimeStatus,
    settings: AppSettings,
    hfState: HfBrowserState,
    onDownloadPreset: (CuratedModelPreset) -> Unit,
    onPauseDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onAssessRam: (LocalModelEntry, ComputeBackend?, Boolean, Int?) -> MemoryLoadAssessment,
    onLoadLocalModel: (LocalModelEntry, ComputeBackend?, Boolean, Boolean, Int?) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteLocalModel: (LocalModelEntry) -> Unit,
    onImportLocalFile: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateHfQuery: (String, String) -> Unit,
    onSearchHf: () -> Unit,
    onInspectHfRepo: (String) -> Unit,
    onDownloadHfFile: (HfModelFile) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showTokenDialog by remember { mutableStateOf(false) }
    var pendingLoadModel by remember { mutableStateOf<LocalModelEntry?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FoldEdgeColors.Obsidian)
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(FoldEdgeColors.SurfaceDark)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("모델 허브 & 12GB RAM 매니저", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "LiteRT-LM (Hexagon v81 NPU) + llama.cpp (GGUF Vulkan/VLM)",
                    style = MaterialTheme.typography.labelSmall,
                    color = FoldEdgeColors.NpuCyan
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showTokenDialog = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (settings.hfToken.isBlank()) "HF 토큰" else "토큰 설정됨", style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = onImportLocalFile,
                    colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.SurfaceCard, contentColor = FoldEdgeColors.TextPrimary),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("로컬 파일", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Global Runtime Config Strip (Backend + Context + KV Cache Quant)
        RuntimeConfigStrip(settings = settings, onUpdateSettings = onUpdateSettings)

        // Active Download Queue Banner
        val activeDownloads = downloads.values.filter { it.status != DownloadStatus.COMPLETED }
        if (activeDownloads.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FoldEdgeColors.SurfaceElevated)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                activeDownloads.forEach { task ->
                    DownloadTaskRow(
                        task = task,
                        onPause = { onPauseDownload(task.id) },
                        onCancel = { onCancelDownload(task.id) }
                    )
                }
            }
        }

        TabRow(selectedTabIndex = selectedTab, containerColor = FoldEdgeColors.SurfaceDark) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("폴드8 추천 (${Fold8ModelCatalog.presets.size})") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("설치됨 (${localModels.size})") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("HF 실시간 탐색") })
        }

        when (selectedTab) {
            0 -> CuratedCatalogTab(
                localModels = localModels,
                downloads = downloads,
                onDownloadPreset = onDownloadPreset,
                onSelectInstalled = { pendingLoadModel = it }
            )
            1 -> InstalledModelsTab(
                localModels = localModels,
                engineStatus = engineStatus,
                onRequestLoad = { pendingLoadModel = it },
                onUnload = onUnloadModel,
                onDelete = onDeleteLocalModel,
                onImportLocalFile = onImportLocalFile
            )
            2 -> HuggingFaceExplorerTab(
                hfState = hfState,
                onUpdateQuery = onUpdateHfQuery,
                onSearch = onSearchHf,
                onInspectRepo = onInspectHfRepo,
                onDownloadFile = onDownloadHfFile
            )
        }
    }

    // HF Token Dialog
    if (showTokenDialog) {
        var tokenDraft by remember(settings.hfToken) { mutableStateOf(settings.hfToken) }
        AlertDialog(
            onDismissRequest = { showTokenDialog = false },
            title = { Text("Hugging Face Access Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Gemma 3 / 3n 같은 Gated 모델을 다운로드할 때 필요합니다. 기기 내부 저장소에만 안전하게 저장됩니다.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = tokenDraft,
                        onValueChange = { tokenDraft = it },
                        label = { Text("hf_...") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateSettings { it.copy(hfToken = tokenDraft.trim()) }
                    showTokenDialog = false
                }) { Text("저장") }
            },
            dismissButton = {
                TextButton(onClick = { showTokenDialog = false }) { Text("닫기") }
            }
        )
    }

    // 12GB RAM Guard Pre-Flight Load Dialog
    pendingLoadModel?.let { entry ->
        var chosenBackend by remember(entry.id) {
            mutableStateOf(
                if (entry.engineKind == EngineKind.LITERT_LM) ComputeBackend.NPU else settings.preferredBackend
            )
        }
        val autoMoe = remember(entry.id) {
            entry.engineKind == EngineKind.LLAMA_CPP &&
                (entry.sizeBytes >= 6_000_000_000L || entry.name.lowercase().contains("qwen4") || entry.name.lowercase().contains("moe"))
        }
        var moeStreaming by remember(entry.id) { mutableStateOf(autoMoe) }
        var moeCacheMb by remember(entry.id) { mutableIntStateOf(settings.moeCacheSizeMb) }

        val assessment = remember(entry.id, chosenBackend, moeStreaming, moeCacheMb, settings.contextLength, settings.kvCacheQuant) {
            onAssessRam(entry, chosenBackend, moeStreaming, moeCacheMb)
        }
        val safetyColor = when (assessment.safetyLevel) {
            MemorySafetyLevel.SAFE -> FoldEdgeColors.SafeGreen
            MemorySafetyLevel.TIGHT -> FoldEdgeColors.WarnOrange
            MemorySafetyLevel.CRITICAL_OOM_RISK -> FoldEdgeColors.DangerRed
        }

        AlertDialog(
            onDismissRequest = { pendingLoadModel = null },
            title = { Text("모델 로드 및 12GB RAM 점검") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(entry.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        "엔진: ${entry.engineKind.displayName} · 파일: ${formatBytes(entry.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = FoldEdgeColors.TextSecondary
                    )
                    Text("실행 가속기 선택:", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val options = if (entry.engineKind == EngineKind.LITERT_LM) {
                            listOf(ComputeBackend.NPU, ComputeBackend.GPU, ComputeBackend.CPU)
                        } else {
                            listOf(ComputeBackend.GPU, ComputeBackend.CPU)
                        }
                        options.forEach { b ->
                            FilterChip(
                                selected = chosenBackend == b,
                                onClick = { chosenBackend = b },
                                label = { Text(b.shortLabel) }
                            )
                        }
                    }

                    if (entry.engineKind == EngineKind.LLAMA_CPP) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("MoE Flash Streaming (DirectIO + Lazy Engram)", style = MaterialTheme.typography.labelMedium, color = FoldEdgeColors.NpuCyan)
                                Text("비활성 Expert/Engram은 UFS에서 직접 조회", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                            }
                            androidx.compose.material3.Switch(
                                checked = moeStreaming,
                                onCheckedChange = { moeStreaming = it }
                            )
                        }
                        if (moeStreaming) {
                            Text("Hot Expert RAM 캐시:", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1536, 2560, 3584).forEach { mb ->
                                    FilterChip(
                                        selected = moeCacheMb == mb,
                                        onClick = { moeCacheMb = mb },
                                        label = { Text("${"%.1f".format(mb / 1024.0)}GB", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "12GB RAM Guard: ${assessment.safetyLevel.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = safetyColor
                            )
                            Text(
                                "상주 예상: ${assessment.estimatedTotalNeedMb}MB (모델/캐시 ${assessment.estimatedModelRamMb}MB + KV ${assessment.estimatedKvCacheMb}MB)",
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                "현재 가용 RAM: ${assessment.availableRamMb}MB",
                                style = MaterialTheme.typography.labelSmall,
                                color = FoldEdgeColors.TextSecondary
                            )
                            Text(assessment.advisoryMessage, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onLoadLocalModel(
                            entry,
                            chosenBackend,
                            assessment.safetyLevel == MemorySafetyLevel.CRITICAL_OOM_RISK,
                            moeStreaming,
                            moeCacheMb
                        )
                        pendingLoadModel = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (assessment.safetyLevel == MemorySafetyLevel.CRITICAL_OOM_RISK) FoldEdgeColors.DangerRed else FoldEdgeColors.NpuCyan,
                        contentColor = Color.Black
                    )
                ) {
                    Text(if (assessment.safetyLevel == MemorySafetyLevel.CRITICAL_OOM_RISK) "위험 감수하고 로드" else "엔진 로드")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLoadModel = null }) { Text("취소") }
            }
        )
    }
}

@Composable
private fun RuntimeConfigStrip(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FoldEdgeColors.SurfaceElevated)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("KV:", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
        KvCacheQuant.entries.forEach { q ->
            FilterChip(
                selected = settings.kvCacheQuant == q,
                onClick = { onUpdateSettings { it.copy(kvCacheQuant = q) } },
                label = { Text(q.cliValue, style = MaterialTheme.typography.labelSmall) }
            )
        }
        Spacer(Modifier.weight(1f))
        Text("Ctx:", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
        listOf(2048, 4096, 8192).forEach { ctx ->
            FilterChip(
                selected = settings.contextLength == ctx,
                onClick = { onUpdateSettings { it.copy(contextLength = ctx) } },
                label = { Text("${ctx / 1024}K", style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTaskState,
    onPause: () -> Unit,
    onCancel: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(task.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val speedMb = task.speedBytesPerSec / (1024.0 * 1024.0)
                val statusText = task.error ?: "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)} · ${"%.1f".format(speedMb)} MB/s (${task.status.name})"
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (task.error != null) FoldEdgeColors.DangerRed else FoldEdgeColors.NpuCyan
                )
            }
            if (task.status == DownloadStatus.DOWNLOADING) {
                IconButton(onClick = onPause, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Pause, contentDescription = "일시정지")
                }
            }
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "취소", tint = FoldEdgeColors.DangerRed)
            }
        }
        LinearProgressIndicator(
            progress = { task.progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = FoldEdgeColors.NpuCyan,
            trackColor = FoldEdgeColors.BorderSubtle
        )
    }
}

@Composable
private fun CuratedCatalogTab(
    localModels: List<LocalModelEntry>,
    downloads: Map<String, DownloadTaskState>,
    onDownloadPreset: (CuratedModelPreset) -> Unit,
    onSelectInstalled: (LocalModelEntry) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(Fold8ModelCatalog.presets, key = { it.id }) { preset ->
            val installed = localModels.firstOrNull { it.id == preset.id || it.filePath.endsWith(preset.filename) }
            val activeDl = downloads[preset.id]
            val fitColor = when (preset.ramFitTier) {
                RamFitTier.IDEAL_12GB -> FoldEdgeColors.SafeGreen
                RamFitTier.COMFORTABLE_12GB -> FoldEdgeColors.NpuCyan
                RamFitTier.MAX_12GB -> FoldEdgeColors.WarnOrange
                RamFitTier.MOE_FLASH_STREAM -> FoldEdgeColors.GpuViolet
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, FoldEdgeColors.BorderSubtle, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(preset.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(preset.ramFitTier.badge, style = MaterialTheme.typography.labelSmall, color = fitColor)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            preset.engineKind.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (preset.engineKind == EngineKind.LITERT_LM) FoldEdgeColors.NpuCyan else FoldEdgeColors.GpuViolet
                        )
                        Text("· ${formatBytes(preset.sizeBytes + preset.mmprojSizeBytes)}", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                        if (preset.supportsVision) {
                            Icon(Icons.Default.Visibility, contentDescription = "VLM", tint = FoldEdgeColors.GpuViolet, modifier = Modifier.size(14.dp))
                            Text("VLM", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.GpuViolet)
                        }
                        if (preset.requiresHfToken) {
                            Text("· Gated(토큰 필요)", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.CpuAmber)
                        }
                    }
                    Text(preset.description, style = MaterialTheme.typography.bodyMedium, color = FoldEdgeColors.TextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (installed != null) {
                            Button(
                                onClick = { onSelectInstalled(installed) },
                                colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.SafeGreen, contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("로드하기")
                            }
                        } else {
                            Button(
                                onClick = { onDownloadPreset(preset) },
                                enabled = activeDl?.status != DownloadStatus.DOWNLOADING,
                                colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.NpuCyan, contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(if (activeDl?.status == DownloadStatus.DOWNLOADING) "다운로드 중..." else "다운로드")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledModelsTab(
    localModels: List<LocalModelEntry>,
    engineStatus: EngineRuntimeStatus,
    onRequestLoad: (LocalModelEntry) -> Unit,
    onUnload: () -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
    onImportLocalFile: () -> Unit
) {
    if (localModels.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("설치된 로컬 모델이 없습니다.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "[폴드8 추천] 탭에서 다운로드하거나 기기에 저장된 .gguf / .litertlm 파일을 가져오세요.",
                style = MaterialTheme.typography.bodyMedium,
                color = FoldEdgeColors.TextSecondary
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onImportLocalFile) {
                Text("기기에서 .gguf / .litertlm 가져오기")
            }
        }
        return
    }

    val loadedPath = (engineStatus as? EngineRuntimeStatus.Ready)?.state?.config?.modelPath
        ?: (engineStatus as? EngineRuntimeStatus.Generating)?.state?.config?.modelPath

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(localModels, key = { it.filePath }) { entry ->
            val isLoaded = loadedPath == entry.filePath
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isLoaded) FoldEdgeColors.SurfaceCard else FoldEdgeColors.SurfaceElevated
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (isLoaded) 1.5.dp else 1.dp,
                        color = if (isLoaded) FoldEdgeColors.NpuCyan else FoldEdgeColors.BorderSubtle,
                        shape = RoundedCornerShape(14.dp)
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(entry.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${entry.engineKind.displayName} · ${entry.quantization} · ${formatBytes(entry.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = FoldEdgeColors.NpuCyan
                        )
                        if (entry.mmprojPath != null) {
                            Text("VLM Projector 연결됨 (libmtmd)", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.GpuViolet)
                        }
                    }
                    if (isLoaded) {
                        OutlinedButton(onClick = onUnload) { Text("언로드") }
                    } else {
                        Button(
                            onClick = { onRequestLoad(entry) },
                            colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.NpuCyan, contentColor = Color.Black)
                        ) { Text("로드") }
                    }
                    IconButton(onClick = { onDelete(entry) }) {
                        Icon(Icons.Default.Delete, contentDescription = "삭제", tint = FoldEdgeColors.DangerRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun HuggingFaceExplorerTab(
    hfState: HfBrowserState,
    onUpdateQuery: (String, String) -> Unit,
    onSearch: () -> Unit,
    onInspectRepo: (String) -> Unit,
    onDownloadFile: (HfModelFile) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = hfState.query,
                onValueChange = { onUpdateQuery(it, hfState.formatFilter) },
                placeholder = { Text("예: Qwen3 GGUF, Gemma litertlm") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = onSearch) {
                Icon(Icons.Default.Search, contentDescription = "검색")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = hfState.formatFilter == "gguf",
                onClick = { onUpdateQuery(hfState.query, "gguf") },
                label = { Text("GGUF (llama.cpp)") }
            )
            FilterChip(
                selected = hfState.formatFilter == "litertlm",
                onClick = { onUpdateQuery(hfState.query, "litertlm") },
                label = { Text("LiteRT-LM (NPU)") }
            )
        }

        hfState.error?.let {
            Text(it, color = FoldEdgeColors.DangerRed, style = MaterialTheme.typography.bodyMedium)
        }

        if (hfState.isLoading || hfState.isLoadingFiles) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Hugging Face Hub 조회 중...", style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (hfState.selectedRepoId != null && hfState.repoFiles.isNotEmpty()) {
            Text("파일 목록: ${hfState.selectedRepoId}", style = MaterialTheme.typography.titleMedium, color = FoldEdgeColors.NpuCyan)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(hfState.repoFiles, key = { it.path }) { file ->
                    val fits12Gb = file.sizeBytes <= 5_600_000_000L
                    Card(colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.path, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${file.quantizationTag} · ${formatBytes(file.sizeBytes)} · ${if (fits12Gb) "12GB 적합" else "12GB 초과 주의"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (fits12Gb) FoldEdgeColors.SafeGreen else FoldEdgeColors.DangerRed
                                )
                            }
                            Button(onClick = { onDownloadFile(file) }) { Text("받기") }
                        }
                    }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(hfState.results, key = { it.repoId }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onInspectRepo(item.repoId) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.repoId, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "다운로드 ${item.downloads} · 좋아요 ${item.likes}${if (item.gated) " · Gated" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = FoldEdgeColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return "${"%.2f".format(gb)} GB"
    val mb = bytes / (1024.0 * 1024.0)
    return "${"%.0f".format(mb)} MB"
}
