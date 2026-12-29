package be.elbejjati.camera.ui.sheets

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import be.elbejjati.camera.R
import be.elbejjati.camera.data.SystemTime
import be.elbejjati.camera.model.FileNames
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.LevelSignal
import be.elbejjati.camera.model.Naming
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.SelfieLight
import be.elbejjati.camera.model.SleepDelay
import be.elbejjati.camera.model.Sounds
import be.elbejjati.camera.model.Storage
import be.elbejjati.camera.model.StripItem
import be.elbejjati.camera.model.TapAction
import be.elbejjati.camera.model.VolumeKeys
import be.elbejjati.camera.model.ZoomSpeed
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.Effect
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.locale
import be.elbejjati.camera.ui.sizeText

class SettingGroup(val name: String, val rows: List<SettingRow>)

/** Tous les réglages, sur une seule liste. Ce que le téléphone n'a pas n'y est pas : rien n'est grisé. */
@Composable
fun settingsList(state: ScreenState, model: CameraViewModel): List<SettingGroup> = listOf(
    SettingGroup(stringResource(R.string.group_viewfinder), viewfinderRows(state, model)),
    SettingGroup(stringResource(R.string.group_shooting), shootingRows(state, model)),
    SettingGroup(stringResource(R.string.group_access), accessRows(state, model)),
    SettingGroup(stringResource(R.string.group_feedback), feedbackRows(state, model)),
    SettingGroup(stringResource(R.string.group_files), fileRows(state, model)),
    SettingGroup(stringResource(R.string.group_app), appRows(state, model)),
)

@Composable
private fun viewfinderRows(state: ScreenState, model: CameraViewModel): List<SettingRow> {
    val settings = state.settings
    val items = StripItem.entries
    return listOfNotNull(
        ChoiceRow(
            "grid", stringResource(R.string.grid), names(R.string.none, R.string.grid_thirds, R.string.grid_square, R.string.grid_diagonals, R.string.grid_golden),
            settings.grid.ordinal, words = stringResource(R.string.words_grid), grow = listOf(1f, .8f, .85f, 1.2f, 1.3f),
        ) { model.change { copy(grid = Grid.entries[it]) } },
        SwitchRow("level", stringResource(R.string.level), settings.level, stringResource(R.string.level_help), stringResource(R.string.words_level)) {
            model.change { copy(level = it) }
        },
        ChoiceRow(
            "level-signal", stringResource(R.string.level_signal), names(R.string.level_signal_none, R.string.level_signal_vibration, R.string.level_signal_sound),
            settings.levelSignal.ordinal, help = stringResource(R.string.level_signal_help), words = stringResource(R.string.words_level_signal),
        ) { model.level.choose(LevelSignal.entries[it]) }.takeIf { settings.level },
        calibration(settings.memory.levelZero != 0f, model).takeIf { settings.level },
        ChoiceRow(
            "hand", stringResource(R.string.hand), names(R.string.hand_right, R.string.hand_left), settings.hand.ordinal,
            help = stringResource(R.string.hand_help), words = stringResource(R.string.words_hand),
        ) { model.change { copy(hand = Hand.entries[it]) } },
        SwitchRow(
            "rotation", stringResource(R.string.rotation_lock), settings.rotationLocked, stringResource(R.string.rotation_lock_help),
            stringResource(R.string.words_rotation),
        ) { model.change { copy(rotationLocked = it) } },
        SeveralRow(
            "strip", stringResource(R.string.strip), items.map { stringResource(it.label) }, items.filter { it in settings.strip }.map { it.ordinal }.toSet(),
            words = stringResource(R.string.words_strip),
        ) { model.strip(items[it]) },
    )
}

