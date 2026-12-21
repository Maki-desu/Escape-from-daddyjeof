package com.example.multiplayer

import android.content.Context
import com.example.R
import com.example.game.Difficulty
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

class MultiplayerRepository(context: Context) {
    private val appContext = context.applicationContext
    private val databaseId: String = appContext.getString(R.string.firestore_database_id)
    private var cachedDb: FirebaseFirestore? = null

    private fun requireDb(): FirebaseFirestore {
        cachedDb?.let { return it }
        if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) {
            throw IllegalStateException("Online multiplayer requires Firebase config (app/google-services.json) in the build.")
        }
        return FirebaseFirestore.getInstance(databaseId).also { cachedDb = it }
    }

    private val db: FirebaseFirestore
        get() = requireDb()

    private fun requireUid(): String {
        if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) {
            throw IllegalStateException("Online multiplayer requires Firebase config (app/google-services.json) in the build.")
        }
        return Firebase.auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to play multiplayer.")
    }

    private fun roomRef(code: String) = db.collection("rooms").document(code)
    private fun playerRef(code: String, uid: String) = roomRef(code).collection("players").document(uid)
    private fun voiceRef(code: String, uid: String) = roomRef(code).collection("voice").document(uid)

    fun generateRoomCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(5) {
            repeat(5) { append(alphabet[Random.nextInt(alphabet.length)]) }
        }
    }

    private fun sanitizeName(raw: String): String {
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        return if (trimmed.isEmpty()) "Runner" else trimmed.take(24)
    }

    suspend fun createRoom(
        displayName: String,
        characterId: Int,
        difficulty: Difficulty,
    ): Result<Pair<String, Long>> = try {
        val uid = requireUid()
        val safeName = sanitizeName(displayName)
        val safeChar = characterId.coerceIn(0, PlayerCharacterRoster.ALL.lastIndex)
        val seed = kotlin.math.abs(Random.nextLong(100_000L, 9_999_999_999L))
        val code = generateRoomCode()

        db.runTransaction { tx ->
            val rRef = roomRef(code)
            val snap = tx.get(rRef)
            if (snap.exists()) {
                throw IllegalStateException("Room code collision — please tap Create again.")
            }
            val now = FieldValue.serverTimestamp()
            val roomData = mapOf(
                "roomCode" to code,
                "hostUid" to uid,
                "status" to RoomStatus.WAITING.name,
                "difficulty" to difficulty.name,
                "mazeSeed" to seed,
                "maxPlayers" to 4,
                "memberUids" to listOf(uid),
                "fusesCollectedMask" to 0,
                "exitUnlocked" to false,
                "chasers" to emptyList<Map<String, Any>>(),
                "createdAt" to now,
                "updatedAt" to now,
            )
            val playerData = mapOf(
                "uid" to uid,
                "displayName" to safeName,
                "characterId" to safeChar,
                "x" to 0.0,
                "z" to 0.0,
                "yaw" to 0.0,
                "alive" to true,
                "escaped" to false,
                "speaking" to false,
                "updatedAt" to now,
            )
            tx.set(rRef, roomData)
            tx.set(playerRef(code, uid), playerData)
        }.await()

        Result.success(code to seed)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.CREATE, "rooms")
        Result.failure(e)
    }

    suspend fun joinRoom(
        rawCode: String,
        displayName: String,
        characterId: Int,
    ): Result<RoomDoc> = try {
        val uid = requireUid()
        val code = rawCode.trim().uppercase()
        if (!ROOM_CODE_REGEX.matches(code)) {
            return Result.failure(IllegalArgumentException("Enter a valid 5-character room code."))
        }
        val safeName = sanitizeName(displayName)
        val safeChar = characterId.coerceIn(0, PlayerCharacterRoster.ALL.lastIndex)

        val joinedRoom = db.runTransaction { tx ->
            val rRef = roomRef(code)
            val snap = tx.get(rRef)
            if (!snap.exists()) {
                throw IllegalStateException("Room $code not found.")
            }
            val room = snap.toObject(RoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: throw IllegalStateException("Room data could not be read.")

            val status = RoomStatus.fromRaw(room.status)
            val existingMembers = room.memberUids
            val alreadyIn = uid in existingMembers
            if (!alreadyIn) {
                if (status != RoomStatus.WAITING) {
                    throw IllegalStateException("Match already in progress.")
                }
                if (existingMembers.size >= 4) {
                    throw IllegalStateException("Room is full (4/4 players).")
                }
                tx.update(
                    rRef,
                    mapOf(
                        "memberUids" to (existingMembers + uid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            tx.set(
                playerRef(code, uid),
                mapOf(
                    "uid" to uid,
                    "displayName" to safeName,
                    "characterId" to safeChar,
                    "x" to 0.0,
                    "z" to 0.0,
                    "yaw" to 0.0,
                    "alive" to true,
                    "escaped" to false,
                    "speaking" to false,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            room
        }.await()

        Result.success(joinedRoom)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "rooms/$rawCode")
        Result.failure(e)
    }

    suspend fun leaveRoom(roomCode: String): Result<Unit> = try {
        val uid = requireUid()
        if (!ROOM_CODE_REGEX.matches(roomCode)) return Result.success(Unit)
        runCatching { voiceRef(roomCode, uid).delete().await() }
        runCatching { playerRef(roomCode, uid).delete().await() }
        db.runTransaction { tx ->
            val rRef = roomRef(roomCode)
            val snap = tx.get(rRef)
            if (!snap.exists()) return@runTransaction
            val room = snap.toObject(RoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return@runTransaction
            val remaining = room.memberUids.filter { it != uid }
            if (remaining.isEmpty()) {
                tx.delete(rRef)
            } else {
                val nextHost = if (room.hostUid == uid) remaining.first() else room.hostUid
                tx.update(
                    rRef,
                    mapOf(
                        "memberUids" to remaining,
                        "hostUid" to nextHost,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
        }.await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun updateDifficulty(roomCode: String, difficulty: Difficulty): Result<Unit> = try {
        roomRef(roomCode).update(
            mapOf(
                "difficulty" to difficulty.name,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun startMatch(roomCode: String, seed: Long, difficulty: Difficulty): Result<Unit> = try {
        roomRef(roomCode).update(
            mapOf(
                "status" to RoomStatus.PLAYING.name,
                "difficulty" to difficulty.name,
                "mazeSeed" to seed,
                "fusesCollectedMask" to 0,
                "exitUnlocked" to false,
                "chasers" to emptyList<Map<String, Any>>(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun resetToLobby(roomCode: String, newSeed: Long): Result<Unit> = try {
        roomRef(roomCode).update(
            mapOf(
                "status" to RoomStatus.WAITING.name,
                "mazeSeed" to newSeed,
                "fusesCollectedMask" to 0,
                "exitUnlocked" to false,
                "chasers" to emptyList<Map<String, Any>>(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun upsertLocalPlayer(
        roomCode: String,
        displayName: String,
        characterId: Int,
        x: Float,
        z: Float,
        yaw: Float,
        alive: Boolean,
        escaped: Boolean,
        speaking: Boolean,
    ): Result<Unit> = try {
        val uid = requireUid()
        playerRef(roomCode, uid).set(
            mapOf(
                "uid" to uid,
                "displayName" to sanitizeName(displayName),
                "characterId" to characterId.coerceIn(0, PlayerCharacterRoster.ALL.lastIndex),
                "x" to x.toDouble().coerceIn(-199.0, 199.0),
                "z" to z.toDouble().coerceIn(-199.0, 199.0),
                "yaw" to yaw.toDouble().coerceIn(-999.0, 999.0),
                "alive" to alive,
                "escaped" to escaped,
                "speaking" to speaking,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "rooms/$roomCode/players")
        Result.failure(e)
    }

    suspend fun updateHostChasers(
        roomCode: String,
        chasers: List<ChaserSyncDoc>,
    ): Result<Unit> = try {
        val encoded = chasers.take(5).map { c ->
            mapOf(
                "type" to c.type.coerceIn(0, 4),
                "x" to c.x,
                "z" to c.z,
                "yaw" to c.yaw,
                "chasing" to c.chasing,
            )
        }
        roomRef(roomCode).update(
            mapOf(
                "chasers" to encoded,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun updateObjective(
        roomCode: String,
        fusesMask: Int,
        exitUnlocked: Boolean,
        status: RoomStatus,
    ): Result<Unit> = try {
        roomRef(roomCode).update(
            mapOf(
                "fusesCollectedMask" to fusesMask.coerceIn(0, 7),
                "exitUnlocked" to exitUnlocked,
                "status" to status.name,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
        Result.failure(e)
    }

    suspend fun sendVoicePacket(
        roomCode: String,
        seq: Int,
        pcmMulawB64: String,
        x: Float,
        z: Float,
    ): Result<Unit> = try {
        val uid = requireUid()
        if (pcmMulawB64.length > 8192) return Result.success(Unit)
        voiceRef(roomCode, uid).set(
            mapOf(
                "uid" to uid,
                "seq" to seq.coerceAtLeast(0),
                "pcmMulawB64" to pcmMulawB64,
                "sampleRate" to ProximityVoiceManager.SAMPLE_RATE,
                "x" to x.toDouble().coerceIn(-199.0, 199.0),
                "z" to z.toDouble().coerceIn(-199.0, 199.0),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "rooms/$roomCode/voice")
        Result.failure(e)
    }

    fun observeRoom(roomCode: String): Flow<RoomDoc?> =
        roomRef(roomCode).snapshots()
            .map { snap ->
                if (!snap.exists()) null
                else snap.toObject(RoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(error, OperationType.GET, "rooms/$roomCode")
                emit(null)
            }

    fun observePlayers(roomCode: String): Flow<List<PlayerPresenceDoc>> =
        roomRef(roomCode).collection("players").snapshots()
            .map { snap ->
                snap.documents.mapNotNull { doc ->
                    doc.toObject(PlayerPresenceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.sortedBy { it.uid }
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, "rooms/$roomCode/players")
                emit(emptyList())
            }

    fun observeVoice(roomCode: String): Flow<List<VoicePacketDoc>> =
        roomRef(roomCode).collection("voice").snapshots()
            .map { snap ->
                snap.documents.mapNotNull { doc ->
                    doc.toObject(VoicePacketDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, "rooms/$roomCode/voice")
                emit(emptyList())
            }

    companion object {
        val ROOM_CODE_REGEX = Regex("^[A-Z0-9]{5}$")
    }
}
