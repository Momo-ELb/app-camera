package be.elbejjati.camera.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.SearchIndex
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** La liste des réglages. La recherche la réduit à ce qu'on cherche, et on le change sur place. */
@Composable
fun ColumnScope.SettingsList(state: ScreenState, model: CameraViewModel, query: String) {
    val groups = settingsList(state, model)
    if (query.isBlank()) AllSettings(groups) else FoundSettings(groups, query)
}

@Composable
private fun ColumnScope.AllSettings(groups: List<SettingGroup>) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), rememberLazyListState(), PaddingValues(horizontal = 20.dp)) {
        groups.forEachIndexed { index, group ->
            item(group.name) {
                Text(group.name, Modifier.padding(top = if (index == 0) 4.dp else 26.dp, bottom = 4.dp).semantics { heading() }, style = Type.Group, color = Tones.Ink)
            }
            items(group.rows, key = { it.id }) { SettingRowView(it) }
        }
        item("fin") { Box(Modifier.size(24.dp)) }
    }
}

@Composable
private fun ColumnScope.FoundSettings(groups: List<SettingGroup>, query: String) {
    val rows = groups.flatMap { it.rows }
    val found = SearchIndex.find(query, rows.associateWith { it.texts })
    val count = if (found.isEmpty()) stringResource(R.string.search_nothing, query) else pluralStringResource(R.plurals.search_found, found.size, found.size, query)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp)) {
        items(found, key = { it.id }) { SettingRowView(it) }
        item("bilan") {
            Text(count, Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Type.Help, color = Tones.Quiet)
        }
    }
}

/** Le champ de recherche, en bas : sous le pouce. */
@Composable
fun SearchBar(query: String, onQuery: (String) -> Unit) {
    var focused by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val name = stringResource(R.string.search)
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.background(Tones.Ground)) {
        HorizontalDivider(color = Tones.Line)
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 12.dp)
                .testTag(TestTags.SEARCH)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = name },
            textStyle = Type.Lead.copy(color = Tones.Ink),
            singleLine = true,
            cursorBrush = SolidColor(Tones.Mark),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { field ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 53.dp)
                        .background(Tones.Recess, shape)
                        .border(2.dp, if (focused) Tones.Mark else Tones.Recess, shape)
                        .padding(start = 16.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(Glyphs.LOOK, if (focused) Tones.Ink else Tones.Quiet, size = 20.dp, stroke = 2.2f)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(name, style = Type.Lead, color = Tones.Quiet)
                        field()
                    }
                    if (focused || query.isNotEmpty()) {
                        ClearSearch {
                            onQuery("")
                            focus.clearFocus()
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ClearSearch(onClear: () -> Unit) {
    val name = stringResource(R.string.search_leave)
    Box(
        Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClear).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { Glyph(Glyphs.CLOSE, Tones.Ink, size = 18.dp, stroke = 2.3f) }
}
