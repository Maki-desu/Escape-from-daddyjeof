package com.example.game

import android.net.Uri
import com.example.multiplayer.ChaserSyncDoc
import com.example.multiplayer.PlayerPresenceDoc
import com.example.multiplayer.RemotePlayerState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Real-time simulation state & multi-entity AI brain for Escape from Jeof.
 * Drives all 5 unique chasers through freshly generated procedural Backrooms mazes.
 */
class GameEngine(
    val maze: BackroomsMaze,
    private val audio: ProceduralAudio,
) {
    private val lock = Any()
    private val rnd = Random(System.currentTimeMillis())

    // High-level state
    var phase: GamePhase = GamePhase.MENU
        private set
    var difficulty: Difficulty = Difficulty.NORMAL
        private set
    var bestTimeSeconds: Float? = null
    var isNewBest: Boolean = false
        private set
    var soundMuted: Boolean = false
        private set
    var lookSensitivity: Float = 1.0f
    var graphicsQuality: GraphicsQuality = GraphicsQuality.FAST
    var customJeofUri: Uri? = null
    private val collisionOut = FloatArray(2)

    // Player physics & camera
    var playerX: Float = maze.cellCenterX(maze.playerSpawnCell.col)
        private set
    var playerZ: Float = maze.cellCenterZ(maze.playerSpawnCell.row)
        private set
    var playerYaw: Float = maze.playerSpawnYaw
        private set
    var playerPitch: Float = 0f
        private set
    var eyeHeight: Float = 1.62f
        private set
    var headBobPhase: Float = 0f
        private set
    var cameraShake: Float = 0f
        private set
    var stamina: Float = 1f
        private set
    var isSprinting: Boolean = false
        private set
    var flashlightOn: Boolean = true
        private set
    var isLookingBack: Boolean = false
        private set
    var elapsedSeconds: Float = 0f
        private set
    var menuOrbitTime: Float = 0f
        private set
    private var jumpscareTimer = 0f
    private var stepAccum = 0f
    private var statusFlashText: String? = null
    private var statusFlashTimer = 0f
    private var statusFlashPositive = false

    // Multi-chaser roster state
    val chasers: List<ChaserAgent> = ChaserRoster.ALL.map { profile ->
        ChaserAgent(profile = profile)
    }

    var caughtByProfile: ChaserProfile = ChaserRoster.ALL.first()
        private set
    var jeofDistance: Float = 99f
        private set
    var jeofDangerLevel: Float = 0f
        private set
    var jeofSeesPlayer: Boolean = false
        private set
    var threatName: String = "JEOF"
        private set
    var closestCallMeters: Float = 99f
        private set
    var alertCooldown = 0f
    private var chaseMusicHoldTimer = 0f
    private val chaseMusicHoldSeconds = 3.2f
    @Volatile private var hudDirty = false

    fun consumeHudDirty(): Boolean {
        val was = hudDirty
        hudDirty = false
        return was
    }

    // Pickups & Exit (updated dynamically after each procedural maze generation)
    var fuses: List<FusePickup> = maze.createFuses()
        private set
    var fusesCollected: Int = 0
        private set
    var exitUnlocked: Boolean = false
        private set
    var exitWorldX: Float = maze.cellCenterX(maze.exitDoorCell.col)
        private set
    var exitWorldZ: Float = maze.cellCenterZ(maze.exitDoorCell.row)
        private set

    private var exploredMask = LongArray(maze.rows)

    // Live mobile touch player input
    @Volatile var inputMoveX: Float = 0f
    @Volatile var inputMoveY: Float = 0f
    @Volatile var inputTurnDir: Float = 0f
    @Volatile var inputSprintToggled: Boolean = false
    @Volatile var inputLookBackHeld: Boolean = false
    @Volatile private var pendingYawDelta: Float = 0f
    @Volatile private var pendingPitchDelta: Float = 0f

    // Multiplayer co-op state (inactive in Solo mode)
    @Volatile var multiplayerActive: Boolean = false
        private set
    @Volatile private var multiplayerIsHost: Boolean = false
    @Volatile var spectatingMode: Boolean = false
        private set
    @Volatile private var spectateTargetUid: String? = null
    private val remotePlayersMap = LinkedHashMap<String, RemotePlayerState>()
    private val remoteChaserTargets = Array(ChaserRoster.ALL.size) { FloatArray(3) } // x, z, chasing(0/1)
    private var hasRemoteChaserTargets = false
    @Volatile private var hudRemoteSnapshot: List<RemotePlayerState> = emptyList()

    init {
        syncChasersToMazeSpawns()
    }

    private fun syncChasersToMazeSpawns() {
        val activeCount = difficulty.activeChasers
        chasers.forEachIndexed { idx, agent ->
            val spawnCell = maze.chaserSpawnCells.getOrElse(idx) { GridCell(1 + idx, 1) }
            agent.x = maze.cellCenterX(spawnCell.col)
            agent.z = maze.cellCenterZ(spawnCell.row)
            agent.state = JeofState.PATROL
            agent.targetCell = maze.pickRandomOpenFarFrom(agent.x, agent.z, 10f, rnd)
            agent.lastSeenPlayerCell = null
            agent.investigateTimer = 0f
            agent.nextStepCache = null
            agent.repathTimer = idx * 0.08f // stagger BFS frames
            agent.losCheckTimer = idx * 0.02f // stagger raycast checks
            agent.distanceToPlayer = hypot(agent.x - playerX, agent.z - playerZ)
            agent.seesPlayer = false
            agent.active = idx < activeCount
        }
    }

    fun toggleSprint() {
        synchronized(lock) {
            inputSprintToggled = if (stamina > 0.08f) !inputSprintToggled else false
        }
    }

    fun addLookDelta(dxPixels: Float, dyPixels: Float) {
        val sens = 0.0056f * lookSensitivity
        synchronized(lock) {
            pendingYawDelta += dxPixels * sens
            pendingPitchDelta -= dyPixels * sens * 0.55f
        }
    }

    fun setDifficulty(newDiff: Difficulty) {
        synchronized(lock) {
            difficulty = newDiff
            chasers.forEachIndexed { idx, agent ->
                agent.active = idx < newDiff.activeChasers
            }
        }
    }

    fun setMuted(muted: Boolean) {
        soundMuted = muted
        audio.setMuted(muted)
    }

    fun toggleFlashlight() {
        synchronized(lock) {
            flashlightOn = !flashlightOn
        }
    }

    fun shuffleMenuMaze() {
        synchronized(lock) {
            maze.regenerate(System.nanoTime())
            exitWorldX = maze.cellCenterX(maze.exitDoorCell.col)
            exitWorldZ = maze.cellCenterZ(maze.exitDoorCell.row)
            fuses = maze.createFuses()
            syncChasersToMazeSpawns()
        }
    }

    fun startNewGame() {
        synchronized(lock) {
            // Fresh procedural Backrooms maze on every run!
            maze.regenerate(System.nanoTime())
            exitWorldX = maze.cellCenterX(maze.exitDoorCell.col)
            exitWorldZ = maze.cellCenterZ(maze.exitDoorCell.row)

            phase = GamePhase.PLAYING
            elapsedSeconds = 0f
            isNewBest = false
            playerX = maze.cellCenterX(maze.playerSpawnCell.col)
            playerZ = maze.cellCenterZ(maze.playerSpawnCell.row)
            playerYaw = maze.playerSpawnYaw
            playerPitch = 0f
            headBobPhase = 0f
            cameraShake = 0f
            stamina = 1f
            isSprinting = false
            flashlightOn = true
            isLookingBack = false
            inputMoveX = 0f
            inputMoveY = 0f
            inputTurnDir = 0f
            inputSprintToggled = false
            inputLookBackHeld = false
            pendingYawDelta = 0f
            pendingPitchDelta = 0f

            fuses = maze.createFuses()
            fusesCollected = 0
            exitUnlocked = false
            exploredMask = LongArray(maze.rows)
            markExplored(playerX, playerZ)

            syncChasersToMazeSpawns()
            caughtByProfile = ChaserRoster.ALL.first()
            alertCooldown = 0f
            closestCallMeters = 99f
            jeofDistance = chasers.filter { it.active }.minOfOrNull { it.distanceToPlayer } ?: 99f
            jeofDangerLevel = 0f
            jeofSeesPlayer = false
            chaseMusicHoldTimer = 0f
            threatName = "JEOF"

            statusFlashText = "NEW MAZE  •  ${difficulty.activeChasers} CHASERS"
            statusFlashPositive = false
            statusFlashTimer = 3.2f
            stepAccum = 0f
            hudDirty = true
        }
        audio.resetChaseTrackForNewRun()
        audio.setBgmState(chase = false, masterGain = 1.0f)
    }

    fun pauseGame() {
        synchronized(lock) {
            if (phase == GamePhase.PLAYING) {
                phase = GamePhase.PAUSED
                inputMoveX = 0f
                inputMoveY = 0f
                inputTurnDir = 0f
                inputLookBackHeld = false
                hudDirty = true
                audio.setBgmState(chase = chaseMusicHoldTimer > 0f, masterGain = 0.25f)
            }
        }
    }

    fun resumeGame() {
        synchronized(lock) {
            if (phase == GamePhase.PAUSED) {
                phase = GamePhase.PLAYING
                hudDirty = true
                audio.setBgmState(chase = chaseMusicHoldTimer > 0f, masterGain = 1.0f)
            }
        }
    }

    fun returnToMenu() {
        synchronized(lock) {
            phase = GamePhase.MENU
            isLookingBack = false
            inputMoveX = 0f
            inputMoveY = 0f
            inputTurnDir = 0f
            inputSprintToggled = false
            inputLookBackHeld = false
            chaseMusicHoldTimer = 0f
            jeofSeesPlayer = false
            hudDirty = true
            audio.setBgmState(chase = false, masterGain = 1.0f)
        }
    }

    fun update(rawDt: Float) {
        val dt = rawDt.coerceIn(0.001f, 0.05f)
        synchronized(lock) {
            when (phase) {
                GamePhase.MENU -> {
                    menuOrbitTime += dt
                    updateMenuChasers(dt)
                    audio.setBgmState(chase = false, masterGain = 1.0f)
                }

                GamePhase.PAUSED -> {
                    audio.setBgmState(chase = chaseMusicHoldTimer > 0f, masterGain = 0.25f)
                }

                GamePhase.CAUGHT -> {
                    audio.setBgmState(chase = false, masterGain = 0.12f)
                }

                GamePhase.ESCAPED -> {
                    audio.setBgmState(chase = false, masterGain = 0.45f)
                }

                GamePhase.JUMPSCARE -> {
                    jumpscareTimer += dt
                    cameraShake = (1f - (jumpscareTimer / 0.85f)).coerceIn(0f, 1f) * 0.25f
                    audio.setBgmState(chase = true, masterGain = 0.0f)
                    if (jumpscareTimer >= 0.85f) {
                        phase = GamePhase.CAUGHT
                        hudDirty = true
                        audio.setBgmState(chase = false, masterGain = 0.12f)
                    }
                }

                GamePhase.PLAYING -> {
                    elapsedSeconds += dt
                    if (statusFlashTimer > 0f) {
                        statusFlashTimer -= dt
                        if (statusFlashTimer <= 0f) statusFlashText = null
                    }
                    interpolateRemotePlayers(dt)
                    if (spectatingMode) {
                        // In spectator mode, only sync chasers visually & stay quiet
                        if (multiplayerActive && !multiplayerIsHost) {
                            interpolateRemoteChasers(dt)
                        } else if (multiplayerActive && multiplayerIsHost) {
                            updateChasersHostOrSolo(dt, allowLocalCapture = false)
                        }
                        audio.setBgmState(chase = false, masterGain = 0.35f)
                    } else {
                        updatePlayer(dt)
                        if (multiplayerActive && !multiplayerIsHost) {
                            interpolateRemoteChasers(dt)
                            checkLocalClientCapture()
                        } else {
                            updateChasersHostOrSolo(dt, allowLocalCapture = true)
                        }
                        updatePickupsAndExit()

                        if (jeofSeesPlayer) {
                            chaseMusicHoldTimer = chaseMusicHoldSeconds
                        } else if (chaseMusicHoldTimer > 0f) {
                            chaseMusicHoldTimer = (chaseMusicHoldTimer - dt).coerceAtLeast(0f)
                        }
                        audio.setBgmState(chase = chaseMusicHoldTimer > 0f, masterGain = 1.0f)
                    }
                }
            }
        }
    }

    fun startMultiplayerMatch(seed: Long, diff: Difficulty, isHost: Boolean) {
        synchronized(lock) {
            multiplayerActive = true
            multiplayerIsHost = isHost
            spectatingMode = false
            hasRemoteChaserTargets = false
            difficulty = diff
            maze.regenerate(seed)
            exitWorldX = maze.cellCenterX(maze.exitDoorCell.col)
            exitWorldZ = maze.cellCenterZ(maze.exitDoorCell.row)

            phase = GamePhase.PLAYING
            elapsedSeconds = 0f
            isNewBest = false
            playerX = maze.cellCenterX(maze.playerSpawnCell.col)
            playerZ = maze.cellCenterZ(maze.playerSpawnCell.row)
            playerYaw = maze.playerSpawnYaw
            playerPitch = 0f
            headBobPhase = 0f
            cameraShake = 0f
            stamina = 1f
            isSprinting = false
            flashlightOn = true
            isLookingBack = false
            inputMoveX = 0f
            inputMoveY = 0f
            inputTurnDir = 0f
            inputSprintToggled = false
            inputLookBackHeld = false
            pendingYawDelta = 0f
            pendingPitchDelta = 0f

            fuses = maze.createFuses()
            fusesCollected = 0
            exitUnlocked = false
            exploredMask = LongArray(maze.rows)
            markExplored(playerX, playerZ)

            syncChasersToMazeSpawns()
            caughtByProfile = ChaserRoster.ALL.first()
            alertCooldown = 0f
            closestCallMeters = 99f
            jeofDistance = chasers.filter { it.active }.minOfOrNull { it.distanceToPlayer } ?: 99f
            jeofDangerLevel = 0f
            jeofSeesPlayer = false
            chaseMusicHoldTimer = 0f
            threatName = "JEOF"
            statusFlashText = "CO-OP MATCH  •  ${diff.activeChasers} CHASERS"
            statusFlashPositive = true
            statusFlashTimer = 3.2f
            stepAccum = 0f
            hudDirty = true
        }
        audio.resetChaseTrackForNewRun()
        audio.setBgmState(chase = false, masterGain = 1.0f)
    }

    fun setMultiplayerRole(isHost: Boolean) {
        synchronized(lock) {
            multiplayerIsHost = isHost
        }
    }

    fun clearMultiplayerMode() {
        synchronized(lock) {
            multiplayerActive = false
            multiplayerIsHost = false
            spectatingMode = false
            spectateTargetUid = null
            hasRemoteChaserTargets = false
            remotePlayersMap.clear()
            hudRemoteSnapshot = emptyList()
        }
    }

    fun enterSpectatorMode() {
        synchronized(lock) {
            spectatingMode = true
            inputMoveX = 0f
            inputMoveY = 0f
            inputTurnDir = 0f
            inputSprintToggled = false
            inputLookBackHeld = false
            jeofSeesPlayer = false
            jeofDangerLevel = 0f
            if (phase == GamePhase.CAUGHT || phase == GamePhase.ESCAPED) {
                phase = GamePhase.PLAYING
            }
            hudDirty = true
        }
    }

    fun setSpectatingTarget(uid: String?) {
        spectateTargetUid = uid
    }

    fun updateRemotePlayers(docs: List<PlayerPresenceDoc>) {
        synchronized(lock) {
            val activeUids = HashSet<String>(docs.size)
            for (d in docs) {
                activeUids.add(d.uid)
                val existing = remotePlayersMap[d.uid]
                if (existing == null) {
                    remotePlayersMap[d.uid] = RemotePlayerState(
                        uid = d.uid,
                        displayName = d.displayName,
                        characterId = d.characterId.coerceIn(0, 6),
                        x = d.x.toFloat(),
                        z = d.z.toFloat(),
                        targetX = d.x.toFloat(),
                        targetZ = d.z.toFloat(),
                        yaw = d.yaw.toFloat(),
                        targetYaw = d.yaw.toFloat(),
                        alive = d.alive,
                        escaped = d.escaped,
                        speaking = d.speaking,
                    )
                } else {
                    existing.targetX = d.x.toFloat()
                    existing.targetZ = d.z.toFloat()
                    existing.targetYaw = d.yaw.toFloat()
                    existing.alive = d.alive
                    existing.escaped = d.escaped
                    existing.speaking = d.speaking
                    // Replace if name/character changed in lobby
                    if (existing.characterId != d.characterId || existing.displayName != d.displayName) {
                        remotePlayersMap[d.uid] = existing.copy(
                            displayName = d.displayName,
                            characterId = d.characterId.coerceIn(0, 6),
                        )
                    }
                }
            }
            remotePlayersMap.keys.retainAll(activeUids)
            hudRemoteSnapshot = remotePlayersMap.values.map { it.copy() }
        }
    }

    fun getRemotePlayersSnapshot(): List<RemotePlayerState> = hudRemoteSnapshot

    fun applyRemoteChasers(docs: List<ChaserSyncDoc>) {
        synchronized(lock) {
            for (d in docs) {
                val idx = d.type
                if (idx in remoteChaserTargets.indices) {
                    remoteChaserTargets[idx][0] = d.x.toFloat()
                    remoteChaserTargets[idx][1] = d.z.toFloat()
                    remoteChaserTargets[idx][2] = if (d.chasing) 1f else 0f
                }
            }
            hasRemoteChaserTargets = true
        }
    }

    fun applyRemoteObjectives(fusesMask: Int, remoteExitOpen: Boolean) {
        synchronized(lock) {
            var changed = false
            val updated = fuses.mapIndexed { idx, f ->
                val remoteHas = (fusesMask and (1 shl idx)) != 0
                if (remoteHas && !f.collected) {
                    changed = true
                    f.copy(collected = true)
                } else {
                    f
                }
            }
            if (changed) {
                fuses = updated
                fusesCollected = updated.count { it.collected }
                audio.playPickup()
                statusFlashText = "SQUAD FUSE $fusesCollected / ${updated.size}"
                statusFlashPositive = true
                statusFlashTimer = 2.4f
                hudDirty = true
            }
            if (remoteExitOpen && !exitUnlocked) {
                exitUnlocked = true
                audio.playExitUnlock()
                statusFlashText = "EXIT UNLOCKED — RUN NORTH"
                statusFlashPositive = true
                statusFlashTimer = 4.0f
                hudDirty = true
            }
        }
    }

    fun getCollectedFusesMask(): Int = synchronized(lock) {
        var mask = 0
        fuses.forEachIndexed { idx, f ->
            if (f.collected) mask = mask or (1 shl idx)
        }
        mask
    }

    fun getChaserSyncSnapshot(): List<ChaserSyncDoc> = synchronized(lock) {
        chasers.filter { it.active }.map { a ->
            ChaserSyncDoc(
                type = a.profile.id,
                x = a.x.toDouble(),
                z = a.z.toDouble(),
                yaw = 0.0,
                chasing = a.state == JeofState.CHASE,
            )
        }
    }

    /** Returns [x, z, yaw] of the spectated teammate if spectating an alive teammate, else null. */
    fun getSpectatePoseInto(out: FloatArray): Boolean = synchronized(lock) {
        if (!spectatingMode) return false
        val target = remotePlayersMap[spectateTargetUid]?.takeIf { it.alive && !it.escaped }
            ?: remotePlayersMap.values.firstOrNull { it.alive && !it.escaped }
            ?: return false
        out[0] = target.x
        out[1] = target.z
        out[2] = target.yaw
        return true
    }

    private fun interpolateRemotePlayers(dt: Float) {
        val alpha = (dt * 11f).coerceIn(0f, 1f)
        var changed = false
        for (p in remotePlayersMap.values) {
            val dx = p.targetX - p.x
            val dz = p.targetZ - p.z
            if (abs(dx) > 6f || abs(dz) > 6f) {
                p.x = p.targetX
                p.z = p.targetZ
            } else {
                p.x += dx * alpha
                p.z += dz * alpha
            }
            p.yaw += (p.targetYaw - p.yaw) * alpha
            changed = true
        }
        if (changed) {
            hudRemoteSnapshot = remotePlayersMap.values.map { it.copy() }
        }
    }

    private fun interpolateRemoteChasers(dt: Float) {
        if (!hasRemoteChaserTargets) return
        val alpha = (dt * 9f).coerceIn(0f, 1f)
        var nearestDist = 99f
        var primaryThreat: ChaserAgent? = null
        var anySees = false
        for (agent in chasers) {
            if (!agent.active) continue
            val t = remoteChaserTargets[agent.profile.id]
            val dx = t[0] - agent.x
            val dz = t[1] - agent.z
            if (abs(dx) > 8f || abs(dz) > 8f) {
                agent.x = t[0]
                agent.z = t[1]
            } else {
                agent.x += dx * alpha
                agent.z += dz * alpha
            }
            val chasing = t[2] > 0.5f
            agent.state = if (chasing) JeofState.CHASE else JeofState.PATROL
            val d = hypot(playerX - agent.x, playerZ - agent.z)
            agent.distanceToPlayer = d
            agent.seesPlayer = chasing && d < difficulty.jeofSightRange * 0.9f
            if (agent.seesPlayer) anySees = true
            if (d < nearestDist) {
                nearestDist = d
                primaryThreat = agent
            }
        }
        jeofDistance = nearestDist
        jeofSeesPlayer = anySees
        jeofDangerLevel = (1f - (nearestDist - 1.2f) / 14.5f).coerceIn(0f, 1f)
        threatName = primaryThreat?.profile?.name ?: "JEOF"
    }

    private fun checkLocalClientCapture() {
        for (agent in chasers) {
            if (!agent.active) continue
            if (agent.distanceToPlayer < 1.15f) {
                caughtByProfile = agent.profile
                phase = GamePhase.JUMPSCARE
                jumpscareTimer = 0f
                chaseMusicHoldTimer = 0f
                hudDirty = true
                audio.playJumpscare()
                return
            }
        }
    }

    private fun updateMenuChasers(dt: Float) {
        val menuCenterX = maze.cellCenterX(maze.menuCamCell.col)
        val menuCenterZ = maze.cellCenterZ(maze.menuCamCell.row)
        val fx = sin(maze.menuCamYaw)
        val fz = -cos(maze.menuCamYaw)
        // Put entities roaming corridors around the background sightline
        chasers.forEachIndexed { idx, agent ->
            val phaseOffset = idx * 1.35f
            val dist = 6.5f + idx * 2.1f
            val sway = sin(menuOrbitTime * 0.45f + phaseOffset) * 1.4f
            agent.x = menuCenterX + fx * dist - fz * sway
            agent.z = menuCenterZ + fz * dist + fx * sway
            maze.resolveCollisionInto(agent.x, agent.z, 0.45f, allowExitPass = false, out = collisionOut)
            agent.x = collisionOut[0]
            agent.z = collisionOut[1]
            agent.distanceToPlayer = dist
        }
        // Avoid unused dt lint if needed
        if (dt < 0f) return
    }

    private fun updatePlayer(dt: Float) {
        playerYaw += pendingYawDelta + inputTurnDir * 2.25f * lookSensitivity * dt
        playerPitch = (playerPitch + pendingPitchDelta).coerceIn(-0.34f, 0.34f)
        pendingYawDelta = 0f
        pendingPitchDelta = 0f

        isLookingBack = inputLookBackHeld

        var moveX = inputMoveX
        var moveY = inputMoveY
        val mag = hypot(moveX, moveY)
        if (mag > 1f) {
            moveX /= mag
            moveY /= mag
        }

        val wantsSprint = inputSprintToggled && mag > 0.15f
        if (wantsSprint && stamina > 0.02f) {
            isSprinting = true
            stamina = (stamina - difficulty.staminaDrainRate * dt).coerceAtLeast(0f)
            if (stamina <= 0.01f) {
                isSprinting = false
                inputSprintToggled = false
            }
        } else {
            isSprinting = false
            val regen = if (mag < 0.15f) 0.25f else 0.14f
            stamina = (stamina + regen * dt).coerceAtMost(1f)
        }

        val speed = if (isSprinting) 6.45f else 4.05f
        val forwardX = sin(playerYaw)
        val forwardZ = -cos(playerYaw)
        val rightX = cos(playerYaw)
        val rightZ = sin(playerYaw)

        val vx = (forwardX * moveY + rightX * moveX) * speed
        val vz = (forwardZ * moveY + rightZ * moveX) * speed

        maze.resolveCollisionInto(
            x = playerX + vx * dt,
            z = playerZ + vz * dt,
            radius = 0.42f,
            allowExitPass = exitUnlocked,
            out = collisionOut,
        )
        playerX = collisionOut[0]
        playerZ = collisionOut[1]
        markExplored(playerX, playerZ)

        val actualSpeed = hypot(vx, vz)
        if (actualSpeed > 0.3f) {
            val bobFreq = if (isSprinting) 13.5f else 9.0f
            headBobPhase += dt * bobFreq
            stepAccum += dt * (if (isSprinting) 3.4f else 2.2f)
            if (stepAccum >= 1f) {
                stepAccum -= 1f
                audio.playFootstep(isSprinting)
            }
        } else {
            stepAccum = 0.7f
        }
        val bobAmp = if (isSprinting) 0.075f else 0.042f
        val targetEye = 1.62f + if (actualSpeed > 0.3f) sin(headBobPhase) * bobAmp else sin(elapsedSeconds * 1.4f) * 0.012f
        eyeHeight += (targetEye - eyeHeight) * (dt * 12f).coerceAtMost(1f)

        cameraShake = if (jeofDangerLevel > 0.45f) {
            (jeofDangerLevel - 0.45f) * 0.065f
        } else {
            0f
        }
    }

    private fun updateChasersHostOrSolo(dt: Float, allowLocalCapture: Boolean) {
        if (alertCooldown > 0f) alertCooldown -= dt

        val playerCell = GridCell(maze.worldToCol(playerX), maze.worldToRow(playerZ))
        var nearestDist = 99f
        var anySees = false
        var primaryThreat: ChaserAgent? = null
        var spottedNearest: ChaserAgent? = null
        var spottedDist = 99f

        val escalation = fusesCollected * difficulty.keySpeedBoost

        for (agent in chasers) {
            if (!agent.active) continue
            agent.repathTimer -= dt
            agent.losCheckTimer -= dt

            val dx = playerX - agent.x
            val dz = playerZ - agent.z
            val distSq = dx * dx + dz * dz
            val dist = kotlin.math.sqrt(distSq)
            agent.distanceToPlayer = dist

            if (dist < nearestDist) {
                nearestDist = dist
                primaryThreat = agent
            }
            if (dist < closestCallMeters) closestCallMeters = dist

            val sightRange = difficulty.jeofSightRange * agent.profile.sightMultiplier
            val hasLos: Boolean
            if (dist >= sightRange) {
                hasLos = false
                agent.seesPlayer = false
            } else if (agent.losCheckTimer <= 0f) {
                hasLos = maze.hasLineOfSight(agent.x, agent.z, playerX, playerZ)
                agent.seesPlayer = hasLos
                agent.losCheckTimer = 0.10f
            } else {
                hasLos = agent.seesPlayer
            }

            val heardSprint = isSprinting && dist < difficulty.jeofHearingRange
            val tooClose = dist < 4.2f

            if (hasLos) {
                anySees = true
                if (dist < spottedDist) {
                    spottedDist = dist
                    spottedNearest = agent
                }
            }

            if (hasLos || heardSprint || tooClose) {
                if (agent.state != JeofState.CHASE && alertCooldown <= 0f) {
                    audio.playAlertSting()
                    alertCooldown = 4.2f
                }
                agent.state = JeofState.CHASE
                agent.lastSeenPlayerCell = playerCell
                agent.investigateTimer = 4.8f
            } else if (agent.state == JeofState.CHASE) {
                agent.state = JeofState.INVESTIGATE
                agent.investigateTimer = 4.5f
            }

            val moveSpeed = when (agent.state) {
                JeofState.CHASE -> (difficulty.jeofChaseSpeed + escalation) * agent.profile.chaseMultiplier
                JeofState.INVESTIGATE -> (difficulty.jeofPatrolSpeed + escalation + 0.45f) * agent.profile.patrolMultiplier
                JeofState.PATROL -> (difficulty.jeofPatrolSpeed + escalation * 0.45f) * agent.profile.patrolMultiplier
            }

            val agentCell = GridCell(maze.worldToCol(agent.x), maze.worldToRow(agent.z))
            val goalCell: GridCell = when (agent.state) {
                JeofState.CHASE -> playerCell
                JeofState.INVESTIGATE -> {
                    val last = agent.lastSeenPlayerCell
                    if (last == null || agentCell == last || agent.investigateTimer <= 0f) {
                        agent.state = JeofState.PATROL
                        agent.targetCell = maze.pickRandomOpenFarFrom(agent.x, agent.z, 12f, rnd)
                        agent.targetCell
                    } else {
                        agent.investigateTimer -= dt
                        last
                    }
                }
                JeofState.PATROL -> {
                    if (agentCell == agent.targetCell || maze.isSolid(agent.targetCell.col, agent.targetCell.row)) {
                        agent.targetCell = maze.pickRandomOpenFarFrom(agent.x, agent.z, 12f, rnd)
                    }
                    agent.targetCell
                }
            }

            val targetWorldX: Float
            val targetWorldZ: Float
            if (hasLos && dist < 9.5f) {
                targetWorldX = playerX
                targetWorldZ = playerZ
            } else {
                if (agent.repathTimer <= 0f || agent.nextStepCache == null || agent.nextStepCache == agentCell) {
                    agent.nextStepCache = maze.findNextStep(agentCell, goalCell)
                    agent.repathTimer = if (agent.state == JeofState.CHASE) 0.34f else 0.56f
                }
                val next = agent.nextStepCache ?: goalCell
                targetWorldX = maze.cellCenterX(next.col)
                targetWorldZ = maze.cellCenterZ(next.row)
            }

            // Compute pursuit vector + soft separation so chasers don't collapse onto one exact pixel
            var dirX = targetWorldX - agent.x
            var dirZ = targetWorldZ - agent.z
            val dirLen = hypot(dirX, dirZ)
            if (dirLen > 0.05f) {
                dirX /= dirLen
                dirZ /= dirLen
            } else {
                dirX = 0f
                dirZ = 0f
            }

            for (other in chasers) {
                if (other === agent || !other.active) continue
                val ox = agent.x - other.x
                val oz = agent.z - other.z
                val odSq = ox * ox + oz * oz
                if (odSq in 0.0025f..4.41f) {
                    val od = kotlin.math.sqrt(odSq)
                    val push = (2.1f - od) * 0.45f
                    dirX += (ox / od) * push
                    dirZ += (oz / od) * push
                }
            }

            val finalLen = hypot(dirX, dirZ)
            if (finalLen > 0.05f) {
                val nx = agent.x + (dirX / finalLen) * moveSpeed * dt
                val nz = agent.z + (dirZ / finalLen) * moveSpeed * dt
                maze.resolveCollisionInto(nx, nz, radius = 0.45f, allowExitPass = false, out = collisionOut)
                agent.x = collisionOut[0]
                agent.z = collisionOut[1]
            }

            // Capture check -> record which exact entity caught you!
            if (allowLocalCapture && dist < 1.15f) {
                caughtByProfile = agent.profile
                phase = GamePhase.JUMPSCARE
                jumpscareTimer = 0f
                chaseMusicHoldTimer = 0f
                hudDirty = true
                audio.playJumpscare()
                return
            }
        }

        if (anySees != jeofSeesPlayer) {
            hudDirty = true
        }
        jeofDistance = nearestDist
        jeofSeesPlayer = anySees
        jeofDangerLevel = (1f - (nearestDist - 1.2f) / 14.5f).coerceIn(0f, 1f)
        threatName = (spottedNearest ?: primaryThreat)?.profile?.name ?: "JEOF"
    }

    private fun updatePickupsAndExit() {
        var collectedAny = false
        for (i in fuses.indices) {
            val fuse = fuses[i]
            if (!fuse.collected) {
                val dx = playerX - fuse.x
                val dz = playerZ - fuse.z
                if (dx * dx + dz * dz < 1.8225f) { // 1.35^2
                    collectedAny = true
                    break
                }
            }
        }
        if (collectedAny) {
            val updated = fuses.map { fuse ->
                val dx = playerX - fuse.x
                val dz = playerZ - fuse.z
                if (!fuse.collected && dx * dx + dz * dz < 1.8225f) {
                    fuse.copy(collected = true)
                } else {
                    fuse
                }
            }
            fuses = updated
            fusesCollected = updated.count { it.collected }
            hudDirty = true
            if (fusesCollected >= updated.size) {
                exitUnlocked = true
                audio.playExitUnlock()
                statusFlashText = "EXIT UNLOCKED — RUN NORTH"
                statusFlashPositive = true
                statusFlashTimer = 4.0f
            } else {
                audio.playPickup()
                statusFlashText = "FUSE $fusesCollected / ${updated.size} COLLECTED"
                statusFlashPositive = true
                statusFlashTimer = 2.4f
            }
        }

        if (exitUnlocked) {
            val dx = playerX - exitWorldX
            val dz = playerZ - exitWorldZ
            if (dx * dx + dz * dz < 5.0625f || playerZ < maze.cellSize * 0.92f) { // 2.25^2
                phase = GamePhase.ESCAPED
                hudDirty = true
                val prev = bestTimeSeconds
                if (prev == null || elapsedSeconds < prev) {
                    bestTimeSeconds = elapsedSeconds
                    isNewBest = true
                }
                audio.playEscape()
            }
        }
    }

    private fun markExplored(x: Float, z: Float) {
        val c = maze.worldToCol(x)
        val r = maze.worldToRow(z)
        for (dr in -1..1) {
            for (dc in -1..1) {
                val nr = r + dr
                val nc = c + dc
                if (nr in 0 until maze.rows && nc in 0 until maze.cols) {
                    exploredMask[nr] = exploredMask[nr] or (1L shl nc)
                }
            }
        }
    }

    fun getEffectiveYaw(): Float = synchronized(lock) {
        if (phase == GamePhase.MENU) {
            maze.menuCamYaw + 0.16f * sin(menuOrbitTime * 0.32f)
        } else if (isLookingBack) {
            playerYaw + PI.toFloat()
        } else {
            playerYaw
        }
    }

    fun snapshotHud(): GameHudState = synchronized(lock) {
        GameHudState(
            phase = phase,
            difficulty = difficulty,
            mazeSeed = maze.mazeSeed,
            elapsedSeconds = elapsedSeconds,
            bestTimeSeconds = bestTimeSeconds,
            isNewBest = isNewBest,
            fusesCollected = fusesCollected,
            totalFuses = fuses.size,
            exitUnlocked = exitUnlocked,
            stamina = stamina,
            isSprinting = inputSprintToggled || isSprinting,
            flashlightOn = flashlightOn,
            isLookingBack = isLookingBack,
            jeofDistance = jeofDistance,
            jeofDangerLevel = jeofDangerLevel,
            jeofSeesPlayer = jeofSeesPlayer,
            threatName = threatName,
            activeChaserCount = chasers.count { it.active },
            caughtByProfile = caughtByProfile,
            closestCallMeters = closestCallMeters,
            soundMuted = soundMuted,
            lookSensitivity = lookSensitivity,
            graphicsQuality = graphicsQuality,
            statusFlashText = statusFlashText,
            statusFlashIsPositive = statusFlashPositive,
            customJeofUri = customJeofUri,
            playerX = playerX,
            playerZ = playerZ,
            playerYaw = playerYaw,
            chasers = chasers.filter { it.active }.map {
                ChaserHudBlip(
                    id = it.profile.id,
                    name = it.profile.name,
                    x = it.x,
                    z = it.z,
                    distance = it.distanceToPlayer,
                    seesPlayer = it.seesPlayer,
                    state = it.state,
                )
            },
            fuses = fuses,
            exitX = exitWorldX,
            exitZ = exitWorldZ,
            exploredMask = exploredMask.copyOf(),
        )
    }
}
