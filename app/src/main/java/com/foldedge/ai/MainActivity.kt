package com.foldedge.ai

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.foldedge.ai.ui.FoldEdgeViewModel
import com.foldedge.ai.ui.screens.ChatWorkspaceScreen
import com.foldedge.ai.ui.screens.LocalServerScreen
import com.foldedge.ai.ui.screens.ModelHubScreen
import com.foldedge.ai.ui.screens.ProfilerBenchmarkScreen
import com.foldedge.ai.ui.theme.FoldEdgeColors
import com.foldedge.ai.ui.theme.FoldEdgeTheme
import java.io.File

private data class NavDestination(
    val label: String,
    val icon: ImageVector
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            FoldEdgeTheme {
                FoldEdgeRootShell(activity = this)
            }
        }
    }
}

@Composable
private fun FoldEdgeRootShell(
    activity: ComponentActivity,
    vm: FoldEdgeViewModel = viewModel()
) {
    val destinations = remember {
        listOf(
            NavDestination("채팅", Icons.Default.ChatBubbleOutline),
            NavDestination("모델", Icons.Default.DownloadForOffline),
            NavDestination("프로파일러", Icons.Default.Speed),
            NavDestination("API 서버", Icons.Default.Dns)
        )
    }
    var selectedNav by remember { mutableIntStateOf(0) }

    // Observe Galaxy Z Fold 8 WindowLayoutInfo (Folded cover vs Unfolded 4:3 main screen)
    var isUnfoldedByHinge by remember { mutableStateOf(false) }
    LaunchedEffect(activity) {
        WindowInfoTracker.getOrCreate(activity)
            .windowLayoutInfo(activity)
            .collect { layoutInfo ->
                val foldFeature = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                isUnfoldedByHinge = foldFeature != null &&
                    (foldFeature.state == FoldingFeature.State.FLAT || foldFeature.state == FoldingFeature.State.HALF_OPENED)
            }
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isExpandedFoldable = screenWidthDp >= 600 || isUnfoldedByHinge

    // Activity Result Launchers (Gallery VLM Image, Camera VLM Capture, SAF Local Model Import, Permissions)
    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) vm.attachImageFromUri(uri)
    }

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            vm.attachImageFromUri(uri)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = createTempCameraUri(activity)
            pendingCameraUri = uri
            cameraCaptureLauncher.launch(uri)
        } else {
            vm.showNotice("카메라 권한이 거부되었습니다.")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val modelFilePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.importLocalFile(uri)
    }

    // State Collections
    val engineStatus by vm.engineStatus.collectAsStateWithLifecycle()
    val telemetry by vm.liveTelemetry.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val activeConvId by vm.activeConversationId.collectAsStateWithLifecycle()
    val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    val localModels by vm.localModels.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val hfState by vm.hfState.collectAsStateWithLifecycle()
    val capabilities by vm.capabilities.collectAsStateWithLifecycle()
    val benchmarkResults by vm.benchmarkResults.collectAsStateWithLifecycle()
    val isBenchmarking by vm.isBenchmarking.collectAsStateWithLifecycle()
    val serverStatus by vm.serverStatus.collectAsStateWithLifecycle()
    val serverLogs by vm.serverLogs.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMsg) {
        val m = snackbarMsg
        if (m != null) {
            snackbarHostState.showSnackbar(m)
            vm.consumeSnackbar()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = FoldEdgeColors.Obsidian,
        bottomBar = {
            if (!isExpandedFoldable) {
                NavigationBar(containerColor = FoldEdgeColors.SurfaceDark) {
                    destinations.forEachIndexed { idx, dest ->
                        NavigationBarItem(
                            selected = selectedNav == idx,
                            onClick = { selectedNav = idx },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isExpandedFoldable) {
                NavigationRail(containerColor = FoldEdgeColors.SurfaceDark) {
                    destinations.forEachIndexed { idx, dest ->
                        NavigationRailItem(
                            selected = selectedNav == idx,
                            onClick = { selectedNav = idx },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                when (selectedNav) {
                    0 -> ChatWorkspaceScreen(
                        isExpandedFoldable = isExpandedFoldable,
                        conversations = conversations,
                        activeConversationId = activeConvId,
                        engineStatus = engineStatus,
                        telemetry = telemetry,
                        settings = settings,
                        pendingAttachments = pendingAttachments,
                        onSelectConversation = vm::selectConversation,
                        onNewConversation = vm::createNewConversation,
                        onDeleteConversation = vm::deleteConversation,
                        onSendMessage = vm::sendChatMessage,
                        onStopGeneration = vm::stopGeneration,
                        onPickImage = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onCaptureCamera = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onRemoveAttachment = vm::removePendingAttachment,
                        onClearKvCache = vm::clearActiveKvCache,
                        onUpdateSystemPrompt = vm::updateSystemPrompt,
                        onUpdateTemperature = { t -> vm.updateSampling { it.copy(temperature = t) } },
                        onUpdateTopP = { p -> vm.updateSampling { it.copy(topP = p) } },
                        onUpdateMaxTokens = { m -> vm.updateSampling { it.copy(maxTokens = m) } },
                        onNavigateToModels = { selectedNav = 1 }
                    )

                    1 -> ModelHubScreen(
                        localModels = localModels,
                        downloads = downloads,
                        engineStatus = engineStatus,
                        settings = settings,
                        hfState = hfState,
                        onDownloadPreset = vm::downloadPreset,
                        onPauseDownload = vm::pauseDownload,
                        onCancelDownload = vm::cancelDownload,
                        onAssessRam = vm::assessModelRam,
                        onLoadLocalModel = vm::loadLocalModel,
                        onUnloadModel = vm::unloadModel,
                        onDeleteLocalModel = vm::deleteLocalModel,
                        onImportLocalFile = { modelFilePickerLauncher.launch(arrayOf("*/*")) },
                        onUpdateSettings = vm::updateSettings,
                        onUpdateHfQuery = vm::updateHfQuery,
                        onSearchHf = vm::searchHuggingFace,
                        onInspectHfRepo = vm::inspectHfRepo,
                        onDownloadHfFile = vm::downloadHfFile
                    )

                    2 -> ProfilerBenchmarkScreen(
                        hardwareProfile = vm.hardwareProfile,
                        telemetry = telemetry,
                        capabilities = capabilities,
                        engineStatus = engineStatus,
                        benchmarkResults = benchmarkResults,
                        isBenchmarking = isBenchmarking,
                        onRunBenchmark = vm::runHardwareBenchmark
                    )

                    3 -> LocalServerScreen(
                        settings = settings,
                        serverStatus = serverStatus,
                        logs = serverLogs,
                        onUpdateSettings = vm::updateSettings,
                        onStartServer = vm::startLocalApiServer,
                        onStopServer = vm::stopLocalApiServer,
                        onClearLogs = vm::clearServerLogs,
                        onCopiedNotice = vm::showNotice
                    )
                }
            }
        }
    }
}

private fun createTempCameraUri(activity: ComponentActivity): Uri {
    val dir = File(activity.cacheDir, "camera").apply { mkdirs() }
    val file = File(dir, "vlm_capture_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
}
