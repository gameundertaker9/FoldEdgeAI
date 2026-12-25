package com.foldedge.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.foldedge.ai.data.AppSettings
import com.foldedge.ai.server.LocalServerStatus
import com.foldedge.ai.server.ServerRequestLog
import com.foldedge.ai.ui.theme.FoldEdgeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LocalServerScreen(
    settings: AppSettings,
    serverStatus: LocalServerStatus,
    logs: List<ServerRequestLog>,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onClearLogs: () -> Unit,
    onCopiedNotice: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var portDraft by remember(settings.serverPort) { mutableStateOf(settings.serverPort.toString()) }
    var keyDraft by remember(settings.serverApiKey) { mutableStateOf(settings.serverApiKey) }
    val bindLan = settings.serverHost == "0.0.0.0"

    val baseUrl = "http://${if (bindLan) "<FOLD8_IP>" else "127.0.0.1"}:${settings.serverPort}/v1"
    val curlSnippet = buildString {
        appendLine("curl $baseUrl/chat/completions \\")
        appendLine("  -H 'Content-Type: application/json' \\")
        if (settings.serverApiKey.isNotBlank()) {
            appendLine("  -H 'Authorization: Bearer ${settings.serverApiKey}' \\")
        }
        appendLine("  -d '{\"model\":\"foldedge-local\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"안녕 폴드8!\"}]}'")
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FoldEdgeColors.Obsidian),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("OpenAI 호환 로컬 추론 API 서버", style = MaterialTheme.typography.headlineSmall)
            Text(
                "폴드8에서 Termux · VS Code · 외부 앱이 호출할 수 있는 내장 Ktor SSE 서버",
                style = MaterialTheme.typography.labelSmall,
                color = FoldEdgeColors.NpuCyan
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceElevated),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (serverStatus.isRunning) FoldEdgeColors.SafeGreen else FoldEdgeColors.BorderSubtle,
                        RoundedCornerShape(14.dp)
                    )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                if (serverStatus.isRunning) "● 서버 실행 중" else "○ 서버 중지됨",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (serverStatus.isRunning) FoldEdgeColors.SafeGreen else FoldEdgeColors.TextSecondary
                            )
                            Text(
                                "http://${settings.serverHost}:${settings.serverPort}/v1/chat/completions",
                                style = MaterialTheme.typography.labelSmall,
                                color = FoldEdgeColors.NpuCyan
                            )
                        }
                        if (serverStatus.isRunning) {
                            Button(
                                onClick = onStopServer,
                                colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.DangerRed, contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("중지")
                            }
                        } else {
                            Button(
                                onClick = onStartServer,
                                colors = ButtonDefaults.buttonColors(containerColor = FoldEdgeColors.SafeGreen, contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("서버 시작")
                            }
                        }
                    }

                    serverStatus.error?.let {
                        Text("오류: $it", color = FoldEdgeColors.DangerRed, style = MaterialTheme.typography.bodyMedium)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = portDraft,
                            onValueChange = { value ->
                                portDraft = value.filter { it.isDigit() }.take(5)
                                portDraft.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { p ->
                                    onUpdateSettings { it.copy(serverPort = p) }
                                }
                            },
                            enabled = !serverStatus.isRunning,
                            label = { Text("포트 (기본 11434)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = keyDraft,
                            onValueChange = { value ->
                                keyDraft = value
                                onUpdateSettings { it.copy(serverApiKey = value.trim()) }
                            },
                            enabled = !serverStatus.isRunning,
                            label = { Text("Bearer API Key (선택)") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("LAN 외부 접속 허용 (0.0.0.0)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "끄면 폴드8 내부 앱(127.0.0.1)에서만 접근 가능",
                                style = MaterialTheme.typography.labelSmall,
                                color = FoldEdgeColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = bindLan,
                            enabled = !serverStatus.isRunning,
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(serverHost = if (checked) "0.0.0.0" else "127.0.0.1") }
                            }
                        )
                    }
                }
            }
        }

        // USB External AI Accelerator Mode Card
        item {
            val adbCmd = "adb forward tcp:${settings.serverPort} tcp:${settings.serverPort}"
            val usbIp = remember(serverStatus.isRunning) { detectUsbOrLanIp() }
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceCard),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, FoldEdgeColors.NpuCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("USB 외부 AI 엔진 모드 (PC 연결)", style = MaterialTheme.typography.titleMedium, color = FoldEdgeColors.NpuCyan)
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(adbCmd))
                            onCopiedNotice("ADB USB 포트 포워딩 명령을 복사했습니다.")
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "ADB 명령 복사", tint = FoldEdgeColors.NpuCyan)
                        }
                    }
                    Text(
                        "1) USB-C로 PC 연결 후 아래 명령 실행 (Wi-Fi/비행기 모드 OK, 초저지연):\n$adbCmd",
                        style = MaterialTheme.typography.labelSmall,
                        color = FoldEdgeColors.TextPrimary
                    )
                    Text(
                        "2) PC의 VS Code(Continue/Cline), Cursor, Python OpenAI SDK에서\n   Base URL = http://127.0.0.1:${settings.serverPort}/v1 로 설정",
                        style = MaterialTheme.typography.labelSmall,
                        color = FoldEdgeColors.TextSecondary
                    )
                    if (usbIp != null) {
                        Text(
                            "감지된 USB 테더링/LAN IP: http://$usbIp:${settings.serverPort}/v1 (0.0.0.0 허용 시 ADB 없이 직접 접속 가능)",
                            style = MaterialTheme.typography.labelSmall,
                            color = FoldEdgeColors.SafeGreen
                        )
                    }
                }
            }
        }

        // cURL Quick Copy Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FoldEdgeColors.SurfaceDark),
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
                        Text("호출 예시 (OpenAI SDK / cURL)", style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(curlSnippet))
                            onCopiedNotice("cURL 명령을 클립보드에 복사했습니다.")
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "복사", tint = FoldEdgeColors.NpuCyan)
                        }
                    }
                    Text(curlSnippet.trimEnd(), style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                    Text(
                        "지원 엔드포인트: GET /health · GET /v1/models · GET /v1/telemetry · POST /v1/chat/completions (SSE + VLM base64)",
                        style = MaterialTheme.typography.labelSmall,
                        color = FoldEdgeColors.GpuViolet
                    )
                }
            }
        }

        // Live Request Audit Log
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("실시간 요청 로그 (${logs.size})", style = MaterialTheme.typography.titleMedium)
                if (logs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) { Text("비우기") }
                }
            }
        }

        items(logs) { log ->
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestampMs))
            val statusColor = when {
                log.statusCode in 200..299 -> FoldEdgeColors.SafeGreen
                log.statusCode in 400..499 -> FoldEdgeColors.WarnOrange
                else -> FoldEdgeColors.DangerRed
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FoldEdgeColors.SurfaceElevated, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(time, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextSecondary)
                Text("${log.statusCode}", style = MaterialTheme.typography.labelSmall, color = statusColor)
                Text("${log.method} ${log.path}", style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.NpuCyan)
                Spacer(Modifier.weight(1f))
                Text(log.summary, style = MaterialTheme.typography.labelSmall, color = FoldEdgeColors.TextPrimary)
            }
        }
    }
}

private fun detectUsbOrLanIp(): String? = runCatching {
    val ifaces = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    val preferred = ifaces.sortedBy { iface ->
        val n = iface.name.lowercase()
        when {
            n.startsWith("rndis") || n.startsWith("ncm") || n.startsWith("usb") -> 0
            n.startsWith("wlan") -> 1
            else -> 2
        }
    }
    for (iface in preferred) {
        if (!iface.isUp || iface.isLoopback) continue
        val ipv4 = iface.inetAddresses.toList()
            .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
            ?.hostAddress
        if (ipv4 != null) return@runCatching ipv4
    }
    null
}.getOrNull()
