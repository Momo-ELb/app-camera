package be.elbejjati.camera.diagnostic.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.model.Answer
import be.elbejjati.camera.diagnostic.model.Group
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.model.Word

/** Le texte de chaque élément du diagnostic, dans la langue du téléphone. */
@get:StringRes
val Group.label: Int
    get() = when (this) {
        Group.PHOTO -> R.string.group_photo
        Group.SETTINGS -> R.string.group_settings
        Group.VIDEO -> R.string.group_video
        Group.PHONE -> R.string.group_phone
    }

@get:StringRes
val Question.label: Int
    get() = when (this) {
        Question.CAMERAS -> R.string.question_cameras
        Question.RAW_STREAM -> R.string.question_raw_stream
        Question.ZERO_LAG -> R.string.question_zero_lag
        Question.BURST_JPEG -> R.string.question_burst_jpeg
        Question.BURST_RAW -> R.string.question_burst_raw
        Question.FULL_RESOLUTION -> R.string.question_full_resolution
        Question.ULTRA_HDR -> R.string.question_ultra_hdr
        Question.HEIF -> R.string.question_heif
        Question.MACRO -> R.string.question_macro
        Question.LENS_CHOICE -> R.string.question_lens_choice
        Question.LENS_CORRECTION -> R.string.question_lens_correction
        Question.FACE_AND_EYE -> R.string.question_face_and_eye
        Question.MAX_EXPOSURE -> R.string.question_max_exposure
        Question.SEMI_AUTO -> R.string.question_semi_auto
        Question.WHITE_BALANCE -> R.string.question_white_balance
        Question.RENDERING -> R.string.question_rendering
        Question.TORCH -> R.string.question_torch
        Question.ANTI_FLICKER -> R.string.question_anti_flicker
        Question.VENDOR_COMMANDS -> R.string.question_vendor_commands
        Question.VENDOR_PROCESSING -> R.string.question_vendor_processing
        Question.VIDEO_RATES -> R.string.question_video_rates
        Question.VIDEO_120 -> R.string.question_video_120
        Question.VIDEO_HLG -> R.string.question_video_hlg
        Question.VIDEO_WIDE -> R.string.question_video_wide
        Question.STABILIZATION -> R.string.question_stabilization
        Question.MICROPHONES -> R.string.question_microphones
        Question.ENDURANCE -> R.string.question_endurance
        Question.SHUTTER_SOUND -> R.string.question_shutter_sound
        Question.SHUTTER_KEY -> R.string.question_shutter_key
        Question.KEY_LAUNCH -> R.string.question_key_launch
        Question.GOOGLE_LENS -> R.string.question_google_lens
        Question.ACCESSORIES -> R.string.question_accessories
    }

@get:StringRes
val Status.label: Int
    get() = when (this) {
        Status.OPEN -> R.string.status_open
        Status.PARTIAL -> R.string.status_partial
        Status.CLOSED -> R.string.status_closed
        Status.UNKNOWN -> R.string.status_unknown
    }

@get:StringRes
val Word.label: Int
    get() = when (this) {
        Word.YES -> R.string.word_yes
        Word.NO -> R.string.word_no
        Word.BOTH -> R.string.word_both
        Word.ISO_ONLY -> R.string.word_iso_only
        Word.SHUTTER_ONLY -> R.string.word_shutter_only
        Word.IGNORED -> R.string.word_ignored
        Word.EMPTY -> R.string.word_empty
        Word.CRASHES_AFTER -> R.string.word_crashes_after
        Word.BLOCKS_CAMERA -> R.string.word_blocks_camera
        Word.NIGHT_ONLY -> R.string.word_night_only
        Word.RESERVED -> R.string.word_reserved
        Word.FREE -> R.string.word_free
        Word.FORCED -> R.string.word_forced
        Word.FACE_ONLY -> R.string.word_face_only
        Word.FACE_AND_EYES -> R.string.word_face_and_eyes
        Word.USUAL_APP -> R.string.word_usual_app
        Word.NOTHING -> R.string.word_nothing
        Word.OTHER_APP -> R.string.word_other_app
        Word.NONE -> R.string.word_none
        Word.NOT_TESTED -> R.string.word_not_tested
        Word.FAILED -> R.string.word_failed
    }

@Composable
fun Answer.text(): String = when (this) {
    is Answer.Measure -> text
    is Answer.Ratio -> stringResource(R.string.answer_ratio, count, total)
    is Answer.Levels -> stringResource(R.string.answer_levels, count)
    is Answer.Plain -> stringResource(word.label)
}

@get:StringRes
val ProbeTitle.label: Int
    get() = when (this) {
        ProbeTitle.PHONE -> R.string.probe_phone
        ProbeTitle.CAMERAS -> R.string.probe_cameras
        ProbeTitle.OPENING -> R.string.probe_opening
        ProbeTitle.RAW_STREAM -> R.string.question_raw_stream
        ProbeTitle.MANUAL -> R.string.probe_manual
        ProbeTitle.BRACKETING -> R.string.question_burst_raw
        ProbeTitle.BURST -> R.string.question_burst_jpeg
        ProbeTitle.RENDERING -> R.string.probe_rendering
        ProbeTitle.LENS_CORRECTION -> R.string.question_lens_correction
        ProbeTitle.LENS_SWITCH -> R.string.probe_lens_switch
        ProbeTitle.TORCH -> R.string.question_torch
        ProbeTitle.FORMATS -> R.string.probe_formats
        ProbeTitle.VIDEO -> R.string.probe_video
        ProbeTitle.HIGH_SPEED -> R.string.question_video_120
        ProbeTitle.STABILIZATION -> R.string.question_stabilization
        ProbeTitle.MICROPHONES -> R.string.question_microphones
        ProbeTitle.VENDOR_COMMANDS -> R.string.question_vendor_commands
        ProbeTitle.VENDOR_PHOTO -> R.string.question_vendor_processing
        ProbeTitle.VENDOR_VIDEO -> R.string.probe_vendor_video
        ProbeTitle.NIGHT -> R.string.probe_night
        ProbeTitle.FULL_RESOLUTION -> R.string.question_full_resolution
        ProbeTitle.LONG_EXPOSURE -> R.string.probe_long_exposure
        ProbeTitle.ZOOM_RAW -> R.string.probe_zoom_raw
        ProbeTitle.ZOOM_FULL -> R.string.probe_zoom_full
        ProbeTitle.FULL_QUALITY -> R.string.probe_full_quality
        ProbeTitle.FACE -> R.string.question_face_and_eye
    }

@get:StringRes
val LensRole.label: Int
    get() = when (this) {
        LensRole.LOGICAL -> R.string.lens_logical
        LensRole.MAIN -> R.string.lens_main
        LensRole.ULTRA_WIDE -> R.string.lens_ultra_wide
        LensRole.TELE -> R.string.lens_tele
        LensRole.FRONT -> R.string.lens_front
        LensRole.OTHER -> R.string.lens_other
    }
