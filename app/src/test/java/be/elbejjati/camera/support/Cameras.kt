package be.elbejjati.camera.support

import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.Pixels

private val PHOTOS = mapOf(
    Format.FOUR_THIRDS to Pixels(4000, 3000),
    Format.THREE_HALVES to Pixels(4000, 2666),
    Format.SIXTEEN_NINTHS to Pixels(4000, 2250),
    Format.SQUARE to Pixels(3000, 3000),
)

/** La caméra du Xperia 1 VIII qui réunit ses trois objectifs arrière, avec les valeurs mesurées par le diagnostic (docs/XPERIA-1-VIII.md). */
val COMBINED_CAMERA = CameraInfo(
    id = "0",
    facing = Facing.BACK,
    focal = 24,
    zoom = 0.697276f..17.987432f,
    lenses = listOf(
        Lens("2", LensRole.MAIN, focal = 24, nearest = 10f, aperture = 1.9f),
        Lens("3", LensRole.TELE, focal = 70, nearest = 6.67f, aperture = 2.8f),
        Lens("4", LensRole.ULTRA_WIDE, focal = 16, nearest = 20f, aperture = 2f),
    ),
    exposure = -24..24,
    exposureStep = 1f / 12,
    hasFlash = true,
    torchLevels = 3,
    sensorOrientation = 90,
    photos = PHOTOS,
)

/** Les mêmes objectifs, ouverts seuls. */
val LENSES: Map<String, CameraInfo> = COMBINED_CAMERA.lenses.associate { lens ->
    lens.id to COMBINED_CAMERA.copy(id = lens.id, focal = lens.focal, zoom = if (lens.focal == 16) 1f..5f else 1f..6f, lenses = listOf(lens), single = true)
}

/** La caméra arrière telle que l'app s'en sert : elle ouvre elle-même l'objectif qu'il faut. */
val BACK_CAMERA = COMBINED_CAMERA.inParts(LENSES.values.toList())

val FRONT_CAMERA = CameraInfo(
    id = "1",
    facing = Facing.FRONT,
    focal = 24,
    zoom = 1f..5f,
    lenses = listOf(Lens("1", LensRole.FRONT, focal = 24, aperture = 2f)),
    exposure = -24..24,
    exposureStep = 1f / 12,
    sensorOrientation = 270,
    photos = PHOTOS,
)
