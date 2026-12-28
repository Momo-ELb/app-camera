package be.elbejjati.camera.ui.sheets

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** @param refused la caméra a été refusée : Android ne redemande plus, il faut passer par ses réglages. */
data class WelcomeState(val settings: Settings, val crashReports: Boolean, val refused: Boolean)

interface WelcomeActions {
    fun position(wanted: Boolean)
    fun crashReports(allowed: Boolean)
    fun allowCamera()
    fun openAppSettings()
}

/** Premier lancement : une seule autorisation obligatoire, demandée ici et nulle part ailleurs. Le reste attend. */
@Composable
fun Welcome(state: WelcomeState, portrait: Boolean, actions: WelcomeActions, modifier: Modifier = Modifier) {
    val picture = painterResource(R.drawable.welcome)
    if (portrait) {
        Column(modifier.fillMaxSize().background(Tones.Ground)) {
            Image(picture, contentDescription = null, Modifier.fillMaxWidth().weight(PICTURE), contentScale = ContentScale.Crop)
            Words(state, actions, Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        Row(modifier.fillMaxSize().background(Tones.Ground)) {
            Image(picture, contentDescription = null, Modifier.fillMaxHeight().weight(1f), contentScale = ContentScale.Crop)
            Words(state, actions, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun Words(state: WelcomeState, actions: WelcomeActions, modifier: Modifier) {
    Column(modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.welcome_title), Modifier.padding(top = 26.dp).semantics { heading() }, style = Type.Title, color = Tones.Ink)
            Text(stringResource(R.string.welcome_body), Modifier.padding(top = 10.dp, bottom = 18.dp), style = Type.Lead, color = Tones.Body)
            Choice(stringResource(R.string.position), stringResource(R.string.welcome_position), state.settings.position, actions::position)
            if (state.crashReports) {
                Choice(stringResource(R.string.welcome_crashes), stringResource(R.string.crash_reports_help), state.settings.crashReports, actions::crashReports)
            }
            if (state.refused) {
                HorizontalDivider(color = Tones.Line)
                Text(stringResource(R.string.welcome_refused), Modifier.padding(vertical = 14.dp), style = Type.Body, color = Tones.Ink)
            }
            Spacer(Modifier.padding(top = 12.dp))
        }
        BigButton(
            stringResource(if (state.refused) R.string.welcome_open_settings else R.string.welcome_allow), TestTags.ALLOW,
            if (state.refused) actions::openAppSettings else actions::allowCamera,
        )
    }
}

@Composable
private fun Choice(name: String, help: String, on: Boolean, onChange: (Boolean) -> Unit) {
    HorizontalDivider(color = Tones.Line)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(name, style = Type.LeadStrong, color = Tones.Ink)
            Text(help, style = Type.Help, color = Tones.Body)
        }
        SwitchMark(on)
    }
}

@Composable
fun BigButton(text: String, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .testTag(tag)
            .clip(RoundedCornerShape(16.dp))
            .background(Tones.Ink)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Button, color = Tones.Recess, textAlign = TextAlign.Center) }
}

private const val PICTURE = 0.55f
