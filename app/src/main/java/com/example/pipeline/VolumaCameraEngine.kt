package com.example.pipeline

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.display.DisplayManager
import android.net.Uri
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat
import com.example.model.FrameTelemetry
import com.example.model.HardwareProfile
import com.example.model.LensInfo
import com.example.model.TakeSidecar
import com.example.model.VdiaParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unified Single-Graph Video Camera Engine.
 * Orchestrates:
 *   Camera2 -> SurfaceTexture (OES) -> VDIA 8-Stage GLSL Pipeline -> Single Composite FBO
 *     -> (1) Live TextureView EGLSurface
 *     -> (2) MediaCodec Hardware Encoder EGLSurface (identical pixels, zero divergence!)
 *
 * Also drives live gyroscope (TDFC), gravity (SLGF horizon), AE/AWB lock, thermal readout,
 * and low-overhead GPU histogram/dimensionality telemetry.
 */
class VolumaCameraEngine(
    private val context: Context,
    private val onTakeFinalized: (Uri, String, TakeSidecar) -> Unit
) : SensorEventListener {

    companion object {
        private const val TAG = "VolumaCameraEngine"
        private const val TELEMETRY_INTERVAL_FRAMES = 6
    }

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var eglCore: EglCore? = null
    private var glPipeline: VdiaGlPipeline? = null
    private var previewEglSurface: EGLSurface? = null
    private var encoderEglSurface: EGLSurface? = null
    private var encoder: VideoAudioEncoder? = null
    private var previewSurface: Surface? = null
    private var previewWidth = 0
    private var previewHeight = 0

    private var cameraOesTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null

    private val texMatrix = FloatArray(16)
    private var captureWidth = 1280
    private var captureHeight = 720
    private var activeCameraId = ""
    private var aeAwbLocked = false

    @Volatile private var currentParams = VdiaParams()
    @Volatile private var gyroMagRadSec = 0f
    @Volatile private var horizonX = 0f
    @Volatile private var horizonY = -1f
    @Volatile private var lastIso = 0
    @Volatile private var lastShutterNs = 0L
    @Volatile private var lastFocusDiopters = 0f
    @Volatile private var isRecordingFlag = false
    @Volatile private var recordingStartWallMs = 0L
    @Volatile private var hasAudioPermission = false
    @Volatile private var sensorOrientation = 90
    @Volatile private var lensFacingFront = false

    // Rolling timing stats on render thread
    private var frameCount = 0L
    private var droppedFrames = 0L
    private var frameWindowStartNs = 0L
    private var frameWindowCount = 0
    private var emaFrameMs = 16.6f
    private var maxFrameMs = 16.6f
    private var recFrameCount = 0L
    private var recDroppedFrames = 0L
    private var lastStats = VdiaMath.FrameStats(0f, 0f, 0f, 0f, 0f, 0f, List(24) { 0f })

    private val _hardwareProfile = MutableStateFlow(HardwareProfile())
    val hardwareProfile: StateFlow<HardwareProfile> = _hardwareProfile.asStateFlow()

    private val _telemetry = MutableStateFlow(FrameTelemetry())
    val telemetry: StateFlow<FrameTelemetry> = _telemetry.asStateFlow()

    private val _cameraState = MutableStateFlow<CameraEngineState>(CameraEngineState.Idle)
    val cameraState: StateFlow<CameraEngineState> = _cameraState.asStateFlow()

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    sealed class CameraEngineState {
        data object Idle : CameraEngineState()
        data object Opening : CameraEngineState()
        data object Streaming : CameraEngineState()
        data object Unavailable : CameraEngineState()
        data class Error(val message: String) : CameraEngineState()
    }

    fun updateParams(params: VdiaParams) {
        currentParams = params
    }

    fun setAudioPermission(granted: Boolean) {
        hasAudioPermission = granted
    }

    fun probeHardware() {
        // Do not query CameraManager before the runtime CAMERA permission is granted.
        // The ViewModel is created before the permission dialog on a fresh install.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.d(TAG, "Camera hardware probe deferred until CAMERA permission is granted")
            return
        }

        val cameraIds = try {
            cameraManager.cameraIdList
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to enumerate Camera2 camera IDs", t)
            _cameraState.value = CameraEngineState.Error(
                "Camera hardware scan failed: ${t.message ?: t.javaClass.simpleName}"
            )
            return
        }

        val lenses = mutableListOf<LensInfo>()
        cameraIds.forEach { id ->
            // A single broken/unsupported camera entry must not hide the remaining sensors.
            try {
                val chars = cameraManager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT
                val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val focalMm = focalLengths?.firstOrNull() ?: 4.2f
                val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                val maxFps = fpsRanges?.maxOfOrNull { it.upper } ?: 30
                val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                val hasOis = oisModes?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
                val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

                val label = when {
                    isFront -> "Front"
                    focalMm < 2.6f -> "0.6×"
                    focalMm > 6.5f -> "2×"
                    else -> "1.0×"
                }
                lenses += LensInfo(
                    cameraId = id,
                    label = label,
                    isFront = isFront,
                    focalLengthMm = focalMm,
                    maxFps = maxFps,
                    hasOis = hasOis,
                    hasManualFocus = minFocus > 0f
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Skipping unreadable camera ID $id: ${t.message}", t)
            }
        }

        val sorted = lenses.sortedWith(compareBy<LensInfo> { it.isFront }.thenBy { it.focalLengthMm })
        // Publish the full detection result even when no preferred rear lens exists.
        _hardwareProfile.value = _hardwareProfile.value.copy(
            availableLenses = sorted,
            supportsHevcEncoder = VideoAudioEncoder.supportsHevc(),
            thermalStatus = readThermalLabel()
        )

        val chosen = if (activeCameraId.isNotEmpty() && sorted.any { it.cameraId == activeCameraId }) {
            sorted.first { it.cameraId == activeCameraId }
        } else {
            sorted.firstOrNull { !it.isFront && it.label == "1.0×" }
                ?: sorted.firstOrNull { !it.isFront }
                ?: sorted.firstOrNull()
        }

        if (chosen != null) {
            activeCameraId = chosen.cameraId
            updateProfileForCamera(chosen.cameraId, sorted)
        } else {
            activeCameraId = ""
            _cameraState.value = CameraEngineState.Unavailable
        }
    }

    private fun updateProfileForCamera(cameraId: String, lenses: List<LensInfo>) {
        try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            val hwLevel = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                else -> "LEGACY"
            }
            val lens = lenses.firstOrNull { it.cameraId == cameraId }

            _hardwareProfile.value = _hardwareProfile.value.copy(
                activeCameraId = cameraId,
                activeLensLabel = lens?.label ?: "1.0×",
                sensorWidthMm = physSize?.width ?: 0f,
                sensorHeightMm = physSize?.height ?: 0f,
                captureWidth = captureWidth,
                captureHeight = captureHeight,
                supportsHevcEncoder = VideoAudioEncoder.supportsHevc(),
                supportsOis = oisModes?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
                supportsEis = eisModes?.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true,
                supportsAeLock = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
                supportsAwbLock = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
                availableLenses = lenses,
                hardwareLevel = hwLevel,
                thermalStatus = readThermalLabel()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Profile update failed: ${t.message}")
        }
    }

    fun start(surface: Surface, width: Int, height: Int) {
        previewSurface = surface
        previewWidth = width
        previewHeight = height
        probeHardware()

        if (renderThread != null) {
            renderHandler?.post { attachPreviewSurfaceInternal(surface, width, height) }
            return
        }

        renderThread = HandlerThread("VolumaRenderThread").apply { start() }
        renderHandler = Handler(renderThread!!.looper)
        cameraThread = HandlerThread("VolumaCameraThread").apply { start() }
        cameraHandler = Handler(cameraThread!!.looper)

        registerSensors()

        renderHandler?.post {
            val egl = EglCore()
            if (!egl.init()) {
                _cameraState.value = CameraEngineState.Error("OpenGL ES / EGL14 initialization failed")
                return@post
            }
            eglCore = egl
            attachPreviewSurfaceInternal(surface, width, height)

            val pipeline = VdiaGlPipeline()
            if (!pipeline.init()) {
                _cameraState.value = CameraEngineState.Error("VDIA shader compilation failed")
                return@post
            }
            glPipeline = pipeline

            _hardwareProfile.value = _hardwareProfile.value.copy(
                supportsHalfFloatFbo = pipeline.supportsHalfFloat,
                glRenderer = pipeline.glRendererString,
                glVersion = pipeline.glVersionString
            )

            // Create OES external texture for Camera2
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            cameraOesTexId = tex[0]

            val st = SurfaceTexture(cameraOesTexId)
            st.setOnFrameAvailableListener({ onCameraFrameAvailable() }, renderHandler)
            cameraSurfaceTexture = st

            if (activeCameraId.isNotEmpty()) {
                openCamera(activeCameraId)
            } else {
                _cameraState.value = CameraEngineState.Unavailable
            }
        }
    }

    fun onPreviewSizeChanged(width: Int, height: Int) {
        previewWidth = width
        previewHeight = height
    }

    private fun attachPreviewSurfaceInternal(surface: Surface, width: Int, height: Int) {
        val egl = eglCore ?: return
        try {
            egl.destroySurface(previewEglSurface)
            previewEglSurface = egl.createWindowSurface(surface)
            previewWidth = width
            previewHeight = height
            egl.makeCurrent(previewEglSurface!!)
        } catch (t: Throwable) {
            Log.e(TAG, "Attach preview surface failed: ${t.message}")
        }
    }

    fun switchLens(cameraId: String) {
        if (cameraId == activeCameraId) return
        if (isRecordingFlag) stopRecording()
        activeCameraId = cameraId
        updateProfileForCamera(cameraId, _hardwareProfile.value.availableLenses)
        cameraHandler?.post {
            closeCameraInternal()
            openCamera(cameraId)
        }
    }

    fun toggleAeAwbLock() {
        aeAwbLocked = !aeAwbLocked
        _isLocked.value = aeAwbLocked
        val req = previewRequestBuilder ?: return
        val session = captureSession ?: return
        cameraHandler?.post {
            try {
                req.set(CaptureRequest.CONTROL_AE_LOCK, aeAwbLocked)
                req.set(CaptureRequest.CONTROL_AWB_LOCK, aeAwbLocked)
                session.setRepeatingRequest(req.build(), captureCallback, cameraHandler)
            } catch (t: Throwable) {
                Log.w(TAG, "AE/AWB lock update failed: ${t.message}")
            }
        }
    }

    fun startRecording() {
        if (isRecordingFlag) return
        renderHandler?.post {
            val egl = eglCore ?: return@post
            val isPortrait = isPortraitDisplay() && (sensorOrientation == 90 || sensorOrientation == 270)
            val recW = (if (isPortrait) captureHeight else captureWidth).coerceAtLeast(360)
            val recH = (if (isPortrait) captureWidth else captureHeight).coerceAtLeast(360)
            // Keep dimensions even for hardware encoders
            val evenW = (recW / 2) * 2
            val evenH = (recH / 2) * 2

            val enc = VideoAudioEncoder(
                context = context,
                width = evenW,
                height = evenH,
                fps = 30,
                recordAudio = hasAudioPermission,
                preferHevc = false // H.264 High Profile guarantees widest playback across all Android devices/emulators
            )
            if (!enc.start() || enc.inputSurface == null) {
                Log.e(TAG, "Encoder failed to start")
                return@post
            }
            try {
                encoderEglSurface = egl.createWindowSurface(enc.inputSurface!!)
                encoder = enc
                isRecordingFlag = true
                recordingStartWallMs = System.currentTimeMillis()
                recFrameCount = 0L
                recDroppedFrames = 0L
                _telemetry.value = _telemetry.value.copy(isRecording = true, recordingDurationMs = 0L)
            } catch (t: Throwable) {
                Log.e(TAG, "Encoder EGLSurface failed", t)
                enc.stop()
            }
        }
    }

    fun stopRecording() {
        if (!isRecordingFlag) return
        isRecordingFlag = false
        renderHandler?.post {
            val egl = eglCore
            val enc = encoder
            val encSurf = encoderEglSurface
            encoder = null
            encoderEglSurface = null

            val paramsSnap = currentParams
            val statsSnap = lastStats
            val avgMsSnap = emaFrameMs
            val dropSnap = recDroppedFrames
            val durMs = (System.currentTimeMillis() - recordingStartWallMs).coerceAtLeast(0L)
            val fpsSnap = if (durMs > 250L) (recFrameCount * 1000f / durMs).coerceIn(1f, 120f) else _telemetry.value.fps

            if (egl != null) {
                previewEglSurface?.let { egl.makeCurrent(it) }
                egl.destroySurface(encSurf)
            }

            if (enc != null) {
                val uri = enc.stop()
                if (uri != null) {
                    val sidecar = TakeSidecar(
                        contrastSetting = paramsSnap.globalContrast,
                        pdrSetting = paramsSnap.pdrDimension,
                        slgfSetting = paramsSnap.slgfDepthWeight,
                        isotSetting = paramsSnap.isotChromaSep,
                        mscrSetting = paramsSnap.mscrRelief,
                        activeStages = paramsSnap.enabledCount(),
                        viewMode = paramsSnap.viewMode.code,
                        avgFps = fpsSnap,
                        avgFrameMs = avgMsSnap,
                        droppedFrames = dropSnap,
                        globalVariance = statsSnap.lumaVariance,
                        microVolumeEnergy = statsSnap.microVolumeEnergy,
                        dimensionalityIndex = statsSnap.dimensionalityIndex,
                        codecMime = enc.codecMime
                    )
                    onTakeFinalized(uri, enc.outputDisplayName, sidecar)
                }
            }
            _telemetry.value = _telemetry.value.copy(isRecording = false, recordingDurationMs = 0L)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(cameraId: String) {
        _cameraState.value = CameraEngineState.Opening
        try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            lensFacingFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
            val chosen = chooseOptimalVideoSize(sizes)
            captureWidth = chosen.width
            captureHeight = chosen.height
            _hardwareProfile.value = _hardwareProfile.value.copy(
                captureWidth = captureWidth,
                captureHeight = captureHeight
            )

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createCaptureSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    _cameraState.value = CameraEngineState.Unavailable
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    _cameraState.value = CameraEngineState.Error("Camera2 error code $error")
                }
            }, cameraHandler)
        } catch (t: Throwable) {
            Log.e(TAG, "openCamera failed", t)
            _cameraState.value = CameraEngineState.Error(t.message ?: "Unable to open camera")
        }
    }

    private fun chooseOptimalVideoSize(sizes: Array<Size>): Size {
        // Target crisp 1280x720 or 1920x1080 16:9 video for guaranteed smooth real-time 8-stage GPU throughput
        val sixteenNine = sizes.filter {
            val ratio = it.width.toFloat() / it.height.toFloat()
            abs(ratio - (16f / 9f)) < 0.08f && it.width in 640..1920
        }.sortedByDescending { it.width }
        return sixteenNine.firstOrNull { it.width == 1280 && it.height == 720 }
            ?: sixteenNine.firstOrNull { it.width <= 1280 }
            ?: sixteenNine.firstOrNull()
            ?: sizes.minByOrNull { abs(it.width * it.height - 1280 * 720) }
            ?: Size(1280, 720)
    }

    private fun createCaptureSession(camera: CameraDevice) {
        val st = cameraSurfaceTexture ?: return
        st.setDefaultBufferSize(captureWidth, captureHeight)
        cameraInputSurface?.release()
        val inputSurf = Surface(st)
        cameraInputSurface = inputSurf

        try {
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(inputSurf)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_LOCK, aeAwbLocked)
                set(CaptureRequest.CONTROL_AWB_LOCK, aeAwbLocked)

                val chars = cameraManager.getCameraCharacteristics(camera.id)
                val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                val targetRange = ranges?.firstOrNull { it.lower == 30 && it.upper == 30 }
                    ?: ranges?.firstOrNull { it.upper >= 30 && it.lower <= 30 }
                    ?: Range(24, 30)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, targetRange)

                val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                if (eisModes?.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true) {
                    set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                }
            }
            previewRequestBuilder = req

            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(inputSurf), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(req.build(), captureCallback, cameraHandler)
                        _cameraState.value = CameraEngineState.Streaming
                    } catch (t: Throwable) {
                        _cameraState.value = CameraEngineState.Error(t.message ?: "Session start failed")
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    _cameraState.value = CameraEngineState.Error("Camera2 session configuration failed")
                }
            }, cameraHandler)
        } catch (t: Throwable) {
            _cameraState.value = CameraEngineState.Error(t.message ?: "Create session failed")
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            lastIso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: lastIso
            lastShutterNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: lastShutterNs
            lastFocusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: lastFocusDiopters
        }
    }

    private fun onCameraFrameAvailable() {
        val egl = eglCore ?: return
        val pipeline = glPipeline ?: return
        val st = cameraSurfaceTexture ?: return
        val prevSurf = previewEglSurface ?: return

        val startNs = System.nanoTime()
        try {
            if (!egl.makeCurrent(prevSurf)) return
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
        } catch (t: Throwable) {
            Log.w(TAG, "Frame update failed: ${t.message}")
            return
        }

        // Keep FBO aspect matching upright sensor frame orientation for display/portrait feel
        val isPortrait = isPortraitDisplay()
        val fboW = if (isPortrait && (sensorOrientation == 90 || sensorOrientation == 270)) captureHeight else captureWidth
        val fboH = if (isPortrait && (sensorOrientation == 90 || sensorOrientation == 270)) captureWidth else captureHeight
        pipeline.ensureSize(fboW, fboH)

        frameCount++
        val params = currentParams
        val sampleStats = (frameCount % TELEMETRY_INTERVAL_FRAMES == 0L)
        val focusNorm = (1f - (lastFocusDiopters / 10f).coerceIn(0f, 1f))
        val expLift = ((lastIso - 100f) / 1600f).coerceIn(0f, 1f)

        val stats = pipeline.processFrame(
            oesTexId = cameraOesTexId,
            texMatrix = texMatrix,
            params = params,
            gyroMagRadSec = gyroMagRadSec,
            horizonX = horizonX,
            horizonY = horizonY,
            focusNorm = focusNorm,
            exposureLift = expLift,
            sampleTelemetry = sampleStats
        )

        // 1) Blit canonical composite frame -> Live Preview TextureView
        pipeline.blitToCurrentSurface(previewWidth.coerceAtLeast(1), previewHeight.coerceAtLeast(1), centerCrop = true)
        egl.swapBuffers(prevSurf)

        // 2) Blit EXACT SAME canonical composite frame -> MediaCodec Hardware Encoder!
        val encSurf = encoderEglSurface
        val enc = encoder
        if (isRecordingFlag && encSurf != null && enc != null) {
            if (egl.makeCurrent(encSurf)) {
                pipeline.blitToCurrentSurface(enc.width, enc.height, centerCrop = true)
                val ptsNs = enc.normalizePresentationTimeNs(st.timestamp)
                egl.setPresentationTime(encSurf, ptsNs)
                egl.swapBuffers(encSurf)
                recFrameCount++
            }
            egl.makeCurrent(prevSurf)
        }

        // Frame timing telemetry
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        emaFrameMs = emaFrameMs * 0.88f + elapsedMs * 0.12f
        if (elapsedMs > maxFrameMs) maxFrameMs = elapsedMs
        if (elapsedMs > 42f) {
            droppedFrames++
            if (isRecordingFlag) recDroppedFrames++
        }

        frameWindowCount++
        if (frameWindowStartNs == 0L) frameWindowStartNs = startNs
        val windowElapsed = startNs - frameWindowStartNs

        if (stats != null) lastStats = stats

        if (windowElapsed >= 220_000_000L || stats != null) {
            val fps = if (windowElapsed > 0L) {
                (frameWindowCount * 1_000_000_000f / windowElapsed).coerceIn(0f, 120f)
            } else _telemetry.value.fps
            if (windowElapsed >= 500_000_000L) {
                frameWindowStartNs = startNs
                frameWindowCount = 0
            }

            _telemetry.value = FrameTelemetry(
                fps = fps,
                avgFrameMs = emaFrameMs,
                maxFrameMs = maxFrameMs,
                droppedFrames = droppedFrames,
                totalFrames = frameCount,
                globalLumaMean = lastStats.meanLuma,
                globalLumaVariance = lastStats.lumaVariance,
                rawLumaVariance = lastStats.rawLumaVariance,
                microVolumeEnergy = lastStats.microVolumeEnergy,
                dimensionalityIndex = lastStats.dimensionalityIndex,
                chromaSpread = lastStats.chromaSpread,
                iso = lastIso,
                shutterNs = lastShutterNs,
                focusDistanceDiopters = lastFocusDiopters,
                gyroAngularVelocity = gyroMagRadSec,
                alecGainTrim = pipeline.getCurrentAlecGain(),
                thermalStatus = readThermalLabel(),
                histogramBins = lastStats.histogramBins,
                isRecording = isRecordingFlag,
                recordingDurationMs = if (isRecordingFlag) (System.currentTimeMillis() - recordingStartWallMs).coerceAtLeast(0L) else 0L
            )
        }
    }

    private fun isPortraitDisplay(): Boolean {
        val rot = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        return rot == Surface.ROTATION_0 || rot == Surface.ROTATION_180
    }

    private fun registerSensors() {
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                gyroMagRadSec = gyroMagRadSec * 0.65f + mag * 0.35f
            }
            Sensor.TYPE_GRAVITY -> {
                val rot = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
                val angleOffset = when (rot) {
                    Surface.ROTATION_90 -> Math.PI / 2.0
                    Surface.ROTATION_180 -> Math.PI
                    Surface.ROTATION_270 -> -Math.PI / 2.0
                    else -> 0.0
                }
                val baseAngle = atan2(event.values[1].toDouble(), event.values[0].toDouble()) + angleOffset
                horizonX = cos(baseAngle).toFloat()
                horizonY = (-sin(baseAngle)).toFloat()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun readThermalLabel(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Nominal"
        return when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Nominal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "Hot"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            else -> "Nominal"
        }
    }

    private fun closeCameraInternal() {
        try { captureSession?.close() } catch (_: Throwable) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Throwable) {}
        cameraDevice = null
        cameraInputSurface?.release()
        cameraInputSurface = null
    }

    fun release() {
        if (isRecordingFlag) {
            isRecordingFlag = false
            encoder?.stop()
            encoder = null
        }
        sensorManager.unregisterListener(this)

        cameraHandler?.post { closeCameraInternal() }
        renderHandler?.post {
            cameraSurfaceTexture?.setOnFrameAvailableListener(null)
            cameraSurfaceTexture?.release()
            cameraSurfaceTexture = null
            if (cameraOesTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(cameraOesTexId), 0)
                cameraOesTexId = 0
            }
            glPipeline?.release()
            glPipeline = null
            eglCore?.destroySurface(encoderEglSurface)
            eglCore?.destroySurface(previewEglSurface)
            encoderEglSurface = null
            previewEglSurface = null
            eglCore?.release()
            eglCore = null
        }

        cameraThread?.quitSafely()
        renderThread?.quitSafely()
        cameraThread = null
        renderThread = null
        cameraHandler = null
        renderHandler = null
    }
}
