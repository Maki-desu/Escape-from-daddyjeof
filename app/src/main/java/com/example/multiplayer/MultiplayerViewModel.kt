package com.example.multiplayer

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.game.Difficulty
import com.example.game.GameEngine
import com.example.game.GamePhase
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

class MultiplayerViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("escape_from_jeof_mp", Context.MODE_PRIVATE)
    private val repo = MultiplayerRepository(application)

    private val _uiState = MutableStateFlow(
        MultiplayerUiState(
            nickname = prefs.getString(KEY_NICKNAME, "Runner") ?: "Runner",
            selectedCharacterId = prefs.getInt(KEY_CHAR_ID, 0).coerceIn(0, PlayerCharacterRoster.ALL.lastIndex),
        ),
    )
    val uiState: StateFlow<MultiplayerUiState> = _uiState.asStateFlow()

    private var boundEngine: GameEngine? = null
    private var voiceManager: ProximityVoiceManager? = null

    private var roomJob: Job? = null
    private var playersJob: Job? = null
    private var voiceJob: Job? = null
    private var syncLoopJob: Job? = null

    private var lastStartedSeed: Long = -1L
    private var lastSentFusesMask: Int = 0
    private var lastSentExitUnlocked: Boolean = false
    private var lastSentStatus: RoomStatus = RoomStatus.WAITING
    private var localCaughtReported = false
    private var localEscapedReported = false

    fun attachEngine(engine: GameEngine) {
        if (boundEngine === engine && voiceManager != null) return
        boundEngine = engine
        voiceManager?.release()
        voiceManager = ProximityVoiceManager(
            context = getApplication(),
            maze = engine.maze,
            onSendPacket = { seq, b64, x, z ->
                val code = _uiState.value.roomCode
                if (code.isNotEmpty() && _uiState.value.screen != MultiplayerScreen.CLOSED) {
                    viewModelScope.launch {
                        repo.sendVoicePacket(code, seq, b64, x, z)
                    }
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

    fun openMultiplayer(activityContext: Context) {
        if (com.google.firebase.FirebaseApp.getApps(activityContext).isEmpty()) {
            _uiState.update {
                it.copy(
                    screen = MultiplayerScreen.AUTH,
                    authLoading = false,
                    errorMessage = "Online multiplayer isn't configured in this APK build (missing Firebase config). You can still play Solo offline.",
                )
            }
            return
        }
        val current = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (current != null) {
            onUserReady(current.uid, current.displayName.orEmpty())
            return
        }
        _uiState.update { it.copy(screen = MultiplayerScreen.AUTH, authLoading = true, errorMessage = null) }
        viewModelScope.launch {
            val auto = attemptAutoSignIn(activityContext)
            if (auto != null) {
                onUserReady(auto.uid, auto.displayName.orEmpty())
            } else {
                _uiState.update { it.copy(authLoading = false) }
            }
        }
    }

    fun closeMultiplayer() {
        viewModelScope.launch {
            leaveRoomInternal(returnScreen = MultiplayerScreen.CLOSED)
        }
    }

    fun signIn(activityContext: Context) {
        if (_uiState.value.authLoading) return
        _uiState.update { it.copy(authLoading = true, errorMessage = null) }
        viewModelScope.launch {
            val res = signInWithGoogle(activityContext)
            res.onSuccess { user ->
                onUserReady(user.uid, user.displayName.orEmpty())
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        authLoading = false,
                        errorMessage = err.message ?: "Google Sign-In failed.",
                    )
                }
            }
        }
    }

    fun signOut(activityContext: Context) {
        viewModelScope.launch {
            signOutGoogle(activityContext) {
                leaveRoomInternal(returnScreen = MultiplayerScreen.AUTH)
            }
            _uiState.update {
                it.copy(
                    currentUid = null,
                    googleDisplayName = "",
                    screen = MultiplayerScreen.AUTH,
                    authLoading = false,
                    roomCode = "",
                    players = emptyList(),
                    nearbySpeakers = emptyList(),
                    errorMessage = null,
                )
            }
        }
    }

    private fun onUserReady(uid: String, displayName: String) {
        val savedNick = prefs.getString(KEY_NICKNAME, "") ?: ""
        val resolvedNick = when {
            savedNick.isNotBlank() -> savedNick
            displayName.isNotBlank() -> displayName.substringBefore(" ").take(24)
            else -> "Runner"
        }
        _uiState.update {
            it.copy(
                currentUid = uid,
                googleDisplayName = displayName,
                nickname = resolvedNick,
                screen = MultiplayerScreen.HUB,
                authLoading = false,
                errorMessage = null,
            )
        }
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
        if (state.roomCode.isNotEmpty()) {
            viewModelScope.launch {
                val eng = boundEngine
                repo.upsertLocalPlayer(
                    roomCode = state.roomCode,
                    displayName = state.nickname,
                    characterId = safe,
                    x = eng?.playerX ?: 0f,
                    z = eng?.playerZ ?: 0f,
                    yaw = eng?.playerYaw ?: 0f,
                    alive = state.localAlive,
                    escaped = state.localEscaped,
                    speaking = state.localSpeaking,
                )
            }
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
            viewModelScope.launch {
                repo.updateDifficulty(state.roomCode, difficulty)
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    fun createRoom() {
        val state = _uiState.value
        if (state.actionLoading) return
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        viewModelScope.launch {
            val res = repo.createRoom(
                displayName = state.nickname,
                characterId = state.selectedCharacterId,
                difficulty = state.difficulty,
            )
            res.onSuccess { (code, seed) ->
                enterRoom(code, seed, state.currentUid.orEmpty(), state.difficulty)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(actionLoading = false, errorMessage = err.message ?: "Could not create room.")
                }
            }
        }
    }

    fun joinRoom() {
        val state = _uiState.value
        if (state.actionLoading) return
        val code = state.joinCodeInput.trim().uppercase()
        if (code.length != 5) {
            _uiState.update { it.copy(errorMessage = "Enter a 5-character room code.") }
            return
        }
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        viewModelScope.launch {
            val res = repo.joinRoom(
                rawCode = code,
                displayName = state.nickname,
                characterId = state.selectedCharacterId,
            )
            res.onSuccess { room ->
                val diff = Difficulty.entries.firstOrNull { it.name == room.difficulty } ?: Difficulty.NORMAL
                enterRoom(code, room.mazeSeed, room.hostUid, diff)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(actionLoading = false, errorMessage = err.message ?: "Could not join room.")
                }
            }
        }
    }

    private fun enterRoom(code: String, seed: Long, hostUid: String, diff: Difficulty) {
        detachRoomListeners()
        lastStartedSeed = -1L
        lastSentFusesMask = 0
        lastSentExitUnlocked = false
        lastSentStatus = RoomStatus.WAITING
        localCaughtReported = false
        localEscapedReported = false

        _uiState.update {
            it.copy(
                actionLoading = false,
                roomCode = code,
                hostUid = hostUid,
                mazeSeed = seed,
                difficulty = diff,
                roomStatus = RoomStatus.WAITING,
                screen = MultiplayerScreen.LOBBY,
                localAlive = true,
                localEscaped = false,
                spectatingUid = null,
                errorMessage = null,
                infoMessage = null,
            )
        }

        voiceManager?.configureSession(
            uid = _uiState.value.currentUid,
            displayNameLookup = { uid ->
                _uiState.value.players.firstOrNull { it.uid == uid }?.displayName ?: "Teammate"
            },
        )

        roomJob = viewModelScope.launch {
            repo.observeRoom(code).collect { room ->
                if (room == null) {
                    if (_uiState.value.roomCode == code) {
                        detachRoomListeners()
                        boundEngine?.clearMultiplayerMode()
                        boundEngine?.returnToMenu()
                        _uiState.update {
                            it.copy(
                                roomCode = "",
                                players = emptyList(),
                                screen = MultiplayerScreen.HUB,
                                infoMessage = "Room closed.",
                            )
                        }
                    }
                    return@collect
                }
                handleRoomSnapshot(room)
            }
        }

        playersJob = viewModelScope.launch {
            repo.observePlayers(code).collect { players ->
                handlePlayersSnapshot(players)
            }
        }

        voiceJob = viewModelScope.launch {
            repo.observeVoice(code).collect { packets ->
                packets.forEach { voiceManager?.handleIncomingPacket(it) }
            }
        }

        syncLoopJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                delay(125L) // ~8 Hz lightweight presence sync
                tick++
                pushTick(tick)
            }
        }
    }

    private fun handleRoomSnapshot(room: RoomDoc) {
        val status = RoomStatus.fromRaw(room.status)
        val diff = Difficulty.entries.firstOrNull { it.name == room.difficulty } ?: Difficulty.NORMAL
        val prevStatus = _uiState.value.roomStatus

        val nextScreen = when (status) {
            RoomStatus.WAITING -> MultiplayerScreen.LOBBY
            RoomStatus.PLAYING -> MultiplayerScreen.ACTIVE_MATCH
            RoomStatus.ESCAPED, RoomStatus.ALL_CAUGHT -> MultiplayerScreen.RESULTS
        }

        _uiState.update {
            it.copy(
                hostUid = room.hostUid,
                roomStatus = status,
                difficulty = diff,
                mazeSeed = room.mazeSeed,
                memberUids = room.memberUids,
                screen = nextScreen,
            )
        }

        val engine = boundEngine ?: return
        val isHost = _uiState.value.currentUid == room.hostUid

        if (status == RoomStatus.PLAYING && (prevStatus != RoomStatus.PLAYING || lastStartedSeed != room.mazeSeed)) {
            lastStartedSeed = room.mazeSeed
            lastSentFusesMask = 0
            lastSentExitUnlocked = false
            lastSentStatus = RoomStatus.PLAYING
            localCaughtReported = false
            localEscapedReported = false
            _uiState.update { it.copy(localAlive = true, localEscaped = false, spectatingUid = null) }
            engine.startMultiplayerMatch(seed = room.mazeSeed, diff = diff, isHost = isHost)
        } else if (status == RoomStatus.PLAYING) {
            engine.setMultiplayerRole(isHost = isHost)
            engine.applyRemoteObjectives(room.fusesCollectedMask, room.exitUnlocked)
            if (!isHost && room.chasers.isNotEmpty()) {
                val parsed = room.chasers.mapNotNull { raw ->
                    val type = (raw["type"] as? Number)?.toInt() ?: return@mapNotNull null
                    val x = (raw["x"] as? Number)?.toFloat() ?: return@mapNotNull null
                    val z = (raw["z"] as? Number)?.toFloat() ?: return@mapNotNull null
                    val chasing = (raw["chasing"] as? Boolean) ?: false
                    ChaserSyncDoc(type = type, x = x.toDouble(), z = z.toDouble(), chasing = chasing)
                }
                engine.applyRemoteChasers(parsed)
            }
        } else if (status == RoomStatus.WAITING && prevStatus != RoomStatus.WAITING) {
            lastStartedSeed = -1L
            engine.clearMultiplayerMode()
            engine.returnToMenu()
            _uiState.update { it.copy(localAlive = true, localEscaped = false, spectatingUid = null) }
        }
    }

    private fun handlePlayersSnapshot(players: List<PlayerPresenceDoc>) {
        val myUid = _uiState.value.currentUid
        val remoteList = players.filter { it.uid != myUid }
        boundEngine?.updateRemotePlayers(remoteList)

        val currentSpec = _uiState.value.spectatingUid
        val localAlive = _uiState.value.localAlive
        val localEscaped = _uiState.value.localEscaped
        val nextSpec = if (!localAlive || localEscaped) {
            val stillValid = remoteList.any { it.uid == currentSpec && it.alive && !it.escaped }
            if (stillValid) currentSpec else remoteList.firstOrNull { it.alive && !it.escaped }?.uid
        } else {
            null
        }
        boundEngine?.setSpectatingTarget(nextSpec)

        _uiState.update {
            it.copy(
                players = players,
                spectatingUid = nextSpec,
            )
        }

        // Check shared terminal conditions during match (host commits cleanly, members can also report)
        val cur = _uiState.value
        if (cur.roomStatus == RoomStatus.PLAYING && players.isNotEmpty() && cur.isHost) {
            val anyAliveRunning = players.any { it.alive && !it.escaped }
            val anyEscaped = players.any { it.escaped }
            if (!anyAliveRunning) {
                val finalStatus = if (anyEscaped) RoomStatus.ESCAPED else RoomStatus.ALL_CAUGHT
                if (finalStatus != lastSentStatus) {
                    lastSentStatus = finalStatus
                    viewModelScope.launch {
                        val eng = boundEngine
                        repo.updateObjective(
                            roomCode = cur.roomCode,
                            fusesMask = eng?.getCollectedFusesMask() ?: lastSentFusesMask,
                            exitUnlocked = eng?.exitUnlocked ?: lastSentExitUnlocked,
                            status = finalStatus,
                        )
                    }
                }
            }
        }
    }

    private suspend fun pushTick(tick: Int) {
        val state = _uiState.value
        val code = state.roomCode
        val engine = boundEngine ?: return
        if (code.isEmpty()) return

        // Update proximity voice listener position (uses spectated teammate while spectating!)
        val spec = state.spectatingPlayer
        val listenX = spec?.x?.toFloat() ?: engine.playerX
        val listenZ = spec?.z?.toFloat() ?: engine.playerZ
        voiceManager?.updatePositions(
            localX = engine.playerX,
            localZ = engine.playerZ,
            listenX = listenX,
            listenZ = listenZ,
        )

        if (state.roomStatus == RoomStatus.WAITING) {
            // Keep presence heartbeat warm in lobby every ~1.5s
            if (tick % 12 == 0) {
                repo.upsertLocalPlayer(
                    roomCode = code,
                    displayName = state.nickname,
                    characterId = state.selectedCharacterId,
                    x = engine.playerX,
                    z = engine.playerZ,
                    yaw = engine.playerYaw,
                    alive = true,
                    escaped = false,
                    speaking = state.localSpeaking,
                )
            }
            return
        }

        if (state.roomStatus != RoomStatus.PLAYING) return

        // Detect local caught/escaped transitions
        val justCaught = (engine.phase == GamePhase.CAUGHT || engine.phase == GamePhase.JUMPSCARE) && !localCaughtReported
        if (justCaught && engine.phase == GamePhase.CAUGHT) {
            localCaughtReported = true
            _uiState.update { it.copy(localAlive = false) }
            engine.enterSpectatorMode()
        }
        val justEscaped = engine.phase == GamePhase.ESCAPED && !localEscapedReported
        if (justEscaped) {
            localEscapedReported = true
            _uiState.update { it.copy(localEscaped = true) }
            engine.enterSpectatorMode()
        }

        val aliveNow = !localCaughtReported && _uiState.value.localAlive
        val escapedNow = localEscapedReported || _uiState.value.localEscaped

        repo.upsertLocalPlayer(
            roomCode = code,
            displayName = state.nickname,
            characterId = state.selectedCharacterId,
            x = engine.playerX,
            z = engine.playerZ,
            yaw = engine.playerYaw,
            alive = aliveNow,
            escaped = escapedNow,
            speaking = state.localSpeaking,
        )

        // Objective sync (fuses / exit unlock)
        val mask = engine.getCollectedFusesMask()
        val exitOpen = engine.exitUnlocked
        if (mask > lastSentFusesMask || (exitOpen && !lastSentExitUnlocked)) {
            lastSentFusesMask = mask
            lastSentExitUnlocked = exitOpen
            repo.updateObjective(
                roomCode = code,
                fusesMask = mask,
                exitUnlocked = exitOpen,
                status = RoomStatus.PLAYING,
            )
        }

        // Host broadcasts chaser positions (~4 Hz every other tick)
        if (state.isHost && tick % 2 == 0) {
            repo.updateHostChasers(code, engine.getChaserSyncSnapshot())
        }
    }

    fun startMatch() {
        val state = _uiState.value
        if (!state.isHost || state.roomCode.isEmpty() || state.actionLoading) return
        _uiState.update { it.copy(actionLoading = true, errorMessage = null) }
        viewModelScope.launch {
            val seed = kotlin.math.abs(Random.nextLong(100_000L, 9_999_999_999L))
            val res = repo.startMatch(state.roomCode, seed, state.difficulty)
            _uiState.update {
                it.copy(
                    actionLoading = false,
                    errorMessage = res.exceptionOrNull()?.message,
                )
            }
        }
    }

    fun returnToLobby() {
        val state = _uiState.value
        if (!state.isHost || state.roomCode.isEmpty()) return
        viewModelScope.launch {
            val newSeed = kotlin.math.abs(Random.nextLong(100_000L, 9_999_999_999L))
            repo.resetToLobby(state.roomCode, newSeed)
        }
    }

    fun leaveRoom() {
        viewModelScope.launch {
            val target = if (_uiState.value.isSignedIn) MultiplayerScreen.HUB else MultiplayerScreen.AUTH
            leaveRoomInternal(target)
        }
    }

    private suspend fun leaveRoomInternal(returnScreen: MultiplayerScreen) {
        val code = _uiState.value.roomCode
        voiceManager?.stopMic()
        detachRoomListeners()
        boundEngine?.clearMultiplayerMode()
        boundEngine?.returnToMenu()
        if (code.isNotEmpty()) {
            repo.leaveRoom(code)
        }
        _uiState.update {
            it.copy(
                roomCode = "",
                hostUid = "",
                players = emptyList(),
                memberUids = emptyList(),
                nearbySpeakers = emptyList(),
                micEnabled = false,
                localSpeaking = false,
                localAlive = true,
                localEscaped = false,
                spectatingUid = null,
                screen = returnScreen,
                roomStatus = RoomStatus.WAITING,
                actionLoading = false,
            )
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
        val currentlyOn = _uiState.value.micEnabled
        if (currentlyOn) {
            vm.stopMic()
            _uiState.update { it.copy(micEnabled = false, localSpeaking = false) }
            return true
        }
        if (!vm.hasRecordPermission()) {
            return false // UI should launch RECORD_AUDIO permission request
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

    private fun detachRoomListeners() {
        roomJob?.cancel()
        playersJob?.cancel()
        voiceJob?.cancel()
        syncLoopJob?.cancel()
        roomJob = null
        playersJob = null
        voiceJob = null
        syncLoopJob = null
    }

    override fun onCleared() {
        super.onCleared()
        detachRoomListeners()
        voiceManager?.release()
        voiceManager = null
    }

    companion object {
        private const val KEY_NICKNAME = "mp_nickname"
        private const val KEY_CHAR_ID = "mp_char_id"
    }
}
