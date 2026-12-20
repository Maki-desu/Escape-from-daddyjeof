package com.example.multiplayer

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.game.BackroomsMaze
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Low-bandwidth, low-latency Proximity Voice Chat engine using:
 * - AudioRecord at 8 kHz mono PCM16 with RMS Voice Activity Detection (silence sends 0 packets)
 * - ITU-T G.711 mu-law compression (~2.2 KB per 280ms chunk -> ~3 KB base64)
 * - Distance-faded playback (0m..22m) with subtle Backrooms wall-occlusion muffling
 */
class ProximityVoiceManager(
    private val context: Context,
    private val maze: BackroomsMaze,
    private val onSendPacket: (seq: Int, pcmMulawB64: String, x: Float, z: Float) -> Unit,
    private val onLocalSpeakingChanged: (Boolean) -> Unit,
    private val onNearbySpeakersChanged: (List<NearbySpeakerInfo>) -> Unit,
) {
    private val recordingActive = AtomicBoolean(false)
    private val mutedSpeaker = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(0)

    private var recordThread: Thread? = null
    private val playbackExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ProximityVoicePlay").apply { isDaemon = true }
    }

    private val tracks = ConcurrentHashMap<String, AudioTrack>()
    private val lastSeqByUid = ConcurrentHashMap<String, Int>()
    private val activeSpeakerUntilMs = ConcurrentHashMap<String, NearbySpeakerInfo>()
    private val activeSpeakerExpiryMs = ConcurrentHashMap<String, Long>()

    @Volatile private var listenerX: Float = 0f
    @Volatile private var listenerZ: Float = 0f
    @Volatile private var senderX: Float = 0f
    @Volatile private var senderZ: Float = 0f
    @Volatile private var myUid: String? = null
    @Volatile private var nameLookup: (String) -> String = { "Teammate" }

    private var lastSpeakingFlag = false
    private var lastSpeakerBroadcastMs = 0L

    fun configureSession(uid: String?, displayNameLookup: (String) -> String) {
        myUid = uid
        nameLookup = displayNameLookup
        lastSeqByUid.clear()
        activeSpeakerUntilMs.clear()
        activeSpeakerExpiryMs.clear()
    }

    fun updatePositions(
        localX: Float,
        localZ: Float,
        listenX: Float,
        listenZ: Float,
    ) {
        senderX = localX
        senderZ = localZ
        listenerX = listenX
        listenerZ = listenZ
        pruneSpeakersIfNeeded()
    }

    fun setSpeakerMuted(muted: Boolean) {
        mutedSpeaker.set(muted)
        if (muted) {
            playbackExecutor.execute {
                tracks.values.forEach { runCatching { it.pause(); it.flush() } }
            }
        }
    }

    fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun startMic(): Boolean {
        if (!hasRecordPermission()) return false
        if (recordingActive.getAndSet(true)) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            recordingActive.set(false)
            return false
        }

        val bufferBytes = maxOf(minBuf * 2, CHUNK_SAMPLES * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (e: Exception) {
            Log.w("ProximityVoice", "AudioRecord init failed: ${e.message}")
            recordingActive.set(false)
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            recordingActive.set(false)
            return false
        }

        recordThread = Thread({
            val pcmBuf = ShortArray(CHUNK_SAMPLES)
            val mulawBuf = ByteArray(CHUNK_SAMPLES)
            var hangoverMs = 0L

            try {
                recorder.startRecording()
                while (recordingActive.get()) {
                    var filled = 0
                    while (filled < CHUNK_SAMPLES && recordingActive.get()) {
                        val read = recorder.read(pcmBuf, filled, CHUNK_SAMPLES - filled)
                        if (read > 0) {
                            filled += read
                        } else if (read < 0) {
                            break
                        }
                    }
                    if (filled < CHUNK_SAMPLES / 2 || !recordingActive.get()) continue

                    // RMS energy calculation for Voice Activity Detection
                    var sumSq = 0.0
                    for (i in 0 until filled) {
                        val s = pcmBuf[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / filled)
                    val isSpeechNow = rms >= VAD_RMS_THRESHOLD
                    val chunkMs = (filled * 1000L) / SAMPLE_RATE
                    if (isSpeechNow) {
                        hangoverMs = HANGOVER_DURATION_MS
                    } else if (hangoverMs > 0L) {
                        hangoverMs -= chunkMs
                    }

                    val speaking = isSpeechNow || hangoverMs > 0L
                    if (speaking != lastSpeakingFlag) {
                        lastSpeakingFlag = speaking
                        onLocalSpeakingChanged(speaking)
                    }

                    if (speaking) {
                        for (i in 0 until filled) {
                            mulawBuf[i] = linearToMulaw(pcmBuf[i])
                        }
                        val b64 = Base64.encodeToString(mulawBuf, 0, filled, Base64.NO_WRAP)
                        val seq = seqCounter.incrementAndGet()
                        onSendPacket(seq, b64, senderX, senderZ)
                    }
                }
            } catch (e: Exception) {
                Log.w("ProximityVoice", "Capture loop stopped: ${e.message}")
            } finally {
                if (lastSpeakingFlag) {
                    lastSpeakingFlag = false
                    onLocalSpeakingChanged(false)
                }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }, "ProximityVoiceRec").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stopMic() {
        recordingActive.set(false)
        recordThread = null
        if (lastSpeakingFlag) {
            lastSpeakingFlag = false
            onLocalSpeakingChanged(false)
        }
    }

    fun handleIncomingPacket(packet: VoicePacketDoc) {
        val localUid = myUid
        if (packet.uid.isBlank() || packet.uid == localUid) return
        if (packet.pcmMulawB64.isEmpty()) return

        val prevSeq = lastSeqByUid[packet.uid]
        if (prevSeq != null && packet.seq <= prevSeq) return
        lastSeqByUid[packet.uid] = packet.seq

        val sx = packet.x.toFloat()
        val sz = packet.z.toFloat()
        val lx = listenerX
        val lz = listenerZ
        val distance = hypot(sx - lx, sz - lz)

        // Strict proximity cutoff -> silent beyond MAX_HEARING_DISTANCE
        if (distance > MAX_HEARING_DISTANCE) return

        val linearFalloff = (1f - (distance / MAX_HEARING_DISTANCE)).coerceIn(0f, 1f)
        val distanceGain = linearFalloff.pow(1.85f)
        val occluded = !maze.hasLineOfSight(lx, lz, sx, sz)
        val finalGain = (distanceGain * if (occluded) OCCLUSION_MULTIPLIER else 1.0f).coerceIn(0f, 1f)

        val nowMs = System.currentTimeMillis()
        activeSpeakerUntilMs[packet.uid] = NearbySpeakerInfo(
            uid = packet.uid,
            displayName = nameLookup(packet.uid),
            distanceMeters = distance,
            gain = finalGain,
            occluded = occluded,
        )
        activeSpeakerExpiryMs[packet.uid] = nowMs + 650L
        emitSpeakersNow()

        if (mutedSpeaker.get() || finalGain < 0.02f) return

        val b64 = packet.pcmMulawB64
        playbackExecutor.execute {
            try {
                val encoded = Base64.decode(b64, Base64.NO_WRAP)
                val pcm = ShortArray(encoded.size)
                var prevSample = 0
                for (i in encoded.indices) {
                    val raw = mulawToLinear(encoded[i])
                    // Light low-pass muffling when separated by Backrooms walls
                    val filtered = if (occluded) (raw * 0.52f + prevSample * 0.48f).toInt() else raw
                    prevSample = filtered
                    pcm[i] = (filtered * finalGain).toInt().coerceIn(-32768, 32767).toShort()
                }
                val track = getOrCreateTrack(packet.uid)
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    track.play()
                }
                track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            } catch (e: Exception) {
                Log.w("ProximityVoice", "Playback failed: ${e.message}")
            }
        }
    }

    private fun getOrCreateTrack(uid: String): AudioTrack {
        tracks[uid]?.let { return it }
        val minBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(CHUNK_SAMPLES * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBytes * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        tracks[uid] = track
        return track
    }

    private fun pruneSpeakersIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastSpeakerBroadcastMs < 250L) return
        var removed = false
        val it = activeSpeakerExpiryMs.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now > entry.value) {
                activeSpeakerUntilMs.remove(entry.key)
                it.remove()
                removed = true
            }
        }
        if (removed) emitSpeakersNow()
        lastSpeakerBroadcastMs = now
    }

    private fun emitSpeakersNow() {
        lastSpeakerBroadcastMs = System.currentTimeMillis()
        val list = activeSpeakerUntilMs.values.sortedBy { it.distanceMeters }
        onNearbySpeakersChanged(list)
    }

    fun release() {
        stopMic()
        playbackExecutor.execute {
            tracks.values.forEach {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            tracks.clear()
        }
        playbackExecutor.shutdown()
    }

    companion object {
        const val SAMPLE_RATE = 8000
        private const val CHUNK_SAMPLES = 2240 // 280 ms per packet (~3KB base64)
        private const val VAD_RMS_THRESHOLD = 460.0
        private const val HANGOVER_DURATION_MS = 450L
        const val MAX_HEARING_DISTANCE = 22f
        private const val OCCLUSION_MULTIPLIER = 0.52f

        private const val MULAW_BIAS = 0x84
        private const val MULAW_CLIP = 32635

        private val MULAW_DECODE_TABLE = IntArray(256) { idx ->
            val mu = idx.inv() and 0xFF
            val sign = if ((mu and 0x80) != 0) -1 else 1
            val exponent = (mu shr 4) and 0x07
            val mantissa = mu and 0x0F
            var sample = ((mantissa shl 3) + MULAW_BIAS) shl exponent
            sample -= MULAW_BIAS
            sign * sample
        }

        fun linearToMulaw(pcm: Short): Byte {
            var sample = pcm.toInt()
            val sign = if (sample < 0) {
                sample = -sample
                0x80
            } else {
                0
            }
            if (sample > MULAW_CLIP) sample = MULAW_CLIP
            sample += MULAW_BIAS

            var exponent = 7
            var expMask = 0x4000
            while ((sample and expMask) == 0 && exponent > 0) {
                exponent--
                expMask = expMask shr 1
            }
            val mantissa = (sample shr (exponent + 3)) and 0x0F
            return (sign or (exponent shl 4) or mantissa).inv().toByte()
        }

        fun mulawToLinear(mulaw: Byte): Int = MULAW_DECODE_TABLE[mulaw.toInt() and 0xFF]
    }
}