/** @param done le niveau a déjà été calibré : on peut revenir en arrière. */
@Composable
private fun calibration(done: Boolean, model: CameraViewModel): SettingRow {
    val calibrate = stringResource(R.string.level_zero_do) to model.level::calibrate
    val forget = stringResource(R.string.level_zero_forget) to model.level::forget
    return AskRow(
        "level-zero", stringResource(R.string.level_zero), listOfNotNull(calibrate, forget.takeIf { done }),
        question = stringResource(R.string.level_zero_question), words = stringResource(R.string.words_level_zero),
    )
}

@Composable
private fun shootingRows(state: ScreenState, model: CameraViewModel): List<SettingRow> {
    val settings = state.settings
    return listOfNotNull(
        ChoiceRow(
            "hdr", stringResource(R.string.hdr), HdrLevel.entries.map { stringResource(it.label) }, settings.hdr.ordinal, help = stringResource(R.string.hdr_help),
            words = stringResource(R.string.words_hdr),
        ) { model.change { copy(hdr = HdrLevel.entries[it]) } },
        ChoiceRow(
            "rendering", stringResource(R.string.rendering), Rendering.entries.map { stringResource(it.label) }, settings.rendering.ordinal,
            help = stringResource(R.string.rendering_help), words = stringResource(R.string.words_rendering),
        ) { model.change { copy(rendering = Rendering.entries[it]) } },
        ChoiceRow(
            "tap", stringResource(R.string.tap), names(R.string.tap_focus, R.string.tap_focus_photo), settings.tap.ordinal, words = stringResource(R.string.words_tap),
        ) { model.change { copy(tap = TapAction.entries[it]) } },
        SwitchRow("faces", stringResource(R.string.faces), settings.faces, stringResource(R.string.faces_help), stringResource(R.string.words_faces)) {
            model.change { copy(faces = it) }
        },
        SwitchRow("macro", stringResource(R.string.auto_macro), settings.macro, stringResource(R.string.auto_macro_help), stringResource(R.string.words_macro)) {
            model.change { copy(macro = it) }
        },
        SwitchRow("codes", stringResource(R.string.codes), settings.codes, stringResource(R.string.codes_help), stringResource(R.string.words_codes)) {
            model.change { copy(codes = it) }
        },
        ChoiceRow(
            "selfie", stringResource(R.string.selfie_light), names(R.string.light_cool, R.string.light_neutral, R.string.light_warm), settings.selfieLight.ordinal,
            help = stringResource(R.string.selfie_light_help), words = stringResource(R.string.words_selfie),
        ) { model.change { copy(selfieLight = SelfieLight.entries[it]) } }.takeIf { state.hasFront },
    )
}

@Composable
private fun accessRows(state: ScreenState, model: CameraViewModel): List<SettingRow> = listOf(
    ChoiceRow(
        "volume", stringResource(R.string.volume_keys), names(R.string.volume_photo, R.string.zoom, R.string.exposure, R.string.volume_volume),
        state.settings.volumeKeys.ordinal, help = stringResource(R.string.volume_keys_help), words = stringResource(R.string.words_volume), grow = listOf(.9f, .8f, 1.2f, 1f),
    ) { model.change { copy(volumeKeys = VolumeKeys.entries[it]) } },
    ChoiceRow(
        "speed", stringResource(R.string.zoom_speed), names(R.string.slow, R.string.normal, R.string.fast), state.settings.zoomSpeed.ordinal,
        words = stringResource(R.string.words_zoom),
    ) { model.change { copy(zoomSpeed = ZoomSpeed.entries[it]) } },
    ActionRow("tile", stringResource(R.string.tile), stringResource(R.string.add), stringResource(R.string.tile_help), stringResource(R.string.words_tile)) {
        model.ask(Effect.AddTile)
    },
)

