package com.example.ui

import android.app.Application
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.VolumaRepository
import com.example.model.FrameTelemetry
import com.example.model.HardwareProfile
import com.example.model.RecordedTake
import com.example.model.TakeSidecar
import com.example.model.ValidationResult
import com.example.model.ValidationScenario
import com.example.model.VdiaCatalog
import com.example.model.VdiaParams
import com.example.model.VdiaPreset
import com.example.model.VdiaTechId
import com.example.model.ViewMode
import com.example.pipeline.VdiaMath
import com.example.pipeline.VolumaCameraEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppScreen {
    CAPTURE,
    PIPELINE,
    TAKES
}

class VolumaViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VolumaRepository(application.applicationContext)

    val cameraEngine = VolumaCameraEngine(
        context = application.applicationContext,
        onTakeFinalized = { uri, displayName, sidecar ->
            viewModelScope.launch {
                repository.saveTakeSidecar(displayName, sidecar)
                refreshTakes()
                _lastSavedNotice.value = "Saved $displayName (${sidecar.activeStages}/8 VDIA)"
            }
        }
    )

    val hardwareProfile: StateFlow<HardwareProfile> = cameraEngine.hardwareProfile
    val telemetry: StateFlow<FrameTelemetry> = cameraEngine.telemetry
    val cameraState: StateFlow<VolumaCameraEngine.CameraEngineState> = cameraEngine.cameraState
    val isAeAwbLocked: StateFlow<Boolean> = cameraEngine.isLocked

    val validationResults: StateFlow<Map<String, ValidationResult>> =
        repository.validationResultsFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            emptyMap()
        )

    private val _params = MutableStateFlow(VdiaParams())
    val params: StateFlow<VdiaParams> = _params.asStateFlow()

    private val _currentScreen = MutableStateFlow(AppScreen.CAPTURE)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _showQuickRack = MutableStateFlow(false)
    val showQuickRack: StateFlow<Boolean> = _showQuickRack.asStateFlow()

    private val _showScope = MutableStateFlow(true)
    val showScope: StateFlow<Boolean> = _showScope.asStateFlow()

    private val _takes = MutableStateFlow<List<RecordedTake>>(emptyList())
    val takes: StateFlow<List<RecordedTake>> = _takes.asStateFlow()

    private val _selectedTake = MutableStateFlow<RecordedTake?>(null)
    val selectedTake: StateFlow<RecordedTake?> = _selectedTake.asStateFlow()

    private val _lastSavedNotice = MutableStateFlow<String?>(null)
    val lastSavedNotice: StateFlow<String?> = _lastSavedNotice.asStateFlow()

    init {
        viewModelScope.launch {
            repository.savedParamsFlow.firstOrNull()?.let { saved ->
                _params.value = saved
                cameraEngine.updateParams(saved)
            }
            refreshTakes()
        }
        cameraEngine.probeHardware()
    }

    fun navigateTo(screen: AppScreen) {
        _showQuickRack.value = false
        _currentScreen.value = screen
        if (screen == AppScreen.TAKES) refreshTakes()
    }

    fun toggleQuickRack(show: Boolean? = null) {
        _showQuickRack.value = show ?: !_showQuickRack.value
    }

    fun toggleScope() {
        _showScope.value = !_showScope.value
    }

    fun dismissNotice() {
        _lastSavedNotice.value = null
    }

    fun updateAudioPermission(granted: Boolean) {
        cameraEngine.setAudioPermission(granted)
    }

    /** Re-scan Camera2 only after the runtime camera permission becomes available. */
    fun refreshHardwareProfile() {
        cameraEngine.probeHardware()
    }

    fun startCamera(surface: Surface, width: Int, height: Int) {
        cameraEngine.updateParams(_params.value)
        cameraEngine.start(surface, width, height)
    }

    fun onPreviewSizeChanged(width: Int, height: Int) {
        cameraEngine.onPreviewSizeChanged(width, height)
    }

    fun retryCamera(surface: Surface?, width: Int, height: Int) {
        cameraEngine.probeHardware()
        if (surface != null && width > 0 && height > 0) {
            cameraEngine.start(surface, width, height)
        }
    }

    fun switchLens(cameraId: String) {
        cameraEngine.switchLens(cameraId)
    }

    fun toggleAeAwbLock() {
        cameraEngine.toggleAeAwbLock()
    }

    fun toggleRecording() {
        if (telemetry.value.isRecording) {
            cameraEngine.stopRecording()
        } else {
            cameraEngine.startRecording()
        }
    }

    fun setViewMode(mode: ViewMode) {
        updateParamsInternal(_params.value.copy(viewMode = mode))
    }

    fun setSplitPosition(position: Float) {
        val clamped = position.coerceIn(0.08f, 0.92f)
        val updated = _params.value.copy(splitPosition = clamped)
        _params.value = updated
        cameraEngine.updateParams(updated)
    }

    fun setGlobalContrast(value: Float) {
        updateParamsInternal(_params.value.copy(globalContrast = value.coerceIn(0f, 1f), activePresetId = "custom"))
    }

    fun setTechStrength(id: VdiaTechId, value: Float) {
        val v = value.coerceIn(0f, 1f)
        val cur = _params.value
        val next = when (id) {
            VdiaTechId.STDC -> cur
            VdiaTechId.SLGF -> cur.copy(slgfDepthWeight = v)
            VdiaTechId.TDFC -> cur.copy(tdfcStability = v)
            VdiaTechId.PDR0 -> cur.copy(pdrDimension = v)
            VdiaTechId.ISOT -> cur.copy(isotChromaSep = v)
            VdiaTechId.MSCR -> cur.copy(mscrRelief = v)
            VdiaTechId.ALEC -> cur.copy(alecEquilibrium = v)
            VdiaTechId.RMDT -> cur.copy(rmdtDither = v)
        }.copy(activePresetId = "custom")
        updateParamsInternal(next)
    }

    fun setTechEnabled(id: VdiaTechId, enabled: Boolean) {
        val cur = _params.value
        val next = when (id) {
            VdiaTechId.STDC -> cur.copy(stdcEnabled = enabled)
            VdiaTechId.SLGF -> cur.copy(slgfEnabled = enabled)
            VdiaTechId.TDFC -> cur.copy(tdfcEnabled = enabled)
            VdiaTechId.PDR0 -> cur.copy(pdr0Enabled = enabled)
            VdiaTechId.ISOT -> cur.copy(isotEnabled = enabled)
            VdiaTechId.MSCR -> cur.copy(mscrEnabled = enabled)
            VdiaTechId.ALEC -> cur.copy(alecEnabled = enabled)
            VdiaTechId.RMDT -> cur.copy(rmdtEnabled = enabled)
        }.copy(activePresetId = "custom")
        updateParamsInternal(next)
    }

    fun applyPreset(preset: VdiaPreset) {
        val targetMode = if (preset.id == "raw_ref") ViewMode.RAW else {
            if (_params.value.viewMode == ViewMode.RAW) ViewMode.VDIA else _params.value.viewMode
        }
        updateParamsInternal(preset.params.copy(viewMode = targetMode, splitPosition = _params.value.splitPosition))
    }

    fun logValidationSample(scenario: ValidationScenario) {
        val t = telemetry.value
        val p = _params.value
        val pass = VdiaMath.evaluatesAsPass(
            fps = t.fps,
            avgFrameMs = t.avgFrameMs,
            droppedFrames = t.droppedFrames,
            contrastSetting = p.globalContrast,
            dimensionalityIndex = t.dimensionalityIndex
        )
        val result = ValidationResult(
            scenarioId = scenario.id,
            timestampMs = System.currentTimeMillis(),
            contrastSetting = p.globalContrast,
            pdrSetting = p.pdrDimension,
            activeStages = p.enabledCount(),
            fps = t.fps,
            avgFrameMs = t.avgFrameMs,
            droppedFrames = t.droppedFrames,
            globalVariance = t.globalLumaVariance,
            microVolumeEnergy = t.microVolumeEnergy,
            dimensionalityIndex = t.dimensionalityIndex,
            thermalStatus = t.thermalStatus,
            passedTarget = pass
        )
        viewModelScope.launch {
            repository.saveValidationResult(result)
        }
    }

    fun clearValidationLog() {
        viewModelScope.launch {
            repository.clearValidationResults()
        }
    }

    fun refreshTakes() {
        viewModelScope.launch {
            _takes.value = repository.loadRecordedTakes()
        }
    }

    fun selectTake(take: RecordedTake?) {
        _selectedTake.value = take
    }

    fun deleteTake(take: RecordedTake) {
        viewModelScope.launch {
            repository.deleteTake(take)
            if (_selectedTake.value?.uri == take.uri) _selectedTake.value = null
            refreshTakes()
        }
    }

    private fun updateParamsInternal(next: VdiaParams) {
        _params.value = next
        cameraEngine.updateParams(next)
        viewModelScope.launch {
            repository.saveParams(next)
        }
    }

    override fun onCleared() {
        super.onCleared()
        cameraEngine.release()
    }
}
