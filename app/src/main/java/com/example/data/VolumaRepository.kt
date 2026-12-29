package com.example.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.RecordedTake
import com.example.model.TakeSidecar
import com.example.model.ValidationResult
import com.example.model.VdiaParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val Context.volumaDataStore: DataStore<Preferences> by preferencesDataStore(name = "voluma_prefs")

/**
 * Persists VDIA pipeline parameters, validation benchmark logs, and reads real recorded
 * MP4 takes from MediaStore paired with their sidecar telemetry snapshots.
 */
class VolumaRepository(private val context: Context) {

    companion object {
        private val KEY_VALIDATION_JSON = stringPreferencesKey("validation_results_json")
        private val KEY_PARAMS_JSON = stringPreferencesKey("vdia_params_json")
    }

    private val sidecarDir: File
        get() = File(context.filesDir, "take_sidecars").apply { mkdirs() }

    val validationResultsFlow: Flow<Map<String, ValidationResult>> =
        context.volumaDataStore.data.map { prefs ->
            decodeValidationMap(prefs[KEY_VALIDATION_JSON])
        }

    suspend fun saveValidationResult(result: ValidationResult) {
        context.volumaDataStore.edit { prefs ->
            val current = decodeValidationMap(prefs[KEY_VALIDATION_JSON]).toMutableMap()
            current[result.scenarioId] = result
            prefs[KEY_VALIDATION_JSON] = encodeValidationMap(current)
        }
    }

    suspend fun clearValidationResults() {
        context.volumaDataStore.edit { prefs ->
            prefs.remove(KEY_VALIDATION_JSON)
        }
    }

    suspend fun saveParams(params: VdiaParams) {
        context.volumaDataStore.edit { prefs ->
            val obj = JSONObject().apply {
                put("globalContrast", params.globalContrast.toDouble())
                put("pdrDimension", params.pdrDimension.toDouble())
                put("slgfDepthWeight", params.slgfDepthWeight.toDouble())
                put("tdfcStability", params.tdfcStability.toDouble())
                put("isotChromaSep", params.isotChromaSep.toDouble())
                put("mscrRelief", params.mscrRelief.toDouble())
                put("alecEquilibrium", params.alecEquilibrium.toDouble())
                put("rmdtDither", params.rmdtDither.toDouble())
                put("stdcEnabled", params.stdcEnabled)
                put("slgfEnabled", params.slgfEnabled)
                put("tdfcEnabled", params.tdfcEnabled)
                put("pdr0Enabled", params.pdr0Enabled)
                put("isotEnabled", params.isotEnabled)
                put("mscrEnabled", params.mscrEnabled)
                put("alecEnabled", params.alecEnabled)
                put("rmdtEnabled", params.rmdtEnabled)
                put("activePresetId", params.activePresetId)
            }
            prefs[KEY_PARAMS_JSON] = obj.toString()
        }
    }

    val savedParamsFlow: Flow<VdiaParams?> =
        context.volumaDataStore.data.map { prefs ->
            val raw = prefs[KEY_PARAMS_JSON] ?: return@map null
            try {
                val obj = JSONObject(raw)
                VdiaParams(
                    globalContrast = obj.optDouble("globalContrast", 0.08).toFloat(),
                    pdrDimension = obj.optDouble("pdrDimension", 0.84).toFloat(),
                    slgfDepthWeight = obj.optDouble("slgfDepthWeight", 0.78).toFloat(),
                    tdfcStability = obj.optDouble("tdfcStability", 0.76).toFloat(),
                    isotChromaSep = obj.optDouble("isotChromaSep", 0.72).toFloat(),
                    mscrRelief = obj.optDouble("mscrRelief", 0.54).toFloat(),
                    alecEquilibrium = obj.optDouble("alecEquilibrium", 0.65).toFloat(),
                    rmdtDither = obj.optDouble("rmdtDither", 0.60).toFloat(),
                    stdcEnabled = obj.optBoolean("stdcEnabled", true),
                    slgfEnabled = obj.optBoolean("slgfEnabled", true),
                    tdfcEnabled = obj.optBoolean("tdfcEnabled", true),
                    pdr0Enabled = obj.optBoolean("pdr0Enabled", true),
                    isotEnabled = obj.optBoolean("isotEnabled", true),
                    mscrEnabled = obj.optBoolean("mscrEnabled", true),
                    alecEnabled = obj.optBoolean("alecEnabled", true),
                    rmdtEnabled = obj.optBoolean("rmdtEnabled", true),
                    activePresetId = obj.optString("activePresetId", "pdr_zero_08")
                )
            } catch (_: Throwable) {
                null
            }
        }

    suspend fun saveTakeSidecar(displayName: String, sidecar: TakeSidecar) = withContext(Dispatchers.IO) {
        try {
            val file = File(sidecarDir, "$displayName.json")
            val obj = JSONObject().apply {
                put("contrastSetting", sidecar.contrastSetting.toDouble())
                put("pdrSetting", sidecar.pdrSetting.toDouble())
                put("slgfSetting", sidecar.slgfSetting.toDouble())
                put("isotSetting", sidecar.isotSetting.toDouble())
                put("mscrSetting", sidecar.mscrSetting.toDouble())
                put("activeStages", sidecar.activeStages)
                put("viewMode", sidecar.viewMode)
                put("avgFps", sidecar.avgFps.toDouble())
                put("avgFrameMs", sidecar.avgFrameMs.toDouble())
                put("droppedFrames", sidecar.droppedFrames)
                put("globalVariance", sidecar.globalVariance.toDouble())
                put("microVolumeEnergy", sidecar.microVolumeEnergy.toDouble())
                put("dimensionalityIndex", sidecar.dimensionalityIndex.toDouble())
                put("codecMime", sidecar.codecMime)
            }
            file.writeText(obj.toString())
        } catch (_: Throwable) {
        }
    }

