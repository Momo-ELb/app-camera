package be.elbejjati.camera.ui

/**
 * Les vingt tâches témoins du plan, et ce qu'elles demandent de gestes. Le même tableau, avec ses règles et la façon dont
 * l'app d'origine a été comptée, est dans docs/M1-GESTES.md.
 *
 * @param here gestes dans cette app, vérifiés par [WitnessTasksTest].
 * @param there gestes dans l'app photo d'origine du téléphone.
 */
enum class WitnessTask(val title: String, val here: Int, val there: Int) {
    PHOTO("Prendre une photo", 1, 1),
    LAST("Revoir la photo prise", 1, 1),
    CODE("Ouvrir le lien d’un QR code", 1, 1),
    MACRO("Photographier de très près", 1, 1),
    BURST("Prendre une rafale", 1, 4),
    FOCUS("Photographier un sujet touché du doigt", 2, 2),
    SELFIE("Prendre un selfie", 2, 2),
    DARK_SELFIE("Prendre un selfie dans le noir", 2, 2),
    TELE("Photographier au téléobjectif", 2, 2),
    FIFTY("Photographier à 50 mm", 2, 2),
    FLASH_AUTO("Photographier en flash automatique", 2, 2),
    FLASH_ON("Photographier avec le flash", 2, 3),
    TORCH("Photographier avec la lampe", 2, 3),
    BRIGHTER("Éclaircir la photo", 2, 3),
    TIMER("Photographier avec 3 s de retardateur", 2, 3),
    SQUARE("Prendre une photo carrée", 2, 3),
    GRID("Afficher une grille", 3, 6),
    VOLUME("Changer le rôle des touches de volume", 4, 7),
    SILENCE("Couper les sons", 4, 7),
    CARD("Enregistrer sur la carte SD", 4, 7),
}
