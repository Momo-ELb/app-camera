package be.elbejjati.camera.model

/** Une matrice 3 × 3, ligne par ligne. */
class Matrix(private val cells: FloatArray) {
    init {
        require(cells.size == SIDE * SIDE) { "Une matrice a neuf nombres" }
    }

    fun toArray(): FloatArray = cells.copyOf()

    operator fun get(row: Int, column: Int): Float = cells[row * SIDE + column]

    operator fun times(other: Matrix) = Matrix(FloatArray(SIDE * SIDE) { cell -> (0 until SIDE).sumOf { (this[cell / SIDE, it] * other[it, cell % SIDE]).toDouble() }.toFloat() })

    operator fun times(color: FloatArray) = FloatArray(SIDE) { row -> this[row, 0] * color[0] + this[row, 1] * color[1] + this[row, 2] * color[2] }

    /** Entre cette matrice, pour 0, et l'autre, pour 1. */
    fun towards(other: Matrix, share: Float) = Matrix(FloatArray(cells.size) { cells[it] + (other.cells[it] - cells[it]) * share })

    /** Chaque ligne ramenée à une somme de 1 : un gris reste gris. */
    fun neutral() = Matrix(FloatArray(cells.size) { cells[it] / (0 until SIDE).sumOf { column -> this[it / SIDE, column].toDouble() }.toFloat() })

    fun inverse(): Matrix {
        fun minor(row: Int, column: Int): Float {
            val (a, b) = (row + 1) % SIDE to (row + 2) % SIDE
            val (c, d) = (column + 1) % SIDE to (column + 2) % SIDE
            return this[a, c] * this[b, d] - this[a, d] * this[b, c]
        }
        val determinant = (0 until SIDE).sumOf { (this[0, it] * minor(0, it)).toDouble() }.toFloat()
        return Matrix(FloatArray(cells.size) { minor(it % SIDE, it / SIDE) / determinant })
    }

    private companion object {
        const val SIDE = 3
    }
}

/**
 * Un capteur sous une lumière connue, d'après le téléphone.
 *
 * @param sees ce que le capteur voit d'une couleur XYZ. @param shows le chemin inverse, vers le XYZ sous une lumière du jour, à partir
 * d'un gris corrigé.
 */
class KnownLight(val kelvin: Float, val sees: Matrix, val shows: Matrix)

/**
 * Les vraies couleurs d'un capteur, entre deux lumières connues, l'une chaude et l'autre froide.
 *
 * La matrice que le Xperia joint à chaque image est bien plus douce : son traitement ajoute ensuite des couleurs qui manquent aux
 * images RAW. Celle du capteur seul tire la peau vers le jaune. La moyenne des deux est la plus proche de ses photos.
 */
class Palette(first: KnownLight, second: KnownLight) {
    private val warm = if (first.kelvin < second.kelvin) first else second
    private val cool = if (warm === first) second else first

    /**
     * @param announced gains du rouge, du vert et du bleu, puis la matrice que le téléphone joint à l'image.
     * @return les mêmes gains, avec une matrice plus juste.
     */
    fun improve(announced: FloatArray): FloatArray {
        val gains = announced.copyOf(CHANNELS)
        val own = matrix(FloatArray(CHANNELS) { 1 / gains[it] }).toArray()
        // Des nombres impossibles : mieux vaut les couleurs du téléphone, trop douces, que des couleurs fausses.
        if (own.any { !it.isFinite() || it !in -STRONGEST..STRONGEST }) return announced
        return gains + Matrix(announced.copyOfRange(CHANNELS, announced.size)).towards(Matrix(own), SHARE).toArray()
    }

    /**
     * Du capteur, gris corrigé, au sRGB linéaire.
     *
     * @param neutral ce que le capteur voit d'un gris.
     */
    fun matrix(neutral: FloatArray): Matrix = (SRGB * warm.shows.towards(cool.shows, coolness(neutral))).neutral()

    /** Part de la lumière froide : 0 pour la chaude, 1 pour la froide. La couleur du gris la donne, mais il faut elle-même la supposer. */
    private fun coolness(neutral: FloatArray): Float {
        var share = 0.5f
        repeat(TURNS) {
            val (x, y, z) = warm.sees.towards(cool.sees, share).inverse() * neutral
            share = ((1 / kelvin(x / (x + y + z), y / (x + y + z)) - 1 / warm.kelvin) / (1 / cool.kelvin - 1 / warm.kelvin)).coerceIn(0f, 1f)
        }
        return share
    }

    /** Température d'une lumière d'après sa couleur (formule de McCamy). */
    private fun kelvin(x: Float, y: Float): Float {
        val n = (x - 0.3320f) / (0.1858f - y)
        return (((449 * n + 3525) * n + 6823.3f) * n + 5520.33f).coerceIn(COLDEST_SCENE)
    }

    companion object {
        private const val CHANNELS = 3
        private const val TURNS = 12
        private const val SHARE = 0.5f
        private const val STRONGEST = 5f
        private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        private val COLDEST_SCENE = 1_500f..25_000f

        /**
         * Le téléphone a déjà mis ses couleurs dans une image qu'il a développée : il reste à passer des siennes aux plus justes.
         *
         * @param announced gains et matrice du téléphone. @param better les plus justes, avec les mêmes gains.
         * @return des gains neutres, et la matrice qui va des unes aux autres.
         */
        fun instead(announced: FloatArray, better: FloatArray): FloatArray {
            fun matrix(colors: FloatArray) = Matrix(colors.copyOfRange(CHANNELS, colors.size))
            val change = (matrix(better) * matrix(announced).inverse()).toArray()
            // Une matrice impossible à défaire : les couleurs du téléphone restent telles quelles.
            return FloatArray(CHANNELS) { 1f } + if (change.all { it in -STRONGEST..STRONGEST }) change else IDENTITY
        }

        /** Du XYZ sous une lumière du jour (D50) au sRGB linéaire : la norme, adaptée par la méthode de Bradford. */
        val SRGB = Matrix(floatArrayOf(3.1338561f, -1.6168667f, -0.4906146f, -0.9787684f, 1.9161415f, 0.0334540f, 0.0719453f, -0.2289914f, 1.4052427f))
    }
}
