package be.elbejjati.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.Storage
import be.elbejjati.camera.model.StripItem
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Le bandeau du haut : ce que l'utilisateur a choisi d'y voir. On y lit, on n'y touche pas. */
@Composable
fun StripRow(state: ScreenState, lay: Lay, modifier: Modifier = Modifier) {
    val shown = StripItem.entries.filter { it in state.settings.strip }
    if (lay.upright) {
        Row(modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                shown.filter { it != StripItem.BATTERY }.forEach { Item(it, state, upright = true) }
            }
            if (StripItem.BATTERY in shown) Item(StripItem.BATTERY, state, upright = true)
        }
    } else {
        Column(modifier.fillMaxSize().padding(vertical = 16.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (StripItem.BATTERY in shown) Item(StripItem.BATTERY, state, upright = false)
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                shown.filter { it != StripItem.BATTERY }.reversed().forEach { Item(it, state, upright = false) }
            }
        }
    }
}

@Composable
private fun Item(item: StripItem, state: ScreenState, upright: Boolean) = when (item) {
    StripItem.PHOTOS -> {
        val onCard = state.settings.storage == Storage.CARD && state.phone.hasCard
        val count = NumberFormat.getIntegerInstance(locale()).format(state.photosLeft)
        Info(
            says = pluralStringResource(if (onCard) R.plurals.photos_left_card else R.plurals.photos_left_phone, state.photosLeft, state.photosLeft),
            text = if (upright) pluralStringResource(R.plurals.photos, state.photosLeft, count) else count,
            upright = upright,
        ) { Glyph(if (onCard) Glyphs.CARD else Glyphs.PHONE, Tones.Body, size = 17.dp, stroke = 2f) }
    }
    StripItem.BATTERY -> {
        val percent = stringResource(R.string.percent, state.phone.battery)
        val says = stringResource(if (state.phone.charging) R.string.battery_charging else R.string.battery_level, state.phone.battery)
        Info(says, percent, upright, iconLast = upright) { Battery(state.phone) }
    }
    StripItem.POSITION -> if (state.settings.position) {
        Info(stringResource(R.string.position_on), if (upright) stringResource(R.string.strip_position) else "", upright) {
            Glyph(Glyphs.PLACE, Tones.Body, size = 17.dp, stroke = 2f)
        }
    } else Unit
    StripItem.FORMAT -> {
        val pixels = state.aimed?.photos?.get(state.format)?.area ?: 0
        val text = stringResource(R.string.megapixels, (pixels / MEGA).roundToInt())
        Info(stringResource(R.string.photo_size, text), text, upright) {}
    }
}

@Composable
private fun Info(says: String, text: String, upright: Boolean, iconLast: Boolean = false, icon: @Composable () -> Unit) {
    val words = @Composable { if (text.isNotEmpty()) Text(text, style = Type.Strip, color = Tones.Body, maxLines = 1, softWrap = false) }
    val whole = Modifier.clearAndSetSemantics { contentDescription = says }
    if (upright) {
        Row(whole, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            if (iconLast) words() else icon()
            if (iconLast) icon() else words()
        }
    } else {
        Column(whole, Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
            icon()
            words()
        }
    }
}

@Composable
private fun Battery(phone: PhoneState) = Canvas(Modifier.size(21.dp, 12.dp)) {
    val line = 1.6f * density
    val body = Size(size.width - 4 * density, size.height - line)
    drawRoundRect(Tones.Body, Offset(line / 2, line / 2), body, CornerRadius(3 * density), Stroke(line))
    drawLine(Tones.Body, Offset(size.width - line, size.height * 0.36f), Offset(size.width - line, size.height * 0.64f), line, StrokeCap.Round)
    val inset = 2.4f * density
    val full = body.width - 2 * inset + line
    drawRoundRect(
        Tones.Body, Offset(inset, inset), Size(full * phone.battery / PERCENT, size.height - 2 * inset), CornerRadius(density),
    )
}

private const val PERCENT = 100f
private const val MEGA = 1_000_000.0
