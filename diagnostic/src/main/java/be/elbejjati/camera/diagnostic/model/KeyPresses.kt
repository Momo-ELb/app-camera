package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Un appui ou un relâchement de touche, tel qu'Android le transmet. */
data class KeyPress(val code: Int, val scanCode: Int, val down: Boolean, val repeat: Int, val timeMs: Long)

/** Ce que la touche photo a transmis : le premier cran, l'appui à fond, et leur écart. */
data class ShutterKey(val half: Boolean, val full: Boolean, val halfToFullMs: Long?) {
    val complete: Boolean get() = half && full

    companion object {
        /** Codes d'Android : KEYCODE_FOCUS pour le premier cran, KEYCODE_CAMERA pour l'appui à fond. */
        const val HALF_PRESS = 80
        const val FULL_PRESS = 27

        fun of(presses: List<KeyPress>): ShutterKey {
            val half = presses.firstOrNull { it.down && it.code == HALF_PRESS }
            val full = presses.firstOrNull { it.down && it.code == FULL_PRESS }
            val gap = if (half != null && full != null) full.timeMs - half.timeMs else null
            return ShutterKey(half != null, full != null, gap)
        }
    }
}

fun List<KeyPress>.toJson(): JsonObject = buildJsonObject {
    val key = ShutterKey.of(this@toJson)
    put("half", key.half)
    put("full", key.full)
    key.halfToFullMs?.let { put("halfToFullMs", it) }
    putJsonArray("presses") {
        forEach { press ->
            addJsonObject {
                put("code", press.code)
                put("scanCode", press.scanCode)
                put("down", press.down)
                put("repeat", press.repeat)
                put("timeMs", press.timeMs)
            }
        }
    }
}
