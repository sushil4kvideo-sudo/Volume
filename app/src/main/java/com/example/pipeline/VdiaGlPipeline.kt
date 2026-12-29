package com.example.pipeline

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.Matrix
import android.util.Log
import com.example.model.VdiaParams
import com.example.model.ViewMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Multi-pass OpenGL ES pipeline executing all 8 VDIA computational videography stages
 * into a single canonical composite FBO that feeds BOTH the preview screen and the
 * MediaCodec hardware video encoder — guaranteeing zero preview-vs-recording divergence.
 */
class VdiaGlPipeline {

    companion object {
        private const val TAG = "VdiaGlPipeline"
        private const val TELEMETRY_SIZE = 16
        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
        private val QUAD_TEX = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    }

    private val vertexBuf: FloatBuffer = createFloatBuffer(QUAD_COORDS)
    private val texBuf: FloatBuffer = createFloatBuffer(QUAD_TEX)
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val blitMvpMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    // Shader programs
    private var progPass1 = 0
    private var progPass2 = 0
    private var progPass3 = 0
    private var progPass4 = 0
    private var progBlit = 0

    // Framebuffer objects & backing textures
    private var fboWidth = 0
    private var fboHeight = 0
    private var halfWidth = 0
    private var halfHeight = 0

    private var oklabFbo = 0
    private var oklabTex = 0
    private var slgfFbo = 0
    private var slgfTex = 0
    private val tdfcFbo = IntArray(2)
    private val tdfcTex = IntArray(2)
    private var tdfcWriteIdx = 0
    private var compositeFbo = 0
    private var compositeTex = 0
    private var telemetryFbo = 0
    private var telemetryTex = 0

    private val readbackBuf = ByteBuffer.allocateDirect(TELEMETRY_SIZE * TELEMETRY_SIZE * 4)
        .order(ByteOrder.nativeOrder())
    private val readbackArray = ByteArray(TELEMETRY_SIZE * TELEMETRY_SIZE * 4)

    var supportsHalfFloat: Boolean = false
        private set
    var glRendererString: String = "Unknown GPU"
        private set
    var glVersionString: String = "ES 3.0"
        private set

    private var frameCounter = 0L
    private var currentAlecGain = 1.0f

    // Cached uniform/attribute locations per program
    private class ProgHandle(val id: Int) {
        val aPos = GLES20.glGetAttribLocation(id, "aPosition")
        val aTex = GLES20.glGetAttribLocation(id, "aTexCoord")
        val uTexMatrix = GLES20.glGetUniformLocation(id, "uTexMatrix")
        val uMvpMatrix = GLES20.glGetUniformLocation(id, "uMvpMatrix")
    }

    private lateinit var hP1: ProgHandle
    private lateinit var hP2: ProgHandle
    private lateinit var hP3: ProgHandle
    private lateinit var hP4: ProgHandle
    private lateinit var hBlit: ProgHandle

    fun init(): Boolean {
        glRendererString = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Mobile GPU"
        glVersionString = GLES20.glGetString(GLES20.GL_VERSION) ?: "OpenGL ES"
        val exts = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        supportsHalfFloat = exts.contains("GL_EXT_color_buffer_half_float") ||
            exts.contains("GL_EXT_color_buffer_float") ||
            exts.contains("GL_OES_texture_half_float")

        progPass1 = linkProgram(VdiaShaders.VERTEX_QUAD, VdiaShaders.FRAG_PASS1_STDC_OKLAB)
        progPass2 = linkProgram(VdiaShaders.VERTEX_QUAD, VdiaShaders.FRAG_PASS2_SLGF_DEPTH)
        progPass3 = linkProgram(VdiaShaders.VERTEX_QUAD, VdiaShaders.FRAG_PASS3_TDFC_TEMPORAL)
        progPass4 = linkProgram(VdiaShaders.VERTEX_QUAD, VdiaShaders.FRAG_PASS4_PDR0_COMPOSITE)
        progBlit = linkProgram(VdiaShaders.VERTEX_QUAD, VdiaShaders.FRAG_BLIT)

        if (progPass1 == 0 || progPass2 == 0 || progPass3 == 0 || progPass4 == 0 || progBlit == 0) {
            Log.e(TAG, "Failed to compile one or more VDIA shaders")
            return false
        }

        hP1 = ProgHandle(progPass1)
        hP2 = ProgHandle(progPass2)
        hP3 = ProgHandle(progPass3)
        hP4 = ProgHandle(progPass4)
        hBlit = ProgHandle(progBlit)

        // Create persistent 16x16 telemetry readback FBO
        val tRes = createColorFbo(TELEMETRY_SIZE, TELEMETRY_SIZE, false)
        telemetryFbo = tRes.first
        telemetryTex = tRes.second
        return true
    }

