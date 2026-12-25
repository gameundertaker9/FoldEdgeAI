package com.foldedge.ai.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.foldedge.ai.engine.BackendCapabilityReport
import com.foldedge.ai.engine.BenchmarkRunResult
import com.foldedge.ai.engine.EngineRuntimeStatus
import com.foldedge.ai.system.DeviceHardwareProfile
import com.foldedge.ai.system.LiveTelemetrySnapshot
import com.foldedge.ai.system.ThermalLevel
import com.foldedge.ai.ui.theme.FoldEdgeColors

@Composable
fun ProfilerBenchmarkScreen(
    hardwareProfile: DeviceHardwareProfile,
    telemetry: LiveTelemetrySnapshot,
    capabilities: List<BackendCapabilityReport>,
    engineStatus: EngineRuntimeStatus,
    benchmarkResults: List<BenchmarkRunResult>,
    isBenchmarking: Boolean,
    onRunBenchmark: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FoldEdgeColors.Obsidian),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("하드웨어 프로파일러 & NPU/GPU/CPU 벤치마크", style = MaterialTheme.typography.headlineSmall)
            Text(
                "${hardwareProfile.deviceModel} · ${hardwareProfile.socFriendlyName} (${hardwareProfile.socModel})",
                style = MaterialTheme.typography.labelSmall,
                color = FoldEdgeColors.NpuCyan
            )
        }

        // SoC & Live Telemetry Grid
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile(
                    title = "12GB RAM 가용",
                    value = "${"%.2f".format(telemetry.ram.availableRamMb / 1024.0)} GB",
                    subtitle = "App PSS ${telemetry.ram.appPssMb}MB / 총 ${"%.1f".format(telemetry.ram.totalRamMb / 1024.0)}GB",
                    accent = if (telemetry.ram.availableRamMb < 2000L) FoldEdgeColors.DangerRed else FoldEdgeColors.SafeGreen,
                    modifier = Modifier.weight(1f)
                )
                val thermalColor = when (telemetry.thermalLevel) {
                    ThermalLevel.NONE, ThermalLevel.LIGHT -> FoldEdgeColors.SafeGreen
                    ThermalLevel.MODERATE -> FoldEdgeColors.WarnOrange
                    ThermalLevel.SEVERE, ThermalLevel.CRITICAL -> FoldEdgeColors.DangerRed
                }
                MetricTile(
                    title = "발열 / 배터리",
                    value = "${"%.1f".format(telemetry.batteryTempC)}°C",
                    subtitle = "${telemetry.thermalLevel.label} · ${telemetry.batteryPercent}%",
                    accent = thermalColor,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "CPU 피크 클럭",
                    value = if (telemetry.cpuMaxFreqMhz > 0) "${telemetry.cpuMaxFreqMhz} MHz" else "${hardwareProfile.cpuCores} Cores",
                    subtitle = "${hardwareProfile.cpuCores}코어 Oryon/ARM64",
                    accent = FoldEdgeColors.CpuAmber,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // RAM Pressure Bar
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, FoldEdgeColors.BorderSubtle, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("실시간 12GB 메모리 압력 및 SoC 구성", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(
                        progress = { telemetry.ram.usageRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        color = if (telemetry.ram.usageRatio > 0.82f) FoldEdgeColors.DangerRed else FoldEdgeColors.NpuCyan,
                        trackColor = FoldEdgeColors.BorderSubtle
                    )
                    Text("NPU: ${hardwareProfile.npuArchLabel}", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.NpuCyan)
                    Text("GPU: ${hardwareProfile.gpuLabel}", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.GpuViolet)
                    Text(
                        "번들된 네이티브 가속 라이브러리 (${hardwareProfile.bundledQnnLibs.size}개): " +
                            hardwareProfile.bundledQnnLibs.joinToString(", ").ifBlank { "확인 중" },
                        style = MaterialTheme.typography.labelSmall,
                        color = FoldEdgeColors.TextSecondary
                    )
                }
            }
        }

        // Engine Capabilities
        items(capabilities, key = { it.engineKind.name }) { cap ->
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(cap.engineKind.displayName, style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CapabilityBadge("NPU", cap.npuSupported, FoldEdgeColors.NpuCyan)
                            CapabilityBadge("GPU", cap.gpuSupported, FoldEdgeColors.GpuViolet)
                            CapabilityBadge("CPU", cap.cpuSupported, FoldEdgeColors.CpuAmber)
                        }
                    }
                    Text(cap.details, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                }
            }
        }

        // Benchmark Action Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceCard),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, FoldEdgeColors.NpuCyan.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("백엔드 성능 비교 벤치마크 (NPU vs GPU vs CPU)", style = MaterialTheme.typography.titleMedium)
                    val activeName = (engineStatus as? EngineRuntimeStatus.Ready)?.state?.config?.modelName
                    Text(
                        if (activeName != null) {
                            "현재 로드된 '$activeName' 모델로 동일 프롬프트(96 tok, greedy)를 실행하여 로드 시간, TTFT, Prefill/Decode TPS, 피크 RAM을 측정합니다."
                        } else {
                            "먼저 [모델] 탭에서 테스트할 로컬 모델을 로드해 주세요."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = FoldEdgeColors.TextSecondary
                    )
                    Button(
                        onClick = onRunBenchmark,
                        enabled = !isBenchmarking && activeName != null,
                        colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.NpuCyan, contentColor = Color.Black)
                    ) {
                        if (isBenchmarking) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                            Spacer(Modifier.size(8.dp))
                            Text("벤치마크 측정 중...")
                        } else {
                            Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("벤치마크 실행")
                        }
                    }
                }
            }
        }

        // Benchmark Chart & Results Table
        if (benchmarkResults.isNotEmpty()) {
            item {
                BenchmarkBarChartCard(results = benchmarkResults)
            }
            items(benchmarkResults) { r ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${r.requestedBackend.shortLabel} (실제: ${r.resolvedBackend.shortLabel})",
                                style = MaterialTheme.typography.titleMedium,
                                color = backendAccentColor(r.resolvedBackend)
                            )
                            Text("로드 ${r.loadTimeMs}ms", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                        }
                        if (r.error != null) {
                            Text("오류: ${r.error}", color = FoldEdgeColors.DangerRed, style = MaterialTheme.typography.bodyMedium)
                        } else {
                            Text(
                                "TTFT: ${"%.0f".format(r.ttftMs)}ms · Prefill: ${"%.1f".format(r.prefillTps)} tok/s · Decode: ${"%.1f".format(r.decodeTps)} tok/s",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                "피크 앱 PSS: ${r.peakAppPssMb}MB · 종료 온도: ${"%.1f".format(r.endBatteryTempC)}°C",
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

@Composable
private fun MetricTile(
    title: String,
    value: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.border(1.dp, FoldEdgeColors.BorderSubtle, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
            Text(value, style = MaterialTheme.typography.headlineSmall, color = accent, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
        }
    }
}

@Composable
private fun CapabilityBadge(label: String, enabled: Boolean, color: Color) {
    Text(
        text = if (enabled) "$label ✓" else "$label –",
        style = MaterialTheme.typography.labelSmall,
        color = if (enabled) color else FoldEdgeColors.TextSecondary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (enabled) color.copy(alpha = 0.16f) else FoldEdgeColors.SurfaceDark)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun BenchmarkBarChartCard(results: List<BenchmarkRunResult>) {
    val maxTps = results.maxOfOrNull { it.decodeTps }?.coerceAtLeast(1.0) ?: 1.0
    Card(
        colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Decode 속도 비교 (tokens/sec)", style = MaterialTheme.typography.titleMedium)
            results.forEach { r ->
                val fraction = (r.decodeTps / maxTps).toFloat().coerceIn(0f, 1f)
                val barColor = backendAccentColor(r.resolvedBackend)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(r.resolvedBackend.label, style = MaterialTheme.typography.labelSmall)
                        Text("${"%.1f".format(r.decodeTps)} tok/s", style = MaterialTheme.typography.labelMedium, color = barColor)
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                    ) {
                        drawRoundRect(
                            color = FoldEdgeColors.BorderSubtle,
                            size = size,
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset.Zero,
                            size = Size(width = size.width * fraction, height = size.height),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                    }
                }
            }
        }
    }
}
