package com.example.game

import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

enum class GamePhase {
    MENU,
    PLAYING,
    PAUSED,
    JUMPSCARE,
    CAUGHT,
    ESCAPED,
}

enum class GraphicsQuality(val label: String, val maxWidthPx: Int) {
    FAST("FAST", 640),
    BALANCED("MED", 854),
    HIGH("HIGH", 1280),
}

enum class Difficulty(
    @StringRes val labelRes: Int,
    val jeofPatrolSpeed: Float,
    val jeofChaseSpeed: Float,
    val jeofSightRange: Float,
    val jeofHearingRange: Float,
    val staminaDrainRate: Float,
    val keySpeedBoost: Float,
    val activeChasers: Int,
) {
    EASY(
        labelRes = R.string.diff_easy,
        jeofPatrolSpeed = 2.45f,
        jeofChaseSpeed = 3.65f,
        jeofSightRange = 13f,
        jeofHearingRange = 6.5f,
        staminaDrainRate = 0.20f,
        keySpeedBoost = 0.14f,
        activeChasers = 3,
    ),
    NORMAL(
        labelRes = R.string.diff_normal,
        jeofPatrolSpeed = 2.85f,
        jeofChaseSpeed = 4.25f,
        jeofSightRange = 16f,
        jeofHearingRange = 9f,
        staminaDrainRate = 0.25f,
        keySpeedBoost = 0.18f,
        activeChasers = 5,
    ),
    NIGHTMARE(
        labelRes = R.string.diff_nightmare,
        jeofPatrolSpeed = 3.35f,
        jeofChaseSpeed = 4.85f,
        jeofSightRange = 19.5f,
        jeofHearingRange = 11.5f,
        staminaDrainRate = 0.30f,
        keySpeedBoost = 0.22f,
        activeChasers = 5,
    ),
}

enum class JeofState {
    PATROL,
    CHASE,
    INVESTIGATE,
}

data class GridCell(val col: Int, val row: Int)

data class ChaserProfile(
    val id: Int,
    val name: String,
    @DrawableRes val drawableRes: Int,
    val isCutout: Boolean,
    val patrolMultiplier: Float,
    val chaseMultiplier: Float,
    val sightMultiplier: Float,
    val widthScale: Float,
    val heightScale: Float,
    val bobSpeed: Float,
    val jitterScale: Float,
    val allowsCustomPhoto: Boolean = false,
)

object ChaserRoster {
    val ALL: List<ChaserProfile> = listOf(
        ChaserProfile(
            id = 0,
            name = "JEOF",
            drawableRes = R.drawable.jeof_entity,
            isCutout = false,
            patrolMultiplier = 1.00f,
            chaseMultiplier = 1.00f,
            sightMultiplier = 1.00f,
            widthScale = 1.04f,
            heightScale = 1.24f,
            bobSpeed = 7.2f,
            jitterScale = 1.0f,
            allowsCustomPhoto = true,
        ),
        ChaserProfile(
            id = 1,
            name = "CHICKEN JEOF",
            drawableRes = R.drawable.chaser_chicken,
            isCutout = true,
            patrolMultiplier = 1.12f,
            chaseMultiplier = 1.07f,
            sightMultiplier = 1.05f,
            widthScale = 1.12f,
            heightScale = 1.28f,
            bobSpeed = 12.5f,
            jitterScale = 1.25f,
        ),
        ChaserProfile(
            id = 2,
            name = "THE DUO",
            drawableRes = R.drawable.chaser_duo,
            isCutout = false,
            patrolMultiplier = 0.90f,
            chaseMultiplier = 0.92f,
            sightMultiplier = 1.10f,
            widthScale = 1.26f,
            heightScale = 1.22f,
            bobSpeed = 5.6f,
            jitterScale = 0.7f,
        ),
        ChaserProfile(
            id = 3,
            name = "MIRROR JEOF",
            drawableRes = R.drawable.chaser_mirror,
            isCutout = false,
            patrolMultiplier = 1.14f,
            chaseMultiplier = 0.95f,
            sightMultiplier = 1.08f,
            widthScale = 0.98f,
            heightScale = 1.38f,
            bobSpeed = 6.4f,
            jitterScale = 0.9f,
        ),
        ChaserProfile(
            id = 4,
            name = "VHS JEOF",
            drawableRes = R.drawable.chaser_vhs,
            isCutout = false,
            patrolMultiplier = 1.02f,
            chaseMultiplier = 1.04f,
            sightMultiplier = 0.90f,
            widthScale = 1.00f,
            heightScale = 1.28f,
            bobSpeed = 9.4f,
            jitterScale = 1.55f,
        ),
    )
}

