package com.example.multiplayer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.game.Difficulty
import com.example.ui.theme.BackroomsInk
import com.example.ui.theme.BackroomsInkMuted
import com.example.ui.theme.BackroomsObsidian
import com.example.ui.theme.BackroomsSurface
import com.example.ui.theme.BackroomsSurfaceElevated
import com.example.ui.theme.BackroomsYellowBright
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.ExitEmerald
import com.example.ui.theme.FuseGold
import com.example.ui.theme.VhsBorder
import kotlinx.coroutines.delay

/**
 * Lightweight shared ticker that animates all 7 player GIF sprite sheets smoothly
 * at ~14 fps with zero runtime GIF decoding overhead.
 */
@Composable
fun rememberSpriteTickerMs(): Long {
    var nowMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            nowMs = System.currentTimeMillis() - start
            delay(68L)
        }
    }
    return nowMs
}

@Composable
fun AnimatedCharacterSprite(
    characterId: Int,
    tickerMs: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val spec = remember(characterId) { PlayerCharacterRoster.byId(characterId) }
    val sheet: ImageBitmap? = remember(spec.spriteSheetRes) {
        runCatching {
            BitmapFactory.decodeResource(context.resources, spec.spriteSheetRes)?.asImageBitmap()
        }.getOrNull()
    }
    val frame = spec.frameIndexAt(tickerMs)
    Canvas(modifier = modifier.background(BackroomsObsidian)) {
        val img = sheet ?: return@Canvas
        val cellW = img.width / spec.cols
        val cellH = img.height / spec.rows
        val col = frame % spec.cols
        val row = frame / spec.cols
        drawImage(
            image = img,
            srcOffset = IntOffset(col * cellW, row * cellH),
            srcSize = IntSize(cellW, cellH),
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
fun MultiplayerHubScreen(
    state: MultiplayerUiState,
    onServerUrlChange: (String) -> Unit,
    onReconnect: () -> Unit,
    onNicknameChange: (String) -> Unit,
    onSelectCharacter: (Int) -> Unit,
    onSelectDifficulty: (Difficulty) -> Unit,
    onJoinCodeChange: (String) -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: () -> Unit,
    onBack: () -> Unit,
) {
    val tickerMs = rememberSpriteTickerMs()
    var showServerEditor by remember { mutableStateOf(false) }

    val statusColor = when (state.connectionState) {
        ConnectionState.CONNECTED -> ExitEmerald
        ConnectionState.CONNECTING -> FuseGold
        ConnectionState.ERROR, ConnectionState.DISCONNECTED -> DangerCrimson
    }
    val statusText = when (state.connectionState) {
        ConnectionState.CONNECTED -> "ONLINE"
        ConnectionState.CONNECTING -> "CONNECTING..."
        ConnectionState.ERROR -> "OFFLINE"
        ConnectionState.DISCONNECTED -> "OFFLINE"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackroomsObsidian.copy(alpha = 0.90f))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("mp_hub_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = BackroomsYellowBright,
                        )
                    }
                    Text(
                        text = "MULTIPLAYER HUB",
                        style = MaterialTheme.typography.headlineSmall,
                        color = BackroomsInk,
                    )
                    Surface(
                        color = statusColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .border(1.dp, statusColor.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                            .clickable { onReconnect() }
                            .testTag("mp_status_pill"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (state.connectionState == ConnectionState.CONNECTING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = statusColor,
                                    strokeWidth = 1.8.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = if (state.isConnected) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                    contentDescription = statusText,
                                    tint = statusColor,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = statusColor,
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { showServerEditor = !showServerEditor },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("mp_server_settings_button"),
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = "Server URL", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("SERVER", style = MaterialTheme.typography.labelSmall)
                    }
                    if (!state.isConnected) {
                        IconButton(
                            onClick = onReconnect,
                            modifier = Modifier.testTag("mp_reconnect_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Reconnect to server",
                                tint = BackroomsYellowBright,
                            )
                        }
                    }
                }
            }

            if (showServerEditor) {
                Surface(
                    color = BackroomsSurfaceElevated,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, VhsBorder, RoundedCornerShape(6.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = state.serverUrl,
                            onValueChange = onServerUrlChange,
                            singleLine = true,
                            label = { Text("RENDER SERVER URL") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BackroomsYellowBright,
                                unfocusedBorderColor = VhsBorder,
                                focusedTextColor = BackroomsInk,
                                unfocusedTextColor = BackroomsInk,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mp_server_url_input"),
                        )
                        Button(
                            onClick = {
                                showServerEditor = false
                                onReconnect()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BackroomsYellowBright,
                                contentColor = BackroomsObsidian,
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("mp_server_connect_button"),
                        ) {
                            Text("CONNECT", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Main Split Landscape Layout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Left: Profile & 7 Animated Character Picker
                Surface(
                    color = BackroomsSurface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .border(1.dp, VhsBorder, RoundedCornerShape(8.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AnimatedCharacterSprite(
                                characterId = state.selectedCharacterId,
                                tickerMs = tickerMs,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(
                                        2.dp,
                                        Color(PlayerCharacterRoster.byId(state.selectedCharacterId).accentHex),
                                        RoundedCornerShape(6.dp),
                                    ),
                            )
                            OutlinedTextField(
                                value = state.nickname,
                                onValueChange = onNicknameChange,
                                singleLine = true,
                                label = { Text("PLAYER NAME") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BackroomsYellowBright,
                                    unfocusedBorderColor = VhsBorder,
                                    focusedTextColor = BackroomsInk,
                                    unfocusedTextColor = BackroomsInk,
                                    focusedLabelColor = BackroomsYellowBright,
                                    unfocusedLabelColor = BackroomsInkMuted,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("mp_nickname_input"),
                            )
                        }

                        Text(
                            text = "PICK CHARACTER (ANIMATED IN-GAME)",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsYellowBright,
                        )

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(PlayerCharacterRoster.ALL, key = { it.id }) { spec ->
                                val selected = state.selectedCharacterId == spec.id
                                val accent = Color(spec.accentHex)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selected) accent.copy(alpha = 0.22f) else BackroomsObsidian)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) accent else VhsBorder,
                                            shape = RoundedCornerShape(6.dp),
                                        )
                                        .clickable { onSelectCharacter(spec.id) }
                                        .padding(5.dp)
                                        .testTag("mp_char_${spec.id}"),
                                ) {
                                    AnimatedCharacterSprite(
                                        characterId = spec.id,
                                        tickerMs = tickerMs,
                                        modifier = Modifier
                                            .size(60.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = spec.name,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = if (selected) accent else BackroomsInkMuted,
                                    )
                                }
                            }
                        }

                        val banner = state.errorMessage ?: state.infoMessage
                        if (banner != null) {
                            Text(
                                text = banner,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.errorMessage != null) DangerCrimson else ExitEmerald,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Right: Create / Join Room Panel
                Surface(
                    color = BackroomsSurface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .border(1.dp, BackroomsYellowBright.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "HOST NEW ROOM (UP TO 4P)",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsYellowBright,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Difficulty.entries.forEach { diff ->
                                val active = state.difficulty == diff
                                Surface(
                                    color = if (active) BackroomsYellowBright else BackroomsObsidian,
                                    shape = RoundedCornerShape(5.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .border(1.dp, if (active) BackroomsYellowBright else VhsBorder, RoundedCornerShape(5.dp))
                                        .clickable { onSelectDifficulty(diff) },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = diff.name.take(4),
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = if (active) BackroomsObsidian else BackroomsInk,
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = onCreateRoom,
                            enabled = !state.actionLoading && state.isConnected,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BackroomsYellowBright,
                                contentColor = BackroomsObsidian,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("mp_create_room_button"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("CREATE ROOM", style = MaterialTheme.typography.labelLarge)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(VhsBorder),
                        )

                        Text(
                            text = "JOIN BY CODE",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = BackroomsInkMuted,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = state.joinCodeInput,
                                onValueChange = onJoinCodeChange,
                                singleLine = true,
                                placeholder = { Text("ABC12") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ExitEmerald,
                                    unfocusedBorderColor = VhsBorder,
                                    focusedTextColor = BackroomsInk,
                                    unfocusedTextColor = BackroomsInk,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("mp_join_code_input"),
                            )
                            Button(
                                onClick = onJoinRoom,
                                enabled = !state.actionLoading && state.isConnected && state.joinCodeInput.length == 5,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ExitEmerald,
                                    contentColor = BackroomsObsidian,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .height(50.dp)
                                    .testTag("mp_join_room_button"),
                            ) {
                                Text("JOIN", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MultiplayerLobbyScreen(
    state: MultiplayerUiState,
    onSelectCharacter: (Int) -> Unit,
    onStartMatch: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onLeave: () -> Unit,
) {
    val context = LocalContext.current
    val tickerMs = rememberSpriteTickerMs()
    var copied by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackroomsObsidian.copy(alpha = 0.90f))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top bar: Room Code + Voice controls + Leave
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = BackroomsSurfaceElevated,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .border(1.5.dp, BackroomsYellowBright, RoundedCornerShape(6.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Room Code", state.roomCode))
                                copied = true
                            }
                            .testTag("mp_room_code_copy"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "ROOM ${state.roomCode}",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    letterSpacing = 2.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = BackroomsYellowBright,
                            )
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copy room code",
                                tint = if (copied) ExitEmerald else BackroomsInkMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = "${state.players.size.coerceAtLeast(1)}/4  •  ${state.difficulty.name}",
                        style = MaterialTheme.typography.labelLarge,
                        color = BackroomsInkMuted,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    VoiceChip(
                        active = state.micEnabled,
                        speaking = state.localSpeaking,
                        label = if (state.micEnabled) "MIC ON" else "MIC OFF",
                        icon = if (state.micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                        onClick = onToggleMic,
                        tag = "mp_lobby_mic_button",
                    )
                    VoiceChip(
                        active = !state.speakerMuted,
                        speaking = state.nearbySpeakers.isNotEmpty(),
                        label = if (state.speakerMuted) "DEAF" else "AUDIO",
                        icon = if (state.speakerMuted) Icons.Filled.HearingDisabled else Icons.Filled.Hearing,
                        onClick = onToggleSpeaker,
                        tag = "mp_lobby_audio_button",
                    )
                    OutlinedButton(
                        onClick = onLeave,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("mp_leave_room_button"),
                    ) {
                        Text("LEAVE", style = MaterialTheme.typography.labelSmall, color = DangerCrimson)
                    }
                }
            }

            // 4-Slot Squad Grid
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(4) { slot ->
                    val player = state.players.getOrNull(slot)
                    Surface(
                        color = if (player != null) BackroomsSurface else BackroomsObsidian.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                width = if (player?.speaking == true || (player?.uid == state.currentUid && state.localSpeaking)) 2.dp else 1.dp,
                                color = when {
                                    player?.speaking == true -> ExitEmerald
                                    player?.uid == state.currentUid && state.localSpeaking -> ExitEmerald
                                    player != null -> Color(PlayerCharacterRoster.byId(player.characterId).accentHex).copy(alpha = 0.7f)
                                    else -> VhsBorder.copy(alpha = 0.4f)
                                },
                                shape = RoundedCornerShape(8.dp),
                            ),
                    ) {
                        if (player != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                AnimatedCharacterSprite(
                                    characterId = player.characterId,
                                    tickerMs = tickerMs,
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(6.dp)),
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = player.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = BackroomsInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        if (player.uid == state.hostUid) append("HOST • ")
                                        append(PlayerCharacterRoster.byId(player.characterId).name)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (player.uid == state.hostUid) BackroomsYellowBright else BackroomsInkMuted,
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "OPEN SLOT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VhsBorder,
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Strip: Quick Character Swap + Host Start Match
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(PlayerCharacterRoster.ALL, key = { it.id }) { spec ->
                        val selected = spec.id == state.selectedCharacterId
                        AnimatedCharacterSprite(
                            characterId = spec.id,
                            tickerMs = tickerMs,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) Color(spec.accentHex) else VhsBorder,
                                    RoundedCornerShape(5.dp),
                                )
                                .clickable { onSelectCharacter(spec.id) },
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                if (state.isHost) {
                    Button(
                        onClick = onStartMatch,
                        enabled = !state.actionLoading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ExitEmerald,
                            contentColor = BackroomsObsidian,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("mp_start_match_button"),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("START MATCH", style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    Surface(
                        color = BackroomsSurfaceElevated,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.border(1.dp, VhsBorder, RoundedCornerShape(6.dp)),
                    ) {
                        Text(
                            text = "WAITING FOR HOST...",
                            style = MaterialTheme.typography.labelLarge,
                            color = BackroomsYellowBright,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceChip(
    active: Boolean,
    speaking: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    tag: String,
) {
    val accent = when {
        speaking -> ExitEmerald
        active -> BackroomsYellowBright
        else -> BackroomsInkMuted
    }
    Surface(
        color = if (speaking) ExitEmerald.copy(alpha = 0.22f) else BackroomsObsidian.copy(alpha = 0.78f),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .height(48.dp)
            .border(1.5.dp, accent, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = accent)
        }
    }
}

@Composable
fun MultiplayerInGameVoiceBar(
    state: MultiplayerUiState,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VoiceChip(
                active = state.micEnabled,
                speaking = state.localSpeaking,
                label = if (state.micEnabled) "MIC" else "MUTED",
                icon = if (state.micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                onClick = onToggleMic,
                tag = "hud_mic_button",
            )
            Surface(
                color = BackroomsObsidian.copy(alpha = 0.76f),
                shape = CircleShape,
                modifier = Modifier.border(
                    1.dp,
                    if (state.speakerMuted) DangerCrimson else VhsBorder,
                    CircleShape,
                ),
            ) {
                IconButton(
                    onClick = onToggleSpeaker,
                    modifier = Modifier.testTag("hud_speaker_button"),
                ) {
                    Icon(
                        imageVector = if (state.speakerMuted) Icons.Filled.HearingDisabled else Icons.Filled.Hearing,
                        contentDescription = "Toggle voice audio",
                        tint = if (state.speakerMuted) DangerCrimson else BackroomsYellowBright,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        state.nearbySpeakers.take(2).forEach { sp ->
            Surface(
                color = ExitEmerald.copy(alpha = (0.14f + sp.gain * 0.22f).coerceIn(0.14f, 0.36f)),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.border(1.dp, ExitEmerald.copy(alpha = 0.7f), RoundedCornerShape(4.dp)),
            ) {
                Text(
                    text = "${sp.displayName}  •  ${"%.0f".format(sp.distanceMeters)}M${if (sp.occluded) " (WALL)" else ""}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = ExitEmerald,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
fun SpectatorOverlay(
    state: MultiplayerUiState,
    onCycleNext: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onLeave: () -> Unit,
) {
    val target = state.spectatingPlayer
    val tickerMs = rememberSpriteTickerMs()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(16.dp),
    ) {
        MultiplayerInGameVoiceBar(
            state = state,
            onToggleMic = onToggleMic,
            onToggleSpeaker = onToggleSpeaker,
            modifier = Modifier.align(Alignment.TopStart),
        )

        Surface(
            color = BackroomsObsidian.copy(alpha = 0.85f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .border(1.5.dp, if (state.localEscaped) ExitEmerald else FuseGold, RoundedCornerShape(8.dp)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Visibility,
                    contentDescription = null,
                    tint = if (state.localEscaped) ExitEmerald else FuseGold,
                    modifier = Modifier.size(22.dp),
                )
                if (target != null) {
                    AnimatedCharacterSprite(
                        characterId = target.characterId,
                        tickerMs = tickerMs,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(4.dp)),
                    )
                }
                Column {
                    Text(
                        text = if (state.localEscaped) "ESCAPED • SPECTATING" else "CAUGHT • SPECTATING",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (state.localEscaped) ExitEmerald else DangerCrimson,
                    )
                    Text(
                        text = target?.displayName ?: "WAITING FOR SQUAD...",
                        style = MaterialTheme.typography.titleMedium,
                        color = BackroomsInk,
                    )
                }
                if (state.aliveTeammateCount > 1) {
                    Button(
                        onClick = onCycleNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BackroomsYellowBright,
                            contentColor = BackroomsObsidian,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("spectate_next_button"),
                    ) {
                        Text("NEXT", style = MaterialTheme.typography.labelLarge)
                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null)
                    }
                }
                OutlinedButton(
                    onClick = onLeave,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("spectate_leave_button"),
                ) {
                    Text("LEAVE", style = MaterialTheme.typography.labelSmall, color = DangerCrimson)
                }
            }
        }
    }
}

@Composable
fun MultiplayerResultsOverlay(
    state: MultiplayerUiState,
    onReturnToLobby: () -> Unit,
    onLeave: () -> Unit,
) {
    val escaped = state.roomStatus == RoomStatus.ESCAPED
    val accent = if (escaped) ExitEmerald else DangerCrimson
    val tickerMs = rememberSpriteTickerMs()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackroomsObsidian.copy(alpha = 0.88f))
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = BackroomsSurface,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .widthIn(min = 380.dp, max = 560.dp)
                .border(2.dp, accent, RoundedCornerShape(10.dp)),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (escaped) "SQUAD ESCAPED!" else "SQUAD WIPED OUT",
                    style = MaterialTheme.typography.headlineMedium,
                    color = accent,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    state.players.forEach { p ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(BackroomsObsidian)
                                .border(
                                    1.dp,
                                    if (p.escaped) ExitEmerald else DangerCrimson,
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AnimatedCharacterSprite(
                                characterId = p.characterId,
                                tickerMs = tickerMs,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(p.displayName, style = MaterialTheme.typography.labelSmall, color = BackroomsInk, maxLines = 1)
                            Text(
                                text = if (p.escaped) "ESCAPED" else "CAUGHT",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                color = if (p.escaped) ExitEmerald else DangerCrimson,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isHost) {
                        Button(
                            onClick = onReturnToLobby,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent,
                                contentColor = BackroomsObsidian,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mp_results_lobby_button"),
                        ) {
                            Text("BACK TO LOBBY", style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        Surface(
                            color = BackroomsSurfaceElevated,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .border(1.dp, VhsBorder, RoundedCornerShape(6.dp)),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("WAITING FOR HOST...", style = MaterialTheme.typography.labelSmall, color = BackroomsYellowBright)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onLeave,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("mp_results_leave_button"),
                    ) {
                        Text("LEAVE", style = MaterialTheme.typography.labelLarge, color = DangerCrimson)
                    }
                }
            }
        }
    }
}
