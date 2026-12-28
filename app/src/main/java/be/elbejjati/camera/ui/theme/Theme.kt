package be.elbejjati.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import be.elbejjati.camera.R

/**
 * Gris neutre, comme la carte grise des photographes : l'écran ne colore pas ce qu'on juge à l'œil. Le bleu ne sert qu'à
 * montrer ce qui est réglé ou actif, toujours avec une forme ou un mot en plus.
 */
object Tones {
    val Ground = Color(0xFF2A2A2A)
    val Recess = Color(0xFF1E1E1E)
    val Raised = Color(0xFF3A3A3A)
    val Line = Color(0xFF434343)
    val Ink = Color(0xFFF4F4F4)
    val Body = Color(0xFFD6D6D6)
    val Quiet = Color(0xFFBDBDBD)
    val Faint = Color(0xFFABABAB)
    val Edge = Color(0xFF9A9A9A)
    val Tick = Color(0xFF7C7C7C)
    val Span = Color(0xFF6A6A6A)
    val Mark = Color(0xFF8CCBF2)
    val OnMark = Color(0xFF12324A)

    /** Fond des textes posés sur l'image. */
    val Veil = Color(0xE61E1E1E)
}

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

/** Plus étroite, pour les nombres de la réglette et les choix côte à côte. */
private val Narrow = FontFamily(
    Font(R.font.barlow_semi_medium, FontWeight.Medium),
    Font(R.font.barlow_semi_semibold, FontWeight.SemiBold),
)

private fun style(size: Float, line: Float, weight: FontWeight = FontWeight.Normal, family: FontFamily = Barlow) = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    // Chiffres de même largeur : un nombre qui défile ne fait pas trembler ses voisins.
    fontFeatureSettings = "tnum",
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

object Type {
    val Title = style(30f, 35f, FontWeight.SemiBold)
    val Sheet = style(26f, 32f, FontWeight.SemiBold)
    val Group = style(20f, 26f, FontWeight.SemiBold)
    val Lead = style(17f, 23f)
    val LeadStrong = style(17f, 23f, FontWeight.SemiBold)
    val Body = style(16f, 21f, FontWeight.Medium)
    val Strong = style(16f, 21f, FontWeight.SemiBold)
    val Help = style(14f, 19f)
    val Strip = style(14f, 18f, FontWeight.Medium)
    val Cell = style(14f, 17f, FontWeight.SemiBold)
    val Pill = style(15f, 19f, FontWeight.SemiBold)
    val Button = style(18f, 24f, FontWeight.SemiBold)
    val Mode = style(16f, 21f, FontWeight.Medium)
    val Value = style(17f, 20f, FontWeight.SemiBold)
    val Number = style(15f, 18f, FontWeight.Medium, Narrow)
    val NumberStrong = style(15f, 18f, FontWeight.SemiBold, Narrow)
    val Choice = style(16f, 20f, FontWeight.Medium, Narrow)
    val ChoiceStrong = style(16f, 20f, FontWeight.SemiBold, Narrow)
    val Counter = style(48f, 56f, FontWeight.SemiBold, Narrow)
    val Countdown = style(190f, 200f, FontWeight.SemiBold, Narrow)
}

private val Colors = darkColorScheme(
    primary = Tones.Mark,
    onPrimary = Tones.OnMark,
    background = Tones.Ground,
    onBackground = Tones.Ink,
    surface = Tones.Ground,
    onSurface = Tones.Ink,
    onSurfaceVariant = Tones.Quiet,
    outline = Tones.Edge,
)

@Composable
fun CameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Typography(bodyLarge = Type.Body, bodyMedium = Type.Help, labelLarge = Type.Strong), content = content)
}
