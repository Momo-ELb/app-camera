package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.model.CameraFacts
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.Lenses
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Fiche de chaque caméra : tout ce qu'Android et le fabricant annoncent, avant de l'ouvrir. */
class CameraSheetProbe(private val manager: CameraManager) {

    /** Caméras listées, puis celles que seule la caméra logique cite. */
    private fun ids(): List<String> {
        val listed = manager.cameraIdList.toList()
        val hidden = listed.flatMap { manager.getCameraCharacteristics(it).physicalCameraIds }
        return (listed + hidden).distinct().sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
    }

    fun lenses(): List<Lens> = Lenses.assign(ids().map(::facts))

    private fun facts(id: String): CameraFacts {
        val info = manager.getCameraCharacteristics(id)
        val size = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        return CameraFacts(
            id = id,
            front = info.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT,
            logical = info.physicalCameraIds.isNotEmpty(),
            focalMm = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()?.toDouble(),
            sensorWidthMm = size?.width?.toDouble(),
            sensorHeightMm = size?.height?.toDouble(),
            listed = id in manager.cameraIdList,
        )
    }

    fun measure(): JsonObject = buildJsonObject {
        put("listed", Describe.value(manager.cameraIdList))
        put("together", Describe.value(manager.concurrentCameraIds.map { it.toList() }))
        ids().forEach { id -> put(id, sheet(id)) }
    }

    private fun sheet(id: String): JsonObject = buildJsonObject {
        val info = manager.getCameraCharacteristics(id)
        put("physical", Describe.value(info.physicalCameraIds))
        putJsonObject("commands") {
            put("request", Describe.value(info.availableCaptureRequestKeys.map { it.name }))
            put("session", Describe.value(info.availableSessionKeys.orEmpty().map { it.name }))
            put("physical", Describe.value(info.availablePhysicalCameraRequestKeys.orEmpty().map { it.name }))
            put("result", Describe.value(info.availableCaptureResultKeys.map { it.name }))
            put("reserved", Describe.value(info.keysNeedingPermission.map { it.name }))
        }
        put("extensions", attempt { extensions(id) })
        put("characteristics", Describe.characteristics(info))
    }

    /** Traitements du fabricant offerts à toutes les apps : nuit, HDR, bokeh. S'il y en a, ils changent le plan de M2. */
    private fun extensions(id: String) = buildJsonArray {
        val extensions = manager.getCameraExtensionCharacteristics(id)
        extensions.supportedExtensions.forEach { extension ->
            addJsonObject {
                put("type", extensionName(extension))
                put("jpeg", Describe.value(extensions.getExtensionSupportedSizes(extension, ImageFormat.JPEG)))
                put("postview", extensions.isPostviewAvailable(extension))
                put("commands", Describe.value(extensions.getAvailableCaptureRequestKeys(extension).map { it.name }))
            }
        }
    }

    private fun extensionName(extension: Int) = when (extension) {
        CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "AUTOMATIC"
        CameraExtensionCharacteristics.EXTENSION_BOKEH -> "BOKEH"
        CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH -> "FACE_RETOUCH"
        CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
        CameraExtensionCharacteristics.EXTENSION_NIGHT -> "NIGHT"
        else -> "$extension"
    }
}
