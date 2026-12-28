package be.elbejjati.camera.model

/** Un rectangle de l'écran, en dp. */
data class Area(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/**
 * Où va chaque chose. En haut on lit, en bas on touche : le viseur garde son format, et rien ne le couvre au repos.
 *
 * Le plan se calcule le long du téléphone, du haut vers le bas. En paysage il est couché, les commandes du côté de la main :
 * quand on tourne le téléphone, chaque bouton reste sous le pouce et seuls les textes tournent.
 */
data class ScreenPlan(
    val portrait: Boolean,
    val strip: Area,
    val viewfinder: Area,
    val scale: Area,
    val bar: Area,
    val shutter: Area,
    val modes: Area,
) {
    companion object {
        const val STRIP = 40f
        const val SCALE = 72f
        const val BAR = 58f
        const val SHUTTER = 98f
        const val MODES = 48f
        private const val GAP = 3f
        private const val END = 20f
        private const val FIXED = STRIP + SCALE + BAR + GAP + SHUTTER + MODES + END

        /** @param width largeur utile, sans les encoches. */
        fun of(width: Float, height: Float, hand: Hand): ScreenPlan {
            val portrait = height >= width
            val long = maxOf(width, height)
            val short = minOf(width, height)
            val view = minOf(short * Format.SENSOR_RATIO, long - FIXED).coerceAtLeast(1f)
            val spare = (long - FIXED - view).coerceAtLeast(0f)
            // La place en trop va entre les commandes, pour les toucher sans se tromper.
            val part = spare / PARTS
            val strip = 0f to STRIP + part
            val viewfinder = strip.end() to view
            val scale = viewfinder.end() to SCALE
            val bar = scale.end() to BAR
            val shutter = bar.end() + GAP + part to SHUTTER
            // Couché, le geste d'accueil d'Android est sous l'image : les modes prennent la place qu'il leur laissait debout.
            val modes = shutter.end() + part to MODES + if (portrait) 0f else END
            val across = view / Format.SENSOR_RATIO

            fun place(slot: Pair<Float, Float>, side: Float = short): Area {
                val (start, size) = slot
                val edge = ((short - side) / 2).coerceAtLeast(0f)
                return when {
                    portrait -> Area(edge, start, side, size)
                    hand == Hand.RIGHT -> Area(start, edge, size, side)
                    else -> Area(long - start - size, edge, size, side)
                }
            }
            return ScreenPlan(portrait, place(strip), place(viewfinder, across), place(scale), place(bar), place(shutter), place(modes))
        }

        private const val PARTS = 4

        private fun Pair<Float, Float>.end() = first + second
    }
}
