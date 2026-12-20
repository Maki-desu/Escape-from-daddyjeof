package com.example.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import com.example.R
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Low-latency, zero-stall audio controller for Escape from Jeof:
 * - Equal-power crossfade between user-supplied Lobby and Chase MP3 BGMs
 * - Pre-allocated reusable static AudioTracks played on a dedicated background SFX thread
 *   (eliminates the severe GL-thread stutter caused by creating AudioTracks per footstep)
 */
class ProceduralAudio(context: Context) {
    private val appContext = context.applicationContext
    private val sampleRate = 22050

    private val musicAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val sfxAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val sfxExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BackroomsSfx").apply { isDaemon = true }
    }

    private val bgmLock = Any()

    @Volatile
    private var muted = false

    @Volatile
    private var started = false

    @Volatile
    private var lifecyclePaused = false

    @Volatile
    private var targetChase = false

    @Volatile
    private var targetMasterGain = 1.0f

    @Volatile
    private var resetChasePending = false

    private var lobbyPlayer: MediaPlayer? = null
    private var chasePlayer: MediaPlayer? = null
    private var crossfadeThread: Thread? = null

    // Pre-allocated static SFX tracks (zero allocations / IPC stalls during gameplay)
    private var sfxInitialized = false
    private var stepTrackWalk: AudioTrack? = null
    private var stepTrackSprint: AudioTrack? = null
    private var pickupTrack: AudioTrack? = null
    private var exitUnlockTrack: AudioTrack? = null
    private var alertTrack: AudioTrack? = null
    private var jumpscareTrack: AudioTrack? = null
    private var escapeTrack: AudioTrack? = null

    init {
        sfxExecutor.execute { initSfxTracks() }
    }

    private fun initSfxTracks() {
        if (sfxInitialized) return
        sfxInitialized = true
        stepTrackWalk = createStaticTrack(buildFootstepClip(), 0.94f)
        stepTrackSprint = createStaticTrack(buildFootstepClip(), 1.18f)
        pickupTrack = createStaticTrack(buildPickupClip(), 1.0f)
        exitUnlockTrack = createStaticTrack(buildExitUnlockClip(), 1.0f)
        alertTrack = createStaticTrack(buildAlertClip(), 1.0f)
        jumpscareTrack = createStaticTrack(buildJumpscareClip(), 1.0f)
        escapeTrack = createStaticTrack(buildEscapeClip(), 1.0f)
    }

    private fun createStaticTrack(data: ShortArray, pitchMultiplier: Float): AudioTrack? {
        return try {
            val byteSize = data.size * 2
            val track = AudioTrack.Builder()
                .setAudioAttributes(sfxAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate((sampleRate * pitchMultiplier).toInt().coerceIn(8000, 48000))
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(byteSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(data, 0, data.size)
            track
        } catch (_: Exception) {
            null
        }
    }

    private fun triggerTrack(track: AudioTrack?, volume: Float) {
        if (muted || track == null) return
        sfxExecutor.execute {
            if (muted) return@execute
            try {
                track.pause()
                track.setPlaybackHeadPosition(0)
                track.setVolume(volume)
                track.play()
            } catch (_: Exception) {
            }
        }
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        if (isMuted) {
            synchronized(bgmLock) {
                safeSetVolume(lobbyPlayer, 0f)
                safeSetVolume(chasePlayer, 0f)
            }
        }
    }

    fun setBgmState(chase: Boolean, masterGain: Float) {
        targetChase = chase
        targetMasterGain = masterGain.coerceIn(0f, 1f)
    }

    fun resetChaseTrackForNewRun() {
        resetChasePending = true
    }

    fun startAmbient() {
        lifecyclePaused = false
        if (started) return
        started = true

        crossfadeThread = Thread({
            synchronized(bgmLock) {
                if (lobbyPlayer == null) {
                    lobbyPlayer = createLoopingPlayer(R.raw.bgm_lobby)
                }
                if (chasePlayer == null) {
                    chasePlayer = createLoopingPlayer(R.raw.bgm_chase)
                }
            }

            var chaseMix = if (targetChase) 1f else 0f
            var currentMaster = 0f
            var lastLobbyVol = -1f
            var lastChaseVol = -1f
            var lastTickNs = System.nanoTime()

            while (started) {
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastTickNs) / 1_000_000_000f).coerceIn(0.01f, 0.14f)
                lastTickNs = nowNs

                if (lifecyclePaused) {
                    synchronized(bgmLock) {
                        pauseQuietly(lobbyPlayer)
                        pauseQuietly(chasePlayer)
                    }
                    try {
                        Thread.sleep(120)
                    } catch (_: InterruptedException) {
                        break
                    }
                    lastTickNs = System.nanoTime()
                    continue
                }

                if (resetChasePending) {
                    resetChasePending = false
                    synchronized(bgmLock) {
                        seekToZeroQuietly(chasePlayer)
                    }
                }

                val chaseGoal = if (targetChase) 1f else 0f
                val mixRate = if (chaseGoal > chaseMix) dt / 0.65f else dt / 1.60f
                chaseMix = approach(chaseMix, chaseGoal, mixRate)

                val masterGoal = if (muted) 0f else targetMasterGain
                val masterRate = if (muted) 1f else dt / 0.45f
                currentMaster = approach(currentMaster, masterGoal, masterRate)

                val angle = chaseMix * (PI.toFloat() * 0.5f)
                val lobbyVol = (cos(angle) * currentMaster * MAX_LOBBY_VOLUME).coerceIn(0f, 1f)
                val chaseVol = (sin(angle) * currentMaster * MAX_CHASE_VOLUME).coerceIn(0f, 1f)

                synchronized(bgmLock) {
                    val lp = lobbyPlayer
                    val cp = chasePlayer

                    if (lobbyVol > 0.004f || (!targetChase && currentMaster > 0.004f)) {
                        ensurePlaying(lp)
                    } else if (chaseMix > 0.995f || muted || currentMaster <= 0.002f) {
                        pauseQuietly(lp)
                    }

                    if (chaseVol > 0.004f || (targetChase && currentMaster > 0.004f)) {
                        ensurePlaying(cp)
                    } else if (chaseMix < 0.005f || muted || currentMaster <= 0.002f) {
                        pauseQuietly(cp)
                    }

                    if (abs(lobbyVol - lastLobbyVol) > 0.006f) {
                        safeSetVolume(lp, lobbyVol)
                        lastLobbyVol = lobbyVol
                    }
                    if (abs(chaseVol - lastChaseVol) > 0.006f) {
                        safeSetVolume(cp, chaseVol)
                        lastChaseVol = chaseVol
                    }
                }

                try {
                    Thread.sleep(60)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "BackroomsBgm").apply {
            isDaemon = true
            start()
        }
    }

    fun onAppPause() {
        lifecyclePaused = true
        synchronized(bgmLock) {
            pauseQuietly(lobbyPlayer)
            pauseQuietly(chasePlayer)
        }
    }

    fun onAppResume() {
        lifecyclePaused = false
        if (!started) {
            startAmbient()
        }
    }

    fun playFootstep(sprinting: Boolean) {
        if (sprinting) {
            triggerTrack(stepTrackSprint, 0.28f)
        } else {
            triggerTrack(stepTrackWalk, 0.16f)
        }
    }

    fun playPickup() {
        triggerTrack(pickupTrack, 0.58f)
    }

    fun playExitUnlock() {
        triggerTrack(exitUnlockTrack, 0.68f)
    }

    fun playAlertSting() {
        triggerTrack(alertTrack, 0.48f)
    }

    fun playJumpscare() {
        triggerTrack(jumpscareTrack, 0.94f)
    }

    fun playEscape() {
        triggerTrack(escapeTrack, 0.72f)
    }

    private fun createLoopingPlayer(resId: Int): MediaPlayer? {
        return try {
            val afd = appContext.resources.openRawResourceFd(resId) ?: return null
            val mp = MediaPlayer()
            afd.use {
                mp.setAudioAttributes(musicAttributes)
                mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                mp.isLooping = true
                mp.setVolume(0f, 0f)
                mp.prepare()
            }
            mp
        } catch (_: Exception) {
            null
        }
    }

    private fun ensurePlaying(mp: MediaPlayer?) {
        if (mp == null) return
        try {
            if (!mp.isPlaying) {
                mp.start()
            }
        } catch (_: Exception) {
        }
    }

    private fun pauseQuietly(mp: MediaPlayer?) {
        if (mp == null) return
        try {
            if (mp.isPlaying) {
                mp.pause()
            }
        } catch (_: Exception) {
        }
    }

    private fun seekToZeroQuietly(mp: MediaPlayer?) {
        if (mp == null) return
        try {
            mp.seekTo(0)
        } catch (_: Exception) {
        }
    }

    private fun safeSetVolume(mp: MediaPlayer?, vol: Float) {
        if (mp == null) return
        try {
            mp.setVolume(vol, vol)
        } catch (_: Exception) {
        }
    }

    private fun approach(current: Float, target: Float, step: Float): Float {
        return when {
            current < target -> (current + step).coerceAtMost(target)
            current > target -> (current - step).coerceAtLeast(target)
            else -> current
        }
    }

    fun stopAll() {
        started = false
        crossfadeThread?.interrupt()
        crossfadeThread = null
        synchronized(bgmLock) {
            try {
                lobbyPlayer?.stop()
            } catch (_: Exception) {
            }
            try {
                lobbyPlayer?.release()
            } catch (_: Exception) {
            }
            lobbyPlayer = null

            try {
                chasePlayer?.stop()
            } catch (_: Exception) {
            }
            try {
                chasePlayer?.release()
            } catch (_: Exception) {
            }
            chasePlayer = null
        }
        sfxExecutor.execute {
            listOf(
                stepTrackWalk,
                stepTrackSprint,
                pickupTrack,
                exitUnlockTrack,
                alertTrack,
                jumpscareTrack,
                escapeTrack,
            ).forEach { t ->
                try {
                    t?.release()
                } catch (_: Exception) {
                }
            }
            stepTrackWalk = null
            stepTrackSprint = null
            pickupTrack = null
            exitUnlockTrack = null
            alertTrack = null
            jumpscareTrack = null
            escapeTrack = null
        }
        sfxExecutor.shutdown()
    }

    private fun buildFootstepClip(): ShortArray {
        val len = (sampleRate * 0.085).toInt()
        val rnd = Random(101)
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 48.0)
            val thump = sin(2.0 * PI * 92.0 * t) * 0.65
            val carpet = (rnd.nextFloat() * 2f - 1f) * 0.45
            ((thump + carpet) * env * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun buildPickupClip(): ShortArray {
        val len = (sampleRate * 0.36).toInt()
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 7.5)
            val f = if (t < 0.10) 660.0 else if (t < 0.20) 880.0 else 1175.0
            val s = (sin(2.0 * PI * f * t) * 0.7 + sin(4.0 * PI * f * t) * 0.25) * env
            (s * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun buildExitUnlockClip(): ShortArray {
        val len = (sampleRate * 0.75).toInt()
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 3.8)
            val chord = sin(2.0 * PI * 523.25 * t) * 0.35 +
                sin(2.0 * PI * 659.25 * t) * 0.35 +
                sin(2.0 * PI * 783.99 * t) * 0.30
            (chord * env * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun buildAlertClip(): ShortArray {
        val len = (sampleRate * 0.42).toInt()
        val rnd = Random(999)
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 4.5)
            val sweep = 180.0 + t * 520.0
            val screech = sin(2.0 * PI * sweep * t) * 0.45 +
                sin(2.0 * PI * (sweep * 1.41) * t) * 0.35 +
                (rnd.nextFloat() * 2f - 1f) * 0.20
            (screech * env * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun buildJumpscareClip(): ShortArray {
        val len = (sampleRate * 0.85).toInt()
        val rnd = Random(666)
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 2.6)
            val slam = sin(2.0 * PI * (120.0 - t * 65.0) * t) * 0.55
            val shriek = sin(2.0 * PI * 420.0 * t + sin(2.0 * PI * 32.0 * t) * 4.0) * 0.40
            val staticNoise = (rnd.nextFloat() * 2f - 1f) * 0.55
            ((slam + shriek + staticNoise) * env * 0.85 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun buildEscapeClip(): ShortArray {
        val len = (sampleRate * 1.0).toInt()
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 2.3)
            val arp = when {
                t < 0.14 -> 523.25
                t < 0.28 -> 659.25
                t < 0.42 -> 783.99
                else -> 1046.5
            }
            val s = (sin(2.0 * PI * arp * t) * 0.55 + sin(2.0 * PI * 523.25 * t) * 0.25) * env
            (s * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    companion object {
        private const val MAX_LOBBY_VOLUME = 0.78f
        private const val MAX_CHASE_VOLUME = 0.88f
    }
}