    private fun readTakeSidecar(displayName: String): TakeSidecar? {
        val file = File(sidecarDir, "$displayName.json")
        if (!file.exists()) return null
        return try {
            val obj = JSONObject(file.readText())
            TakeSidecar(
                contrastSetting = obj.optDouble("contrastSetting", 0.08).toFloat(),
                pdrSetting = obj.optDouble("pdrSetting", 0.84).toFloat(),
                slgfSetting = obj.optDouble("slgfSetting", 0.78).toFloat(),
                isotSetting = obj.optDouble("isotSetting", 0.72).toFloat(),
                mscrSetting = obj.optDouble("mscrSetting", 0.54).toFloat(),
                activeStages = obj.optInt("activeStages", 8),
                viewMode = obj.optString("viewMode", "VDIA"),
                avgFps = obj.optDouble("avgFps", 0.0).toFloat(),
                avgFrameMs = obj.optDouble("avgFrameMs", 0.0).toFloat(),
                droppedFrames = obj.optLong("droppedFrames", 0L),
                globalVariance = obj.optDouble("globalVariance", 0.0).toFloat(),
                microVolumeEnergy = obj.optDouble("microVolumeEnergy", 0.0).toFloat(),
                dimensionalityIndex = obj.optDouble("dimensionalityIndex", 0.0).toFloat(),
                codecMime = obj.optString("codecMime", "video/avc")
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** Queries real MP4 files saved by Voluma in MediaStore (zero fake clips). */
    suspend fun loadRecordedTakes(): List<RecordedTake> = withContext(Dispatchers.IO) {
        val takes = mutableListOf<RecordedTake>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.SIZE
            )
            val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("VOLUMA_%")
            val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"
            try {
                context.contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    projection, selection, args, sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val sCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: "VOLUMA.mp4"
                        takes += RecordedTake(
                            uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                            displayName = name,
                            dateAddedSec = cursor.getLong(dateCol),
                            durationMs = cursor.getLong(durCol),
                            width = cursor.getInt(wCol),
                            height = cursor.getInt(hCol),
                            sizeBytes = cursor.getLong(sCol),
                            sidecar = readTakeSidecar(name)
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        } else {
            val dir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), "Voluma")
            dir.listFiles { f -> f.name.endsWith(".mp4") }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { file ->
                    takes += RecordedTake(
                        uri = Uri.fromFile(file),
                        displayName = file.name,
                        dateAddedSec = file.lastModified() / 1000L,
                        durationMs = 0L,
                        width = 1280,
                        height = 720,
                        sizeBytes = file.length(),
                        sidecar = readTakeSidecar(file.name)
                    )
                }
        }
        takes
    }

    suspend fun deleteTake(take: RecordedTake): Boolean = withContext(Dispatchers.IO) {
        try {
            File(sidecarDir, "${take.displayName}.json").delete()
            if (take.uri.scheme == "content") {
                context.contentResolver.delete(take.uri, null, null) > 0
            } else {
                take.uri.path?.let { File(it).delete() } ?: false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun decodeValidationMap(raw: String?): Map<String, ValidationResult> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val arr = JSONArray(raw)
            val map = linkedMapOf<String, ValidationResult>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val res = ValidationResult(
                    scenarioId = obj.getString("scenarioId"),
                    timestampMs = obj.optLong("timestampMs", 0L),
                    contrastSetting = obj.optDouble("contrastSetting", 0.0).toFloat(),
                    pdrSetting = obj.optDouble("pdrSetting", 0.0).toFloat(),
                    activeStages = obj.optInt("activeStages", 8),
                    fps = obj.optDouble("fps", 0.0).toFloat(),
                    avgFrameMs = obj.optDouble("avgFrameMs", 0.0).toFloat(),
                    droppedFrames = obj.optLong("droppedFrames", 0L),
                    globalVariance = obj.optDouble("globalVariance", 0.0).toFloat(),
                    microVolumeEnergy = obj.optDouble("microVolumeEnergy", 0.0).toFloat(),
                    dimensionalityIndex = obj.optDouble("dimensionalityIndex", 0.0).toFloat(),
                    thermalStatus = obj.optString("thermalStatus", "Nominal"),
                    passedTarget = obj.optBoolean("passedTarget", false)
                )
                map[res.scenarioId] = res
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun encodeValidationMap(map: Map<String, ValidationResult>): String {
        val arr = JSONArray()
        for (res in map.values) {
            val obj = JSONObject().apply {
                put("scenarioId", res.scenarioId)
                put("timestampMs", res.timestampMs)
                put("contrastSetting", res.contrastSetting.toDouble())
                put("pdrSetting", res.pdrSetting.toDouble())
                put("activeStages", res.activeStages)
                put("fps", res.fps.toDouble())
                put("avgFrameMs", res.avgFrameMs.toDouble())
                put("droppedFrames", res.droppedFrames)
                put("globalVariance", res.globalVariance.toDouble())
                put("microVolumeEnergy", res.microVolumeEnergy.toDouble())
                put("dimensionalityIndex", res.dimensionalityIndex.toDouble())
                put("thermalStatus", res.thermalStatus)
                put("passedTarget", res.passedTarget)
            }
            arr.put(obj)
        }
        return arr.toString()
    }
}
