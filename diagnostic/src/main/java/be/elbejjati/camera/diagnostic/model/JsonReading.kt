package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Lecture tolérante d'un rapport : un champ absent ou d'un autre type vaut null, jamais une exception. */
fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

fun JsonObject.items(name: String): List<JsonElement> = (this[name] as? JsonArray).orEmpty()

fun JsonObject.objects(name: String): List<JsonObject> = items(name).filterIsInstance<JsonObject>()

fun JsonObject.number(name: String): Double? = primitive(name)?.doubleOrNull

fun JsonObject.flag(name: String): Boolean? = primitive(name)?.booleanOrNull

fun JsonObject.text(name: String): String? = primitive(name)?.contentOrNull

fun JsonObject.texts(name: String): List<String> = items(name).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

private fun JsonObject.primitive(name: String): JsonPrimitive? = (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
