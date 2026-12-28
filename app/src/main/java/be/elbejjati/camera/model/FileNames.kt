package be.elbejjati.camera.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Nom des fichiers. Il se trie par date dans toutes les galeries. */
object FileNames {
    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
    private const val LAST_NUMBER = 9999

    /** @param again rang de la photo parmi celles de la même seconde, 0 pour la première. */
    fun photo(naming: Naming, millis: Long, number: Int, again: Int = 0, zone: ZoneId = ZoneId.systemDefault()): String =
        base(naming, millis, number, zone) + (if (again > 0) "_$again" else "") + ".jpg"

    /** Les photos d'une rafale portent le même nom et un rang : elles restent ensemble. */
    fun burst(naming: Naming, millis: Long, number: Int, rank: Int, zone: ZoneId = ZoneId.systemDefault()): String =
        base(naming, millis, number, zone) + "_BURST%03d.jpg".format(Locale.ROOT, rank)

    /** Après 9999, la numérotation reprend à 1, comme sur un appareil photo. */
    fun following(number: Int): Int = if (number >= LAST_NUMBER) 1 else number + 1

    private fun base(naming: Naming, millis: Long, number: Int, zone: ZoneId) = when (naming) {
        Naming.DATE -> DATE.format(Instant.ofEpochMilli(millis).atZone(zone))
        Naming.NUMBER -> "IMG_%04d".format(Locale.ROOT, number)
    }
}
