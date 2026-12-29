package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Un capteur tel que ses images RAW le montrent.
 *
 * @param mosaic couleur des quatre pixels du motif, ligne par ligne : 0 rouge, 1 vert, 2 bleu.
 * @param palette ses vraies couleurs, si le téléphone les donne.
 */
data class RawSensor(val size: Pixels, val mosaic: List<Int>, val black: Float, val white: Float, val palette: Palette? = null)

/**
 * Où lire, dans une image RAW, ce que montre le viseur. Le téléphone recadre et redresse l'image du viseur ; ses images RAW
 * restent brutes.
 *
 * @param scale part du champ de l'objectif que montre le viseur. @param x décalage du centre, en demi-diagonales. @param bend
 * courbure des lignes droites par l'objectif, et @param curl sa correction tout au bord.
 */
data class ViewFrame(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val bend: Float = 0f, val curl: Float = 0f) {
    fun toArray() = floatArrayOf(scale, x, y, bend, curl)

    companion object {
        fun of(numbers: FloatArray) = ViewFrame(numbers[0], numbers[1], numbers[2], numbers[3], numbers[4])
    }
}

/** Partie du viseur que garde une photo : sa demi-largeur et sa demi-hauteur, en demi-diagonales du viseur. */
data class ViewPart(val width: Float, val height: Float) {
    companion object {
        // Les coins d'une image 4:3 sont à (4 ; 3) sur 5.
        private const val WIDE = 0.8f
        private const val HIGH = 0.6f

        /** Une image entière, quel que soit son format. */
        fun whole(size: Pixels) = hypot(size.width.toFloat(), size.height.toFloat()).let { ViewPart(size.width / it, size.height / it) }

        fun of(format: Format) = if (format.ratio >= Format.SENSOR_RATIO) ViewPart(WIDE, WIDE / format.ratio) else ViewPart(HIGH * format.ratio, HIGH)
    }
}

/**
 * Ce que l'app a appris du cadrage de chaque objectif, en comparant ses images RAW au viseur. La courbure ne dépend que de
 * l'objectif ; l'échelle suit le zoom.
 */
class FrameBook {
    private class Page(val zoom: Float, val frame: ViewFrame, val at: Long)

    private val pages = HashMap<String, Page>()

    /**
     * Le cadre à ce zoom, d'après la dernière mesure, ou d'après les focales quand il n'y en a pas.
     *
     * @param zoom agrandissement par rapport au champ entier de l'objectif.
     */
    fun guess(lens: String, zoom: Float): ViewFrame {
        val page = pages[lens] ?: return ViewFrame(scale = 1 / zoom.coerceAtLeast(1f))
        return page.frame.copy(scale = page.frame.scale * page.zoom / zoom)
    }

    /** Le cadre pour une photo. L'image entière sert telle quelle si elle montre la même chose : la relire l'adoucirait un peu. */
    fun frame(lens: String, zoom: Float): ViewFrame = guess(lens, zoom).let { if (it.whole()) ViewFrame() else it }

    private fun ViewFrame.whole() = scale in ALMOST..1 / ALMOST && abs(x) < SHIFTED && abs(y) < SHIFTED && abs(bend + curl) < CURVED

    /** Faut-il mesurer à nouveau ? Souvent quand le cadrage vient de changer, rarement ensuite. */
    fun due(lens: String, zoom: Float, nowMs: Long): Boolean {
        val page = pages[lens] ?: return true
        return nowMs - page.at > if (abs(page.zoom / zoom - 1) < SAME_ZOOM) RARELY_MS else OFTEN_MS
    }

    /** @param trust part de l'image sur laquelle la mesure s'appuie. Une mesure invraisemblable est ignorée. */
    fun learn(lens: String, zoom: Float, measured: ViewFrame, trust: Float, nowMs: Long): Boolean {
        val nominal = 1 / zoom.coerceAtLeast(1f)
        val sensible = trust >= LEAST_TRUST && abs(measured.scale / nominal - 1) < PLAUSIBLE && abs(measured.x) < PLAUSIBLE && abs(measured.y) < PLAUSIBLE && abs(measured.bend) < STEEPEST
        if (!sensible) return false
        // Au zoom, seul le milieu se voit : la courbure mesurée sur toute l'image reste la bonne.
        val known = pages[lens]?.frame
        val frame = if (known != null && zoom > WIDE) measured.copy(bend = known.bend, curl = known.curl) else measured
        pages[lens] = Page(zoom, frame, nowMs)
        return true
    }

    private companion object {
        const val ALMOST = 0.97f
        const val SHIFTED = 0.01f
        const val CURVED = 0.004f
        const val SAME_ZOOM = 0.02f
        const val RARELY_MS = 5_000L
        const val OFTEN_MS = 250L
        const val LEAST_TRUST = 0.2f
        const val PLAUSIBLE = 0.12f
        const val STEEPEST = 0.4f
        const val WIDE = 1.3f
    }
}
