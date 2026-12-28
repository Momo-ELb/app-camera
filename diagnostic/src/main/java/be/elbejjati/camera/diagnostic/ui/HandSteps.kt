package be.elbejjati.camera.diagnostic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.model.ShutterKey
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.ui.theme.Tones

/** Étapes que seul l'utilisateur peut faire : une consigne, et ce que le téléphone en a reçu. */
@Composable
fun HandContent(stage: Stage.Hand) {
    when (stage.step) {
        HandStep.SHUTTER_KEY -> ShutterKeyContent(stage.key)
        HandStep.KEY_LAUNCH -> Instruction(
            stringResource(R.string.question_key_launch),
            stringResource(R.string.launch_step_home),
            stringResource(R.string.launch_step_hold),
            stringResource(R.string.launch_step_back),
        )
        HandStep.FACE -> Instruction(
            stringResource(R.string.question_face_and_eye),
            stringResource(if (stage.busy) R.string.face_running else R.string.face_body),
        )
        HandStep.ACCESSORIES -> Instruction(
            stringResource(R.string.question_accessories),
            stringResource(R.string.accessories_body),
            stringResource(R.string.accessories_not_found).takeIf { stage.nothingFound },
        )
    }
}

@Composable
private fun Instruction(title: String, vararg lines: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(title)
        lines.filterNotNull().forEach { Paragraph(it) }
    }
}

@Composable
private fun ShutterKeyContent(key: ShutterKey) {
    Box(
        Modifier.fillMaxWidth().background(Tones.Panel, RoundedCornerShape(20.dp)).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.shutter_key), stringResource(R.string.shutter_key_picture))
    }
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Title(stringResource(R.string.question_shutter_key))
        Paragraph(stringResource(R.string.shutter_key_body))
    }
    Column(Modifier.padding(top = 20.dp)) {
        Received(stringResource(R.string.shutter_key_half), key.half)
        Received(stringResource(R.string.shutter_key_full), key.full)
    }
    // Au premier essai, seul le premier cran était arrivé : rien ne disait qu'il fallait appuyer plus fort.
    if (key.half && !key.full) {
        Column(Modifier.padding(top = 16.dp)) { Paragraph(stringResource(R.string.shutter_key_harder)) }
    }
}

@Composable
private fun Received(name: String, received: Boolean) {
    // Annoncé par TalkBack dès que le téléphone reçoit l'appui.
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        HorizontalDivider(color = Tones.Line)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val status = if (received) Status.OPEN else Status.UNKNOWN
            StatusMark(status, status.onGround, 22.dp)
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (received) R.string.shutter_key_received else R.string.shutter_key_waiting),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (received) FontWeight.SemiBold else FontWeight.Normal,
                color = if (received) Tones.Ink else Tones.Quiet,
            )
        }
    }
}

@Composable
fun HandButtons(stage: Stage.Hand, actions: DiagnosticActions) {
    when (stage.step) {
        HandStep.SHUTTER_KEY ->
            if (stage.key.half || stage.key.full) SecondButton(stringResource(R.string.hand_continue), actions::keepShutterKey)
        HandStep.KEY_LAUNCH -> {
            SecondButton(stringResource(R.string.launch_answer_usual), { actions.answerLaunch(Word.USUAL_APP) })
            SecondButton(stringResource(R.string.launch_answer_nothing), { actions.answerLaunch(Word.NOTHING) })
            SecondButton(stringResource(R.string.launch_answer_other), { actions.answerLaunch(Word.OTHER_APP) })
        }
        HandStep.FACE -> MainButton(stringResource(R.string.face_start), actions::startFace, enabled = !stage.busy)
        HandStep.ACCESSORIES -> {
            MainButton(stringResource(R.string.accessories_done), actions::checkAccessories)
            SecondButton(stringResource(R.string.accessories_none), actions::noAccessories)
        }
    }
    if (stage.step != HandStep.ACCESSORIES && !stage.busy) {
        QuietButton(stringResource(R.string.hand_skip), actions::skip, Modifier.testTag(TestTags.SKIP))
    }
}
