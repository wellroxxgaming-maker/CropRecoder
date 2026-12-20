package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AudioSourceOption
import com.example.data.FpsOption
import com.example.data.RecordingPhase
import com.example.recorder.CropMath
import com.example.recorder.RecordingStateHolder
import com.example.service.CropOverlayService
import com.example.service.ScreenRecordService
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.screens.CropStudioScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideosScreen
import com.example.ui.theme.CropRecTheme
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.RecordCoralContainer
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.TextSecondary

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CropRecTheme {
                CropRecApp()
            }
        }
    }
}

@Composable
private fun CropRecApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val liveState by vm.liveState.collectAsStateWithLifecycle()
    val selectedTab by vm.selectedTab.collectAsStateWithLifecycle()
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val thumbnails by vm.thumbnails.collectAsStateWithLifecycle()
    val isLoading by vm.isLoadingRecordings.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    var hasAudioPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotifPerm by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlayPerm by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    var pendingStartAfterPerm by remember { mutableStateOf(false) }

    // Refresh permissions whenever user returns from Settings or another app
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPerm = Settings.canDrawOverlays(context)
                hasAudioPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                hasNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svc = ScreenRecordService.startIntent(context, result.resultCode, result.data!!)
            ContextCompat.startForegroundService(context, svc)
            vm.showMessage("Recording started • Controls hidden")
            // Send app to background smoothly so the user jumps right into their game
            (context as? ComponentActivity)?.moveTaskToBack(true)
        } else {
            vm.showMessage("Screen capture permission cancelled")
        }
    }

    val launchMediaProjection = {
        val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPerm = granted
        if (!granted) {
            vm.showMessage("Audio skipped • Recording video only")
        }
        if (pendingStartAfterPerm) {
            pendingStartAfterPerm = false
            launchMediaProjection()
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPerm = granted
        if (pendingStartAfterPerm) {
            if (settings.audioSource != AudioSourceOption.MUTE && !hasAudioPerm) {
                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                pendingStartAfterPerm = false
                launchMediaProjection()
            }
        }
    }

    val startRecordingFlow: () -> Unit = {
        val phase = liveState.phase
        if (phase is RecordingPhase.Recording || phase is RecordingPhase.Paused || phase is RecordingPhase.Countdown) {
            context.startService(ScreenRecordService.controlIntent(context, ScreenRecordService.ACTION_STOP))
        } else {
            val needsNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPerm
            val needsAudio = settings.audioSource != AudioSourceOption.MUTE && !hasAudioPerm
            when {
                needsNotif -> {
                    pendingStartAfterPerm = true
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                needsAudio -> {
                    pendingStartAfterPerm = true
                    audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                else -> launchMediaProjection()
            }
        }
    }

    val launchOverlayFlow: () -> Unit = {
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
            vm.showMessage("Grant 'Display over other apps' for the floating crop box")
        } else {
            hasOverlayPerm = true
            val svc = Intent(context, CropOverlayService::class.java).apply {
                action = CropOverlayService.ACTION_SHOW_EDITOR
            }
            ContextCompat.startForegroundService(context, svc)
            vm.showMessage("Crop frame opened over your game")
            (context as? ComponentActivity)?.moveTaskToBack(true)
        }
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let {
            snackbarHostState.showSnackbar(it)
            vm.consumeSnackbar()
        }
    }

    LaunchedEffect(liveState.phase) {
        when (val p = liveState.phase) {
            is RecordingPhase.Saved -> {
                vm.showMessage("Saved ${p.displayName}")
                vm.selectTab(AppTab.VIDEOS)
                RecordingStateHolder.setPhase(RecordingPhase.Idle)
            }
            is RecordingPhase.Error -> {
                vm.showMessage(p.message)
                RecordingStateHolder.setPhase(RecordingPhase.Idle)
            }
            else -> Unit
        }
    }

    BackHandler(enabled = selectedTab != AppTab.CROP) {
        vm.selectTab(AppTab.CROP)
    }

    val isRecordingActive = liveState.phase is RecordingPhase.Recording ||
        liveState.phase is RecordingPhase.Paused ||
        liveState.phase is RecordingPhase.Countdown

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(ObsidianBg)) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail(
                    containerColor = SurfaceDark,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                ) {
                    Spacer(Modifier.size(16.dp))
                    FloatingActionButton(
                        onClick = startRecordingFlow,
                        containerColor = if (isRecordingActive) Color(0xFF2B1A18) else RecordCoral,
                        contentColor = Color.White,
                        shape = CircleShape,
                        modifier = Modifier.testTag("fab_record_rail")
                    ) {
                        Icon(
                            imageVector = if (isRecordingActive) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                            contentDescription = if (isRecordingActive) "Stop recording" else "Start recording"
                        )
                    }
                    Spacer(Modifier.size(20.dp))
                    AppTab.entries.forEach { tab ->
                        val selected = selectedTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { vm.selectTab(tab) },
                            icon = {
                                Icon(tabIcon(tab, selected), contentDescription = tab.label)
                            },
                            label = { Text(tab.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = RecordCoral,
                                selectedTextColor = RecordCoral,
                                indicatorColor = RecordCoralContainer,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary
                            )
                        )
                    }
                }
            }

            Scaffold(
                containerColor = ObsidianBg,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = {
                    SnackbarHost(snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = SurfaceCard,
                            contentColor = Color.White,
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                },
                floatingActionButton = {
                    if (!useRail) {
                        FloatingActionButton(
                            onClick = startRecordingFlow,
                            containerColor = if (isRecordingActive) Color(0xFF3A1B16) else RecordCoral,
                            contentColor = if (isRecordingActive) RecordCoral else Color.White,
                            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(62.dp)
                                .testTag("fab_record_main")
                        ) {
                            Icon(
                                imageVector = if (isRecordingActive) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                                contentDescription = if (isRecordingActive) "Stop recording" else "Start recording",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = SurfaceDark,
                            tonalElevation = 0.dp
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = selectedTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { vm.selectTab(tab) },
                                    icon = { Icon(tabIcon(tab, selected), contentDescription = tab.label) },
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = RecordCoral,
                                        selectedTextColor = RecordCoral,
                                        indicatorColor = RecordCoralContainer,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextSecondary
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    // Live recording mini-control bar (visible only inside the app itself)
                    AnimatedVisibility(
                        visible = isRecordingActive,
                        enter = slideInVertically() + fadeIn(),
                        exit = slideOutVertically() + fadeOut()
                    ) {
                        LiveRecordingBar(
                            phase = liveState.phase,
                            onPauseToggle = {
                                val action = if (liveState.phase is RecordingPhase.Paused) {
                                    ScreenRecordService.ACTION_RESUME
                                } else {
                                    ScreenRecordService.ACTION_PAUSE
                                }
                                context.startService(ScreenRecordService.controlIntent(context, action))
                            },
                            onStop = {
                                context.startService(ScreenRecordService.controlIntent(context, ScreenRecordService.ACTION_STOP))
                            }
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        when (selectedTab) {
                            AppTab.VIDEOS -> VideosScreen(
                                recordings = recordings,
                                thumbnails = thumbnails,
                                settings = settings,
                                isLoading = isLoading,
                                onRefresh = vm::refreshRecordings,
                                onShare = { item -> context.startActivity(vm.buildShareIntent(item)) },
                                onDelete = vm::deleteRecording,
                                onRename = vm::renameRecording,
                                onOpenCropStudio = { vm.selectTab(AppTab.CROP) }
                            )
                            AppTab.CROP -> CropStudioScreen(
                                settings = settings,
                                presets = presets,
                                phase = liveState.phase,
                                onCropChanged = vm::updateCropRect,
                                onCenterCrop = vm::centerCrop,
                                onResetFull = vm::resetFullCrop,
                                onToggleGrid = { vm.setShowGrid(!settings.showRuleOfThirds) },
                                onSelectAspect = vm::setAspectLock,
                                onApplyPreset = vm::applyPreset,
                                onSavePreset = vm::saveCustomPreset,
                                onDeletePreset = vm::deletePreset,
                                onCycleFps = {
                                    val values = FpsOption.entries
                                    val next = values[(values.indexOf(settings.fps) + 1) % values.size]
                                    vm.setFps(next)
                                },
                                onOpenSettings = { vm.selectTab(AppTab.SETTINGS) },
                                onLaunchOverlay = launchOverlayFlow,
                                onStartRecord = startRecordingFlow
                            )
                            AppTab.SETTINGS -> SettingsScreen(
                                settings = settings,
                                hasAudioPermission = hasAudioPerm,
                                hasOverlayPermission = hasOverlayPerm,
                                hasNotifPermission = hasNotifPerm,
                                onSelectFps = vm::setFps,
                                onSelectResolution = vm::setResolution,
                                onSelectBitrate = vm::setBitrate,
                                onSelectAudio = vm::setAudioSource,
                                onSelectControlMode = vm::setControlMode,
                                onSelectCountdown = vm::setCountdown,
                                onSelectCodec = vm::setCodec,
                                onToggleShake = vm::setShakeToStop,
                                onToggleScreenOff = vm::setStopOnScreenOff,
                                onRequestAudioPermission = { audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onRequestOverlayPermission = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                },
                                onRequestNotifPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onShowMessage = vm::showMessage
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveRecordingBar(
    phase: RecordingPhase,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit
) {
    val (title, subtitle, paused) = when (phase) {
        is RecordingPhase.Countdown -> Triple("Starting in ${phase.secondsRemaining}s", "Switch to your game", false)
        is RecordingPhase.Recording -> Triple(
            "REC • ${CropMath.formatDuration(phase.elapsedMs)}",
            "${phase.outputWidth}×${phase.outputHeight} • ${phase.fps} FPS",
            false
        )
        is RecordingPhase.Paused -> Triple(
            "PAUSED • ${CropMath.formatDuration(phase.elapsedMs)}",
            "${phase.outputWidth}×${phase.outputHeight} • ${phase.fps} FPS",
            true
        )
        else -> return
    }

    Surface(
        color = RecordCoralContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (paused) Color(0xFFFFB020) else RecordCoral)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TelemetryGreen)
            }
            if (phase !is RecordingPhase.Countdown) {
                IconButton(onClick = onPauseToggle) {
                    Icon(
                        imageVector = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = if (paused) "Resume" else "Pause",
                        tint = Color.White
                    )
                }
            }
            IconButton(onClick = onStop) {
                Icon(Icons.Filled.Stop, contentDescription = "Stop", tint = RecordCoral)
            }
        }
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.VIDEOS -> if (selected) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary
    AppTab.CROP -> if (selected) Icons.Filled.Crop else Icons.Outlined.Crop
    AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
