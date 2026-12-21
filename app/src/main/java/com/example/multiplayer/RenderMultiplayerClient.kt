package com.example.multiplayer

import com.example.game.Difficulty
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed class RenderServerEvent {
    data class Connected(val uid: String) : RenderServerEvent()
    data class RoomUpdate(val room: RoomStatePayload) : RenderServerEvent()
    data class ChasersUpdate(val chasers: List<ChaserSyncDoc>) : RenderServerEvent()
    data class VoiceChunk(val packet: VoicePacketDoc) : RenderServerEvent()
    data object LeftRoom : RenderServerEvent()
    data class ServerError(val message: String) : RenderServerEvent()
    data class Disconnected(val reason: String?) : RenderServerEvent()
}

/**
 * Low-latency OkHttp WebSocket client talking to the standalone Render multiplayer server.
 * Zero Firebase / Google Play Services dependency — works in any APK build.
 */
class RenderMultiplayerClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(35, TimeUnit.SECONDS) // generous for waking up a sleeping free Render service
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var activeConnection = false

    private val _events = MutableSharedFlow<RenderServerEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<RenderServerEvent> = _events.asSharedFlow()

    fun isConnected(): Boolean = activeConnection && webSocket != null

    fun connect(rawServerUrl: String) {
        disconnect()
        val wsUrl = toWebSocketUrl(rawServerUrl)
        if (wsUrl == null) {
            _events.tryEmit(RenderServerEvent.Disconnected("Enter a valid server URL (https://...onrender.com)"))
            return
        }

        val request = Request.Builder().url(wsUrl).build()
        webSocket = httpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (webSocket !== this@RenderMultiplayerClient.webSocket) return
                    handleMessage(text)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket !== this@RenderMultiplayerClient.webSocket) return
                    activeConnection = false
                    this@RenderMultiplayerClient.webSocket = null
                    _events.tryEmit(RenderServerEvent.Disconnected(reason.ifBlank { null }))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== this@RenderMultiplayerClient.webSocket) return
                    activeConnection = false
                    this@RenderMultiplayerClient.webSocket = null
                    val code = response?.code
                    val msg = when {
                        code == 404 -> "Multiplayer server /ws endpoint not found. Deploy multiplayer-server/ to Render first."
                        !t.message.isNullOrBlank() -> "Connection failed: ${t.message}"
                        else -> "Could not reach Render server."
                    }
                    _events.tryEmit(RenderServerEvent.Disconnected(msg))
                }
            },
        )
    }

    fun disconnect() {
        activeConnection = false
        val ws = webSocket
        webSocket = null
        ws?.close(1000, "bye")
    }

    fun release() {
        disconnect()
        httpClient.dispatcher.executorService.shutdown()
    }

    fun sendCreateRoom(displayName: String, characterId: Int, difficulty: Difficulty): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "create_room")
                put("displayName", displayName)
                put("characterId", characterId)
                put("difficulty", difficulty.name)
            },
        )

    fun sendJoinRoom(roomCode: String, displayName: String, characterId: Int): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "join_room")
                put("roomCode", roomCode.trim().uppercase())
                put("displayName", displayName)
                put("characterId", characterId)
            },
        )

    fun sendLeaveRoom(): Boolean =
        sendJson(JSONObject().apply { put("type", "leave_room") })

    fun sendUpdateProfile(displayName: String, characterId: Int): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "update_profile")
                put("displayName", displayName)
                put("characterId", characterId)
            },
        )

    fun sendSetDifficulty(difficulty: Difficulty): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "set_difficulty")
                put("difficulty", difficulty.name)
            },
        )

    fun sendStartMatch(): Boolean =
        sendJson(JSONObject().apply { put("type", "start_match") })

    fun sendReturnToLobby(): Boolean =
        sendJson(JSONObject().apply { put("type", "return_to_lobby") })

    fun sendPlayerState(
        displayName: String,
        characterId: Int,
        x: Float,
        z: Float,
        yaw: Float,
        alive: Boolean,
        escaped: Boolean,
        speaking: Boolean,
    ): Boolean = sendJson(
        JSONObject().apply {
            put("type", "player_state")
            put("displayName", displayName)
            put("characterId", characterId)
            put("x", x.toDouble())
            put("z", z.toDouble())
            put("yaw", yaw.toDouble())
            put("alive", alive)
            put("escaped", escaped)
            put("speaking", speaking)
        },
    )

    fun sendHostChasers(chasers: List<ChaserSyncDoc>): Boolean {
        val arr = JSONArray()
        chasers.take(5).forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("type", c.type)
                    put("x", c.x)
                    put("z", c.z)
                    put("yaw", c.yaw)
                    put("chasing", c.chasing)
                },
            )
        }
        return sendJson(
            JSONObject().apply {
                put("type", "host_chasers")
                put("chasers", arr)
            },
        )
    }

    fun sendObjectiveUpdate(fusesMask: Int, exitUnlocked: Boolean, status: RoomStatus): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "objective_update")
                put("fusesCollectedMask", fusesMask)
                put("exitUnlocked", exitUnlocked)
                put("status", status.name)
            },
        )

    fun sendVoiceChunk(seq: Int, pcmMulawB64: String, x: Float, z: Float): Boolean {
        if (pcmMulawB64.isEmpty() || pcmMulawB64.length > 8192) return false
        return sendJson(
            JSONObject().apply {
                put("type", "voice_chunk")
                put("seq", seq)
                put("pcmMulawB64", pcmMulawB64)
                put("x", x.toDouble())
                put("z", z.toDouble())
            },
        )
    }

    private fun sendJson(obj: JSONObject): Boolean {
        val ws = webSocket ?: return false
        return runCatching { ws.send(obj.toString()) }.getOrDefault(false)
    }

    private fun handleMessage(text: String) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (json.optString("type")) {
            "welcome" -> {
                val uid = json.optString("uid")
                if (uid.isNotBlank()) {
                    activeConnection = true
                    _events.tryEmit(RenderServerEvent.Connected(uid))
                }
            }

            "room_state" -> {
                val playersArr = json.optJSONArray("players") ?: JSONArray()
                val players = ArrayList<PlayerPresenceDoc>(playersArr.length())
                for (i in 0 until playersArr.length()) {
                    val p = playersArr.optJSONObject(i) ?: continue
                    players.add(
                        PlayerPresenceDoc(
                            uid = p.optString("uid"),
                            displayName = p.optString("displayName", "Runner"),
                            characterId = p.optInt("characterId", 0).coerceIn(0, 6),
                            x = p.optDouble("x", 0.0),
                            z = p.optDouble("z", 0.0),
                            yaw = p.optDouble("yaw", 0.0),
                            alive = p.optBoolean("alive", true),
                            escaped = p.optBoolean("escaped", false),
                            speaking = p.optBoolean("speaking", false),
                        ),
                    )
                }
                val chasers = parseChasers(json.optJSONArray("chasers"))
                val diffRaw = json.optString("difficulty", Difficulty.NORMAL.name)
                val diff = Difficulty.entries.firstOrNull { it.name == diffRaw } ?: Difficulty.NORMAL
                _events.tryEmit(
                    RenderServerEvent.RoomUpdate(
                        RoomStatePayload(
                            roomCode = json.optString("roomCode"),
                            hostUid = json.optString("hostUid"),
                            status = RoomStatus.fromRaw(json.optString("status")),
                            difficulty = diff,
                            mazeSeed = json.optLong("mazeSeed", 0L),
                            fusesCollectedMask = json.optInt("fusesCollectedMask", 0),
                            exitUnlocked = json.optBoolean("exitUnlocked", false),
                            chasers = chasers,
                            players = players,
                        ),
                    ),
                )
            }

            "chasers_state" -> {
                _events.tryEmit(RenderServerEvent.ChasersUpdate(parseChasers(json.optJSONArray("chasers"))))
            }

            "voice_chunk" -> {
                val b64 = json.optString("pcmMulawB64")
                if (b64.isNotEmpty()) {
                    _events.tryEmit(
                        RenderServerEvent.VoiceChunk(
                            VoicePacketDoc(
                                uid = json.optString("uid"),
                                seq = json.optInt("seq", 0),
                                pcmMulawB64 = b64,
                                sampleRate = json.optInt("sampleRate", ProximityVoiceManager.SAMPLE_RATE),
                                x = json.optDouble("x", 0.0),
                                z = json.optDouble("z", 0.0),
                            ),
                        ),
                    )
                }
            }

            "left_room" -> _events.tryEmit(RenderServerEvent.LeftRoom)
            "error" -> _events.tryEmit(RenderServerEvent.ServerError(json.optString("message", "Server error.")))
        }
    }

    private fun parseChasers(arr: JSONArray?): List<ChaserSyncDoc> {
        if (arr == null) return emptyList()
        val list = ArrayList<ChaserSyncDoc>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            list.add(
                ChaserSyncDoc(
                    type = c.optInt("type", 0).coerceIn(0, 4),
                    x = c.optDouble("x", 0.0),
                    z = c.optDouble("z", 0.0),
                    yaw = c.optDouble("yaw", 0.0),
                    chasing = c.optBoolean("chasing", false),
                ),
            )
        }
        return list
    }

    companion object {
        fun toWebSocketUrl(raw: String): String? {
            var trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            trimmed = when {
                trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
                trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
                trimmed.startsWith("wss://", ignoreCase = true) ||
                    trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
                else -> "wss://$trimmed"
            }
            return if (trimmed.endsWith("/ws")) trimmed else "$trimmed/ws"
        }
    }
}
