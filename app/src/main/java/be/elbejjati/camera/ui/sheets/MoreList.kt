package be.elbejjati.camera.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Ce qui sert moins souvent. L'épingle le met à côté des modes, à un seul geste. */
@Composable
fun MoreList(pinned: Set<Extra>, onOpen: (Extra) -> Unit, onPin: (Extra) -> Unit) {
    Column(Modifier.padding(start = 20.dp, end = 8.dp)) {
        Extra.entries.forEach { ExtraRow(it, it in pinned, { onOpen(it) }, { onPin(it) }) }
        Text(stringResource(R.string.more_help), Modifier.padding(top = 14.dp, end = 12.dp), style = Type.Help, color = Tones.Quiet)
    }
}

@Composable
private fun ExtraRow(extra: Extra, pinned: Boolean, onOpen: () -> Unit, onPin: () -> Unit) {
    val name = stringResource(extra.label)
    val pin = stringResource(R.string.pin, name)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 58.dp)
                .testTag(TestTags.row(extra.name.lowercase()))
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(extra.icon, Tones.Ink, size = 26.dp)
            Column {
                Text(name, style = Type.Strong, color = Tones.Ink)
                Text(stringResource(extra.what), style = Type.Help, color = Tones.Quiet)
            }
        }
        Box(
            Modifier
                .size(48.dp)
                .testTag(TestTags.option(extra.name.lowercase(), 0))
                .toggleable(pinned, role = Role.Checkbox) { onPin() }
                .semantics { contentDescription = pin },
            contentAlignment = Alignment.Center,
        ) {
            Glyph(Glyphs.PIN, if (pinned) Tones.Mark else Tones.Faint, size = 22.dp, stroke = 1.9f, fill = Glyphs.PIN_HEAD.takeIf { pinned })
        }
    }
}

private val Extra.icon: String
    get() = when (this) {
        Extra.LENS -> Glyphs.GOOGLE_LENS
    }

private val Extra.what: Int
    get() = when (this) {
        Extra.LENS -> R.string.google_lens_help
    }
