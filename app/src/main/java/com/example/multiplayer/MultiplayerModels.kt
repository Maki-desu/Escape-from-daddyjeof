package com.example.multiplayer

import androidx.annotation.DrawableRes
import androidx.annotation.Keep
import com.example.R
import com.example.game.Difficulty
import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties

data class PlayerCharacterSpec(
    val id: Int,
    val name: String,
    @DrawableRes val spriteSheetRes: Int,
    val cols: Int,
    val rows: Int,
    val frameCount: Int,
    val frameDurationMs: Long,
    val accentHex: Long,
) {
    fun frameIndexAt(timeMs: Long): Int {
        if (frameCount <= 1 || frameDurationMs <= 0L) return 0
        return ((timeMs / frameDurationMs) % frameCount).toInt()
    }
}

object PlayerCharacterRoster {
    val ALL: List<PlayerCharacterSpec> = listOf(
        PlayerCharacterSpec(
            id = 0,
            name = "SOULE",
            spriteSheetRes = R.drawable.player_char_0,
            cols = 3,
            rows = 3,
            frameCount = 9,
            frameDurationMs = 70L,
            accentHex = 0xFFFF88B8,
        ),
        PlayerCharacterSpec(
            id = 1,
            name = "PANIC",
            spriteSheetRes = R.drawable.player_char_1,
            cols = 4,
            rows = 3,
            frameCount = 11,
            frameDurationMs = 72L,
            accentHex = 0xFF70A8FF,
        ),
        PlayerCharacterSpec(
            id = 2,
            name = "WING",
            spriteSheetRes = R.drawable.player_char_2,
            cols = 4,
            rows = 3,
            frameCount = 12,
            frameDurationMs = 110L,
            accentHex = 0xFFB8A8FF,
        ),
        PlayerCharacterSpec(
            id = 3,
            name = "CHILL",
            spriteSheetRes = R.drawable.player_char_3,
            cols = 4,
            rows = 3,
            frameCount = 11,
            frameDurationMs = 72L,
            accentHex = 0xFFFFA890,
        ),
        PlayerCharacterSpec(
            id = 4,
            name = "WAVE",
            spriteSheetRes = R.drawable.player_char_4,
            cols = 4,
            rows = 3,
            frameCount = 12,
            frameDurationMs = 105L,
            accentHex = 0xFF5CE1FF,
        ),
        PlayerCharacterSpec(
            id = 5,
            name = "GHOST",
            spriteSheetRes = R.drawable.player_char_5,
            cols = 4,
            rows = 3,
            frameCount = 12,
            frameDurationMs = 120L,
            accentHex = 0xFFE8E4FF,
        ),
        PlayerCharacterSpec(
            id = 6,
            name = "TURBO",
            spriteSheetRes = R.drawable.player_char_6,
            cols = 4,
            rows = 3,
            frameCount = 12,
            frameDurationMs = 120L,
            accentHex = 0xFFFF6E6E,
        ),
    )

    fun byId(id: Int): PlayerCharacterSpec = ALL.getOrElse(id) { ALL.first() }
}

enum class RoomStatus {
    WAITING,
    PLAYING,
    ESCAPED,
    ALL_CAUGHT;

    companion object {
        fun fromRaw(raw: String?): RoomStatus =
            entries.firstOrNull { it.name == raw } ?: WAITING
    }
}

@Keep
@IgnoreExtraProperties
data class ChaserSyncDoc(
    val type: Int = 0,
    val x: Double = 0.0,
    val z: Double = 0.0,
    val yaw: Double = 0.0,
    val chasing: Boolean = false,
)

@Keep
@IgnoreExtraProperties
data class RoomDoc(
    val roomCode: String = "",
    val hostUid: String = "",
    val status: String = RoomStatus.WAITING.name,
    val difficulty: String = Difficulty.NORMAL.name,
    val mazeSeed: Long = 0L,
    val maxPlayers: Int = 4,
    val memberUids: List<String> = emptyList(),
    val fusesCollectedMask: Int = 0,
    val exitUnlocked: Boolean = false,
    val chasers: List<Map<String, Any>> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class PlayerPresenceDoc(
    val uid: String = "",
    val displayName: String = "Runner",
    val characterId: Int = 0,
    val x: Double = 0.0,
    val z: Double = 0.0,
    val yaw: Double = 0.0,
    val alive: Boolean = true,
    val escaped: Boolean = false,
    val speaking: Boolean = false,
    val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class VoicePacketDoc(
    val uid: String = "",
    val seq: Int = 0,
    val pcmMulawB64: String = "",
    val sampleRate: Int = 8000,
    val x: Double = 0.0,
    val z: Double = 0.0,
    val updatedAt: Timestamp? = null,
)

data class RemotePlayerState(
    val uid: String,
    val displayName: String,
    val characterId: Int,
    var x: Float,
    var z: Float,
    var targetX: Float,
    var targetZ: Float,
    var yaw: Float,
    var targetYaw: Float,
    var alive: Boolean,
    var escaped: Boolean,
    var speaking: Boolean,
)

data class NearbySpeakerInfo(
    val uid: String,
    val displayName: String,
    val distanceMeters: Float,
    val gain: Float,
    val occluded: Boolean,
)

enum class MultiplayerScreen {
    CLOSED,
    AUTH,
    HUB,
    LOBBY,
    ACTIVE_MATCH,
    RESULTS,
}

data class MultiplayerUiState(
    val screen: MultiplayerScreen = MultiplayerScreen.CLOSED,
    val authLoading: Boolean = false,
    val actionLoading: Boolean = false,
    val currentUid: String? = null,
    val googleDisplayName: String = "",
    val nickname: String = "Runner",
    val selectedCharacterId: Int = 0,
    val roomCode: String = "",
    val joinCodeInput: String = "",
    val hostUid: String = "",
    val roomStatus: RoomStatus = RoomStatus.WAITING,
    val difficulty: Difficulty = Difficulty.NORMAL,
    val mazeSeed: Long = 0L,
    val memberUids: List<String> = emptyList(),
    val players: List<PlayerPresenceDoc> = emptyList(),
    val localAlive: Boolean = true,
    val localEscaped: Boolean = false,
    val spectatingUid: String? = null,
    val micEnabled: Boolean = false,
    val micPermissionDenied: Boolean = false,
    val speakerMuted: Boolean = false,
    val localSpeaking: Boolean = false,
    val nearbySpeakers: List<NearbySpeakerInfo> = emptyList(),
    val errorMessage: String? = null,
    val infoMessage: String? = null,
) {
    val isHost: Boolean get() = currentUid != null && currentUid == hostUid
    val isSignedIn: Boolean get() = currentUid != null
    val spectatingPlayer: PlayerPresenceDoc?
        get() = players.firstOrNull { it.uid == spectatingUid && it.alive && it.uid != currentUid }
    val aliveTeammateCount: Int
        get() = players.count { it.alive && !it.escaped && it.uid != currentUid }
}