class ChaserAgent(
    val profile: ChaserProfile,
    var x: Float = 0f,
    var z: Float = 0f,
    var state: JeofState = JeofState.PATROL,
    var targetCell: GridCell = GridCell(1, 1),
    var lastSeenPlayerCell: GridCell? = null,
    var investigateTimer: Float = 0f,
    var nextStepCache: GridCell? = null,
    var repathTimer: Float = 0f,
    var losCheckTimer: Float = 0f,
    var distanceToPlayer: Float = 99f,
    var seesPlayer: Boolean = false,
    var active: Boolean = true,
)

data class ChaserHudBlip(
    val id: Int,
    val name: String,
    val x: Float,
    val z: Float,
    val distance: Float,
    val seesPlayer: Boolean,
    val state: JeofState,
)

data class FusePickup(
    val id: Int,
    val col: Int,
    val row: Int,
    val x: Float,
    val z: Float,
    val collected: Boolean = false,
)

data class GameHudState(
    val phase: GamePhase = GamePhase.MENU,
    val difficulty: Difficulty = Difficulty.NORMAL,
    val mazeSeed: Long = 0L,
    val elapsedSeconds: Float = 0f,
    val bestTimeSeconds: Float? = null,
    val isNewBest: Boolean = false,
    val fusesCollected: Int = 0,
    val totalFuses: Int = 3,
    val exitUnlocked: Boolean = false,
    val stamina: Float = 1f,
    val isSprinting: Boolean = false,
    val flashlightOn: Boolean = true,
    val isLookingBack: Boolean = false,
    val jeofDistance: Float = 99f,
    val jeofDangerLevel: Float = 0f,
    val jeofSeesPlayer: Boolean = false,
    val threatName: String = "JEOF",
    val activeChaserCount: Int = 5,
    val caughtByProfile: ChaserProfile = ChaserRoster.ALL.first(),
    val closestCallMeters: Float = 99f,
    val soundMuted: Boolean = false,
    val lookSensitivity: Float = 1.0f,
    val graphicsQuality: GraphicsQuality = GraphicsQuality.FAST,
    val statusFlashText: String? = null,
    val statusFlashIsPositive: Boolean = false,
    val customJeofUri: Uri? = null,
    // Compact radar snapshot for minimap overlay
    val playerX: Float = 0f,
    val playerZ: Float = 0f,
    val playerYaw: Float = 0f,
    val chasers: List<ChaserHudBlip> = emptyList(),
    val fuses: List<FusePickup> = emptyList(),
    val exitX: Float = 0f,
    val exitZ: Float = 0f,
    val exploredMask: LongArray = LongArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GameHudState) return false
        return phase == other.phase &&
            difficulty == other.difficulty &&
            mazeSeed == other.mazeSeed &&
            elapsedSeconds == other.elapsedSeconds &&
            bestTimeSeconds == other.bestTimeSeconds &&
            isNewBest == other.isNewBest &&
            fusesCollected == other.fusesCollected &&
            totalFuses == other.totalFuses &&
            exitUnlocked == other.exitUnlocked &&
            stamina == other.stamina &&
            isSprinting == other.isSprinting &&
            flashlightOn == other.flashlightOn &&
            isLookingBack == other.isLookingBack &&
            jeofDistance == other.jeofDistance &&
            jeofDangerLevel == other.jeofDangerLevel &&
            jeofSeesPlayer == other.jeofSeesPlayer &&
            threatName == other.threatName &&
            activeChaserCount == other.activeChaserCount &&
            caughtByProfile.id == other.caughtByProfile.id &&
            closestCallMeters == other.closestCallMeters &&
            soundMuted == other.soundMuted &&
            lookSensitivity == other.lookSensitivity &&
            graphicsQuality == other.graphicsQuality &&
            statusFlashText == other.statusFlashText &&
            statusFlashIsPositive == other.statusFlashIsPositive &&
            customJeofUri == other.customJeofUri &&
            playerX == other.playerX &&
            playerZ == other.playerZ &&
            playerYaw == other.playerYaw &&
            chasers == other.chasers &&
            fuses == other.fuses &&
            exitX == other.exitX &&
            exitZ == other.exitZ &&
            exploredMask.contentEquals(other.exploredMask)
    }

    override fun hashCode(): Int {
        var result = phase.hashCode()
        result = 31 * result + mazeSeed.hashCode()
        result = 31 * result + elapsedSeconds.hashCode()
        result = 31 * result + fusesCollected
        result = 31 * result + playerX.hashCode()
        result = 31 * result + playerZ.hashCode()
        result = 31 * result + chasers.hashCode()
        return result
    }
}
