package be.elbejjati.camera.ui

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import be.elbejjati.camera.R
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.StripItem
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

/** Les mots de l'app : ce que chaque valeur devient à l'écran. */

@get:StringRes
val LensRole.label: Int
    get() = when (this) {
        LensRole.ULTRA_WIDE -> R.string.lens_ultra_wide
        LensRole.MAIN -> R.string.lens_main
        LensRole.TELE -> R.string.lens_tele
        LensRole.FRONT -> R.string.lens_front
    }

/** Mot court, sous le pictogramme de la barre. */
@get:StringRes
val Flash.short: Int
    get() = when (this) {
        Flash.OFF -> R.string.off
        Flash.AUTO -> R.string.auto
        Flash.ON -> R.string.on
        else -> R.string.torch
    }

@get:StringRes
val Flash.label: Int
    get() = when (this) {
        Flash.OFF -> R.string.off
        Flash.AUTO -> R.string.auto
        Flash.ON -> R.string.on
        Flash.TORCH_LOW -> R.string.torch_low
        Flash.TORCH_MEDIUM -> R.string.torch_medium
        Flash.TORCH_HIGH -> R.string.torch_high
    }

@get:StringRes
val Flash.say: Int
    get() = when (this) {
        Flash.OFF -> R.string.say_flash_off
        Flash.AUTO -> R.string.say_flash_auto
        Flash.ON -> R.string.say_flash_on
        Flash.TORCH_LOW -> R.string.say_torch_low
        Flash.TORCH_MEDIUM -> R.string.say_torch_medium
        Flash.TORCH_HIGH -> R.string.say_torch_high
    }

@get:StringRes
val HdrLevel.label: Int
    get() = when (this) {
        HdrLevel.OFF -> R.string.off
        HdrLevel.AUTO -> R.string.auto
        HdrLevel.STRONG -> R.string.hdr_strong
    }

@get:StringRes
val HdrLevel.say: Int
    get() = when (this) {
        HdrLevel.OFF -> R.string.say_hdr_off
        HdrLevel.AUTO -> R.string.say_hdr_auto
        HdrLevel.STRONG -> R.string.say_hdr_strong
    }

@get:StringRes
val Rendering.label: Int
    get() = when (this) {
        Rendering.NATURAL -> R.string.rendering_natural
        Rendering.CONTRASTED -> R.string.rendering_contrasted
    }

@get:StringRes
val Rendering.say: Int
    get() = when (this) {
        Rendering.NATURAL -> R.string.say_rendering_natural
        Rendering.CONTRASTED -> R.string.say_rendering_contrasted
    }

/** Les rapports d'image s'écrivent pareil dans toutes les langues. */
val Format.label: String
    get() = when (this) {
        Format.FOUR_THIRDS -> "4:3"
        Format.THREE_HALVES -> "3:2"
        Format.SIXTEEN_NINTHS -> "16:9"
        Format.SQUARE -> "1:1"
    }

@get:StringRes
val Format.say: Int
    get() = when (this) {
        Format.FOUR_THIRDS -> R.string.say_format_4_3
        Format.THREE_HALVES -> R.string.say_format_3_2
        Format.SIXTEEN_NINTHS -> R.string.say_format_16_9
        Format.SQUARE -> R.string.say_format_1_1
    }

@get:StringRes
val Extra.label: Int
    get() = when (this) {
        Extra.LENS -> R.string.google_lens
    }

@get:StringRes
val StripItem.label: Int
    get() = when (this) {
        StripItem.PHOTOS -> R.string.strip_photos
        StripItem.BATTERY -> R.string.strip_battery
        StripItem.POSITION -> R.string.strip_position
        StripItem.FORMAT -> R.string.strip_size
    }

@Composable
fun locale(): Locale = LocalConfiguration.current.locales[0]

/** Une correction en tiers d'EV : « +0,7 », avec la virgule ou le point de la langue. */
@Composable
fun exposureText(thirds: Int): String {
    if (thirds == 0) return "0"
    val pattern = if (thirds % 3 == 0) "0" else "0.0"
    val number = DecimalFormat(pattern, DecimalFormatSymbols(locale())).format(kotlin.math.abs(thirds) / 3.0)
    return (if (thirds > 0) "+" else "\u2212") + number
}

/** Un nombre avec la virgule ou le point de la langue, et sans décimale inutile : « 1,9 », « 2 ». */
@Composable
fun decimalText(value: Float): String = DecimalFormat("0.#", DecimalFormatSymbols(locale())).format(value)

/** Une durée de pose comme la lisent les photographes : « 1/120 s », ou « 1,3 s ». */
@Composable
fun shutterText(nanos: Long): String {
    val seconds = nanos / NANOS
    return if (seconds < LONG_POSE) stringResource(R.string.fraction_seconds, (1 / seconds).roundToInt()) else stringResource(R.string.whole_seconds, decimalText(seconds.toFloat()))
}

/** « 3 s ×5 », ou « Non » sans retardateur ni série. */
@Composable
fun timerText(timer: Timer): String {
    val delay = if (timer.seconds > 0) stringResource(R.string.seconds_short, timer.seconds) else ""
    val series = if (timer.photos > 1) "×${timer.photos}" else ""
    return listOf(delay, series).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { stringResource(R.string.off) }
}

