package be.elbejjati.camera.diagnostic.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.ui.theme.Tones

private const val COLUMNS = 8

/** La grille : une case par question. Elle se remplit pendant le test et résume le résultat à la fin. */
@Composable
fun AnswerGrid(findings: List<Finding>, running: Set<Question>, modifier: Modifier = Modifier) {
    val answered = findings.count { it.status != Status.UNKNOWN }
    val description = stringResource(R.string.grid_progress, answered, findings.size)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(TestTags.GRID)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        findings.chunked(COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { Cell(it, it.question in running, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cell(finding: Finding, running: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(6.dp)
    val answered = finding.status != Status.UNKNOWN
    val outline = when {
        answered -> modifier.background(finding.status.fill, shape)
        running -> modifier.alpha(pulse()).border(3.dp, Tones.Ink, shape)
        else -> modifier.border(1.5.dp, Tones.Pending, shape)
    }
    Box(outline.aspectRatio(1f), contentAlignment = Alignment.Center) {
        if (answered) StatusMark(finding.status, finding.status.onFill, 18.dp)
    }
}

/** Battement lent de la case en cours. Il s'arrête de lui-même si les animations sont coupées dans le téléphone. */
@Composable
private fun pulse(): Float {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Reverse),
        label = "alpha",
    )
    return alpha
}

private val Status.fill: Color
    get() = when (this) {
        Status.OPEN -> Tones.Open
        Status.PARTIAL -> Tones.Partial
        Status.CLOSED -> Tones.Closed
        Status.UNKNOWN -> Color.Transparent
    }

private val Status.onFill: Color
    get() = when (this) {
        Status.OPEN -> Tones.OnOpen
        Status.PARTIAL -> Tones.OnPartial
        Status.CLOSED -> Tones.OnClosed
        Status.UNKNOWN -> Tones.Outline
    }

/** Couleur du symbole posé directement sur le fond gris. */
val Status.onGround: Color
    get() = when (this) {
        Status.OPEN -> Tones.Open
        Status.PARTIAL -> Tones.Partial
        Status.CLOSED -> Tones.ClosedText
        Status.UNKNOWN -> Tones.Outline
    }

/** Coche, vague, croix ou trait : la réponse se lit aussi sans les couleurs. */
@Composable
fun StatusMark(status: Status, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        when (status) {
            Status.OPEN -> trace(color) {
                moveTo(5f, 12.5f)
                lineTo(9.5f, 17f)
                lineTo(19f, 7.5f)
            }
            Status.PARTIAL -> trace(color) {
                moveTo(4.5f, 13.5f)
                cubicTo(7f, 9f, 9.5f, 9f, 12f, 12f)
                cubicTo(14.5f, 15f, 17f, 15f, 19.5f, 10.5f)
            }
            Status.CLOSED -> trace(color) {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(6.5f, 17.5f)
            }
            Status.UNKNOWN -> trace(color) {
                moveTo(7f, 12f)
                lineTo(17f, 12f)
            }
        }
    }
}

private const val MARK_GRID = 24f

/** Dessine un tracé pensé sur une grille de 24 points. */
private fun DrawScope.trace(color: Color, draw: Path.() -> Unit) {
    val unit = size.width / MARK_GRID
    val path = Path().apply(draw)
    path.transform(androidx.compose.ui.graphics.Matrix().apply { scale(unit, unit) })
    drawPath(path, color, style = Stroke(width = 2.6f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