@Composable
private fun feedbackRows(state: ScreenState, model: CameraViewModel): List<SettingRow> {
    // Là où la loi impose le bruit du déclencheur, « Aucun » n'est pas proposé.
    val sounds = if (state.shutterForced) listOf(Sounds.ALL, Sounds.SHUTTER) else Sounds.entries
    val all = names(R.string.sounds_all, R.string.sounds_shutter, R.string.sounds_none)
    return listOf(
        ChoiceRow("sounds", stringResource(R.string.sounds), sounds.map { all[it.ordinal] }, sounds.indexOf(state.settings.sounds).coerceAtLeast(0), words = stringResource(R.string.words_sounds)) {
            model.change { copy(sounds = Sounds.entries[it]) }
        },
        SwitchRow("vibrations", stringResource(R.string.vibrations), state.settings.vibrations, words = stringResource(R.string.words_vibrations)) {
            model.change { copy(vibrations = it) }
        },
    )
}

@Composable
private fun fileRows(state: ScreenState, model: CameraViewModel): List<SettingRow> {
    val settings = state.settings
    val phoneFree = sizeText(state.phone.phoneFree)
    val card = state.phone.cardFree
    val example = FileNames.photo(settings.naming, SystemTime.wall, settings.memory.nextNumber)
    return listOfNotNull(
        if (card == null) null else ChoiceRow(
            "storage", stringResource(R.string.storage), names(R.string.phone, R.string.sd_card), settings.storage.ordinal,
            help = stringResource(R.string.storage_free, phoneFree, sizeText(card)), words = stringResource(R.string.words_storage),
        ) { model.change { copy(storage = Storage.entries[it]) } },
        ChoiceRow(
            "naming", stringResource(R.string.naming), names(R.string.naming_date, R.string.naming_number), settings.naming.ordinal,
            help = stringResource(R.string.naming_example, example), words = stringResource(R.string.words_naming),
        ) { model.change { copy(naming = Naming.entries[it]) } },
        SwitchRow("position", stringResource(R.string.position), settings.position, stringResource(R.string.position_help), stringResource(R.string.words_position), model::position),
    )
}

@Composable
private fun appRows(state: ScreenState, model: CameraViewModel): List<SettingRow> {
    val language = locale().let { it.getDisplayLanguage(it).replaceFirstChar { first -> first.titlecase(it) } }
    val minutes = SleepDelay.entries.map { delay -> delay.minutes?.let { stringResource(R.string.minutes_short, it) } ?: stringResource(R.string.never) }
    return listOfNotNull(
        ActionRow("language", stringResource(R.string.language), language, words = stringResource(R.string.words_language)) { model.ask(Effect.ChooseLanguage) },
        ChoiceRow(
            "sleep", stringResource(R.string.sleep), minutes, state.settings.sleep.ordinal, help = stringResource(R.string.sleep_help), words = stringResource(R.string.words_sleep),
        ) { model.change { copy(sleep = SleepDelay.entries[it]) } },
        SwitchRow(
            "crashes", stringResource(R.string.crash_reports), state.settings.crashReports, stringResource(R.string.crash_reports_help), stringResource(R.string.words_crashes),
        ) { model.change { copy(crashReports = it) } }.takeIf { state.crashReports },
        ActionRow("journal", stringResource(R.string.journal), stringResource(R.string.share), stringResource(R.string.journal_help), stringResource(R.string.words_journal), model::shareJournal),
        ActionRow("tips", stringResource(R.string.tips_again), words = stringResource(R.string.words_tips), act = model::showTips),
        AskRow(
            "backup", stringResource(R.string.backup), listOf(stringResource(R.string.save) to { model.ask(Effect.SaveSettings) }, stringResource(R.string.restore) to { model.ask(Effect.LoadSettings) }),
            words = stringResource(R.string.words_backup),
        ),
        AskRow(
            "reset", stringResource(R.string.reset), listOf(stringResource(R.string.reset_confirm) to model::resetSettings),
            question = stringResource(R.string.reset_question), words = stringResource(R.string.words_reset),
        ),
    )
}

@Composable
private fun names(vararg ids: Int): List<String> = ids.map { stringResource(it) }
