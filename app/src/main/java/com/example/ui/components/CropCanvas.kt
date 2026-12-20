package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AspectRatioLock
import com.example.data.ControlMode
import com.example.data.NormalizedCropRect
import com.example.recorder.CropMath
import com.example.ui.theme.CropCyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.TelemetryGreen
import kotlin.math.abs

private enum class CropDragHandle { NONE, MOVE, TL, TR, BL, BR, LEFT, RIGHT, TOP, BOTTOM }

@Composable
fun InteractiveLandscapeCropCanvas(
    cropRect: NormalizedCropRect,
    aspectLock: AspectRatioLock,
    showRuleOfThirds: Boolean,
    controlMode: ControlMode,
    outputWidth: Int,
    outputHeight: Int,
    fps: Int,
    onCropChanged: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestCrop by rememberUpdatedState(cropRect)
    val latestAspect by rememberUpdatedState(aspectLock)
    val latestCallback by rememberUpdatedState(onCropChanged)

    var activeHandle by remember { mutableStateOf(CropDragHandle.NONE) }
    var workingCrop by remember(cropRect) { mutableStateOf(cropRect) }

    val borderColor = if (activeHandle != CropDragHandle.NONE) CropCyan else RecordCoral

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
            .background(ObsidianBg)
            .testTag("interactive_crop_canvas")
    ) {
        val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val containerAspect = 16f / 9f

        // Realistic landscape esports arena backdrop so user visually frames their crop
        Image(
            painter = painterResource(id = R.drawable.img_game_preview),
            contentDescription = "Landscape game preview for crop framing",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )

        // Interactive Canvas overlay (dark mask + crop frame + handles + grid)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    val cornerTouchPx = 42.dp.toPx()
                    val edgeTouchPx = 28.dp.toPx()

                    detectDragGestures(
                        onDragStart = { offset ->
                            val c = latestCrop
                            val l = c.left * size.width
                            val t = c.top * size.height
                            val r = c.right * size.width
                            val b = c.bottom * size.height

                            activeHandle = when {
                                abs(offset.x - l) < cornerTouchPx && abs(offset.y - t) < cornerTouchPx -> CropDragHandle.TL
                                abs(offset.x - r) < cornerTouchPx && abs(offset.y - t) < cornerTouchPx -> CropDragHandle.TR
                                abs(offset.x - l) < cornerTouchPx && abs(offset.y - b) < cornerTouchPx -> CropDragHandle.BL
                                abs(offset.x - r) < cornerTouchPx && abs(offset.y - b) < cornerTouchPx -> CropDragHandle.BR
                                abs(offset.x - l) < edgeTouchPx && offset.y in t..b -> CropDragHandle.LEFT
                                abs(offset.x - r) < edgeTouchPx && offset.y in t..b -> CropDragHandle.RIGHT
                                abs(offset.y - t) < edgeTouchPx && offset.x in l..r -> CropDragHandle.TOP
                                abs(offset.y - b) < edgeTouchPx && offset.x in l..r -> CropDragHandle.BOTTOM
                                offset.x in l..r && offset.y in t..b -> CropDragHandle.MOVE
                                else -> CropDragHandle.NONE
                            }
                            workingCrop = c
                        },
                        onDrag = { change, dragAmount ->
                            if (activeHandle == CropDragHandle.NONE) return@detectDragGestures
                            change.consume()

                            val dx = dragAmount.x / size.width.coerceAtLeast(1)
                            val dy = dragAmount.y / size.height.coerceAtLeast(1)
                            val cur = workingCrop
                            val rawNext = when (activeHandle) {
                                CropDragHandle.TL -> cur.copy(left = cur.left + dx, top = cur.top + dy)
                                CropDragHandle.TR -> cur.copy(right = cur.right + dx, top = cur.top + dy)
                                CropDragHandle.BL -> cur.copy(left = cur.left + dx, bottom = cur.bottom + dy)
                                CropDragHandle.BR -> cur.copy(right = cur.right + dx, bottom = cur.bottom + dy)
                                CropDragHandle.LEFT -> cur.copy(left = cur.left + dx)
                                CropDragHandle.RIGHT -> cur.copy(right = cur.right + dx)
                                CropDragHandle.TOP -> cur.copy(top = cur.top + dy)
                                CropDragHandle.BOTTOM -> cur.copy(bottom = cur.bottom + dy)
                                CropDragHandle.MOVE -> {
                                    val cw = cur.width
                                    val ch = cur.height
                                    val nl = (cur.left + dx).coerceIn(0f, 1f - cw)
                                    val nt = (cur.top + dy).coerceIn(0f, 1f - ch)
                                    NormalizedCropRect(nl, nt, nl + cw, nt + ch)
                                }
                                CropDragHandle.NONE -> cur
                            }.clamped()

                            val constrained = if (latestAspect.ratio != null && activeHandle != CropDragHandle.MOVE) {
                                CropMath.fitCenteredAspect(rawNext, latestAspect.ratio, containerAspect)
                            } else {
                                rawNext
                            }
                            workingCrop = constrained
                            latestCallback(constrained)
                        },
                        onDragEnd = { activeHandle = CropDragHandle.NONE },
                        onDragCancel = { activeHandle = CropDragHandle.NONE }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val c = workingCrop
            val l = c.left * w
            val t = c.top * h
            val r = c.right * w
            val b = c.bottom * h
            val rw = r - l
            val rh = b - t

            // Darkened mask outside crop zone
            val maskColor = Color(0xA6080A0F)
            drawRect(maskColor, Offset.Zero, Size(w, t))
            drawRect(maskColor, Offset(0f, b), Size(w, h - b))
            drawRect(maskColor, Offset(0f, t), Size(l, rh))
            drawRect(maskColor, Offset(r, t), Size(w - r, rh))

            // Rule-of-thirds grid inside crop area
            if (showRuleOfThirds) {
                val gridCol = Color(0x66FFFFFF)
                val stroke = 1.dp.toPx()
                drawLine(gridCol, Offset(l + rw / 3f, t), Offset(l + rw / 3f, b), strokeWidth = stroke)
                drawLine(gridCol, Offset(l + rw * 2f / 3f, t), Offset(l + rw * 2f / 3f, b), strokeWidth = stroke)
                drawLine(gridCol, Offset(l, t + rh / 3f), Offset(r, t + rh / 3f), strokeWidth = stroke)
                drawLine(gridCol, Offset(l, t + rh * 2f / 3f), Offset(r, t + rh * 2f / 3f), strokeWidth = stroke)
            }

            // Center crosshair subtle marker
            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            val chLen = 7.dp.toPx()
            drawLine(Color(0x9900E5A0), Offset(cx - chLen, cy), Offset(cx + chLen, cy), strokeWidth = 1.5.dp.toPx())
            drawLine(Color(0x9900E5A0), Offset(cx, cy - chLen), Offset(cx, cy + chLen), strokeWidth = 1.5.dp.toPx())

            // Glowing crop frame border
            drawRect(
                color = borderColor,
                topLeft = Offset(l, t),
                size = Size(rw, rh),
                style = Stroke(width = 2.5.dp.toPx())
            )

            // Corner L-brackets
            val bracketLen = 20.dp.toPx()
            val bracketStroke = 4.dp.toPx()
            val hCol = Color.White

            // Top-left
            drawLine(hCol, Offset(l, t), Offset(l + bracketLen, t), bracketStroke, cap = StrokeCap.Round)
            drawLine(hCol, Offset(l, t), Offset(l, t + bracketLen), bracketStroke, cap = StrokeCap.Round)
            // Top-right
            drawLine(hCol, Offset(r, t), Offset(r - bracketLen, t), bracketStroke, cap = StrokeCap.Round)
            drawLine(hCol, Offset(r, t), Offset(r, t + bracketLen), bracketStroke, cap = StrokeCap.Round)
            // Bottom-left
            drawLine(hCol, Offset(l, b), Offset(l + bracketLen, b), bracketStroke, cap = StrokeCap.Round)
            drawLine(hCol, Offset(l, b), Offset(l, b - bracketLen), bracketStroke, cap = StrokeCap.Round)
            // Bottom-right
            drawLine(hCol, Offset(r, b), Offset(r - bracketLen, b), bracketStroke, cap = StrokeCap.Round)
            drawLine(hCol, Offset(r, b), Offset(r, b - bracketLen), bracketStroke, cap = StrokeCap.Round)

            // Side edge grip pills
            val gripHalf = 10.dp.toPx()
            drawLine(hCol, Offset(l, cy - gripHalf), Offset(l, cy + gripHalf), 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(hCol, Offset(r, cy - gripHalf), Offset(r, cy + gripHalf), 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(hCol, Offset(cx - gripHalf, t), Offset(cx + gripHalf, t), 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(hCol, Offset(cx - gripHalf, b), Offset(cx + gripHalf, b), 3.dp.toPx(), cap = StrokeCap.Round)
        }

        // Top-left output resolution + FPS badge
        Surface(
            color = Color(0xCC0E1015),
            shape = RoundedCornerShape(99.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(TelemetryGreen)
                )
                Text(
                    text = "${outputWidth}×${outputHeight} • ${fps} FPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = TelemetryGreen
                )
            }
        }

        // Outside-crop stealth indicator badge
        if (controlMode == ControlMode.OUTSIDE_CROP_STEALTH && !workingCrop.isFullScreen) {
            val edge = CropMath.bestOutsideEdge(workingCrop)
            val alignment = when (edge) {
                CropMath.OutsideEdge.RIGHT -> Alignment.CenterEnd
                CropMath.OutsideEdge.LEFT -> Alignment.CenterStart
                CropMath.OutsideEdge.TOP -> Alignment.TopCenter
                CropMath.OutsideEdge.BOTTOM -> Alignment.BottomCenter
            }
            Surface(
                color = Color(0xDD151821),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(alignment)
                    .padding(6.dp)
                    .border(1.dp, RecordCoral.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.VisibilityOff,
                        contentDescription = "Stealth pill outside crop",
                        tint = RecordCoral,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "SAFE",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }

        // Bottom-right landscape tag
        Surface(
            color = Color(0xCC0E1015),
            shape = RoundedCornerShape(99.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
        ) {
            val pctW = (workingCrop.width * 100).toInt()
            val pctH = (workingCrop.height * 100).toInt()
            Text(
                text = "AREA ${pctW}%×${pctH}%",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}
