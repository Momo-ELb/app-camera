package be.elbejjati.camera.ui

import be.elbejjati.camera.model.Extra

/** Noms donnés aux éléments pour les tests : ils ne changent ni avec la langue ni avec les textes. */
object TestTags {
    const val VIEWFINDER = "viewfinder"
    const val ZOOM = "zoom"
    const val LENS = "lens"
    const val DIAL = "dial"
    const val BURST = "burst"
    const val SETTINGS = "settings"
    const val SHUTTER = "shutter"
    const val GALLERY = "gallery"
    const val FLIP = "flip"
    const val PHOTO = "mode-photo"
    const val MORE = "mode-more"
    const val MARK = "focus-mark"
    const val LOCK_FOCUS = "lock-focus"
    const val LOCK_EXPOSURE = "lock-exposure"
    const val MACRO = "macro"
    const val NOTE = "note"
    const val NOTE_ACTION = "note-action"
    const val COUNTDOWN = "countdown"
    const val GLOW = "glow"
    const val SHEET = "sheet"
    const val SHEET_CLOSE = "sheet-close"
    const val SEARCH = "search"
    const val ALLOW = "allow"
    const val TIPS_READ = "tips-read"

    fun panel(panel: Panel) = "panel-${panel.name.lowercase()}"
    fun extra(extra: Extra) = "extra-${extra.name.lowercase()}"
    fun row(name: String) = "row-$name"
    fun option(row: String, index: Int) = "row-$row-$index"
}
