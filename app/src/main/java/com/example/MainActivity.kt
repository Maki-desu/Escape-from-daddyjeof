package com.example

import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.game.BackroomsRenderer
import com.example.game.GameHudOverlay
import com.example.game.GamePhase
import com.example.game.GameViewModel
import com.example.game.JumpscareOverlay
import com.example.game.MenuOverlay
import com.example.game.PauseOverlay
import com.example.game.EndGameOverlay
import com.example.ui.theme.EscapeFromJeofTheme

class MainActivity : ComponentActivity() {
    private val viewModel: GameViewModel by viewModels()
    private var glSurfaceView: GLSurfaceView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setContent {
            EscapeFromJeofTheme {
                val state by viewModel.hudState.collectAsStateWithLifecycle()

                // Zero-permission Android Photo Picker so the player can swap Jeof's image anytime
                val photoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { uri ->
                    if (uri != null) {
                        viewModel.setCustomJeofPhoto(uri)
                    }
                }

                val renderer = remember {
                    BackroomsRenderer(
                        context = applicationContext,
                        engine = viewModel.engine,
                        onHudTick = { snapshot -> viewModel.onHudTick(snapshot) },
                    ).also { r ->
                        viewModel.onReloadJeofTexture = { uri -> r.requestJeofReload(uri) }
                    }
                }

                // Manage Back button cleanly for Pause / Menu states
                BackHandler(enabled = state.phase != GamePhase.MENU) {
                    when (state.phase) {
                        GamePhase.PLAYING -> viewModel.pauseGame()
                        GamePhase.PAUSED -> viewModel.resumeGame()
                        GamePhase.CAUGHT, GamePhase.ESCAPED -> viewModel.returnToMenu()
                        else -> Unit
                    }
                }

                DisposableEffect(Unit) {
                    viewModel.audio.startAmbient()
                    onDispose {
                        viewModel.onReloadJeofTexture = null
                    }
                }

                LaunchedEffect(state.graphicsQuality) {
                    val view = glSurfaceView ?: return@LaunchedEffect
                    view.post {
                        val w = view.width
                        val h = view.height
                        if (w > 0 && h > 0) {
                            val maxW = state.graphicsQuality.maxWidthPx
                            val targetW = w.coerceAtMost(maxW)
                            val targetH = ((targetW.toFloat() / w) * h).toInt().coerceAtLeast(320)
                            view.holder.setFixedSize(targetW, targetH)
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    // Hardware-accelerated OpenGL ES 2.0 3D Backrooms Viewport
                    AndroidView(
                        factory = { ctx ->
                            GLSurfaceView(ctx).apply {
                                setEGLContextClientVersion(2)
                                // Opaque surface (no alpha channel needed) saves memory bandwidth
                                setEGLConfigChooser(8, 8, 8, 0, 16, 0)
                                preserveEGLContextOnPause = true
                                setRenderer(renderer)
                                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                                post {
                                    val w = width
                                    val h = height
                                    if (w > 0 && h > 0) {
                                        val maxW = viewModel.engine.graphicsQuality.maxWidthPx
                                        val targetW = w.coerceAtMost(maxW)
                                        val targetH = ((targetW.toFloat() / w) * h).toInt().coerceAtLeast(320)
                                        holder.setFixedSize(targetW, targetH)
                                    }
                                }
                                glSurfaceView = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    when (state.phase) {
                        GamePhase.MENU -> MenuOverlay(
                            state = state,
                            onPlay = { viewModel.startGame() },
                            onSelectDifficulty = { viewModel.selectDifficulty(it) },
                            onToggleMute = { viewModel.toggleMute() },
                            onSwapPhoto = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            onShuffleMaze = { viewModel.shuffleMenuMaze() },
                        )

                        GamePhase.PLAYING -> GameHudOverlay(
                            state = state,
                            maze = viewModel.maze,
                            engine = viewModel.engine,
                            onPause = { viewModel.pauseGame() },
                            onToggleMute = { viewModel.toggleMute() },
                            onToggleFlashlight = { viewModel.toggleFlashlight() },
                        )

                        GamePhase.PAUSED -> PauseOverlay(
                            state = state,
                            onResume = { viewModel.resumeGame() },
                            onRestart = { viewModel.startGame() },
                            onToggleMute = { viewModel.toggleMute() },
                            onSensitivityChange = { viewModel.setSensitivity(it) },
                            onGraphicsQualityChange = { viewModel.setGraphicsQuality(it) },
                            onMenu = { viewModel.returnToMenu() },
                        )

                        GamePhase.JUMPSCARE -> JumpscareOverlay(
                            caughtBy = state.caughtByProfile,
                            customUri = state.customJeofUri,
                        )

                        GamePhase.CAUGHT -> EndGameOverlay(
                            state = state,
                            escaped = false,
                            onPlayAgain = { viewModel.startGame() },
                            onMenu = { viewModel.returnToMenu() },
                        )

                        GamePhase.ESCAPED -> EndGameOverlay(
                            state = state,
                            escaped = true,
                            onPlayAgain = { viewModel.startGame() },
                            onMenu = { viewModel.returnToMenu() },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        glSurfaceView?.onResume()
        viewModel.audio.onAppResume()
    }

    override fun onPause() {
        super.onPause()
        glSurfaceView?.onPause()
        viewModel.audio.onAppPause()
        if (viewModel.engine.phase == GamePhase.PLAYING) {
            viewModel.pauseGame()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
