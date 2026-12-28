package be.elbejjati.camera.diagnostic.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import be.elbejjati.camera.diagnostic.R

/**
 * Gris neutre, comme la carte grise des photographes : l'écran n'éclaire pas la pièce pendant les mesures, et la seule
 * couleur est celle des réponses. Bleu, ambre et brique se distinguent aussi par leur clarté.
 */
object Tones {
    val Ground = Color(0xFF2A2A2A)
    val Panel = Color(0xFF363636)
    val Line = Color(0xFF434343)
    val Outline = Color(0xFF8A8A8A)
    val Pending = Color(0xFF5A5A5A)
    val Ink = Color(0xFFF4F4F4)
    val Body = Color(0xFFD6D6D6)
    val Quiet = Color(0xFFBDBDBD)
    val OnInk = Color(0xFF1E1E1E)

    val Open = Color(0xFF8CCBF2)
    val OnOpen = Color(0xFF12324A)
    val Partial = Color(0xFFE0A23C)
    val OnPartial = Color(0xFF3D2600)
    val Closed = Color(0xFF7A3428)
    val OnClosed = Color(0xFFFFD9CF)
    val ClosedText = Color(0xFFF0A08E)
}

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Barlow, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val DiagnosticType = Typography(
    headlineMedium = style(30, 35, FontWeight.SemiBold),
    titleLarge = style(19, 26, FontWeight.SemiBold),
    titleMedium = style(17, 24, FontWeight.SemiBold),
    bodyLarge = style(16, 23),
    bodyMedium = style(14, 20),
    labelLarge = style(18, 24, FontWeight.SemiBold),
)

private val DiagnosticColors = darkColorScheme(
    primary = Tones.Ink,
    onPrimary = Tones.OnInk,
    background = Tones.Ground,
    onBackground = Tones.Ink,
    surface = Tones.Ground,
    onSurface = Tones.Ink,
    onSurfaceVariant = Tones.Quiet,
    outline = Tones.Outline,
)

@Composable
fun DiagnosticTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DiagnosticColors, typography = DiagnosticType, content = content)
}
