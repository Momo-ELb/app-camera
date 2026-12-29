package be.elbejjati.camera.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Ce qu'il faut savoir d'une rafale assemblée pour en tirer une photo, tout de suite ou bien plus tard.
 *
 * @param seen clarté du milieu de l'image dans le viseur, de 0 à 1.
 * @param frame où lire dans l'image ce que montrait le viseur, et @param part ce qu'en garde le format de la photo.
 * @param size taille de la photo.
 * @param colors gains du rouge, du vert et du bleu, puis la matrice vers le sRGB, ligne par ligne.
 * @param images nombre d'images assemblées.
 */
data class RollSheet(
    val recipe: Recipe,
    val seen: Float?,
    val frame: ViewFrame,
    val part: ViewPart,
    val size: Pixels,
    val info: ShotInfo,
    val colors: List<Float> = emptyList(),
    val images: Int = 1,
)

/**
 * Une photo du mode Auto, prête à être refaite avec un autre rendu.
 *
 * @param before une seule image, sans traitement, en JPEG et déjà droite.
 * @param negative la rafale assemblée, réduite à ses octets.
 */
class Roll(val sheet: RollSheet, val before: ByteArray, val negative: ByteArray)

/** La fiche en JSON. Un nombre qui manque ou n'a pas de sens la rend inutilisable : mieux vaut ne plus proposer de changer la photo. */
object RollJson {
    fun write(sheet: RollSheet): String = buildJsonObject {
        put("hdr", sheet.recipe.hdr.name)
        put("rendering", sheet.recipe.rendering.name)
        sheet.seen?.let { put("seen", it) }
        put("frame", numbers(sheet.frame.toArray().toList()))
        put("part", numbers(listOf(sheet.part.width, sheet.part.height)))
        put("size", numbers(listOf(sheet.size.width, sheet.size.height)))
        put("colors", numbers(sheet.colors))
        put("images", sheet.images)
        put("info", write(sheet.info))
    }.toString()

    private fun write(info: ShotInfo) = buildJsonObject {
        put("millis", info.millis)
        put("rotation", info.rotation)
        info.exposureNs?.let { put("exposureNs", it) }
        info.iso?.let { put("iso", it) }
        info.aperture?.let { put("aperture", it) }
        info.focalMm?.let { put("focalMm", it) }
        info.focal?.let { put("focal", it) }
        info.making?.let { put("making", it) }
        info.place?.let { put("place", numbers(listOfNotNull(it.latitude, it.longitude, it.millis, it.altitude))) }
    }

    private fun numbers(values: List<Number>) = JsonArray(values.map(::JsonPrimitive))

    /** @return null si ce n'est pas une fiche entière. */
    fun read(text: String): RollSheet? {
        val json = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return null
        val frame = json.numbers("frame", FRAME) ?: return null
        val part = json.numbers("part", PAIR) ?: return null
        val size = json.numbers("size", PAIR)?.map { it.toInt() }?.takeIf { sides -> sides.all { it > 0 } } ?: return null
        val pixels = Pixels(size[0], size[1])
        return RollSheet(
            recipe = Recipe(json.choice<HdrLevel>("hdr") ?: return null, json.choice<Rendering>("rendering") ?: return null),
            seen = json.number("seen")?.toFloat(),
            frame = ViewFrame.of(FloatArray(FRAME) { frame[it].toFloat() }),
            part = ViewPart(part[0].toFloat(), part[1].toFloat()),
            size = pixels,
            info = (json["info"] as? JsonObject)?.let { info(it, pixels) } ?: return null,
            colors = json.numbers("colors", COLORS)?.map { it.toFloat() } ?: return null,
            images = json.number("images")?.toInt() ?: 1,
        )
    }

    private fun info(json: JsonObject, size: Pixels): ShotInfo? {
        val place = json.numbers("place", PLACE)?.let { GeoPoint(it[0], it[1], it.getOrNull(PLACE), it[2].toLong()) }
        return ShotInfo(
            millis = json.whole("millis") ?: return null,
            rotation = json.whole("rotation")?.toInt() ?: return null,
            width = size.width,
            height = size.height,
            exposureNs = json.whole("exposureNs"),
            iso = json.whole("iso")?.toInt(),
            aperture = json.number("aperture")?.toFloat(),
            focalMm = json.number("focalMm")?.toFloat(),
            focal = json.whole("focal")?.toInt(),
            place = place,
            making = (json["making"] as? JsonPrimitive)?.contentOrNull,
        )
    }

    private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.whole(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

    /** @param least nombre de valeurs attendues, au moins. */
    private fun JsonObject.numbers(name: String, least: Int): List<Double>? {
        val list = (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return null }
        return list?.takeIf { it.size >= least }
    }

    private inline fun <reified T : Enum<T>> JsonObject.choice(name: String): T? {
        val text = (this[name] as? JsonPrimitive)?.contentOrNull
        return enumValues<T>().firstOrNull { it.name == text }
    }

    private const val FRAME = 5
    private const val PAIR = 2
    private const val COLORS = 12

    /** Latitude, longitude et heure ; l'altitude manque parfois. */
    private const val PLACE = 3
}