    fun ensureSize(width: Int, height: Int) {
        val safeW = width.coerceAtLeast(64)
        val safeH = height.coerceAtLeast(64)
        if (safeW == fboWidth && safeH == fboHeight && compositeFbo != 0) return

        deleteSizedFbos()
        fboWidth = safeW
        fboHeight = safeH
        halfWidth = (safeW / 2).coerceAtLeast(32)
        halfHeight = (safeH / 2).coerceAtLeast(32)

        // Pass 1 works cleanly on both RGBA16F and packed RGBA8
        val p1 = createColorFbo(fboWidth, fboHeight, false)
        oklabFbo = p1.first
        oklabTex = p1.second

        val p2 = createColorFbo(halfWidth, halfHeight, false)
        slgfFbo = p2.first
        slgfTex = p2.second

        for (i in 0..1) {
            val p3 = createColorFbo(halfWidth, halfHeight, false)
            tdfcFbo[i] = p3.first
            tdfcTex[i] = p3.second
        }

        val p4 = createColorFbo(fboWidth, fboHeight, false)
        compositeFbo = p4.first
        compositeTex = p4.second
        tdfcWriteIdx = 0
    }

    /**
     * Executes all 8 VDIA stages once into [compositeFbo].
     * Call [blitToCurrentSurface] afterward for both live preview and MediaCodec encoding.
     */
    fun processFrame(
        oesTexId: Int,
        texMatrix: FloatArray,
        params: VdiaParams,
        gyroMagRadSec: Float,
        horizonX: Float,
        horizonY: Float,
        focusNorm: Float,
        exposureLift: Float,
        sampleTelemetry: Boolean
    ): VdiaMath.FrameStats? {
        if (compositeFbo == 0) return null
        frameCounter++

        val prevTdfcIdx = 1 - tdfcWriteIdx
        val curTdfcFbo = tdfcFbo[tdfcWriteIdx]
        val curTdfcTex = tdfcTex[tdfcWriteIdx]
        val prevTdfcTex = tdfcTex[prevTdfcIdx]

        // --- PASS 1: STDC + Oklab linearization ---
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, oklabFbo)
        GLES20.glViewport(0, 0, fboWidth, fboHeight)
        GLES20.glUseProgram(progPass1)
        bindQuad(hP1, texMatrix, identityMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass1, "uOesTex"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass1, "uStdcEnabled"), if (params.stdcEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass1, "uAlecGain"), if (params.alecEnabled) currentAlecGain else 1f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass1, "uExposureLift"), exposureLift)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // --- PASS 2: SLGF structural depth field (half-res) ---
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, slgfFbo)
        GLES20.glViewport(0, 0, halfWidth, halfHeight)
        GLES20.glUseProgram(progPass2)
        bindQuad(hP2, identityMatrix, identityMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, oklabTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass2, "uOklabTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progPass2, "uTexelSize"), 1f / fboWidth, 1f / fboHeight)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progPass2, "uHorizonVec"), horizonX, horizonY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass2, "uFocusNorm"), focusNorm)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass2, "uSlgfEnabled"), if (params.slgfEnabled) 1f else 0f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // --- PASS 3: TDFC gyro-gated temporal depth coherence (ping-pong half-res) ---
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curTdfcFbo)
        GLES20.glViewport(0, 0, halfWidth, halfHeight)
        GLES20.glUseProgram(progPass3)
        bindQuad(hP3, identityMatrix, identityMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, slgfTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass3, "uSlgfTex"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTdfcTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass3, "uPrevTdfcTex"), 1)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass3, "uTdfcEnabled"), if (params.tdfcEnabled && frameCounter > 1L) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass3, "uTdfcStability"), params.tdfcStability)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass3, "uGyroMag"), gyroMagRadSec)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // --- PASS 4: PDR-0 + ISOT + MSCR + RMDT Composite ---
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, compositeFbo)
        GLES20.glViewport(0, 0, fboWidth, fboHeight)
        GLES20.glUseProgram(progPass4)
        bindQuad(hP4, identityMatrix, identityMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, oklabTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass4, "uOklabTex"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, curTdfcTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass4, "uTdfcTex"), 1)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progPass4, "uTexelSize"), 1f / fboWidth, 1f / fboHeight)

        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uGlobalContrast"), params.globalContrast)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uPdrDimension"), params.pdrDimension)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uSlgfDepthWeight"), params.slgfDepthWeight)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uIsotChromaSep"), params.isotChromaSep)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uMscrRelief"), params.mscrRelief)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uRmdtDither"), params.rmdtDither)

        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uPdr0Enabled"), if (params.pdr0Enabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uIsotEnabled"), if (params.isotEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uMscrEnabled"), if (params.mscrEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uRmdtEnabled"), if (params.rmdtEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uFrameSeed"), (frameCounter % 97L).toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPass4, "uSplitPos"), params.splitPosition)

        val modeInt = when (params.viewMode) {
            ViewMode.VDIA -> 0
            ViewMode.SPLIT -> 1
            ViewMode.RAW -> 2
            ViewMode.DEPTH -> 3
            ViewMode.RELIEF -> 4
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPass4, "uViewMode"), modeInt)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // Advance ping-pong index for next frame
        tdfcWriteIdx = prevTdfcIdx

        // Optional lightweight 16x16 GPU readback for real-time histogram, dimensionality index & ALEC
        return if (sampleTelemetry && telemetryFbo != 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, telemetryFbo)
            GLES20.glViewport(0, 0, TELEMETRY_SIZE, TELEMETRY_SIZE)
            GLES20.glUseProgram(progBlit)
            bindQuad(hBlit, identityMatrix, identityMatrix)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compositeTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progBlit, "uTexture"), 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            readbackBuf.rewind()
            GLES20.glReadPixels(
                0, 0, TELEMETRY_SIZE, TELEMETRY_SIZE,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readbackBuf
            )
            readbackBuf.rewind()
            readbackBuf.get(readbackArray)

            val stats = VdiaMath.analyzeReadbackRgba(readbackArray, TELEMETRY_SIZE, TELEMETRY_SIZE)
            if (params.alecEnabled) {
                currentAlecGain = VdiaMath.computeAlecGainTrim(
                    currentGain = currentAlecGain,
                    measuredMeanLuma = stats.meanLuma,
                    targetLuma = 0.46f,
                    equilibriumStrength = params.alecEquilibrium
                )
            } else {
                currentAlecGain = 1.0f
            }
            stats
        } else {
            null
        }
    }

    fun getCurrentAlecGain(): Float = currentAlecGain

    /**
     * Copies the canonical composite FBO onto whichever EGLSurface is currently bound
     * (either the viewfinder TextureView or the MediaCodec hardware encoder InputSurface).
     * Uses center-crop scaling so aspect ratio is never distorted.
     */
    fun blitToCurrentSurface(surfaceWidth: Int, surfaceHeight: Int, centerCrop: Boolean) {
        if (compositeTex == 0 || surfaceWidth <= 0 || surfaceHeight <= 0) return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glClearColor(0.03f, 0.035f, 0.043f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        Matrix.setIdentityM(blitMvpMatrix, 0)
        if (centerCrop && fboWidth > 0 && fboHeight > 0) {
            val srcAspect = fboWidth.toFloat() / fboHeight.toFloat()
            val dstAspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            if (srcAspect > dstAspect) {
                Matrix.scaleM(blitMvpMatrix, 0, srcAspect / dstAspect, 1f, 1f)
            } else {
                Matrix.scaleM(blitMvpMatrix, 0, 1f, dstAspect / srcAspect, 1f)
            }
        }

        GLES20.glUseProgram(progBlit)
        bindQuad(hBlit, identityMatrix, blitMvpMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compositeTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBlit, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindQuad(h: ProgHandle, texMat: FloatArray, mvpMat: FloatArray) {
        GLES20.glEnableVertexAttribArray(h.aPos)
        GLES20.glVertexAttribPointer(h.aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuf)
        GLES20.glEnableVertexAttribArray(h.aTex)
        GLES20.glVertexAttribPointer(h.aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf)
        GLES20.glUniformMatrix4fv(h.uTexMatrix, 1, false, texMat, 0)
        GLES20.glUniformMatrix4fv(h.uMvpMatrix, 1, false, mvpMat, 0)
    }

    private fun createColorFbo(w: Int, h: Int, tryHalfFloat: Boolean): Pair<Int, Int> {
        val texIds = IntArray(1)
        val fboIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        if (tryHalfFloat && supportsHalfFloat) {
            GLES30.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F,
                w, h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null
            )
        } else {
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
        }

        GLES20.glGenFramebuffers(1, fboIds, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, texIds[0], 0
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fboIds[0] to texIds[0]
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile error: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun deleteSizedFbos() {
        val fbos = intArrayOf(oklabFbo, slgfFbo, tdfcFbo[0], tdfcFbo[1], compositeFbo).filter { it != 0 }.toIntArray()
        val texs = intArrayOf(oklabTex, slgfTex, tdfcTex[0], tdfcTex[1], compositeTex).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        oklabFbo = 0; oklabTex = 0
        slgfFbo = 0; slgfTex = 0
        tdfcFbo[0] = 0; tdfcFbo[1] = 0; tdfcTex[0] = 0; tdfcTex[1] = 0
        compositeFbo = 0; compositeTex = 0
    }

    fun release() {
        deleteSizedFbos()
        if (telemetryFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(telemetryFbo), 0)
        if (telemetryTex != 0) GLES20.glDeleteTextures(1, intArrayOf(telemetryTex), 0)
        intArrayOf(progPass1, progPass2, progPass3, progPass4, progBlit).forEach {
            if (it != 0) GLES20.glDeleteProgram(it)
        }
        telemetryFbo = 0; telemetryTex = 0
        progPass1 = 0; progPass2 = 0; progPass3 = 0; progPass4 = 0; progBlit = 0
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(data); position(0) }
}
