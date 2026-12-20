package com.example.game

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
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
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.random.Random

@Composable
private fun rememberJeofPreviewBitmap(uri: android.net.Uri?): ImageBitmap? {
    val context = LocalContext.current
    return remember(uri) {
        if (uri == null) {
            null
        } else {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
}

@Composable
private fun EntityPortrait(
    profile: ChaserProfile,
    customUri: android.net.Uri?,
    modifier: Modifier = Modifier,
) {
    val customBitmap = if (profile.allowsCustomPhoto) rememberJeofPreviewBitmap(customUri) else null
    if (customBitmap != null) {
        Image(
            bitmap = customBitmap,
            contentDescription = profile.name,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Image(
            painter = painterResource(profile.drawableRes),
            contentDescription = profile.name,
            contentScale = if (profile.isCutout) ContentScale.Fit else ContentScale.Crop,
            modifier = modifier.background(if (profile.isCutout) Color(0xFF1A120A) else Color.Black),
        )
    }
}

@Composable
fun MenuOverlay(
    state: GameHudState,
    onPlay: () -> Unit,
    onOpenMultiplayer: () -> Unit,
    onSelectDifficulty: (Difficulty) -> Unit,
    onToggleMute: () -> Unit,
    onSwapPhoto: () -> Unit,
    onShuffleMaze: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        BackroomsObsidian.copy(alpha = 0.88f),
                        BackroomsObsidian.copy(alpha = 0.56f),
                        BackroomsObsidian.copy(alpha = 0.34f),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        // Top-right sound + shuffle procedural maze actions
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = BackroomsObsidian.copy(alpha = 0.72f),
                shape = CircleShape,
                modifier = Modifier.border(1.dp, VhsBorder, CircleShape),
            ) {
                IconButton(
                    onClick = onShuffleMaze,
                    modifier = Modifier.testTag("shuffle_maze_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Shuffle,
                        contentDescription = "Generate new procedural maze",
                        tint = BackroomsYellowBright,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Surface(
                color = BackroomsObsidian.copy(alpha = 0.72f),
                shape = CircleShape,
                modifier = Modifier.border(1.dp, VhsBorder, CircleShape),
            ) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.testTag("menu_mute_button"),
                ) {
                    Icon(
                        imageVector = if (state.soundMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = stringResource(R.string.cd_sound),
                        tint = if (state.soundMuted) BackroomsInkMuted else BackroomsYellowBright,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left menu stack
            Column(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 500.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(DangerCrimson),
                    )
                    Text(
                        text = "LEVEL 0 // PROCEDURAL MAZE",
                        style = MaterialTheme.typography.labelSmall,
                        color = BackroomsYellowBright,
                    )
                }

                Text(
                    text = "ESCAPE FROM\nJEOF",
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = 44.sp,
                        lineHeight = 44.sp,
                    ),
                    color = BackroomsInk,
                )

                // Difficulty selector chips (48dp touch targets)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Difficulty.entries.forEach { diff ->
                        val selected = state.difficulty == diff
                        Surface(
                            color = if (selected) {
                                BackroomsYellowBright
                            } else {
                                BackroomsObsidian.copy(alpha = 0.72f)
                            },
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .border(
                                    1.dp,
                                    if (selected) BackroomsYellowBright else VhsBorder,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { onSelectDifficulty(diff) }
                                .testTag("difficulty_${diff.name.lowercase()}"),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${stringResource(diff.labelRes)} (${diff.activeChasers})",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                    color = if (selected) BackroomsObsidian else BackroomsInk,
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BackroomsYellowBright,
                            contentColor = BackroomsObsidian,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("play_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "SOLO",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    Button(
                        onClick = onOpenMultiplayer,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ExitEmerald,
                            contentColor = BackroomsObsidian,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("multiplayer_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Groups,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "MULTIPLAYER",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    state.bestTimeSeconds?.let { best ->
                        Surface(
                            color = ExitEmerald.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.border(1.dp, ExitEmerald.copy(alpha = 0.7f), RoundedCornerShape(6.dp)),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.label_best_time),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ExitEmerald,
                                )
                                Text(
                                    text = formatGameTime(best),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                    color = BackroomsInk,
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.hint_controls),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BackroomsInkMuted,
                )
            }

            // Right card displaying all 5 active hunter portraits!
            Surface(
                color = BackroomsObsidian.copy(alpha = 0.80f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .border(1.5.dp, DangerCrimson.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(10.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.width(196.dp),
                ) {
                    Text(
                        text = "CHASERS (${state.difficulty.activeChasers}/5)",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = DangerCrimson,
                    )
                    // Top row: first 3 chasers
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChaserRoster.ALL.take(3).forEachIndexed { idx, profile ->
                            RosterThumb(
                                profile = profile,
                                customUri = state.customJeofUri,
                                active = idx < state.difficulty.activeChasers,
                            )
                        }
                    }
                    // Bottom row: remaining 2 chasers
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChaserRoster.ALL.drop(3).forEachIndexed { idx, profile ->
                            RosterThumb(
                                profile = profile,
                                customUri = state.customJeofUri,
                                active = (idx + 3) < state.difficulty.activeChasers,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onSwapPhoto,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("swap_photo_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PhotoLibrary,
                            contentDescription = stringResource(R.string.cd_swap_photo),
                            tint = BackroomsYellowBright,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "SWAP JEOF",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsYellowBright,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RosterThumb(
    profile: ChaserProfile,
    customUri: android.net.Uri?,
    active: Boolean,
) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(
                1.dp,
                if (active) DangerCrimson.copy(alpha = 0.85f) else VhsBorder.copy(alpha = 0.4f),
                RoundedCornerShape(4.dp),
            ),
    ) {
        EntityPortrait(
            profile = profile,
            customUri = customUri,
            modifier = Modifier.fillMaxSize(),
        )
        if (!active) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BackroomsObsidian.copy(alpha = 0.68f)),
            )
        }
    }
}

@Composable
fun PauseOverlay(
    state: GameHudState,
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onToggleMute: () -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onGraphicsQualityChange: (GraphicsQuality) -> Unit,
    onMenu: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackroomsObsidian.copy(alpha = 0.78f))
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = BackroomsSurface,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .widthIn(min = 320.dp, max = 420.dp)
                .border(1.5.dp, BackroomsYellowBright.copy(alpha = 0.65f), RoundedCornerShape(8.dp)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.label_paused),
                    style = MaterialTheme.typography.headlineMedium,
                    color = BackroomsYellowBright,
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.label_sensitivity),
                            style = MaterialTheme.typography.labelSmall,
                            color = BackroomsInkMuted,
                        )
                        Text(
                            text = "${(state.lookSensitivity * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = BackroomsInk,
                        )
                    }
                    Slider(
                        value = state.lookSensitivity,
                        onValueChange = onSensitivityChange,
                        valueRange = 0.4f..2.2f,
                        colors = SliderDefaults.colors(
                            thumbColor = BackroomsYellowBright,
                            activeTrackColor = BackroomsYellowBright,
                            inactiveTrackColor = VhsBorder,
                        ),
                    )
                }

                // Graphics resolution preset (FAST is ideal for low-end devices)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "GFX",
                        style = MaterialTheme.typography.labelSmall,
                        color = BackroomsInkMuted,
                    )
                    GraphicsQuality.entries.forEach { preset ->
                        val selected = state.graphicsQuality == preset
                        Surface(
                            color = if (selected) BackroomsYellowBright else BackroomsObsidian.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .border(
                                    1.dp,
                                    if (selected) BackroomsYellowBright else VhsBorder,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { onGraphicsQualityChange(preset) }
                                .testTag("graphics_${preset.name.lowercase()}"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                                    color = if (selected) BackroomsObsidian else BackroomsInk,
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onResume,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BackroomsYellowBright,
                        contentColor = BackroomsObsidian,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("resume_button"),
                ) {
                    Text(stringResource(R.string.action_resume), style = MaterialTheme.typography.labelLarge)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onRestart,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pause_restart_button"),
                    ) {
                        Text("NEW MAZE", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = onToggleMute,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pause_mute_button"),
                    ) {
                        Text(
                            text = if (state.soundMuted) "UNMUTE" else "MUTE",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                OutlinedButton(
                    onClick = onMenu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pause_menu_button"),
                ) {
                    Text(stringResource(R.string.action_menu), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
fun JumpscareOverlay(
    caughtBy: ChaserProfile,
    customUri: android.net.Uri?,
) {
    var shakeX by remember { mutableFloatStateOf(0f) }
    var shakeY by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1.1f) }

    LaunchedEffect(Unit) {
        val rnd = Random(System.currentTimeMillis())
        repeat(28) { step ->
            shakeX = (rnd.nextFloat() * 2f - 1f) * 36f
            shakeY = (rnd.nextFloat() * 2f - 1f) * 30f
            zoom = 1.05f + (step / 28f) * 0.44f
            delay(30)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        EntityPortrait(
            profile = caughtBy,
            customUri = customUri,
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(shakeX.roundToInt(), shakeY.roundToInt()) }
                .scale(zoom),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DangerCrimson.copy(alpha = 0.28f)),
        )
    }
}

@Composable
fun EndGameOverlay(
    state: GameHudState,
    escaped: Boolean,
    onPlayAgain: () -> Unit,
    onMenu: () -> Unit,
) {
    val accent = if (escaped) ExitEmerald else DangerCrimson

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.26f),
                        BackroomsObsidian.copy(alpha = 0.92f),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = BackroomsSurface.copy(alpha = 0.94f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .widthIn(min = 380.dp, max = 560.dp)
                .border(2.dp, accent, RoundedCornerShape(8.dp)),
        ) {
            Row(
                modifier = Modifier.padding(24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                if (!escaped) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.5.dp, DangerCrimson, RoundedCornerShape(6.dp)),
                    ) {
                        EntityPortrait(
                            profile = state.caughtByProfile,
                            customUri = state.customJeofUri,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (escaped) {
                            "${state.activeChaserCount} CHASERS EVADED  •  EXIT REACHED"
                        } else {
                            stringResource(R.string.label_caught_subtitle)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                    )
                    Text(
                        text = if (escaped) {
                            stringResource(R.string.label_escaped_title)
                        } else {
                            "CAUGHT BY ${state.caughtByProfile.name}"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = BackroomsInk,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatBlock(
                            label = stringResource(R.string.label_time),
                            value = formatGameTime(state.elapsedSeconds),
                            valueColor = BackroomsInk,
                        )
                        StatBlock(
                            label = stringResource(R.string.label_keys),
                            value = "${state.fusesCollected}/${state.totalFuses}",
                            valueColor = if (escaped) ExitEmerald else FuseGold,
                        )
                        if (state.isNewBest && escaped) {
                            Surface(
                                color = ExitEmerald.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.border(1.dp, ExitEmerald, RoundedCornerShape(4.dp)),
                            ) {
                                Text(
                                    text = stringResource(R.string.label_new_best),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = ExitEmerald,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onPlayAgain,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent,
                                contentColor = BackroomsObsidian,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("end_retry_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "NEW MAZE",
                                style = MaterialTheme.typography.labelLarge,
                                textAlign = TextAlign.Center,
                            )
                        }
                        OutlinedButton(
                            onClick = onMenu,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("end_menu_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.action_menu),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatBlock(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = BackroomsInkMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = valueColor,
        )
    }
}