@Composable
fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** Ce que dit le message. */
@Composable
fun Note.text(): String = when (kind) {
    NoteKind.CODE -> code?.text().orEmpty()
    NoteKind.TELE_DARK -> stringResource(R.string.note_tele_dark)
    NoteKind.TELE_CLOSE -> stringResource(R.string.note_tele_close)
    NoteKind.TOO_CLOSE -> stringResource(R.string.note_too_close)
    NoteKind.STEP_BACK -> stringResource(R.string.note_step_back)
    NoteKind.NOT_SHARP -> stringResource(R.string.note_not_sharp)
    NoteKind.LOW_BATTERY -> stringResource(R.string.note_low_battery, count)
    NoteKind.BURST_DONE -> pluralStringResource(R.plurals.note_burst_done, count, count)
    NoteKind.SETTINGS_SAVED -> stringResource(R.string.note_settings_saved)
    NoteKind.SETTINGS_LOADED -> stringResource(R.string.note_settings_loaded)
    NoteKind.SETTINGS_FAILED -> stringResource(R.string.note_settings_failed)
    NoteKind.SETTINGS_UNREADABLE -> stringResource(R.string.note_settings_unreadable)
    NoteKind.NO_APP -> stringResource(R.string.note_no_app)
    NoteKind.COPIED -> stringResource(R.string.note_copied)
    NoteKind.LOCATION_REFUSED -> stringResource(R.string.note_location_refused)
    NoteKind.PHOTO_FAILED -> stringResource(R.string.note_photo_failed)
    NoteKind.LEVEL_WAIT -> stringResource(R.string.note_level_wait)
    NoteKind.LEVEL_SET -> stringResource(R.string.note_level_set)
    NoteKind.LEVEL_FAILED -> stringResource(R.string.note_level_failed)
    NoteKind.CARD_FULL -> stringResource(R.string.note_card_full)
    NoteKind.FULL -> stringResource(R.string.note_full)
    NoteKind.CAMERA_SLOW -> stringResource(R.string.note_camera_slow)
    NoteKind.CAMERA_BUSY -> stringResource(R.string.note_camera_busy)
    NoteKind.CAMERA_DISABLED -> stringResource(R.string.note_camera_disabled)
    NoteKind.CAMERA_FAILED -> stringResource(R.string.note_camera_failed)
    NoteKind.HOT -> stringResource(R.string.note_hot)
    NoteKind.RESCUED -> stringResource(R.string.note_rescued)
    NoteKind.HDR_CHANGED -> recipe?.let { stringResource(R.string.note_look_changed, stringResource(it.hdr.say)) }.orEmpty()
    NoteKind.RENDERING_CHANGED -> recipe?.let { stringResource(R.string.note_look_changed, stringResource(it.rendering.say)) }.orEmpty()
    NoteKind.REPRINT_FAILED -> stringResource(R.string.note_reprint_failed)
    NoteKind.DELETED -> stringResource(R.string.note_deleted)
    NoteKind.DELETE_FAILED -> stringResource(R.string.note_delete_failed)
}

@Composable
private fun CodeContent.text(): String = when (this) {
    is CodeContent.Link -> stringResource(R.string.code_link, host)
    is CodeContent.Wifi -> stringResource(R.string.code_wifi, name)
    is CodeContent.Matter -> stringResource(R.string.code_matter)
    is CodeContent.Phone -> stringResource(R.string.code_phone, number)
    is CodeContent.Mail -> stringResource(R.string.code_mail, address)
    is CodeContent.Place -> stringResource(R.string.code_place)
    is CodeContent.Text -> raw.take(LONGEST_CODE)
}

/** Le bouton du message, ou null quand il n'y a rien à faire. */
@StringRes
fun Note.action(): Int? = when (kind) {
    NoteKind.CODE -> code?.action()
    NoteKind.TELE_DARK, NoteKind.TELE_CLOSE -> R.string.do_force_tele
    NoteKind.TOO_CLOSE -> R.string.do_macro
    NoteKind.NOT_SHARP -> R.string.do_auto_focus
    NoteKind.LOW_BATTERY -> R.string.do_flash_anyway
    NoteKind.BURST_DONE -> R.string.do_see_burst
    NoteKind.CARD_FULL -> R.string.do_choose_storage
    NoteKind.FULL -> R.string.do_free_space
    NoteKind.CAMERA_BUSY -> R.string.do_take_back
    NoteKind.CAMERA_FAILED -> R.string.do_retry
    NoteKind.CAMERA_DISABLED, NoteKind.LOCATION_REFUSED -> R.string.do_allow
    NoteKind.HDR_CHANGED, NoteKind.RENDERING_CHANGED -> R.string.do_keep_for_next
    NoteKind.DELETED -> R.string.do_undo
    else -> null
}

@StringRes
private fun CodeContent.action(): Int = when (this) {
    is CodeContent.Link -> R.string.do_open_link
    is CodeContent.Wifi -> R.string.do_connect
    is CodeContent.Matter -> R.string.do_add_device
    is CodeContent.Phone -> R.string.do_call
    is CodeContent.Mail -> R.string.do_write
    is CodeContent.Place -> R.string.do_open_map
    is CodeContent.Text -> R.string.do_copy
}

private const val LONGEST_CODE = 160
private const val NANOS = 1e9

/** Au-delà, une fraction de seconde ne se lit plus d'un coup d'œil. */
private const val LONG_POSE = 0.4
