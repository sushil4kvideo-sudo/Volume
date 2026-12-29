package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppScreen
import com.example.ui.VolumaViewModel
import com.example.ui.screens.CaptureScreen
import com.example.ui.screens.PipelineLabScreen
import com.example.ui.screens.TakesScreen
import com.example.ui.theme.VolumaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            VolumaTheme {
                val vm: VolumaViewModel = viewModel()
                val currentScreen by vm.currentScreen.collectAsStateWithLifecycle()
                val params by vm.params.collectAsStateWithLifecycle()
                val telemetry by vm.telemetry.collectAsStateWithLifecycle()
                val hardwareProfile by vm.hardwareProfile.collectAsStateWithLifecycle()
                val cameraState by vm.cameraState.collectAsStateWithLifecycle()
                val isLocked by vm.isAeAwbLocked.collectAsStateWithLifecycle()
                val showScope by vm.showScope.collectAsStateWithLifecycle()
                val showQuickRack by vm.showQuickRack.collectAsStateWithLifecycle()
                val takes by vm.takes.collectAsStateWithLifecycle()
                val selectedTake by vm.selectedTake.collectAsStateWithLifecycle()
                val lastSavedNotice by vm.lastSavedNotice.collectAsStateWithLifecycle()
                val validationResults by vm.validationResults.collectAsStateWithLifecycle()

                var hasCameraPermission by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }
                var hasAudioPermission by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }
                var heldSurface by remember { mutableStateOf<Surface?>(null) }
                var heldW by remember { mutableIntStateOf(0) }
                var heldH by remember { mutableIntStateOf(0) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    hasCameraPermission = grants[Manifest.permission.CAMERA] == true ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    hasAudioPermission = grants[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    vm.updateAudioPermission(hasAudioPermission)
                }

                LaunchedEffect(hasAudioPermission) {
                    vm.updateAudioPermission(hasAudioPermission)
                }

                // The first ViewModel probe can happen before CAMERA permission is granted.
                // Re-run it as soon as permission is available, including on fresh installs.
                LaunchedEffect(hasCameraPermission) {
                    if (hasCameraPermission) {
                        vm.refreshHardwareProfile()
                    }
                }

                when (currentScreen) {
                    AppScreen.CAPTURE -> CaptureScreen(
                        hasCameraPermission = hasCameraPermission,
                        onRequestPermissions = {
                            permissionLauncher.launch(
                                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                            )
                        },
                        cameraState = cameraState,
                        hardwareProfile = hardwareProfile,
                        params = params,
                        telemetry = telemetry,
                        isAeAwbLocked = isLocked,
                        showScope = showScope,
                        showQuickRack = showQuickRack,
                        takesCount = takes.size,
                        lastSavedNotice = lastSavedNotice,
                        onSurfaceReady = { surface, w, h ->
                            heldSurface = surface
                            heldW = w
                            heldH = h
                            vm.startCamera(surface, w, h)
                        },
                        onSurfaceSizeChanged = { w, h ->
                            heldW = w
                            heldH = h
                            vm.onPreviewSizeChanged(w, h)
                        },
                        onRetryCamera = { vm.retryCamera(heldSurface, heldW, heldH) },
                        onToggleRecording = vm::toggleRecording,
                        onToggleAeAwbLock = vm::toggleAeAwbLock,
                        onToggleScope = vm::toggleScope,
                        onToggleQuickRack = vm::toggleQuickRack,
                        onSwitchLens = vm::switchLens,
                        onSelectViewMode = vm::setViewMode,
                        onSplitPositionChanged = vm::setSplitPosition,
                        onContrastChanged = vm::setGlobalContrast,
                        onTechStrengthChanged = vm::setTechStrength,
                        onApplyPreset = vm::applyPreset,
                        onOpenPipelineLab = { vm.navigateTo(AppScreen.PIPELINE) },
                        onOpenTakes = { vm.navigateTo(AppScreen.TAKES) },
                        onDismissNotice = vm::dismissNotice
                    )
                    AppScreen.PIPELINE -> PipelineLabScreen(
                        params = params,
                        telemetry = telemetry,
                        hardwareProfile = hardwareProfile,
                        validationResults = validationResults,
                        onBack = { vm.navigateTo(AppScreen.CAPTURE) },
                        onContrastChanged = vm::setGlobalContrast,
                        onTechStrengthChanged = vm::setTechStrength,
                        onTechEnabledChanged = vm::setTechEnabled,
                        onApplyPreset = vm::applyPreset,
                        onLogScenario = vm::logValidationSample,
                        onClearValidationLog = vm::clearValidationLog
                    )
                    AppScreen.TAKES -> TakesScreen(
                        takes = takes,
                        selectedTake = selectedTake,
                        onBack = { vm.navigateTo(AppScreen.CAPTURE) },
                        onSelectTake = vm::selectTake,
                        onDeleteTake = vm::deleteTake
                    )
                }
            }
        }
    }
}
