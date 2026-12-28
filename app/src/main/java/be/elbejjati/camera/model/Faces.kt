package be.elbejjati.camera.model

import kotlin.math.exp

/** Un visage, avec ses yeux, en part du capteur. */
data class Face(val box: SensorBox, val eyes: List<SensorPoint>, val score: Float) {
    /** Zone des yeux, là où le focus doit être le plus précis. */
    val gaze: SensorBox
        get() {
            if (eyes.isEmpty()) return box
            val marginX = box.width * EYE_MARGIN
            val marginY = box.height * EYE_MARGIN
            return SensorBox(
                (eyes.minOf { it.x } - marginX).coerceAtLeast(0f),
                (eyes.minOf { it.y } - marginY).coerceAtLeast(0f),
                (eyes.maxOf { it.x } + marginX).coerceAtMost(1f),
                (eyes.maxOf { it.y } + marginY).coerceAtMost(1f),
            )
        }

    companion object {
        private const val EYE_MARGIN = 0.12f
        private const val SAME = 0.25f
        private const val STILL = 0.72f

        /**
         * Le visage à suivre : le plus grand et le plus central, sans en changer tant que le précédent est là.
         *
         * @return le visage d'avant quand il a si peu bougé que la caméra n'a rien à refaire.
         */
        fun follow(faces: List<Face>, before: Face?): Face? {
            val same = before?.let { old -> faces.maxByOrNull { it.box.overlap(old.box) }?.takeIf { it.box.overlap(old.box) > SAME } }
            val chosen = same ?: faces.maxByOrNull(::weight) ?: return null
            return before?.takeIf { it.box.overlap(chosen.box) > STILL } ?: chosen
        }

        private fun weight(face: Face): Float {
            val center = face.box.center
            val away = (center.x - HALF) * (center.x - HALF) + (center.y - HALF) * (center.y - HALF)
            return face.box.width * face.box.height * (1 - away)
        }

        private const val HALF = 0.5f
    }
}

/** Visage tel que le modèle le rend : en part de son image d'entrée, qui est carrée. */
data class RawFace(val left: Float, val top: Float, val right: Float, val bottom: Float, val eyes: List<ViewPoint>, val score: Float) {
    fun overlap(other: RawFace): Float = SensorBox(left, top, right, bottom).overlap(SensorBox(other.left, other.top, other.right, other.bottom))
}

/**
 * Lit la sortie du modèle de détection (BlazeFace « full range », publié par Google sous licence Apache 2.0). L'image
 * d'entrée est découpée en 48 × 48 cases, et chaque case propose un visage avec sa note.
 */
object FaceDecoder {
    const val INPUT = 192
    private const val GRID = 48
    const val CELLS = GRID * GRID
    const val VALUES = 16
    private const val EYES_AT = 4
    private const val EYES = 2
    private const val MIN_SCORE = 0.6f
    private const val SAME_FACE = 0.3f
    private const val LIMIT = 100f

    fun decode(boxes: FloatArray, scores: FloatArray): List<RawFace> {
        val found = ArrayList<RawFace>()
        for (cell in 0 until CELLS) {
            val score = sigmoid(scores[cell])
            if (score >= MIN_SCORE) found += read(boxes, cell, score)
        }
        return merge(found)
    }

    private fun read(boxes: FloatArray, cell: Int, score: Float): RawFace {
        val x = (cell % GRID + HALF) / GRID
        val y = (cell / GRID + HALF) / GRID
        fun value(index: Int) = boxes[cell * VALUES + index] / INPUT
        val centerX = x + value(0)
        val centerY = y + value(1)
        val halfWidth = value(2) / 2
        val halfHeight = value(3) / 2
        val eyes = List(EYES) { ViewPoint(x + value(EYES_AT + 2 * it), y + value(EYES_AT + 2 * it + 1)) }
        return RawFace(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight, eyes, score)
    }

    /** Plusieurs cases voient le même visage : leurs réponses sont fondues, chacune comptant selon sa note. */
    private fun merge(found: List<RawFace>): List<RawFace> {
        val waiting = found.sortedByDescending { it.score }.toMutableList()
        val faces = ArrayList<RawFace>()
        while (waiting.isNotEmpty()) {
            val best = waiting.first()
            val (same, others) = waiting.partition { it.overlap(best) > SAME_FACE || it === best }
            faces += average(same)
            waiting.clear()
            waiting += others
        }
        return faces
    }

    private fun average(same: List<RawFace>): RawFace {
        val total = same.map { it.score }.sum()
        fun mean(value: (RawFace) -> Float) = same.map { value(it) * it.score }.sum() / total
        val eyes = List(EYES) { eye -> ViewPoint(mean { it.eyes[eye].x }, mean { it.eyes[eye].y }) }
        return RawFace(mean { it.left }, mean { it.top }, mean { it.right }, mean { it.bottom }, eyes, same.first().score)
    }

    private fun sigmoid(value: Float) = 1f / (1f + exp(-value.coerceIn(-LIMIT, LIMIT)))

    private const val HALF = 0.5f
}

/**
 * L'image donnée au modèle : l'image du capteur, redressée puis centrée dans un carré.
 *
 * @param rotation rotation qui met l'image droite, comme pour une photo.
 * @param ratio largeur du capteur divisée par sa hauteur.
 */
class FaceFrame(rotation: Int, ratio: Float) {
    private val upright = SensorView(rotation, Facing.BACK, windowRotation = 0)
    private val shown = if (upright.portrait) 1 / ratio else ratio
    private val width = shown.coerceAtMost(1f)
    private val height = (1 / shown).coerceAtMost(1f)

    /** Point du capteur à lire pour un point du carré, ou null dans les marges. */
    fun source(x: Float, y: Float): SensorPoint? {
        val u = (x - (1 - width) / 2) / width
        val v = (y - (1 - height) / 2) / height
        return if (u in 0f..1f && v in 0f..1f) upright.toSensor(ViewPoint(u, v)) else null
    }

    fun toSensor(face: RawFace): Face {
        val a = back(ViewPoint(face.left, face.top))
        val b = back(ViewPoint(face.right, face.bottom))
        val box = SensorBox(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
        return Face(box, face.eyes.map(::back), face.score)
    }

    private fun back(point: ViewPoint): SensorPoint {
        val u = ((point.x - (1 - width) / 2) / width).coerceIn(0f, 1f)
        val v = ((point.y - (1 - height) / 2) / height).coerceIn(0f, 1f)
        return upright.toSensor(ViewPoint(u, v))
    }
}
