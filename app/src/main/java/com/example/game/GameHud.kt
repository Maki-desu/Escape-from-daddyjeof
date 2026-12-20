package com.example.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.BackroomsInk
import com.example.ui.theme.BackroomsInkMuted
import com.example.ui.theme.BackroomsObsidian
import com.example.ui.theme.BackroomsSurface
import com.example.ui.theme.BackroomsYellowBright
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.ExitEmerald
import com.example.ui.theme.FuseGold
import com.example.ui.theme.VhsBorder
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

fun formatGameTime(seconds: Float): String {
    val totalTenths = (seconds * 10f).toInt().coerceAtLeast(0)
    val mins = totalTenths / 600
    val secs = (totalTenths % 600) / 10
    val tenths = totalTenths % 10
    return "%02d:%02d.%d".format(mins, secs, tenths)
}

@Composable
fun GameHudOverlay(
    state: GameHudState,
    maze: BackroomsMaze,
    engine: GameEngine,
    onPause: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleFlashlight: () -> Unit,
    topLeftExtra: (@Composable () -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    var hasDraggedLook by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Minimal center reticle dot (vignette & danger pulse now run inside the GL shader for zero overdraw!)
        Box(
            modifier = Modifier
                .size(6.dp)
                .align(Alignment.Center)
                .border(1.5.dp, BackroomsInk.copy(alpha = 0.55f), CircleShape),
        )

        // 2. Full Right-Side Multi-Touch Camera Look Pad (consumes drag cleanly, independent of joystick)
        val lookCd = stringResource(R.string.cd_look_pad)
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.56f)
                .align(Alignment.CenterEnd)
                .semantics { contentDescription = lookCd }
                .testTag("camera_look_pad")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        var prevPos = down.position
                        val pid = down.id
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pid } ?: break
                            if (change.pressed) {
                                val delta = change.position - prevPos
                                prevPos = change.position
                                if (hypot(delta.x, delta.y) > 0.5f) {
                                    hasDraggedLook = true
                                    engine.addLookDelta(delta.x, delta.y)
                                    change.consume()
                                }
                            }
                        } while (change.pressed)
                    }
                },
        ) {
            // Subtle first-moment mobile touch hint on the right look zone
            if (!hasDraggedLook) {
                Surface(
                    color = BackroomsObsidian.copy(alpha = 0.48f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .border(1.dp, BackroomsYellowBright.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.TouchApp,
                            contentDescription = null,
                            tint = BackroomsYellowBright.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.hint_swipe_look),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsInk.copy(alpha = 0.9f),
                        )
                    }
                }
            }
        }

        // 3. Safe-area padded HUD & unmistakable mobile touch controls
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            // Top-Left: Compact Sector Radar / Minimap + optional Multiplayer Voice Bar
            Column(
                modifier = Modifier.align(Alignment.TopStart),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BackroomsRadar(
                    state = state,
                    maze = maze,
                    engine = engine,
                )
                topLeftExtra?.invoke()
            }

            // Top-Center: Objectives, Timer, & Alert Banner
            Column(
                modifier = Modifier.align(Alignment.TopCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    color = BackroomsObsidian.copy(alpha = 0.76f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.border(1.dp, VhsBorder, RoundedCornerShape(6.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = if (state.exitUnlocked) ExitEmerald else FuseGold,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (state.exitUnlocked) {
                                    stringResource(R.string.label_exit_open)
                                } else {
                                    "${state.fusesCollected}/${state.totalFuses}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (state.exitUnlocked) ExitEmerald else BackroomsYellowBright,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(16.dp)
                                .background(VhsBorder),
                        )
                        Text(
                            text = formatGameTime(state.elapsedSeconds),
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsInk,
                        )
                    }
                }

                if (state.jeofSeesPlayer) {
                    Surface(
                        color = DangerCrimson.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "${state.threatName} SEES YOU  •  ${"%.1f".format(state.jeofDistance)}M",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                } else if (state.statusFlashText != null) {
                    Surface(
                        color = if (state.statusFlashIsPositive) {
                            ExitEmerald.copy(alpha = 0.22f)
                        } else {
                            BackroomsObsidian.copy(alpha = 0.72f)
                        },
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.border(
                            1.dp,
                            if (state.statusFlashIsPositive) ExitEmerald else BackroomsYellowBright,
                            RoundedCornerShape(4.dp),
                        ),
                    ) {
                        Text(
                            text = state.statusFlashText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (state.statusFlashIsPositive) ExitEmerald else BackroomsYellowBright,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Top-Right: Mute + Pause buttons (48dp touch targets)
            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = BackroomsObsidian.copy(alpha = 0.74f),
                    shape = CircleShape,
                    modifier = Modifier.border(1.dp, VhsBorder, CircleShape),
                ) {
                    IconButton(
                        onClick = onToggleMute,
                        modifier = Modifier.testTag("hud_mute_button"),
                    ) {
                        Icon(
                            imageVector = if (state.soundMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                            contentDescription = stringResource(R.string.cd_sound),
                            tint = if (state.soundMuted) BackroomsInkMuted else BackroomsYellowBright,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Surface(
                    color = BackroomsObsidian.copy(alpha = 0.74f),
                    shape = CircleShape,
                    modifier = Modifier.border(1.dp, VhsBorder, CircleShape),
                ) {
                    IconButton(
                        onClick = onPause,
                        modifier = Modifier.testTag("hud_pause_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Pause,
                            contentDescription = stringResource(R.string.cd_pause),
                            tint = BackroomsInk,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            // Bottom-Left: Large Mobile Virtual Thumbstick with etched directional arrows
            VirtualJoystick(
                modifier = Modifier.align(Alignment.BottomStart),
                onMove = { mx, my ->
                    engine.inputMoveX = mx
                    engine.inputMoveY = my
                },
            )

            // Bottom-Right: Dedicated Mobile Turn Buttons + Action Buttons (Sprint toggle, Light, Back peek)
            Column(
                modifier = Modifier.align(Alignment.BottomEnd),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Dedicated Turn Left / Turn Right hold buttons (great for single-finger or quick snaps)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TouchHoldCircle(
                        label = stringResource(R.string.action_turn_left),
                        contentDesc = stringResource(R.string.cd_turn_left),
                        testTag = "turn_left_button",
                        sizeDp = 52,
                        activeColor = BackroomsYellowBright,
                        onHoldChange = { held ->
                            if (held) hasDraggedLook = true
                            engine.inputTurnDir = if (held) -1f else if (engine.inputTurnDir < 0f) 0f else engine.inputTurnDir
                        },
                    ) { tint ->
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    TouchHoldCircle(
                        label = stringResource(R.string.action_turn_right),
                        contentDesc = stringResource(R.string.cd_turn_right),
                        testTag = "turn_right_button",
                        sizeDp = 52,
                        activeColor = BackroomsYellowBright,
                        onHoldChange = { held ->
                            if (held) hasDraggedLook = true
                            engine.inputTurnDir = if (held) 1f else if (engine.inputTurnDir > 0f) 0f else engine.inputTurnDir
                        },
                    ) { tint ->
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                // Main Thumb-Arc Actions: Peek Back | Flashlight | Sprint Toggle
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TouchHoldCircle(
                        label = stringResource(R.string.action_peek_back),
                        contentDesc = stringResource(R.string.cd_look_back),
                        testTag = "look_back_button",
                        sizeDp = 54,
                        activeColor = BackroomsYellowBright,
                        forceActive = state.isLookingBack,
                        onHoldChange = { held -> engine.inputLookBackHeld = held },
                    ) { tint ->
                        Icon(
                            imageVector = Icons.Filled.Replay,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(
                                    if (state.flashlightOn) {
                                        BackroomsYellowBright.copy(alpha = 0.26f)
                                    } else {
                                        BackroomsObsidian.copy(alpha = 0.78f)
                                    },
                                )
                                .border(
                                    1.5.dp,
                                    if (state.flashlightOn) BackroomsYellowBright else VhsBorder,
                                    CircleShape,
                                )
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleFlashlight()
                                }
                                .semantics { contentDescription = "Toggle flashlight" }
                                .testTag("flashlight_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (state.flashlightOn) {
                                    Icons.Filled.FlashlightOn
                                } else {
                                    Icons.Filled.FlashlightOff
                                },
                                contentDescription = stringResource(R.string.cd_flashlight),
                                tint = if (state.flashlightOn) BackroomsYellowBright else BackroomsInkMuted,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.action_light),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = if (state.flashlightOn) BackroomsYellowBright else BackroomsInkMuted,
                        )
                    }

                    SprintToggleButton(
                        stamina = state.stamina,
                        active = state.isSprinting,
                        onToggle = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            engine.toggleSprint()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun VirtualJoystick(
    modifier: Modifier = Modifier,
    onMove: (Float, Float) -> Unit,
) {
    val outerSize = 148.dp
    val thumbSize = 52.dp
    val density = LocalDensity.current
    val maxRadiusPx = with(density) { (outerSize / 2 - thumbSize / 2 + 6.dp).toPx() }
    var thumbOffset by remember { mutableStateOf(Offset.Zero) }
    var isDragging by remember { mutableStateOf(false) }
    val joystickCd = stringResource(R.string.cd_joystick)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(outerSize)
                .clip(CircleShape)
                .background(
                    if (isDragging) {
                        BackroomsObsidian.copy(alpha = 0.62f)
                    } else {
                        BackroomsObsidian.copy(alpha = 0.50f)
                    },
                )
                .border(
                    width = if (isDragging) 2.dp else 1.5.dp,
                    color = if (isDragging) BackroomsYellowBright else VhsBorder,
                    shape = CircleShape,
                )
                .semantics { contentDescription = joystickCd }
                .testTag("movement_joystick")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        down.consume()
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val pid = down.id
                        isDragging = true

                        fun emit(pos: Offset) {
                            val delta = pos - center
                            val dist = hypot(delta.x, delta.y)
                            val clamped = if (dist > maxRadiusPx) {
                                Offset(delta.x / dist * maxRadiusPx, delta.y / dist * maxRadiusPx)
                            } else {
                                delta
                            }
                            thumbOffset = clamped
                            // Screen Y down is negative forward; invert so dragging UP moves forward (+1)
                            onMove(clamped.x / maxRadiusPx, -clamped.y / maxRadiusPx)
                        }

                        emit(down.position)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pid } ?: break
                            if (change.pressed) {
                                change.consume()
                                emit(change.position)
                            }
                        } while (change.pressed)
                        isDragging = false
                        thumbOffset = Offset.Zero
                        onMove(0f, 0f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // Directional arrow guides etched on the pad ring
            Icon(
                imageVector = Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = BackroomsYellowBright.copy(alpha = if (thumbOffset.y < -12f) 1f else 0.5f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .size(22.dp),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = BackroomsYellowBright.copy(alpha = if (thumbOffset.y > 12f) 1f else 0.5f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp)
                    .size(22.dp),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = null,
                tint = BackroomsYellowBright.copy(alpha = if (thumbOffset.x < -12f) 1f else 0.5f),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(22.dp),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = BackroomsYellowBright.copy(alpha = if (thumbOffset.x > 12f) 1f else 0.5f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(22.dp),
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    color = BackroomsYellowBright.copy(alpha = 0.16f),
                    radius = size.minDimension * 0.31f,
                    center = c,
                    style = Stroke(width = 1.dp.toPx()),
                )
                val knobCenter = c + thumbOffset
                drawCircle(
                    color = BackroomsYellowBright.copy(alpha = if (isDragging) 0.96f else 0.80f),
                    radius = thumbSize.toPx() * 0.45f,
                    center = knobCenter,
                )
                drawCircle(
                    color = BackroomsObsidian.copy(alpha = 0.82f),
                    radius = thumbSize.toPx() * 0.22f,
                    center = knobCenter,
                )
            }
        }
        Text(
            text = stringResource(R.string.action_move),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = BackroomsInkMuted,
        )
    }
}

@Composable
private fun TouchHoldCircle(
    label: String,
    contentDesc: String,
    testTag: String,
    sizeDp: Int,
    activeColor: Color,
    forceActive: Boolean = false,
    onHoldChange: (Boolean) -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val active = pressed || forceActive
    val bg = if (active) activeColor.copy(alpha = 0.32f) else BackroomsObsidian.copy(alpha = 0.78f)
    val tint = if (active) activeColor else BackroomsInk

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(bg)
                .border(1.5.dp, if (active) activeColor else VhsBorder, CircleShape)
                .semantics { contentDescription = contentDesc }
                .testTag(testTag)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        down.consume()
                        val pid = down.id
                        pressed = true
                        onHoldChange(true)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pid } ?: break
                            if (change.pressed) change.consume()
                        } while (change.pressed)
                        pressed = false
                        onHoldChange(false)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            icon(tint)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = if (active) activeColor else BackroomsInkMuted,
        )
    }
}

@Composable
private fun SprintToggleButton(
    stamina: Float,
    active: Boolean,
    onToggle: () -> Unit,
) {
    val cd = stringResource(R.string.cd_sprint)
    val arcColor = when {
        stamina > 0.35f -> BackroomsYellowBright
        else -> DangerCrimson
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(
                    if (active) BackroomsYellowBright.copy(alpha = 0.32f) else BackroomsObsidian.copy(alpha = 0.80f),
                )
                .clickable(onClick = onToggle)
                .semantics { contentDescription = cd }
                .testTag("sprint_button"),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeW = 4.5.dp.toPx()
                val pad = strokeW * 0.8f
                val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                drawArc(
                    color = VhsBorder.copy(alpha = 0.7f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = strokeW),
                )
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = stamina.coerceIn(0f, 1f) * 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
            Icon(
                imageVector = Icons.Filled.DirectionsRun,
                contentDescription = null,
                tint = if (active) BackroomsYellowBright else BackroomsInk,
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = if (active) stringResource(R.string.action_sprint_on) else stringResource(R.string.action_sprint),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = arcColor,
        )
    }
}

@Composable
private fun BackroomsRadar(
    state: GameHudState,
    maze: BackroomsMaze,
    engine: GameEngine,
    modifier: Modifier = Modifier,
) {
    val radarSize = 100.dp
    val conePath = remember { Path() }
    val mazeBitmap = remember(maze.cols, maze.rows) {
        Bitmap.createBitmap(maze.cols, maze.rows, Bitmap.Config.ARGB_8888)
    }
    val pixels = remember(maze.cols, maze.rows) { IntArray(maze.cols * maze.rows) }
    val radarCacheKey = remember(state.mazeSeed, state.exitUnlocked, state.exploredMask) {
        val m = state.exploredMask
        var h = (if (state.exitUnlocked) 1 else 0) + state.mazeSeed.toInt()
        for (i in m.indices) h = 31 * h + m[i].hashCode()
        h
    }
    val radarImage = remember(radarCacheKey) {
        val floorColor = android.graphics.Color.argb(42, 240, 212, 86)
        val wallColor = android.graphics.Color.argb(115, 165, 154, 122)
        val exitColor = if (state.exitUnlocked) {
            android.graphics.Color.argb(255, 46, 242, 138)
        } else {
            android.graphics.Color.argb(205, 255, 58, 52)
        }
        val mask = state.exploredMask
        for (r in 0 until maze.rows) {
            val rowMask = if (r < mask.size) mask[r] else 0L
            val rowOffset = r * maze.cols
            for (c in 0 until maze.cols) {
                val tile = maze.tileAt(c, r)
                pixels[rowOffset + c] = when {
                    tile == 3 -> exitColor
                    (rowMask and (1L shl c)) == 0L -> 0
                    tile == 0 -> floorColor
                    else -> wallColor
                }
            }
        }
        mazeBitmap.setPixels(pixels, 0, maze.cols, 0, 0, maze.cols, maze.rows)
        mazeBitmap.asImageBitmap()
    }

    Surface(
        modifier = modifier
            .size(radarSize)
            .border(1.dp, if (state.jeofDangerLevel > 0.55f) DangerCrimson else VhsBorder, RoundedCornerShape(6.dp)),
        color = BackroomsSurface.copy(alpha = 0.74f),
        shape = RoundedCornerShape(6.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            drawImage(
                image = radarImage,
                dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                filterQuality = FilterQuality.None,
            )

            val invWorldW = size.width / (maze.cols * maze.cellSize)
            val invWorldH = size.height / (maze.rows * maze.cellSize)

            for (fuse in state.fuses) {
                if (fuse.collected) continue
                drawCircle(
                    color = FuseGold,
                    radius = 2.8.dp.toPx(),
                    center = Offset(fuse.x * invWorldW, fuse.z * invWorldH),
                )
            }

            for (blip in state.chasers) {
                if (blip.distance < 21f || blip.seesPlayer) {
                    val cx = blip.x * invWorldW
                    val cz = blip.z * invWorldH
                    drawCircle(
                        color = DangerCrimson.copy(alpha = if (blip.seesPlayer) 0.45f else 0.28f),
                        radius = (if (blip.seesPlayer) 6.5.dp else 5.dp).toPx(),
                        center = Offset(cx, cz),
                    )
                    drawCircle(
                        color = DangerCrimson,
                        radius = 2.8.dp.toPx(),
                        center = Offset(cx, cz),
                    )
                }
            }

            if (engine.multiplayerActive) {
                val remotes = engine.getRemotePlayersSnapshot()
                for (rp in remotes) {
                    if (!rp.alive || rp.escaped) continue
                    val rxPos = rp.x * invWorldW
                    val rzPos = rp.z * invWorldH
                    if (rp.speaking) {
                        drawCircle(
                            color = ExitEmerald.copy(alpha = 0.45f),
                            radius = 6.5.dp.toPx(),
                            center = Offset(rxPos, rzPos),
                        )
                    }
                    drawCircle(
                        color = Color(0xFF5CE1FF),
                        radius = 2.8.dp.toPx(),
                        center = Offset(rxPos, rzPos),
                    )
                }
            }

            val px = state.playerX * invWorldW
            val pz = state.playerZ * invWorldH
            val yaw = state.playerYaw
            val fx = sin(yaw)
            val fz = -cos(yaw)
            val rx = cos(yaw)
            val rz = sin(yaw)
            val tip = Offset(px + fx * 5.dp.toPx(), pz + fz * 5.dp.toPx())
            val left = Offset(px - fx * 3.dp.toPx() - rx * 3.2.dp.toPx(), pz - fz * 3.dp.toPx() - rz * 3.2.dp.toPx())
            val right = Offset(px - fx * 3.dp.toPx() + rx * 3.2.dp.toPx(), pz - fz * 3.dp.toPx() + rz * 3.2.dp.toPx())
            conePath.reset()
            conePath.moveTo(tip.x, tip.y)
            conePath.lineTo(left.x, left.y)
            conePath.lineTo(right.x, right.y)
            conePath.close()
            drawPath(conePath, color = ExitEmerald)
        }
    }
}
