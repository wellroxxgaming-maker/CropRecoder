package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AspectRatioLock
import com.example.data.CropPresetEntity
import com.example.data.FpsOption
import com.example.data.NormalizedCropRect
import com.example.data.RecorderSettings
import com.example.data.RecordingPhase
import com.example.recorder.CropMath
import com.example.ui.components.InteractiveLandscapeCropCanvas
import com.example.ui.theme.CropCyan
import com.example.ui.theme.CropCyanContainer
import com.example.ui.theme.RecordAmber
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.RecordCoralContainer
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.TelemetryGreenContainer
import com.example.ui.theme.TextSecondary

@Composable
fun CropStudioScreen(
    settings: RecorderSettings,
    presets: List<CropPresetEntity>,
    phase: RecordingPhase,
    onCropChanged: (NormalizedCropRect) -> Unit,
    onCenterCrop: () -> Unit,
    onResetFull: () -> Unit,
    onToggleGrid: () -> Unit,
    onSelectAspect: (AspectRatioLock) -> Unit,
    onApplyPreset: (CropPresetEntity) -> Unit,
    onSavePreset: (String) -> Unit,
    onDeletePreset: (CropPresetEntity) -> Unit,
    onCycleFps: () -> Unit,
    onOpenSettings: () -> Unit,
    onLaunchOverlay: () -> Unit,
    onStartRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetNameInput by remember { mutableStateOf("") }

    // Reference typical landscape phone resolution for preview math
    val cfg = LocalConfiguration.current
    val baseLong = maxOf(cfg.screenWidthDp * 2.5f, 1920f).toInt().coerceIn(1920, 2712)
    val baseShort = minOf(cfg.screenHeightDp * 2.5f, 1080f).toInt().coerceIn(1080, 1440)
    val (outW, outH) = remember(settings.cropRect, settings.resolution, baseLong, baseShort) {
        CropMath.computeOutputSize(baseLong, baseShort, settings.cropRect, settings.resolution)
    }

    val isRecording = phase is RecordingPhase.Recording || phase is RecordingPhase.Paused || phase is RecordingPhase.Countdown

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Brand Header & Telemetry Pill
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "CropRec",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Surface(
                                color = RecordCoralContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "PRO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RecordAmber,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "Drag corners to crop your landscape game",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    // Live stealth badge
                    Surface(
                        color = TelemetryGreenContainer,
                        shape = RoundedCornerShape(99.dp),
                        border = BorderStroke(1.dp, TelemetryGreen.copy(alpha = 0.35f)),
                        modifier = Modifier.clickable { onOpenSettings() }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VisibilityOff,
                                contentDescription = "Hidden controls enabled",
                                tint = TelemetryGreen,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = settings.controlMode.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = TelemetryGreen
                            )
                        }
                    }
                }
            }

            // Hero Interactive Landscape Crop Canvas
            item {
                InteractiveLandscapeCropCanvas(
                    cropRect = settings.cropRect,
                    aspectLock = settings.aspectLock,
                    showRuleOfThirds = settings.showRuleOfThirds,
                    controlMode = settings.controlMode,
                    outputWidth = outW,
                    outputHeight = outH,
                    fps = settings.fps.fps,
                    onCropChanged = onCropChanged
                )
            }

            // Quick Canvas Action Bar (Center / Full / Grid / Save Preset)
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    QuickToolButton(
                        icon = Icons.Filled.CenterFocusStrong,
                        label = "Center",
                        onClick = onCenterCrop,
                        testTag = "crop_center_button"
                    )
                    QuickToolButton(
                        icon = Icons.Filled.CropFree,
                        label = "Full 16:9",
                        onClick = onResetFull,
                        testTag = "crop_full_button"
                    )
                    QuickToolButton(
                        icon = Icons.Filled.GridOn,
                        label = if (settings.showRuleOfThirds) "Grid ON" else "Grid OFF",
                        active = settings.showRuleOfThirds,
                        onClick = onToggleGrid,
                        testTag = "crop_grid_button"
                    )
                    QuickToolButton(
                        icon = Icons.Filled.Add,
                        label = "Save Preset",
                        onClick = {
                            presetNameInput = ""
                            showSaveDialog = true
                        },
                        testTag = "save_preset_button"
                    )
                }
            }

            // Primary CTAs: Overlay Over Game + Record Now
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onLaunchOverlay,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, CropCyan.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CropCyanContainer.copy(alpha = 0.5f),
                            contentColor = CropCyan
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("launch_overlay_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text("Game Overlay", style = MaterialTheme.typography.labelLarge)
                    }

                    Button(
                        onClick = onStartRecord,
                        enabled = !isRecording,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RecordCoral,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(52.dp)
                            .testTag("start_record_cta")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FiberManualRecord,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = if (isRecording) "Recording..." else "Record ${settings.fps.fps} FPS",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            // Quick Telemetry Strip (FPS / Resolution / Audio / Bitrate)
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TelemetryMiniCard(
                        icon = Icons.Filled.Speed,
                        title = "FPS",
                        value = "${settings.fps.fps}",
                        accent = TelemetryGreen,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onCycleFps() }
                    )
                    TelemetryMiniCard(
                        icon = Icons.Filled.AspectRatio,
                        title = "Quality",
                        value = settings.resolution.label,
                        accent = CropCyan,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onOpenSettings() }
                    )
                    TelemetryMiniCard(
                        icon = Icons.Filled.VolumeUp,
                        title = "Audio",
                        value = settings.audioSource.label.take(8),
                        accent = RecordAmber,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onOpenSettings() }
                    )
                }
            }

            // Aspect Ratio Lock Chips
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Aspect Ratio Lock",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        AspectRatioLock.entries.forEach { lock ->
                            val selected = settings.aspectLock == lock
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectAspect(lock) },
                                label = { Text(lock.label, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RecordCoralContainer,
                                    selectedLabelColor = RecordCoral,
                                    containerColor = SurfaceCard,
                                    labelColor = TextSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    selectedBorderColor = RecordCoral,
                                    borderColor = MaterialTheme.colorScheme.outline
                                )
                            )
                        }
                    }
                }
            }

            // Saved Gaming Crop Presets
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Gaming Crop Presets",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${presets.size} saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        presets.forEach { preset ->
                            PresetCard(
                                preset = preset,
                                active = isRectClose(settings.cropRect, preset.toNormalizedRect()),
                                onClick = { onApplyPreset(preset) },
                                onDelete = if (!preset.isBuiltIn) ({ onDeletePreset(preset) }) else null
                            )
                        }
                    }
                }
            }

            // Invisible Controls Explainer Card
            item {
                Surface(
                    color = SurfaceCard,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(TelemetryGreenContainer.copy(alpha = 0.65f), Color.Transparent)
                                )
                            )
                            .padding(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                color = TelemetryGreen.copy(alpha = 0.15f),
                                shape = CircleShape,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.VisibilityOff,
                                        contentDescription = null,
                                        tint = TelemetryGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Built-in Style Hidden Controls",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = settings.controlMode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = SurfaceCard,
            title = { Text("Save Crop Preset") },
            text = {
                OutlinedTextField(
                    value = presetNameInput,
                    onValueChange = { presetNameInput = it },
                    label = { Text("Preset name (e.g. BGMI Center)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSavePreset(presetNameInput)
                        showSaveDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RecordCoral)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun QuickToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        color = if (active) RecordCoralContainer else SurfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (active) RecordCoral.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .clickable { onClick() }
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) RecordCoral else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) RecordCoral else MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun TelemetryMiniCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SurfaceCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(text = title, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun PresetCard(
    preset: CropPresetEntity,
    active: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val rect = preset.toNormalizedRect()
    Surface(
        color = if (active) SurfaceElevated else SurfaceCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (active) RecordCoral else MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .widthIn(min = 148.dp, max = 180.dp)
            .clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Mini crop ratio diagram
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0E1015))
            ) {
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                    val l = rect.left * size.width
                    val t = rect.top * size.height
                    val w = rect.width * size.width
                    val h = rect.height * size.height
                    drawRect(
                        color = if (active) RecordCoral.copy(alpha = 0.28f) else CropCyan.copy(alpha = 0.18f),
                        topLeft = androidx.compose.ui.geometry.Offset(l, t),
                        size = androidx.compose.ui.geometry.Size(w, h)
                    )
                    drawRect(
                        color = if (active) RecordCoral else CropCyan,
                        topLeft = androidx.compose.ui.geometry.Offset(l, t),
                        size = androidx.compose.ui.geometry.Size(w, h),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                    )
                }
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Delete preset",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Text(
                text = preset.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (active) RecordCoral else MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
            Text(
                text = preset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1
            )
        }
    }
}

private fun isRectClose(a: NormalizedCropRect, b: NormalizedCropRect): Boolean {
    val eps = 0.025f
    return kotlin.math.abs(a.left - b.left) < eps &&
        kotlin.math.abs(a.top - b.top) < eps &&
        kotlin.math.abs(a.right - b.right) < eps &&
        kotlin.math.abs(a.bottom - b.bottom) < eps
}
