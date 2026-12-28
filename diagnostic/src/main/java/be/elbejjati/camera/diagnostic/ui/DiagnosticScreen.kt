package be.elbejjati.camera.diagnostic.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.ui.theme.Tones

/** Tout ce que l'utilisateur peut faire à l'écran. */
interface DiagnosticActions {
    fun start()
    fun launchTests()
    fun stop()
    fun restart()
    fun openSettings()
    fun skip()
    fun keepShutterKey()
    fun answerLaunch(opened: Word)
    fun startFace()
    fun checkAccessories()
    fun noAccessories()
    fun includePhotos(include: Boolean)
    fun share()
    fun copySummary()
}

private const val SECONDS_PER_MINUTE = 60
private const val RECENT_ANSWERS = 5

@Composable
fun DiagnosticScreen(state: DiagnosticState, actions: DiagnosticActions) {
    Box(Modifier.fillMaxSize().background(Tones.Ground).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            // Chaque moment du diagnostic s'ouvre en haut de page, même si l'on avait fait défiler le précédent.
            val page = (state.stage as? Stage.Hand)?.step ?: state.stage.javaClass
            val scroll = remember(page) { ScrollState(initial = 0) }
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(top = 20.dp, bottom = 20.dp)) {
                Header(state)
                Spacer(Modifier.height(24.dp))
                AnswerGrid(state.findings, running = (state.stage as? Stage.Running)?.questions.orEmpty())
                Spacer(Modifier.height(28.dp))
                when (val stage = state.stage) {
                    Stage.Loading -> Unit
                    is Stage.Ready -> ReadyContent(state, stage)
                    is Stage.Hand -> HandContent(stage)
                    is Stage.Stand -> StandContent(stage)
                    is Stage.Running -> RunningContent(state, stage)
                    Stage.Blocked -> BlockedContent()
                    is Stage.Finished -> FinishedContent(state, stage)
                }
            }
            Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val stage = state.stage) {
                    Stage.Loading -> Unit
                    is Stage.Ready -> ReadyButtons(stage, actions)
                    is Stage.Hand -> HandButtons(stage, actions)
                    is Stage.Stand -> StandButtons(actions)
                    is Stage.Running -> RunningButtons(actions)
                    Stage.Blocked -> BlockedButtons(state, actions)
                    is Stage.Finished -> FinishedButtons(state, actions)
                }
            }
        }
    }
}

@Composable
private fun Header(state: DiagnosticState) {
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
    val line = when (state.stage) {
        is Stage.Hand -> stringResource(R.string.hand_step, state.stage.number, state.stage.total)
        else -> state.phone
    }
    Text(line, style = MaterialTheme.typography.bodyMedium, color = Tones.Quiet)
}

// --- Prêt ---

@Composable
private fun ReadyContent(state: DiagnosticState, stage: Stage.Ready) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            stage.cameraDenied -> {
                Title(stringResource(R.string.permission_title))
                Paragraph(stringResource(R.string.permission_body))
            }
            stage.missing != null -> {
                Title(pluralStringResource(R.plurals.missing_title, stage.missing, stage.missing))
                Paragraph(stringResource(R.string.missing_body))
                Paragraph(pluralStringResource(R.plurals.ready_body, stage.minutes, stage.minutes))
            }
            stage.resumable -> {
                Title(stringResource(R.string.paused_title))
                Paragraph(pluralStringResource(R.plurals.paused_body, stage.minutes, state.answered, stage.minutes))
            }
            else -> {
                Title(stringResource(R.string.ready_title, state.findings.size))
                Paragraph(pluralStringResource(R.plurals.ready_body, stage.minutes, stage.minutes))
            }
        }
    }
    if (stage.cameraDenied) return
    Column(Modifier.padding(top = 26.dp)) { Tip(R.drawable.ic_battery, stringResource(R.string.ready_tip_battery)) }
}

@Composable
private fun Tip(@DrawableRes icon: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(24.dp), tint = Tones.Ink)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ReadyButtons(stage: Stage.Ready, actions: DiagnosticActions) {
    if (stage.cameraDenied) {
        MainButton(stringResource(R.string.permission_button), actions::openSettings)
        return
    }
    val label = if (stage.resumable && stage.missing == null) R.string.ready_resume else R.string.ready_start
    MainButton(stringResource(label), actions::start, Modifier.testTag(TestTags.START))
    if (stage.resumable) QuietButton(stringResource(R.string.ready_restart), actions::restart)
    Note(stringResource(R.string.ready_offline))
}

// --- Poser le téléphone ---

