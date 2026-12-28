package be.elbejjati.camera.diagnostic.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.Group
import be.elbejjati.camera.diagnostic.ui.theme.Tones

private val ButtonShape = RoundedCornerShape(16.dp)

@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 58.dp), enabled = enabled, shape = ButtonShape) {
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun SecondButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick,
        modifier.fillMaxWidth().heightIn(min = 58.dp),
        enabled = enabled,
        shape = ButtonShape,
        border = BorderStroke(1.5.dp, Tones.Outline),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = Tones.Ink, textAlign = TextAlign.Center)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier.fillMaxWidth().heightIn(min = 48.dp), shape = ButtonShape) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = Tones.Ink, textAlign = TextAlign.Center)
    }
}

@Composable
fun Title(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

@Composable
fun Paragraph(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Tones.Body)
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = Tones.Quiet, textAlign = TextAlign.Center)
}

/** Une réponse sur une ligne : le symbole, la question, la valeur. TalkBack la lit d'un seul trait. */
@Composable
fun AnswerRow(finding: Finding) {
    val name = stringResource(finding.question.label)
    val value = finding.answer.text()
    val spoken = "$name, ${stringResource(finding.status.label)}, $value"
    Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        HorizontalDivider(color = Tones.Line)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusMark(finding.status, finding.status.onGround, 20.dp)
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
fun AnswerGroups(findings: List<Finding>) {
    Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Group.entries.forEach { group ->
            Column {
                Text(
                    stringResource(group.label),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                findings.filter { it.question.group == group }.forEach { AnswerRow(it) }
            }
        }
    }
}
