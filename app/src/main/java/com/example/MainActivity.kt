package com.example

import android.Manifest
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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.game.BackroomsRenderer
import com.example.game.EndGameOverlay
import com.example.game.GameHudOverlay
import com.example.game.GamePhase
import com.example.game.GameViewModel
import com.example.game.JumpscareOverlay
import com.example.game.MenuOverlay
import com.example.game.PauseOverlay
import com.example.multiplayer.MultiplayerAuthScreen
import com.example.multiplayer.MultiplayerHubScreen
import com.example.multiplayer.MultiplayerInGameVoiceBar
import com.example.multiplayer.MultiplayerLobbyScreen
import com.example.multiplayer.MultiplayerResultsOverlay
import com.example.multiplayer.MultiplayerScreen
import com.example.multiplayer.MultiplayerViewModel
import com.example.multiplayer.SpectatorOverlay
import com.example.ui.theme.EscapeFromJeofTheme

class MainActivity : ComponentActivity() {
    private val viewModel: GameViewModel by viewModels()
    private val mpViewModel: MultiplayerViewModel by viewModels()
    private var glSurfaceView: GLSurfaceView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        mpViewModel.attachEngine(viewModel.engine)

        setContent {
            EscapeFromJeofTheme {
                val context = LocalContext.current
                val state by viewModel.hudState.collectAsStateWithLifecycle()
                val mpState by mpViewModel.uiState.collectAsStateWithLifecycle()

                // Zero-permission Android Photo Picker so the player can swap Jeof's image anytime
                val photoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { uri ->
                    if (uri != null) {
                        viewModel.setCustomJeofPhoto(uri)
                    }
                }

                // Runtime RECORD_AUDIO permission launcher for proximity voice chat
                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    mpViewModel.onMicPermissionResult(granted)
                }

                val onToggleMic: () -> Unit = {
                    val toggled = mpViewModel.toggleMic()
                    if (!toggled) {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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

                BackHandler(enabled = mpState.screen != MultiplayerScreen.CLOSED || state.phase != GamePhase.MENU) {
                    when (mpState.screen) {
                        MultiplayerScreen.AUTH, MultiplayerScreen.HUB -> mpViewModel.closeMultiplayer()
                        MultiplayerScreen.LOBBY, MultiplayerScreen.RESULTS -> mpViewModel.leaveRoom()
                        MultiplayerScreen.ACTIVE_MATCH -> {
                            when (state.phase) {
                                GamePhase.PLAYING -> if (!viewModel.engine.spectatingMode) viewModel.pauseGame()
                                GamePhase.PAUSED -> viewModel.resumeGame()
                                else -> Unit
                            }
                        }
                        MultiplayerScreen.CLOSED -> {
                            when (state.phase) {
                                GamePhase.PLAYING -> viewModel.pauseGame()
                                GamePhase.PAUSED -> viewModel.resumeGame()
                                GamePhase.CAUGHT, GamePhase.ESCAPED -> viewModel.returnToMenu()
                                else -> Unit
                            }
                        }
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

                    if (mpState.screen == MultiplayerScreen.CLOSED) {
                        // Offline Solo Experience (zero sign-in required!)
                        when (state.phase) {
                            GamePhase.MENU -> MenuOverlay(
                                state = state,
                                onPlay = { viewModel.startGame() },
                                onOpenMultiplayer = { mpViewModel.openMultiplayer(context) },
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
                    } else if (mpState.screen == MultiplayerScreen.AUTH || mpState.currentUid == null) {
                        MultiplayerAuthScreen(
                            state = mpState,
                            onSignIn = { mpViewModel.signIn(context) },
                            onBack = { mpViewModel.closeMultiplayer() },
                        )
                    } else {
                        // Keyed by authenticated UID so account switches cleanly reset state
                        key(mpState.currentUid) {
                            when (mpState.screen) {
                                MultiplayerScreen.HUB -> MultiplayerHubScreen(
                                    state = mpState,
                                    onNicknameChange = { mpViewModel.updateNickname(it) },
                                    onSelectCharacter = { mpViewModel.selectCharacter(it) },
                                    onSelectDifficulty = { mpViewModel.selectLobbyDifficulty(it) },
                                    onJoinCodeChange = { mpViewModel.updateJoinCodeInput(it) },
                                    onCreateRoom = { mpViewModel.createRoom() },
                                    onJoinRoom = { mpViewModel.joinRoom() },
                                    onSignOut = { mpViewModel.signOut(context) },
                                    onBack = { mpViewModel.closeMultiplayer() },
                                )

                                MultiplayerScreen.LOBBY -> MultiplayerLobbyScreen(
                                    state = mpState,
                                    onSelectCharacter = { mpViewModel.selectCharacter(it) },
                                    onStartMatch = { mpViewModel.startMatch() },
                                    onToggleMic = onToggleMic,
                                    onToggleSpeaker = { mpViewModel.toggleSpeakerMute() },
                                    onLeave = { mpViewModel.leaveRoom() },
                                )

                                MultiplayerScreen.ACTIVE_MATCH -> {
                                    when {
                                        state.phase == GamePhase.JUMPSCARE -> JumpscareOverlay(
                                            caughtBy = state.caughtByProfile,
                                            customUri = state.customJeofUri,
                                        )

                                        viewModel.engine.spectatingMode ||
                                            state.phase == GamePhase.CAUGHT ||
                                            state.phase == GamePhase.ESCAPED -> SpectatorOverlay(
                                            state = mpState,
                                            onCycleNext = { mpViewModel.cycleSpectateTarget() },
                                            onToggleMic = onToggleMic,
                                            onToggleSpeaker = { mpViewModel.toggleSpeakerMute() },
                                            onLeave = { mpViewModel.leaveRoom() },
                                        )

                                        state.phase == GamePhase.PAUSED -> PauseOverlay(
                                            state = state,
                                            onResume = { viewModel.resumeGame() },
                                            onRestart = { mpViewModel.leaveRoom() },
                                            onToggleMute = { viewModel.toggleMute() },
                                            onSensitivityChange = { viewModel.setSensitivity(it) },
                                            onGraphicsQualityChange = { viewModel.setGraphicsQuality(it) },
                                            onMenu = { mpViewModel.leaveRoom() },
                                        )

                                        else -> GameHudOverlay(
                                            state = state,
                                            maze = viewModel.maze,
                                            engine = viewModel.engine,
                                            onPause = { viewModel.pauseGame() },
                                            onToggleMute = { viewModel.toggleMute() },
                                            onToggleFlashlight = { viewModel.toggleFlashlight() },
                                            topLeftExtra = {
                                                MultiplayerInGameVoiceBar(
                                                    state = mpState,
                                                    onToggleMic = onToggleMic,
                                                    onToggleSpeaker = { mpViewModel.toggleSpeakerMute() },
                                                )
                                            },
                                        )
                                    }
                                }

                                MultiplayerScreen.RESULTS -> MultiplayerResultsOverlay(
                                    state = mpState,
                                    onReturnToLobby = { mpViewModel.returnToLobby() },
                                    onLeave = { mpViewModel.leaveRoom() },
                                )

                                else -> Unit
                            }
                        }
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
        mpViewModel.onAppResume()
    }

    override fun onPause() {
        super.onPause()
        glSurfaceView?.onPause()
        viewModel.audio.onAppPause()
        mpViewModel.onAppPause()
        if (!viewModel.engine.multiplayerActive && viewModel.engine.phase == GamePhase.PLAYING) {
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
