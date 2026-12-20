package com.example.game

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class GameViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("escape_from_jeof_prefs", Context.MODE_PRIVATE)

    val maze = BackroomsMaze()
    val audio = ProceduralAudio(application)
    val engine = GameEngine(maze, audio)

    private val _hudState = MutableStateFlow(engine.snapshotHud())
    val hudState: StateFlow<GameHudState> = _hudState.asStateFlow()

    var onReloadJeofTexture: ((Uri?) -> Unit)? = null

    init {
        val savedMuted = prefs.getBoolean(KEY_MUTED, false)
        val savedSens = prefs.getFloat(KEY_SENSITIVITY, 1.0f).coerceIn(0.4f, 2.2f)
        val savedDiff = runCatching {
            Difficulty.valueOf(prefs.getString(KEY_DIFFICULTY, Difficulty.NORMAL.name) ?: Difficulty.NORMAL.name)
        }.getOrDefault(Difficulty.NORMAL)
        val savedGfx = runCatching {
            GraphicsQuality.valueOf(prefs.getString(KEY_GRAPHICS, GraphicsQuality.FAST.name) ?: GraphicsQuality.FAST.name)
        }.getOrDefault(GraphicsQuality.FAST)

        engine.setMuted(savedMuted)
        engine.lookSensitivity = savedSens
        engine.graphicsQuality = savedGfx
        engine.setDifficulty(savedDiff)
        engine.bestTimeSeconds = readBestTime(savedDiff)
        _hudState.value = engine.snapshotHud()
    }

    fun onHudTick(snapshot: GameHudState) {
        if (snapshot.phase == GamePhase.ESCAPED && snapshot.isNewBest) {
            saveBestTime(snapshot.difficulty, snapshot.elapsedSeconds)
        }
        _hudState.value = snapshot
    }

    fun startGame() {
        engine.bestTimeSeconds = readBestTime(engine.difficulty)
        engine.startNewGame()
        _hudState.value = engine.snapshotHud()
    }

    fun shuffleMenuMaze() {
        engine.shuffleMenuMaze()
        _hudState.value = engine.snapshotHud()
    }

    fun pauseGame() {
        engine.pauseGame()
        _hudState.value = engine.snapshotHud()
    }

    fun resumeGame() {
        engine.resumeGame()
        _hudState.value = engine.snapshotHud()
    }

    fun returnToMenu() {
        engine.returnToMenu()
        engine.bestTimeSeconds = readBestTime(engine.difficulty)
        _hudState.value = engine.snapshotHud()
    }

    fun selectDifficulty(diff: Difficulty) {
        engine.setDifficulty(diff)
        engine.bestTimeSeconds = readBestTime(diff)
        prefs.edit().putString(KEY_DIFFICULTY, diff.name).apply()
        _hudState.value = engine.snapshotHud()
    }

    fun toggleMute() {
        val next = !engine.soundMuted
        engine.setMuted(next)
        prefs.edit().putBoolean(KEY_MUTED, next).apply()
        _hudState.value = engine.snapshotHud()
    }

    fun setSensitivity(value: Float) {
        val clamped = value.coerceIn(0.4f, 2.2f)
        engine.lookSensitivity = clamped
        prefs.edit().putFloat(KEY_SENSITIVITY, clamped).apply()
        _hudState.value = engine.snapshotHud()
    }

    fun setGraphicsQuality(quality: GraphicsQuality) {
        engine.graphicsQuality = quality
        prefs.edit().putString(KEY_GRAPHICS, quality.name).apply()
        _hudState.value = engine.snapshotHud()
    }

    fun toggleFlashlight() {
        engine.toggleFlashlight()
        _hudState.value = engine.snapshotHud()
    }

    fun setCustomJeofPhoto(uri: Uri?) {
        engine.customJeofUri = uri
        onReloadJeofTexture?.invoke(uri)
        _hudState.value = engine.snapshotHud()
    }

    private fun readBestTime(diff: Difficulty): Float? {
        val key = "best_${diff.name}"
        return if (prefs.contains(key)) prefs.getFloat(key, 0f).takeIf { it > 0f } else null
    }

    private fun saveBestTime(diff: Difficulty, seconds: Float) {
        val key = "best_${diff.name}"
        val prev = readBestTime(diff)
        if (prev == null || seconds < prev) {
            prefs.edit().putFloat(key, seconds).apply()
        }
    }

    override fun onCleared() {
        super.onCleared()
        audio.stopAll()
    }

    companion object {
        private const val KEY_MUTED = "muted"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_DIFFICULTY = "difficulty"
        private const val KEY_GRAPHICS = "graphics_quality"
    }
}
