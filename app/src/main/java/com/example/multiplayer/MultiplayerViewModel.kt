package com.example.multiplayer

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.game.Difficulty
import com.example.game.GameEngine
import com.example.game.GamePhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MultiplayerViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("escape_from_jeof_mp", Context.MODE_PRIVATE)
    private val client = RenderMultiplayerClient()

    private val _uiState = MutableStateFlow(
        MultiplayerUiState(
            serverUrl = prefs.getString(KEY_SERVER_URL, MultiplayerUiState.DEFAULT_RENDER_SERVER_URL)
                ?.takeIf { it.isNotBlank() }
                ?: MultiplayerUiState.DEFAULT_RENDER_SERVER_URL,
            nickname = prefs.getString(KEY_NICKNAME, "Runner") ?: "Runner",
            selectedCharacterId = prefs.getInt(KEY_CHAR_ID, 0).coerceIn(0, PlayerCharacterRoster.ALL.lastIndex),
        ),
    )
    val uiState: StateFlow<MultiplayerUiState> = _uiState.asStateFlow()

    private var boundEngine: GameEngine? = null
    private var voiceManager: ProximityVoiceManager? = null
    private var syncLoopJob: Job? = null

    private var lastStartedSeed: Long = -1L
    private var lastSentFusesMask: Int = 0
    private var lastSentExitUnlocked: Boolean = false
    private var localCaughtReported = false
    private var localEscapedReported = false

    init {
        viewModelScope.launch {
            client.events.collect { event -> handleServerEvent(event) }
        }
    }

    fun attachEngine(engine: GameEngine) {
        if (boundEngine === engine && voiceManager != null) return
        boundEngine = engine
        voiceManager?.release()
        voiceManager = ProximityVoiceManager(
            context = getApplication(),
            maze = engine.maze,
            onSendPacket = { seq, b64, x, z ->
                if (_uiState.value.roomCode.isNotEmpty() && client.isConnected()) {
                    client.sendVoiceChunk(seq, b64, x, z)
                }
            },
            onLocalSpeakingChanged = { speaking ->
                _uiState.update { it.copy(localSpeaking = speaking) }
            },
            onNearbySpeakersChanged = { speakers ->
                _uiState.update { it.copy(nearbySpeakers = speakers) }
            },
        )
    }

    fun openMultiplayer() {
        _uiState.update {
            it.copy(
                screen = MultiplayerScreen.HUB,
                errorMessage = null,
                infoMessage = null,
            )
        }
        if (!client.isConnected() && _uiState.value.connectionState != ConnectionState.CONNECTING) {
            connectToServer()
        }
    }

    fun closeMultiplayer() {
        stopSyncLoop()
        voiceManager?.stopMic()
        if (_uiState.value.roomCode.isNotEmpty()) {
            client.sendLeaveRoom()
        }
        client.disconnect()
        boundEngine?.clearMultiplayerMode()
        boundEngine?.returnToMenu()
        _uiState.update {
            it.copy(
                screen = MultiplayerScreen.CLOSED,
                connectionState = ConnectionState.DISCONNECTED,
                roomCode = "",
                hostUid = "",
                players = emptyList(),
                nearbySpeakers = emptyList(),
                micEnabled = false,
                localSpeaking = false,
                localAlive = true,
                localEscaped = false,
                spectatingUid = null,
                actionLoading = false,
            )
        }
    }

    fun updateServerUrl(url: String) {
        val cleaned = url.trim()
        _uiState.update { it.copy(serverUrl = cleaned, errorMessage = null) }
        prefs.edit().putString(KEY_SERVER_URL, cleaned).apply()
    }

    fun connectToServer() {
        val url = _uiState.value.serverUrl.trim()
        if (url.isEmpty()) {
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.ERROR,
                    errorMessage = "Enter your Render server URL.",
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.CONNECTING,
                errorMessage = null,
                infoMessage = "Connecting to Render server (may take ~30s if waking up)...",
            )
        }
        client.connect(url)
    }

    fun updateNickname(name: String) {
        val trimmed = name.take(24)
        _uiState.update { it.copy(nickname = trimmed) }
        prefs.edit().putString(KEY_NICKNAME, trimmed.trim().ifEmpty { "Runner" }).apply()
    }

    fun selectCharacter(charId: Int) {
        val safe = charId.coerceIn(0, PlayerCharacterRoster.ALL.lastIndex)
        _uiState.update { it.copy(selectedCharacterId = safe) }
        prefs.edit().putInt(KEY_CHAR_ID, safe).apply()
        val state = _uiState.value
        if (state.roomCode.isNotEmpty() && client.isConnected()) {
            client.sendUpdateProfile(state.nickname.ifBlank { "Runner" }, safe)
        }
    }

    fun updateJoinCodeInput(code: String) {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }.take(5)
        _uiState.update { it.copy(joinCodeInput = clean, errorMessage = null) }
    }

    fun selectLobbyDifficulty(difficulty: Difficulty) {
        _uiState.update { it.copy(difficulty = difficulty) }
        val state = _uiState.value
        if (state.isHost && state.roomCode.isNotEmpty() && state.roomStatus == RoomStatus.WAITING) {
            client.sendSetDifficulty(difficulty)
        }
    }

    fun createRoom() {
        val state = _uiState.value
        if (!client.isConnected()) {
            connectToServer()
            _uiState.update { it.copy(errorMessage = "Wait for server connection, then tap Create again.") }
            return
        }
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        val sent = client.sendCreateRoom(
            displayName = state.nickname.ifBlank { "Runner" },
            characterId = state.selectedCharacterId,
            difficulty = state.difficulty,
        )
        if (!sent) {
            _uiState.update { it.copy(actionLoading = false, errorMessage = "Not connected to server.") }
        }
    }

    fun joinRoom() {
        val state = _uiState.value
        val code = state.joinCodeInput.trim().uppercase()
        if (code.length != 5) {
            _uiState.update { it.copy(errorMessage = "Enter a 5-character room code.") }
            return
        }
        if (!client.isConnected()) {
            connectToServer()
            _uiState.update { it.copy(errorMessage = "Wait for server connection, then tap Join again.") }
            return
        }
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        val sent = client.sendJoinRoom(
            roomCode = code,
            displayName = state.nickname.ifBlank { "Runner" },
            characterId = state.selectedCharacterId,
        )
        if (!sent) {
            _uiState.update { it.copy(actionLoading = false, errorMessage = "Not connected to server.") }
        }
    }

    fun startMatch() {
        if (!_uiState.value.isHost) return
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        client.sendStartMatch()
    }

    fun returnToLobby() {
        if (!_uiState.value.isHost) return
        client.sendReturnToLobby()
    }

    fun leaveRoom() {
        stopSyncLoop()
        voiceManager?.stopMic()
        client.sendLeaveRoom()
        boundEngine?.clearMultiplayerMode()
        boundEngine?.returnToMenu()
        lastStartedSeed = -1L
        _uiState.update {
            it.copy(
                roomCode = "",
                hostUid = "",
                players = emptyList(),
                nearbySpeakers = emptyList(),
                micEnabled = false,
                localSpeaking = false,
                localAlive = true,
                localEscaped = false,
                spectatingUid = null,
                roomStatus = RoomStatus.WAITING,
                screen = if (it.screen == MultiplayerScreen.CLOSED) MultiplayerScreen.CLOSED else MultiplayerScreen.HUB,
                actionLoading = false,
            )
        }
    }

    private fun handleServerEvent(event: RenderServerEvent) {
        when (event) {
            is RenderServerEvent.Connected -> {
                voiceManager?.configureSession(
                    uid = event.uid,
                    displayNameLookup = { uid ->
                        _uiState.value.players.firstOrNull { it.uid == uid }?.displayName ?: "Teammate"
                    },
                )
                _uiState.update {
                    it.copy(
                        currentUid = event.uid,
                        connectionState = ConnectionState.CONNECTED,
                        errorMessage = null,
                        infoMessage = "Connected to server.",
                    )
                }
            }

            is RenderServerEvent.RoomUpdate -> applyRoomUpdate(event.room)

            is RenderServerEvent.ChasersUpdate -> {
                if (!_uiState.value.isHost && _uiState.value.roomStatus == RoomStatus.PLAYING) {
                    boundEngine?.applyRemoteChasers(event.chasers)
                }
            }

            is RenderServerEvent.VoiceChunk -> {
                voiceManager?.handleIncomingPacket(event.packet)
            }

            RenderServerEvent.LeftRoom -> {
                stopSyncLoop()
                _uiState.update { it.copy(roomCode = "", players = emptyList(), actionLoading = false) }
            }

            is RenderServerEvent.ServerError -> {
                _uiState.update { it.copy(actionLoading = false, errorMessage = event.message) }
            }

            is RenderServerEvent.Disconnected -> {
                stopSyncLoop()
                voiceManager?.stopMic()
                val wasInRoom = _uiState.value.roomCode.isNotEmpty()
                if (wasInRoom) {
                    boundEngine?.clearMultiplayerMode()
                    boundEngine?.returnToMenu()
                }
                _uiState.update {
                    if (it.screen == MultiplayerScreen.CLOSED) {
                        it.copy(connectionState = ConnectionState.DISCONNECTED)
                    } else {
                        it.copy(
                            connectionState = ConnectionState.ERROR,
                            actionLoading = false,
                            roomCode = "",
                            players = emptyList(),
                            nearbySpeakers = emptyList(),
                            micEnabled = false,
                            localSpeaking = false,
                            screen = MultiplayerScreen.HUB,
                            infoMessage = null,
                            errorMessage = event.reason ?: "Disconnected from Render server.",
                        )
                    }
                }
            }
        }
    }

    private fun applyRoomUpdate(room: RoomStatePayload) {
        val prevStatus = _uiState.value.roomStatus
        val myUid = _uiState.value.currentUid
        val nextScreen = when (room.status) {
            RoomStatus.WAITING -> MultiplayerScreen.LOBBY
            RoomStatus.PLAYING -> MultiplayerScreen.ACTIVE_MATCH
            RoomStatus.ESCAPED, RoomStatus.ALL_CAUGHT -> MultiplayerScreen.RESULTS
        }

        val remotePlayers = room.players.filter { it.uid != myUid }
        boundEngine?.updateRemotePlayers(remotePlayers)

        val localAlive = _uiState.value.localAlive
        val localEscaped = _uiState.value.localEscaped
        val currentSpec = _uiState.value.spectatingUid
        val nextSpec = if (!localAlive || localEscaped) {
            val stillValid = remotePlayers.any { it.uid == currentSpec && it.alive && !it.escaped }
            if (stillValid) currentSpec else remotePlayers.firstOrNull { it.alive && !it.escaped }?.uid
        } else {
            null
        }
        boundEngine?.setSpectatingTarget(nextSpec)

        val enteredRoom = _uiState.value.roomCode.isEmpty() && room.roomCode.isNotEmpty()
        _uiState.update {
            it.copy(
                actionLoading = false,
                roomCode = room.roomCode,
                hostUid = room.hostUid,
                roomStatus = room.status,
                difficulty = room.difficulty,
                mazeSeed = room.mazeSeed,
                players = room.players,
                spectatingUid = nextSpec,
                screen = if (it.screen == MultiplayerScreen.CLOSED) MultiplayerScreen.CLOSED else nextScreen,
                errorMessage = null,
                infoMessage = null,
            )
        }
        if (enteredRoom || syncLoopJob == null) {
            startSyncLoop()
        }

        val engine = boundEngine ?: return
        val isHost = myUid == room.hostUid
        if (room.status == RoomStatus.PLAYING && (prevStatus != RoomStatus.PLAYING || lastStartedSeed != room.mazeSeed)) {
            lastStartedSeed = room.mazeSeed
            lastSentFusesMask = 0
            lastSentExitUnlocked = false
            localCaughtReported = false
            localEscapedReported = false
            _uiState.update { it.copy(localAlive = true, localEscaped = false, spectatingUid = null) }
            engine.startMultiplayerMatch(seed = room.mazeSeed, diff = room.difficulty, isHost = isHost)
        } else if (room.status == RoomStatus.PLAYING) {
            engine.setMultiplayerRole(isHost = isHost)
            engine.applyRemoteObjectives(room.fusesCollectedMask, room.exitUnlocked)
            if (!isHost && room.chasers.isNotEmpty()) {
                engine.applyRemoteChasers(room.chasers)
            }
        } else if (room.status == RoomStatus.WAITING && prevStatus != RoomStatus.WAITING) {
            lastStartedSeed = -1L
            engine.clearMultiplayerMode()
            engine.returnToMenu()
            _uiState.update { it.copy(localAlive = true, localEscaped = false, spectatingUid = null) }
        }
    }

    private fun startSyncLoop() {
        stopSyncLoop()
        syncLoopJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                delay(100L) // ~10 Hz smooth real-time WebSocket updates
                tick++
                pushTick(tick)
            }
        }
    }

    private fun stopSyncLoop() {
        syncLoopJob?.cancel()
        syncLoopJob = null
    }

    private fun pushTick(tick: Int) {
        val state = _uiState.value
        val engine = boundEngine ?: return
        if (state.roomCode.isEmpty() || !client.isConnected()) return

        val spec = state.spectatingPlayer
        val listenX = spec?.x?.toFloat() ?: engine.playerX
        val listenZ = spec?.z?.toFloat() ?: engine.playerZ
        voiceManager?.updatePositions(
            localX = engine.playerX,
            localZ = engine.playerZ,
            listenX = listenX,
            listenZ = listenZ,
        )

        if (state.roomStatus != RoomStatus.PLAYING) return

        if (engine.phase == GamePhase.CAUGHT && !localCaughtReported) {
            localCaughtReported = true
            _uiState.update { it.copy(localAlive = false) }
            engine.enterSpectatorMode()
        }
        if (engine.phase == GamePhase.ESCAPED && !localEscapedReported) {
            localEscapedReported = true
            _uiState.update { it.copy(localEscaped = true) }
            engine.enterSpectatorMode()
        }

        val aliveNow = !localCaughtReported && _uiState.value.localAlive
        val escapedNow = localEscapedReported || _uiState.value.localEscaped

        client.sendPlayerState(
            displayName = state.nickname.ifBlank { "Runner" },
            characterId = state.selectedCharacterId,
            x = engine.playerX,
            z = engine.playerZ,
            yaw = engine.playerYaw,
            alive = aliveNow,
            escaped = escapedNow,
            speaking = state.localSpeaking,
        )

        val mask = engine.getCollectedFusesMask()
        val exitOpen = engine.exitUnlocked
        if (mask > lastSentFusesMask || (exitOpen && !lastSentExitUnlocked)) {
            lastSentFusesMask = mask
            lastSentExitUnlocked = exitOpen
            client.sendObjectiveUpdate(mask, exitOpen, RoomStatus.PLAYING)
        }

        if (state.isHost && tick % 2 == 0) {
            client.sendHostChasers(engine.getChaserSyncSnapshot())
        }
    }

    fun cycleSpectateTarget() {
        val state = _uiState.value
        val candidates = state.players.filter { it.uid != state.currentUid && it.alive && !it.escaped }
        if (candidates.isEmpty()) return
        val curIdx = candidates.indexOfFirst { it.uid == state.spectatingUid }
        val next = candidates[(curIdx + 1) % candidates.size]
        boundEngine?.setSpectatingTarget(next.uid)
        _uiState.update { it.copy(spectatingUid = next.uid) }
    }

    fun toggleMic(): Boolean {
        val vm = voiceManager ?: return false
        if (_uiState.value.micEnabled) {
            vm.stopMic()
            _uiState.update { it.copy(micEnabled = false, localSpeaking = false) }
            return true
        }
        if (!vm.hasRecordPermission()) {
            return false
        }
        val started = vm.startMic()
        _uiState.update {
            it.copy(
                micEnabled = started,
                micPermissionDenied = false,
                errorMessage = if (started) null else "Microphone unavailable on this device.",
            )
        }
        return true
    }

    fun onMicPermissionResult(granted: Boolean) {
        if (granted) {
            val started = voiceManager?.startMic() == true
            _uiState.update {
                it.copy(
                    micEnabled = started,
                    micPermissionDenied = false,
                    errorMessage = if (started) null else "Microphone unavailable on this device.",
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    micEnabled = false,
                    micPermissionDenied = true,
                    infoMessage = "Mic off — you can still hear nearby teammates.",
                )
            }
        }
    }

    fun toggleSpeakerMute() {
        val next = !_uiState.value.speakerMuted
        voiceManager?.setSpeakerMuted(next)
        _uiState.update { it.copy(speakerMuted = next) }
    }

    fun onAppPause() {
        voiceManager?.stopMic()
    }

    fun onAppResume() {
        if (_uiState.value.micEnabled && voiceManager?.hasRecordPermission() == true) {
            voiceManager?.startMic()
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopSyncLoop()
        voiceManager?.release()
        voiceManager = null
        client.release()
    }

    companion object {
        private const val KEY_SERVER_URL = "mp_server_url"
        private const val KEY_NICKNAME = "mp_nickname"
        private const val KEY_CHAR_ID = "mp_char_id"
    }
}
