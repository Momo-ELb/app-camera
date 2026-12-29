package be.elbejjati.camera.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Les réglages en JSON, dans le téléphone comme dans une sauvegarde. Une valeur absente ou inconnue garde celle d'origine :
 * une sauvegarde faite par une version plus récente reste lisible.
 */
object SettingsJson {
    private const val VERSION = 1

    fun write(settings: Settings, withMemory: Boolean = true): String = buildJsonObject {
        put("version", VERSION)
        put("grid", settings.grid.name)
        put("level", settings.level)
        put("levelSignal", settings.levelSignal.name)
        put("hand", settings.hand.name)
        put("rotationLocked", settings.rotationLocked)
        put("strip", names(settings.strip))
        put("hdr", settings.hdr.name)
        put("rendering", settings.rendering.name)
        put("tap", settings.tap.name)
        put("faces", settings.faces)
        put("macro", settings.macro)
        put("codes", settings.codes)
        put("selfieLight", settings.selfieLight.name)
        put("volumeKeys", settings.volumeKeys.name)
        put("zoomSpeed", settings.zoomSpeed.name)
        put("sounds", settings.sounds.name)
        put("vibrations", settings.vibrations)
        put("storage", settings.storage.name)
        put("naming", settings.naming.name)
        put("position", settings.position)
        put("sleep", settings.sleep.name)
        put("crashReports", settings.crashReports)
        put("format", settings.format.name)
        put("flash", settings.flash.name)
        put("selfieFlash", settings.selfieFlash.name)
        put("pinned", names(settings.pinned))
        if (withMemory) {
            put("welcomed", settings.memory.welcomed)
            put("nextNumber", settings.memory.nextNumber)
            put("photoBytes", settings.memory.photoBytes)
            put("levelZero", settings.memory.levelZero)
        }
    }.toString()

    /** @return null si le texte n'est pas une sauvegarde de réglages. */
    fun read(text: String): Settings? {
        val json = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        if (json == null || "version" !in json) return null
        val usual = Settings()
        return Settings(
            grid = json.choice("grid", usual.grid),
            level = json.flag("level", usual.level),
            levelSignal = json.choice("levelSignal", usual.levelSignal),
            hand = json.choice("hand", usual.hand),
            rotationLocked = json.flag("rotationLocked", usual.rotationLocked),
            strip = json.choices("strip", usual.strip),
            hdr = json.choice("hdr", usual.hdr),
            rendering = json.choice("rendering", usual.rendering),
            tap = json.choice("tap", usual.tap),
            faces = json.flag("faces", usual.faces),
            macro = json.flag("macro", usual.macro),
            codes = json.flag("codes", usual.codes),
            selfieLight = json.choice("selfieLight", usual.selfieLight),
            volumeKeys = json.choice("volumeKeys", usual.volumeKeys),
            zoomSpeed = json.choice("zoomSpeed", usual.zoomSpeed),
            sounds = json.choice("sounds", usual.sounds),
            vibrations = json.flag("vibrations", usual.vibrations),
            storage = json.choice("storage", usual.storage),
            naming = json.choice("naming", usual.naming),
            position = json.flag("position", usual.position),
            sleep = json.choice("sleep", usual.sleep),
            crashReports = json.flag("crashReports", usual.crashReports),
            format = json.choice("format", usual.format),
            flash = json.choice("flash", usual.flash).takeUnless { it.isTorch } ?: usual.flash,
            selfieFlash = json.choice("selfieFlash", usual.selfieFlash).takeUnless { it.isTorch } ?: usual.selfieFlash,
            pinned = json.choices("pinned", usual.pinned),
            memory = Memory(
                welcomed = json.flag("welcomed", usual.memory.welcomed),
                nextNumber = json.count("nextNumber", usual.memory.nextNumber.toLong()).toInt(),
                photoBytes = json.count("photoBytes", usual.memory.photoBytes),
                levelZero = (json["levelZero"] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() } ?: usual.memory.levelZero,
            ),
        )
    }

    private fun names(values: Set<Enum<*>>) = JsonArray(values.map { JsonPrimitive(it.name) })

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.flag(name: String, usual: Boolean) = (this[name] as? JsonPrimitive)?.booleanOrNull ?: usual

    private fun JsonObject.count(name: String, usual: Long) = (this[name] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: usual

    private inline fun <reified T : Enum<T>> JsonObject.choice(name: String, usual: T): T {
        val text = this[name].text()
        return enumValues<T>().firstOrNull { it.name == text } ?: usual
    }

    private inline fun <reified T : Enum<T>> JsonObject.choices(name: String, usual: Set<T>): Set<T> {
        val list = this[name] as? JsonArray ?: return usual
        val texts = list.map { it.text() }
        return enumValues<T>().filterTo(LinkedHashSet()) { it.name in texts }
    }
}
