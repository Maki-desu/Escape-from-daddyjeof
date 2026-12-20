package com.example.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import com.example.multiplayer.PlayerCharacterRoster
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Low-end optimized OpenGL ES 2.0 3D Backrooms Renderer:
 * - GPU static VBOs for maze walls, accent walls, floor, ceiling, and exit door
 * - Dynamic VBO for billboards (zero client-side vertex array streaming)
 * - Back-face culling enabled on opaque static geometry; alpha blending enabled only for billboards
 * - Fast squared-distance fog shader (no per-pixel pow/exp/length)
 * - Zero heap allocations inside onDrawFrame
 */
class BackroomsRenderer(
    private val context: Context,
    private val engine: GameEngine,
    private val onHudTick: (GameHudState) -> Unit,
) : GLSurfaceView.Renderer {

    private var program = 0
    private var aPositionLoc = 0
    private var aTexCoordLoc = 0
    private var aShadeLoc = 0
    private var uMvpLoc = 0
    private var uModelLoc = 0
    private var uTextureLoc = 0
    private var uFogColorLoc = 0
    private var uFogScaleLoc = 0
    private var uLightFactorLoc = 0
    private var uCamPosLoc = 0
    private var uAlphaDiscardLoc = 0
    private var uTintLoc = 0
    private var uDangerLoc = 0

    // Textures
    private var texWall = 0
    private var texWallAccent = 0
    private var texFloor = 0
    private var texCeiling = 0
    private var texExitLocked = 0
    private var texExitOpen = 0
    private var texFuse = 0
    private val texChasers = IntArray(ChaserRoster.ALL.size)
    private val texPlayers = IntArray(PlayerCharacterRoster.ALL.size)
    private val singleIdScratch = IntArray(1)
    private val spectatePoseScratch = FloatArray(3)

    private var builtMazeVersion = -1

    @Volatile
    private var pendingJeofUri: Uri? = null

    @Volatile
    private var jeofReloadNeeded = false

    // VBOs (pos xyz, uv, shade) -> 6 floats (24 bytes) per vertex
    private val strideBytes = 6 * 4
    private var wallVbo = 0
    private var wallVertCount = 0
    private var accentWallVbo = 0
    private var accentWallVertCount = 0
    private var floorVbo = 0
    private var floorVertCount = 0
    private var ceilingVbo = 0
    private var ceilingVertCount = 0
    private var exitDoorVbo = 0
    private var exitDoorVertCount = 0

    private var billboardVbo = 0
    private val billboardData = FloatArray(6 * 6)
    private lateinit var billboardBuf: FloatBuffer

    // Preallocated sorting arrays for active chasers (zero GC per frame)
    private val maxChasers = ChaserRoster.ALL.size
    private val sortedChasers = arrayOfNulls<ChaserAgent>(maxChasers)
    private val sortedDistSq = FloatArray(maxChasers)

    // Matrices
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    // Timing
    private var lastFrameNs = System.nanoTime()
    private var hudAccum = 0f

    fun requestJeofReload(uri: Uri?) {
        pendingJeofUri = uri
        jeofReloadNeeded = true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.11f, 0.095f, 0.045f, 1.0f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glCullFace(GLES20.GL_BACK)
        GLES20.glFrontFace(GLES20.GL_CCW)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        program = buildShaderProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        aShadeLoc = GLES20.glGetAttribLocation(program, "aShade")
        uMvpLoc = GLES20.glGetUniformLocation(program, "uMvp")
        uModelLoc = GLES20.glGetUniformLocation(program, "uModel")
        uTextureLoc = GLES20.glGetUniformLocation(program, "uTexture")
        uFogColorLoc = GLES20.glGetUniformLocation(program, "uFogColor")
        uFogScaleLoc = GLES20.glGetUniformLocation(program, "uFogScale")
        uLightFactorLoc = GLES20.glGetUniformLocation(program, "uLightFactor")
        uCamPosLoc = GLES20.glGetUniformLocation(program, "uCamPos")
        uAlphaDiscardLoc = GLES20.glGetUniformLocation(program, "uAlphaDiscard")
        uTintLoc = GLES20.glGetUniformLocation(program, "uTint")
        uDangerLoc = GLES20.glGetUniformLocation(program, "uDanger")

        // Static program uniforms set once
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uModelLoc, 1, false, identityMatrix, 0)
        GLES20.glUniform1i(uTextureLoc, 0)

        // Generate crisp compact Backrooms textures (256x256)
        texWall = uploadTexture(TextureGenerator.createWallpaperBitmap(isAccent = false), repeat = true)
        texWallAccent = uploadTexture(TextureGenerator.createWallpaperBitmap(isAccent = true), repeat = true)
        texFloor = uploadTexture(TextureGenerator.createCarpetBitmap(), repeat = true)
        texCeiling = uploadTexture(TextureGenerator.createCeilingBitmap(), repeat = true)
        texExitLocked = uploadTexture(TextureGenerator.createExitDoorBitmap(unlocked = false), repeat = false)
        texExitOpen = uploadTexture(TextureGenerator.createExitDoorBitmap(unlocked = true), repeat = false)
        texFuse = uploadTexture(TextureGenerator.createFuseSpriteBitmap(), repeat = false)

        ChaserRoster.ALL.forEachIndexed { idx, profile ->
            val bmp = TextureGenerator.loadChaserBitmap(context, profile, engine.customJeofUri)
            texChasers[idx] = uploadTexture(bmp, repeat = false)
        }

        // Load all 7 animated player character sprite sheets (compact JPGs, zero GIF decode lag!)
        PlayerCharacterRoster.ALL.forEachIndexed { idx, spec ->
            val bmp = BitmapFactory.decodeResource(context.resources, spec.spriteSheetRes)
            if (bmp != null) {
                texPlayers[idx] = uploadTexture(bmp, repeat = false)
            }
        }

        // Dynamic billboard VBO
        billboardBuf = allocFloatBuffer(billboardData.size)
        GLES20.glGenBuffers(1, singleIdScratch, 0)
        billboardVbo = singleIdScratch[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, billboardVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, billboardData.size * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

        rebuildMazeVbos()
        builtMazeVersion = engine.maze.version
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(projMatrix, 0, 68f, aspect, 0.14f, 44f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNs = System.nanoTime()
        val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = nowNs

        if (jeofReloadNeeded) {
            jeofReloadNeeded = false
            val lead = ChaserRoster.ALL.first()
            val newBmp = TextureGenerator.loadChaserBitmap(context, lead, pendingJeofUri)
            if (texChasers[0] != 0) {
                singleIdScratch[0] = texChasers[0]
                GLES20.glDeleteTextures(1, singleIdScratch, 0)
            }
            texChasers[0] = uploadTexture(newBmp, repeat = false)
        }

        engine.update(dt)

        if (builtMazeVersion != engine.maze.version) {
            rebuildMazeVbos()
            builtMazeVersion = engine.maze.version
        }

        // Throttle HUD updates to ~7Hz (instant push on phase/pickup/alert transitions)
        hudAccum += dt
        if (hudAccum >= 0.14f || engine.consumeHudDirty()) {
            hudAccum = 0f
            onHudTick(engine.snapshotHud())
        }

        val timeSec = if (engine.phase == GamePhase.MENU) engine.menuOrbitTime else engine.elapsedSeconds
        val danger = engine.jeofDangerLevel

        val baseFlicker = 0.96f + 0.04f * sin(timeSec * 19f) * sin(timeSec * 7.3f)
        val panicFlicker = if (danger > 0.35f) {
            val spike = sin(timeSec * 42f) * sin(timeSec * 23f)
            if (spike > 0.65f) 0.58f else 1.0f
        } else {
            1.0f
        }
        val lightLevel = (baseFlicker * panicFlicker) * (if (engine.flashlightOn || engine.phase == GamePhase.MENU) 1.06f else 0.72f)

        val fogR = 0.36f + danger * 0.24f
        val fogG = 0.31f - danger * 0.19f
        val fogB = 0.12f - danger * 0.08f
        // Precompute inverse squared fog range (matches previous look without per-pixel pow/exp)
        val fogRange = when {
            engine.phase == GamePhase.MENU -> 26f
            engine.flashlightOn -> (22.5f - danger * 5.2f).coerceAtLeast(13f)
            else -> (14.5f - danger * 3.0f).coerceAtLeast(9.5f)
        }
        val fogScale = 1.0f / (fogRange * fogRange)

        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT or GLES20.GL_COLOR_BUFFER_BIT)

        val camX: Float
        val camY: Float
        val camZ: Float
        val yaw: Float
        val pitch: Float

        if (engine.phase == GamePhase.MENU) {
            val m = engine.maze
            camX = m.cellCenterX(m.menuCamCell.col) + cos(timeSec * 0.25f) * 0.4f
            camY = 1.68f + sin(timeSec * 0.85f) * 0.045f
            camZ = m.cellCenterZ(m.menuCamCell.row) + sin(timeSec * 0.28f) * 0.4f
            yaw = engine.getEffectiveYaw()
            pitch = 0.01f
        } else if (engine.getSpectatePoseInto(spectatePoseScratch)) {
            camX = spectatePoseScratch[0]
            camY = 1.62f + sin(timeSec * 1.4f) * 0.02f
            camZ = spectatePoseScratch[1]
            yaw = spectatePoseScratch[2]
            pitch = 0f
        } else {
            val shakeAmt = engine.cameraShake
            val sx = if (shakeAmt > 0f) sin(timeSec * 67f) * shakeAmt else 0f
            val sy = if (shakeAmt > 0f) cos(timeSec * 53f) * shakeAmt else 0f
            camX = engine.playerX + sx
            camY = engine.eyeHeight + sy
            camZ = engine.playerZ
            yaw = engine.getEffectiveYaw()
            pitch = if (engine.isLookingBack) -engine.playerPitch * 0.5f else engine.playerPitch
        }

        val cosPitch = cos(pitch)
        val fx = sin(yaw) * cosPitch
        val fy = sin(pitch)
        val fz = -cos(yaw) * cosPitch
        Matrix.setLookAtM(
            viewMatrix, 0,
            camX, camY, camZ,
            camX + fx, camY + fy, camZ + fz,
            0f, 1f, 0f,
        )
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvpLoc, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(uFogColorLoc, fogR, fogG, fogB)
        GLES20.glUniform1f(uFogScaleLoc, fogScale)
        GLES20.glUniform1f(uLightFactorLoc, lightLevel)
        GLES20.glUniform3f(uCamPosLoc, camX, camY, camZ)
        GLES20.glUniform1f(uAlphaDiscardLoc, 0f)
        GLES20.glUniform3f(uTintLoc, 1f, 1f, 1f)
        GLES20.glUniform1f(uDangerLoc, if (engine.phase == GamePhase.MENU) 0f else danger)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)
        GLES20.glEnableVertexAttribArray(aShadeLoc)

        // Opaque pass: draw occluders (walls) first so hardware Early-Z skips hidden floor/ceiling pixels!
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)

        drawVboBatch(wallVbo, wallVertCount, texWall)
        drawVboBatch(accentWallVbo, accentWallVertCount, texWallAccent)

        GLES20.glUniform1f(uLightFactorLoc, if (engine.exitUnlocked) 1.42f else 0.94f)
        drawVboBatch(exitDoorVbo, exitDoorVertCount, if (engine.exitUnlocked) texExitOpen else texExitLocked)

        GLES20.glUniform1f(uLightFactorLoc, lightLevel)
        drawVboBatch(floorVbo, floorVertCount, texFloor)
        drawVboBatch(ceilingVbo, ceilingVertCount, texCeiling)

        // Billboard pass: blending ON, cull OFF
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glUniform1f(uAlphaDiscardLoc, 0.08f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, billboardVbo)
        GLES20.glVertexAttribPointer(aPositionLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 0)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, strideBytes, 3 * 4)
        GLES20.glVertexAttribPointer(aShadeLoc, 1, GLES20.GL_FLOAT, false, strideBytes, 5 * 4)

        // Fuses
        GLES20.glUniform1f(uLightFactorLoc, 1.35f)
        val fuses = engine.fuses
        for (i in fuses.indices) {
            val fuse = fuses[i]
            if (fuse.collected) continue
            val bob = sin(timeSec * 3.8f + fuse.id * 1.9f) * 0.16f
            drawBillboard(
                bx = fuse.x,
                by = 1.18f + bob,
                bz = fuse.z,
                camX = camX,
                camZ = camZ,
                halfW = 0.56f,
                halfH = 0.56f,
                tilt = sin(timeSec * 2.1f + fuse.id) * 0.06f,
                texId = texFuse,
                tintG = 1f,
                tintB = 1f,
            )
        }

        // Gather & insertion-sort active chasers far-to-near (zero allocations)
        var visibleCount = 0
        val chasers = engine.chasers
        for (i in chasers.indices) {
            val agent = chasers[i]
            if (!agent.active) continue
            val dx = agent.x - camX
            val dz = agent.z - camZ
            val dSq = dx * dx + dz * dz
            // Skip drawing chasers far behind fog
            if (dSq > fogRange * fogRange * 1.25f) continue

            var insertAt = visibleCount
            while (insertAt > 0 && sortedDistSq[insertAt - 1] < dSq) {
                sortedChasers[insertAt] = sortedChasers[insertAt - 1]
                sortedDistSq[insertAt] = sortedDistSq[insertAt - 1]
                insertAt--
            }
            sortedChasers[insertAt] = agent
            sortedDistSq[insertAt] = dSq
            visibleCount++
        }

        for (i in 0 until visibleCount) {
            val agent = sortedChasers[i] ?: continue
            val p = agent.profile
            val d = sqrt(sortedDistSq[i])
            val localDanger = (1f - (d - 1.2f) / 14f).coerceIn(0f, 1f)
            val jitter = (if (localDanger > 0.35f) (localDanger - 0.35f) * 0.11f else 0.015f) * p.jitterScale
            val shiftX = sin(timeSec * 41f + p.id * 7.1f) * jitter
            val bob = abs(sin(timeSec * p.bobSpeed + p.id * 2.3f)) * (if (p.isCutout) 0.18f else 0.10f)
            val chaseScale = 1.0f + if (agent.state == JeofState.CHASE) 0.06f else 0f
            val tintG = (1f - localDanger * 0.22f).coerceIn(0.68f, 1f)
            val tintB = (1f - localDanger * 0.26f).coerceIn(0.62f, 1f)
            GLES20.glUniform1f(uLightFactorLoc, 1.18f + localDanger * 0.30f)

            drawBillboard(
                bx = agent.x + shiftX,
                by = 1.38f + bob,
                bz = agent.z,
                camX = camX,
                camZ = camZ,
                halfW = p.widthScale * chaseScale,
                halfH = p.heightScale * chaseScale,
                tilt = sin(timeSec * 6.5f + p.id) * (0.04f + localDanger * 0.06f) * p.jitterScale,
                texId = texChasers[p.id],
                tintG = tintG,
                tintB = tintB,
            )
            sortedChasers[i] = null
        }

        // Animated multiplayer teammate billboards (all 7 user GIF sprite sheets!)
        if (engine.multiplayerActive) {
            val remotes = engine.getRemotePlayersSnapshot()
            val animMs = (timeSec * 1000f).toLong()
            val fogSq = fogRange * fogRange * 1.25f
            for (i in remotes.indices) {
                val rp = remotes[i]
                if (!rp.alive || rp.escaped) continue
                val dx = rp.x - camX
                val dz = rp.z - camZ
                val dSq = dx * dx + dz * dz
                if (dSq < 0.36f || dSq > fogSq) continue // skip teammate whose eye we are spectating from

                val spec = PlayerCharacterRoster.byId(rp.characterId)
                val texId = texPlayers[spec.id]
                if (texId == 0) continue
                val frame = spec.frameIndexAt(animMs + i * 170L)
                val col = frame % spec.cols
                val row = frame / spec.cols
                val u0 = col.toFloat() / spec.cols.toFloat()
                val u1 = (col + 1).toFloat() / spec.cols.toFloat()
                val v0 = row.toFloat() / spec.rows.toFloat()
                val v1 = (row + 1).toFloat() / spec.rows.toFloat()

                val talkPulse = if (rp.speaking) 0.09f + sin(timeSec * 16f) * 0.04f else 0f
                val bob = sin(timeSec * 5.2f + i * 2.1f) * 0.05f
                GLES20.glUniform1f(uLightFactorLoc, if (rp.speaking) 1.55f else 1.15f)
                drawBillboardUv(
                    bx = rp.x,
                    by = 1.26f + bob,
                    bz = rp.z,
                    camX = camX,
                    camZ = camZ,
                    halfW = 0.72f + talkPulse,
                    halfH = 0.88f + talkPulse,
                    tilt = if (rp.speaking) sin(timeSec * 12f) * 0.04f else 0f,
                    texId = texId,
                    u0 = u0,
                    u1 = u1,
                    v0 = v0,
                    v1 = v1,
                    tintR = if (rp.speaking) 0.85f else 1f,
                    tintG = 1f,
                    tintB = if (rp.speaking) 0.90f else 1f,
                )
            }
        }

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun drawVboBatch(vboId: Int, vertCount: Int, texId: Int) {
        if (vboId == 0 || vertCount <= 0) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId)
        GLES20.glVertexAttribPointer(aPositionLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 0)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, strideBytes, 3 * 4)
        GLES20.glVertexAttribPointer(aShadeLoc, 1, GLES20.GL_FLOAT, false, strideBytes, 5 * 4)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount)
    }

    private fun drawBillboard(
        bx: Float,
        by: Float,
        bz: Float,
        camX: Float,
        camZ: Float,
        halfW: Float,
        halfH: Float,
        tilt: Float,
        texId: Int,
        tintG: Float,
        tintB: Float,
    ) = drawBillboardUv(bx, by, bz, camX, camZ, halfW, halfH, tilt, texId, 0f, 1f, 0f, 1f, 1f, tintG, tintB)

    private fun drawBillboardUv(
        bx: Float,
        by: Float,
        bz: Float,
        camX: Float,
        camZ: Float,
        halfW: Float,
        halfH: Float,
        tilt: Float,
        texId: Int,
        u0: Float,
        u1: Float,
        v0: Float,
        v1: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
    ) {
        val dx = camX - bx
        val dz = camZ - bz
        val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
        val rx = dz / len
        val rz = -dx / len

        val lx = bx - rx * halfW
        val lz = bz - rz * halfW
        val rix = bx + rx * halfW
        val riz = bz + rz * halfW
        val topTilt = tilt * halfW
        val bot = by - halfH
        val top = by + halfH

        val d = billboardData
        writeVert(d, 0, lx, bot, lz, u0, v1, 1.0f)
        writeVert(d, 6, rix, bot, riz, u1, v1, 1.0f)
        writeVert(d, 12, rix + rx * topTilt, top, riz + rz * topTilt, u1, v0, 1.0f)
        writeVert(d, 18, lx, bot, lz, u0, v1, 1.0f)
        writeVert(d, 24, rix + rx * topTilt, top, riz + rz * topTilt, u1, v0, 1.0f)
        writeVert(d, 30, lx + rx * topTilt, top, lz + rz * topTilt, u0, v0, 1.0f)

        billboardBuf.position(0)
        billboardBuf.put(d)
        billboardBuf.position(0)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, d.size * 4, billboardBuf)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform3f(uTintLoc, tintR, tintG, tintB)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glUniform3f(uTintLoc, 1f, 1f, 1f)
    }

    private fun writeVert(arr: FloatArray, offset: Int, x: Float, y: Float, z: Float, u: Float, v: Float, shade: Float) {
        arr[offset] = x
        arr[offset + 1] = y
        arr[offset + 2] = z
        arr[offset + 3] = u
        arr[offset + 4] = v
        arr[offset + 5] = shade
    }

    private fun deleteVbo(vboId: Int) {
        if (vboId != 0) {
            singleIdScratch[0] = vboId
            GLES20.glDeleteBuffers(1, singleIdScratch, 0)
        }
    }

    private fun rebuildMazeVbos() {
        deleteVbo(wallVbo)
        deleteVbo(accentWallVbo)
        deleteVbo(floorVbo)
        deleteVbo(ceilingVbo)
        deleteVbo(exitDoorVbo)

        val m = engine.maze
        val s = m.cellSize
        val h = m.wallHeight

        val wallList = ArrayList<Float>(16384)
        val accentList = ArrayList<Float>(4096)
        val floorList = ArrayList<Float>(8192)
        val ceilList = ArrayList<Float>(8192)
        val exitList = ArrayList<Float>(256)

        fun pushVert(list: ArrayList<Float>, x: Float, y: Float, z: Float, u: Float, v: Float, shade: Float) {
            list.add(x)
            list.add(y)
            list.add(z)
            list.add(u)
            list.add(v)
            list.add(shade)
        }

        fun pushQuad(
            list: ArrayList<Float>,
            x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
            x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
            x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
            x3: Float, y3: Float, z3: Float, u3: Float, v3: Float,
            shade: Float,
        ) {
            pushVert(list, x0, y0, z0, u0, v0, shade)
            pushVert(list, x1, y1, z1, u1, v1, shade)
            pushVert(list, x2, y2, z2, u2, v2, shade)
            pushVert(list, x0, y0, z0, u0, v0, shade)
            pushVert(list, x2, y2, z2, u2, v2, shade)
            pushVert(list, x3, y3, z3, u3, v3, shade)
        }

        for (r in 0 until m.rows) {
            for (c in 0 until m.cols) {
                val tile = m.tileAt(c, r)
                val x0 = c * s
                val x1 = (c + 1) * s
                val z0 = r * s
                val z1 = (r + 1) * s

                if (tile == 0) {
                    pushQuad(
                        floorList,
                        x0, 0f, z1, 0f, 1f,
                        x1, 0f, z1, 1f, 1f,
                        x1, 0f, z0, 1f, 0f,
                        x0, 0f, z0, 0f, 0f,
                        shade = 0.88f,
                    )
                    pushQuad(
                        ceilList,
                        x0, h, z0, 0f, 0f,
                        x1, h, z0, 1f, 0f,
                        x1, h, z1, 1f, 1f,
                        x0, h, z1, 0f, 1f,
                        shade = 1.04f,
                    )
                } else {
                    val target = when (tile) {
                        2 -> accentList
                        3 -> exitList
                        else -> wallList
                    }
                    if (r + 1 < m.rows && !m.isSolid(c, r + 1)) {
                        pushQuad(
                            target,
                            x0, 0f, z1, 0f, 1f,
                            x1, 0f, z1, 1f, 1f,
                            x1, h, z1, 1f, 0f,
                            x0, h, z1, 0f, 0f,
                            shade = 0.96f,
                        )
                    }
                    if (r - 1 >= 0 && !m.isSolid(c, r - 1)) {
                        pushQuad(
                            target,
                            x1, 0f, z0, 0f, 1f,
                            x0, 0f, z0, 1f, 1f,
                            x0, h, z0, 1f, 0f,
                            x1, h, z0, 0f, 0f,
                            shade = 0.90f,
                        )
                    }
                    if (c + 1 < m.cols && !m.isSolid(c + 1, r)) {
                        pushQuad(
                            target,
                            x1, 0f, z1, 0f, 1f,
                            x1, 0f, z0, 1f, 1f,
                            x1, h, z0, 1f, 0f,
                            x1, h, z1, 0f, 0f,
                            shade = 0.80f,
                        )
                    }
                    if (c - 1 >= 0 && !m.isSolid(c - 1, r)) {
                        pushQuad(
                            target,
                            x0, 0f, z0, 0f, 1f,
                            x0, 0f, z1, 1f, 1f,
                            x0, h, z1, 1f, 0f,
                            x0, h, z0, 0f, 0f,
                            shade = 0.84f,
                        )
                    }
                }
            }
        }

        wallVbo = uploadStaticVbo(wallList)
        wallVertCount = wallList.size / 6
        accentWallVbo = uploadStaticVbo(accentList)
        accentWallVertCount = accentList.size / 6
        floorVbo = uploadStaticVbo(floorList)
        floorVertCount = floorList.size / 6
        ceilingVbo = uploadStaticVbo(ceilList)
        ceilingVertCount = ceilList.size / 6
        exitDoorVbo = uploadStaticVbo(exitList)
        exitDoorVertCount = exitList.size / 6
    }

    private fun uploadStaticVbo(data: List<Float>): Int {
        if (data.isEmpty()) return 0
        val fb = allocFloatBuffer(data.size)
        for (i in data.indices) fb.put(data[i])
        fb.position(0)
        GLES20.glGenBuffers(1, singleIdScratch, 0)
        val vbo = singleIdScratch[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, fb, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        return vbo
    }

    private fun allocFloatBuffer(floatCount: Int): FloatBuffer =
        ByteBuffer.allocateDirect(floatCount * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    private fun uploadTexture(bitmap: Bitmap, repeat: Boolean): Int {
        GLES20.glGenTextures(1, singleIdScratch, 0)
        val id = singleIdScratch[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        // Bilinear mipmaps run noticeably faster on budget mobile GPUs than trilinear
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val wrap = if (repeat) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        bitmap.recycle()
        return id
    }

    private fun buildShaderProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPosition;
            attribute vec2 aTexCoord;
            attribute float aShade;
            varying vec2 vTexCoord;
            varying vec3 vWorldPos;
            varying vec3 vClipPos;
            varying float vShade;
            void main() {
                vec4 worldPos = uModel * vec4(aPosition, 1.0);
                vWorldPos = worldPos.xyz;
                vTexCoord = aTexCoord;
                vShade = aShade;
                vec4 clip = uMvp * worldPos;
                vClipPos = clip.xyw;
                gl_Position = clip;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform lowp vec3 uFogColor;
            uniform float uFogScale;
            uniform lowp float uLightFactor;
            uniform vec3 uCamPos;
            uniform lowp float uAlphaDiscard;
            uniform lowp vec3 uTint;
            uniform lowp float uDanger;
            varying vec2 vTexCoord;
            varying vec3 vWorldPos;
            varying vec3 vClipPos;
            varying lowp float vShade;
            void main() {
                lowp vec4 tex = texture2D(uTexture, vTexCoord);
                if (tex.a < uAlphaDiscard) discard;
                vec3 diff = vWorldPos - uCamPos;
                float distSq = dot(diff, diff);
                float fogBase = clamp(1.0 - distSq * uFogScale, 0.0, 1.0);
                lowp float fogFactor = fogBase * fogBase;
                lowp float nearGlow = 1.0 + clamp(1.0 - distSq * 0.023, 0.0, 1.0) * 0.24;
                lowp vec3 lit = tex.rgb * uTint * vShade * uLightFactor * nearGlow;
                lowp vec3 col = mix(uFogColor, lit, fogFactor);
                // Screen vignette + danger edge pulse baked right into shader (zero Compose overdraw!)
                vec2 ndc = vClipPos.xy / max(vClipPos.z, 0.001);
                lowp float edge = clamp(dot(ndc, ndc) * 0.42, 0.0, 0.72);
                col *= (1.0 - edge * 0.55);
                col = mix(col, vec3(0.72, 0.06, 0.06), edge * uDanger * 0.85);
                gl_FragColor = vec4(col, tex.a);
            }
        """
    }
}
