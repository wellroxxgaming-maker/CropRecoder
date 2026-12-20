package com.example.ui.screens

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AudioSourceOption
import com.example.data.BitrateOption
import com.example.data.ControlMode
import com.example.data.CountdownOption
import com.example.data.FpsOption
import com.example.data.RecorderSettings
import com.example.data.ResolutionOption
import com.example.data.VideoCodecOption
import com.example.recorder.CropMath
import com.example.service.CropRecTileService
import com.example.ui.theme.CropCyan
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.RecordCoralContainer
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.TextSecondary

@Composable
fun SettingsScreen(
    settings: RecorderSettings,
    hasAudioPermission: Boolean,
    hasOverlayPermission: Boolean,
    hasNotifPermission: Boolean,
    onSelectFps: (FpsOption) -> Unit,
    onSelectResolution: (ResolutionOption) -> Unit,
    onSelectBitrate: (BitrateOption) -> Unit,
    onSelectAudio: (AudioSourceOption) -> Unit,
    onSelectControlMode: (ControlMode) -> Unit,
    onSelectCountdown: (CountdownOption) -> Unit,
    onSelectCodec: (VideoCodecOption) -> Unit,
    onToggleShake: (Boolean) -> Unit,
    onToggleScreenOff: (Boolean) -> Unit,
    onRequestAudioPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val estMbPerMin = CropMath.estimateMbPerMinute(
        settings.bitrate.mbps,
        settings.audioSource != AudioSourceOption.MUTE
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "High-FPS engine & built-in style invisible controls",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        // VIDEO ENGINE SECTION
        item {
            SettingsCard(title = "Video Engine", icon = Icons.Filled.HighQuality, accent = TelemetryGreen) {
                ChipSettingRow("Frame Rate (min 60 FPS recommended)") {
                    FpsOption.entries.forEach { option ->
                        val selected = settings.fps == option
                        ChoiceChip(
                            label = option.label,
                            selected = selected,
                            selectedColor = TelemetryGreen,
                            onClick = { onSelectFps(option) }
                        )
                    }
                }

                DividerLine()

                ChipSettingRow("Resolution Target") {
                    ResolutionOption.entries.forEach { option ->
                        ChoiceChip(
                            label = option.label,
                            selected = settings.resolution == option,
                            selectedColor = CropCyan,
                            onClick = { onSelectResolution(option) }
                        )
                    }
                }

                DividerLine()

                ChipSettingRow("Bitrate  •  ~$estMbPerMin MB / min") {
                    BitrateOption.entries.forEach { option ->
                        ChoiceChip(
                            label = option.label,
                            selected = settings.bitrate == option,
                            selectedColor = RecordCoral,
                            onClick = { onSelectBitrate(option) }
                        )
                    }
                }

                DividerLine()

                ChipSettingRow("Video Codec") {
                    VideoCodecOption.entries.forEach { option ->
                        ChoiceChip(
                            label = option.label,
                            selected = settings.codec == option,
                            selectedColor = CropCyan,
                            onClick = { onSelectCodec(option) }
                        )
                    }
                }
            }
        }

        // AUDIO CAPTURE SECTION
        item {
            SettingsCard(title = "Audio Source", icon = Icons.Filled.GraphicEq, accent = RecordCoral) {
                AudioSourceOption.entries.forEachIndexed { idx, option ->
                    if (idx > 0) DividerLine()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectAudio(option)
                                if (option != AudioSourceOption.MUTE && !hasAudioPermission) {
                                    onRequestAudioPermission()
                                }
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(
                            selected = settings.audioSource == option,
                            onClick = {
                                onSelectAudio(option)
                                if (option != AudioSourceOption.MUTE && !hasAudioPermission) {
                                    onRequestAudioPermission()
                                }
                            },
                            colors = RadioButtonDefaults.colors(selectedColor = RecordCoral)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(option.label, style = MaterialTheme.typography.titleSmall)
                            Text(option.subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        }

        // INVISIBLE CONTROLS (BUILT-IN STYLE)
        item {
            SettingsCard(
                title = "Invisible Controls (Built-in Style)",
                icon = Icons.Filled.VisibilityOff,
                accent = TelemetryGreen
            ) {
                Text(
                    text = "Unlike typical recorders, start/pause/stop switches will NOT appear inside your recorded gameplay.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                ControlMode.entries.forEachIndexed { idx, mode ->
                    if (idx > 0) DividerLine()
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectControlMode(mode) }
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(
                            selected = settings.controlMode == mode,
                            onClick = { onSelectControlMode(mode) },
                            colors = RadioButtonDefaults.colors(selectedColor = TelemetryGreen)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                Surface(
                                    color = RecordCoralContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = mode.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RecordCoral,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(mode.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }

                DividerLine()

                ChipSettingRow("Countdown Before Start") {
                    CountdownOption.entries.forEach { cd ->
                        ChoiceChip(
                            label = cd.label,
                            selected = settings.countdown == cd,
                            selectedColor = RecordCoral,
                            onClick = { onSelectCountdown(cd) }
                        )
                    }
                }

                DividerLine()

                SwitchRow(
                    icon = Icons.Filled.Vibration,
                    title = "Shake phone to stop",
                    subtitle = "Stop cleanly without opening any button",
                    checked = settings.shakeToStop,
                    onCheckedChange = onToggleShake
                )

                DividerLine()

                SwitchRow(
                    icon = Icons.Filled.PowerSettingsNew,
                    title = "Stop when screen turns off",
                    subtitle = "Same behavior as built-in mobile recorders",
                    checked = settings.stopOnScreenOff,
                    onCheckedChange = onToggleScreenOff
                )

                DividerLine()

                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val sbm = context.getSystemService(StatusBarManager::class.java)
                            sbm.requestAddTileService(
                                ComponentName(context, CropRecTileService::class.java),
                                "CropRec",
                                Icon.createWithResource(context, R.drawable.ic_tile_croprec),
                                context.mainExecutor
                            ) { status ->
                                val msg = when (status) {
                                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Added CropRec to Quick Settings!"
                                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "CropRec tile is already in Quick Settings"
                                    else -> "Drag CropRec from Quick Settings editor"
                                }
                                onShowMessage(msg)
                            }
                        } else {
                            onShowMessage("Pull down Quick Settings, tap Edit, and add CropRec")
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TelemetryGreen, contentColor = Color(0xFF0E1015)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .testTag("add_quick_tile_button")
                ) {
                    Icon(Icons.Filled.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Add Quick Settings Tile", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // PERMISSIONS & STORAGE
        item {
            SettingsCard(title = "Permissions & Storage", icon = Icons.Filled.Folder, accent = CropCyan) {
                PermissionRow(
                    icon = Icons.Filled.PhoneAndroid,
                    title = "Floating Crop Overlay",
                    granted = hasOverlayPermission,
                    onAction = onRequestOverlayPermission
                )
                DividerLine()
                PermissionRow(
                    icon = Icons.Filled.Notifications,
                    title = "Invisible Notification Controls",
                    granted = hasNotifPermission,
                    onAction = onRequestNotifPermission
                )
                DividerLine()
                PermissionRow(
                    icon = Icons.Filled.GraphicEq,
                    title = "Audio Capture (Game / Mic)",
                    granted = hasAudioPermission,
                    onAction = onRequestAudioPermission
                )
                DividerLine()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    Icon(Icons.Filled.Folder, null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                    Column {
                        Text("Output Folder", style = MaterialTheme.typography.titleSmall)
                        Text("Movies/CropRec (Gallery synced)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable () -> Unit
) {
    Surface(
        color = SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            }
            content()
        }
    }
}

@Composable
private fun ChipSettingRow(label: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState())
        ) {
            chips()
        }
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    selectedColor: Color,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = selectedColor.copy(alpha = 0.2f),
            selectedLabelColor = selectedColor,
            containerColor = Color(0xFF151821),
            labelColor = TextSecondary
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            selectedBorderColor = selectedColor,
            borderColor = MaterialTheme.colorScheme.outline
        )
    )
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = TelemetryGreen
            )
        )
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Icon(icon, null, tint = if (granted) TelemetryGreen else RecordCoral, modifier = Modifier.size(20.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (granted) {
            Surface(
                color = TelemetryGreen.copy(alpha = 0.16f),
                shape = RoundedCornerShape(99.dp)
            ) {
                Text(
                    "Granted",
                    style = MaterialTheme.typography.labelSmall,
                    color = TelemetryGreen,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        } else {
            Surface(
                color = RecordCoralContainer,
                shape = RoundedCornerShape(99.dp),
                modifier = Modifier.clickable { onAction() }
            ) {
                Text(
                    "Allow",
                    style = MaterialTheme.typography.labelSmall,
                    color = RecordCoral,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun DividerLine() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        thickness = 0.5.dp,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}
