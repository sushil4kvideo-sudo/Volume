package com.example.pipeline

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated H.264/HEVC video + AAC audio encoder feeding directly into
 * a MediaStore MP4 file. Video frames arrive via [inputSurface] straight from the
 * canonical VDIA composite FBO — ensuring preview and recorded output are identical.
 */
class VideoAudioEncoder(
    private val context: Context,
    val width: Int,
    val height: Int,
    private val fps: Int,
    private val recordAudio: Boolean,
    private val preferHevc: Boolean
) {
    companion object {
        private const val TAG = "VideoAudioEncoder"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_BITRATE = 128_000
        private const val DRAIN_TIMEOUT_US = 10_000L

        fun supportsHevc(): Boolean {
            return try {
                val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                codecs.any { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) } }
            } catch (_: Throwable) {
                false
            }
        }
    }

    var inputSurface: Surface? = null
        private set
    var codecMime: String = MediaFormat.MIMETYPE_VIDEO_AVC
        private set
    var outputUri: Uri? = null
        private set
    var outputDisplayName: String = ""
        private set

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var tempFile: File? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private val muxerLock = Any()
    private val running = AtomicBoolean(false)

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null
    private var audioActive = false
    private var startTimestampNs = -1L

    fun start(): Boolean {
        return try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            outputDisplayName = "VOLUMA_$timestamp.mp4"

            val mime = if (preferHevc && supportsHevc()) {
                MediaFormat.MIMETYPE_VIDEO_HEVC
            } else {
                MediaFormat.MIMETYPE_VIDEO_AVC
            }
            codecMime = mime

            val bitrate = (width.toLong() * height.toLong() * fps.toLong() / 5L)
                .coerceIn(6_000_000L, 20_000_000L).toInt()

            val videoFormat = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                }
            }

            videoEncoder = MediaCodec.createEncoderByType(mime).apply {
                configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = createInputSurface()
                start()
            }

            createMuxerOutput(outputDisplayName)
            audioActive = recordAudio && setupAudioEncoder()

            running.set(true)
            videoDrainThread = Thread({ drainVideoLoop() }, "VolumaVideoDrain").apply { start() }
            if (audioActive) {
                audioThread = Thread({ recordAndDrainAudioLoop() }, "VolumaAudioEnc").apply { start() }
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start encoder", t)
            stop()
            false
        }
    }

    private fun createMuxerOutput(displayName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Voluma")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert returned null")
            outputUri = uri
            pfd = resolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Unable to open MediaStore fd")
            muxer = MediaMuxer(pfd!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Voluma").apply { mkdirs() }
            val file = File(dir, displayName)
            tempFile = file
            outputUri = Uri.fromFile(file)
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioEncoder(): Boolean {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return false
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            audioRecord = recorder
            audioEncoder = enc
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Audio disabled for take: ${t.message}")
            audioRecord?.release()
            audioRecord = null
            audioEncoder?.release()
            audioEncoder = null
            false
        }
    }

    fun normalizePresentationTimeNs(rawNs: Long): Long {
        if (startTimestampNs < 0L) startTimestampNs = rawNs
        return (rawNs - startTimestampNs).coerceAtLeast(0L)
    }

    private fun tryStartMuxerLocked() {
        if (muxerStarted) return
        val readyVideo = videoTrackIndex >= 0
        val readyAudio = !audioActive || audioTrackIndex >= 0
        if (readyVideo && readyAudio) {
            muxer?.start()
            muxerStarted = true
            (muxerLock as Object).notifyAll()
        }
    }

    private fun drainVideoLoop() {
        val enc = videoEncoder ?: return
        val info = MediaCodec.BufferInfo()
        var eosSent = false
        while (running.get() || !eosSent) {
            val idx = try {
                enc.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US)
            } catch (_: IllegalStateException) {
                break
            }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        if (videoTrackIndex < 0) {
                            videoTrackIndex = muxer?.addTrack(enc.outputFormat) ?: -1
                            tryStartMuxerLocked()
                        }
                    }
                }
                idx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(idx)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && videoTrackIndex >= 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                try {
                                    muxer?.writeSampleData(videoTrackIndex, outBuf, info)
                                } catch (e: Exception) {
                                    Log.w(TAG, "Video write error: ${e.message}")
                                }
                            }
                        }
                    }
                    enc.releaseOutputBuffer(idx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        eosSent = true
                        break
                    }
                }
                !running.get() -> {
                    break
                }
            }
        }
    }

    private fun recordAndDrainAudioLoop() {
        val rec = audioRecord ?: return
        val enc = audioEncoder ?: return
        val readBuf = ByteArray(2048)
        val info = MediaCodec.BufferInfo()
        val startWallNs = System.nanoTime()

        try {
            rec.startRecording()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord start failed: ${t.message}")
            return
        }

        while (running.get()) {
            val inIdx = try {
                enc.dequeueInputBuffer(5_000L)
            } catch (_: IllegalStateException) {
                break
            }
            if (inIdx >= 0) {
                val n = rec.read(readBuf, 0, readBuf.size)
                if (n > 0) {
                    val inBuf = enc.getInputBuffer(inIdx)
                    inBuf?.clear()
                    inBuf?.put(readBuf, 0, n)
                    val ptsUs = (System.nanoTime() - startWallNs) / 1000L
                    enc.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                } else {
                    enc.queueInputBuffer(inIdx, 0, 0, (System.nanoTime() - startWallNs) / 1000L, 0)
                }
            }
            drainAudioOnce(enc, info)
        }

        // Send audio EOS
        try {
            val inIdx = enc.dequeueInputBuffer(10_000L)
            if (inIdx >= 0) {
                enc.queueInputBuffer(
                    inIdx, 0, 0, (System.nanoTime() - startWallNs) / 1000L,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
            repeat(5) { drainAudioOnce(enc, info) }
        } catch (_: Throwable) {
        }
        try {
            rec.stop()
        } catch (_: Throwable) {
        }
    }

    private fun drainAudioOnce(enc: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val outIdx = try {
                enc.dequeueOutputBuffer(info, 0L)
            } catch (_: IllegalStateException) {
                return
            }
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = muxer?.addTrack(enc.outputFormat) ?: -1
                            tryStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                try {
                                    muxer?.writeSampleData(audioTrackIndex, outBuf, info)
                                } catch (e: Exception) {
                                    Log.w(TAG, "Audio write error: ${e.message}")
                                }
                            }
                        }
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                }
                else -> return
            }
        }
    }

    /** Stops encoding, finalizes the MP4 container cleanly, and returns the MediaStore Uri. */
    fun stop(): Uri? {
        val wasRunning = running.getAndSet(false)
        try {
            if (wasRunning) {
                videoEncoder?.signalEndOfInputStream()
            }
        } catch (_: Throwable) {
        }

        try { videoDrainThread?.join(1500L) } catch (_: Throwable) {}
        try { audioThread?.join(1000L) } catch (_: Throwable) {}

        try { videoEncoder?.stop() } catch (_: Throwable) {}
        try { videoEncoder?.release() } catch (_: Throwable) {}
        videoEncoder = null

        try { audioEncoder?.stop() } catch (_: Throwable) {}
        try { audioEncoder?.release() } catch (_: Throwable) {}
        audioEncoder = null

        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null

        var finalValid = false
        synchronized(muxerLock) {
            if (muxerStarted) {
                try {
                    muxer?.stop()
                    finalValid = true
                } catch (e: Throwable) {
                    Log.w(TAG, "Muxer stop error: ${e.message}")
                }
            }
            try { muxer?.release() } catch (_: Throwable) {}
            muxer = null
            muxerStarted = false
        }

        try { pfd?.close() } catch (_: Throwable) {}
        pfd = null

        try { inputSurface?.release() } catch (_: Throwable) {}
        inputSurface = null

        val uri = outputUri
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            try {
                if (finalValid) {
                    val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    context.contentResolver.update(uri, values, null, null)
                } else {
                    context.contentResolver.delete(uri, null, null)
                    outputUri = null
                }
            } catch (_: Throwable) {
            }
        }
        return if (finalValid) outputUri else null
    }
}