@Composable
private fun StandContent(stage: Stage.Stand) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Title(stringResource(R.string.stand_title))
        Paragraph(pluralStringResource(R.plurals.stand_body, stage.minutes, stage.minutes))
    }
    Column(Modifier.padding(top = 26.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Tip(R.drawable.ic_stand, stringResource(R.string.ready_tip_stand))
        Tip(R.drawable.ic_space, stringResource(R.string.ready_tip_space))
    }
}

@Composable
private fun StandButtons(actions: DiagnosticActions) {
    MainButton(stringResource(R.string.stand_start), actions::launchTests, Modifier.testTag(TestTags.LAUNCH))
}

// --- Caméra bloquée ---

@Composable
private fun BlockedContent() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Title(stringResource(R.string.blocked_title))
        Paragraph(stringResource(R.string.blocked_body))
    }
}

@Composable
private fun BlockedButtons(state: DiagnosticState, actions: DiagnosticActions) {
    MainButton(stringResource(R.string.blocked_retry), actions::launchTests, Modifier.testTag(TestTags.LAUNCH))
    SecondButton(stringResource(R.string.share_report), actions::share, Modifier.testTag(TestTags.SHARE), enabled = !state.exporting)
}

// --- En cours ---

@Composable
private fun RunningContent(state: DiagnosticState, stage: Stage.Running) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Title(stringResource(stage.title.label))
        val lens = stage.lens?.let { stringResource(it.label) }
        val steps = if (stage.count > 0) stringResource(R.string.answer_ratio, stage.done, stage.count) else null
        // La ligne garde sa place même vide : la page ne saute pas d'un test à l'autre.
        Paragraph(listOfNotNull(lens, steps).joinToString(", ").ifEmpty { " " })
    }
    Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LinearProgressIndicator(
            progress = { stage.progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = Tones.Ink,
            trackColor = Tones.Line,
            drawStopIndicator = {},
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.grid_progress, state.answered, state.findings.size),
                style = MaterialTheme.typography.bodyMedium,
                color = Tones.Quiet,
            )
            Text(timeLeft(stage.secondsLeft), style = MaterialTheme.typography.bodyMedium, color = Tones.Quiet)
        }
    }
    val answers = state.findings.filter { it.status != Status.UNKNOWN }.takeLast(RECENT_ANSWERS)
    Column(Modifier.padding(top = 24.dp)) { answers.forEach { AnswerRow(it) } }
}

@Composable
private fun timeLeft(seconds: Int): String {
    val minutes = (seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE
    return if (minutes <= 1) stringResource(R.string.running_last_minute) else stringResource(R.string.running_minutes, minutes)
}

@Composable
private fun RunningButtons(actions: DiagnosticActions) {
    Note(stringResource(R.string.running_hint))
    SecondButton(stringResource(R.string.running_stop), actions::stop, Modifier.testTag(TestTags.STOP))
}

// --- Réponses ---

@Composable
private fun FinishedContent(state: DiagnosticState, stage: Stage.Finished) {
    Title(stringResource(R.string.finished_title))
    if (stage.blocked) {
        Spacer(Modifier.height(10.dp))
        Paragraph(stringResource(R.string.finished_blocked))
    }
    Counts(state.findings)
    Spacer(Modifier.height(28.dp))
    AnswerGroups(state.findings)
}

@Composable
private fun Counts(findings: List<Finding>) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Status.entries.forEach { status ->
            val count = findings.count { it.status == status }
            if (count > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusMark(status, status.onGround, 18.dp)
                    Text(pluralStringResource(status.countLabel, count, count), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

private val Status.countLabel: Int
    get() = when (this) {
        Status.OPEN -> R.plurals.count_open
        Status.PARTIAL -> R.plurals.count_partial
        Status.CLOSED -> R.plurals.count_closed
        Status.UNKNOWN -> R.plurals.count_unknown
    }

@Composable
private fun FinishedButtons(state: DiagnosticState, actions: DiagnosticActions) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(TestTags.PHOTOS)
            .toggleable(state.withPhotos, role = Role.Switch, onValueChange = actions::includePhotos),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.share_photos), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(
            checked = state.withPhotos,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = Tones.Open, checkedThumbColor = Tones.OnOpen),
        )
    }
    MainButton(stringResource(R.string.share_report), actions::share, Modifier.testTag(TestTags.SHARE), enabled = !state.exporting)
    QuietButton(stringResource(R.string.share_summary), actions::copySummary, Modifier.testTag(TestTags.COPY))
    Note(stringResource(if (state.exportFailed) R.string.share_failed else R.string.share_copy_kept))
}
