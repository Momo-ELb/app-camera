package be.elbejjati.camera.model

/** Ce que l'app sait du téléphone, pour le bandeau du haut et les messages. */
data class PhoneState(
    val battery: Int = 100,
    val charging: Boolean = false,
    val phoneFree: Long = Long.MAX_VALUE,
    /** Place libre sur la carte SD, ou null sans carte. */
    val cardFree: Long? = null,
    /** Trop chaud pour travailler comme d'habitude : Android ralentit déjà le téléphone. */
    val hot: Boolean = false,
) {
    val hasCard: Boolean get() = cardFree != null

    fun free(storage: Storage): Long = if (storage == Storage.CARD && cardFree != null) cardFree else phoneFree

    /** Photos encore possibles. On garde une réserve : un téléphone plein ne marche plus bien. */
    fun photosLeft(storage: Storage, photoBytes: Long): Int =
        ((free(storage) - RESERVE).coerceAtLeast(0) / photoBytes.coerceAtLeast(1)).coerceAtMost(MOST).toInt()

    companion object {
        const val RESERVE = 200_000_000L
        private const val MOST = 99_999L

        /** Sous ce niveau, le flash viderait la batterie avant la fin de la série. */
        const val LOW_BATTERY = 5
    }
}
