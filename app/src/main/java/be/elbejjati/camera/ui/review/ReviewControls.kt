package be.elbejjati.camera.ui.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.data.CacheRollStore
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.PhotoFacts
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.Making
import be.elbejjati.camera.ui.Review
import be.elbejjati.camera.ui.ReviewHandler
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.controls.BarCell
import be.elbejjati.camera.ui.controls.Cell
import be.elbejjati.camera.ui.controls.Dial
import be.elbejjati.camera.ui.controls.DialTitle
import be.elbejjati.camera.ui.controls.EmptyRuler
import be.elbejjati.camera.ui.controls.Glide
import be.elbejjati.camera.ui.controls.RulerCanvas
import be.elbejjati.camera.ui.controls.RulerDraw
import be.elbejjati.camera.ui.controls.Section
import be.elbejjati.camera.ui.controls.Stop
import be.elbejjati.camera.ui.decimalText
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.say
import be.elbejjati.camera.ui.shutterText
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Le bandeau du haut dit comment la photo a été prise. */
@Composable
fun ReviewStrip(review: Review, lay: Lay, modifier: Modifier = Modifier) {
    val facts = facts(review.facts)
    val images = review.facts.images.takeIf { review.loaded && it > 1 }?.let { pluralStringResource(R.plurals.images, it, it) }
    val said = (facts + listOfNotNull(images)).joinToString(", ")
    val whole = modifier.fillMaxSize().clearAndSetSemantics { contentDescription = said }
    if (lay.upright) {
        Row(whole.padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) { facts.forEach { Fact(it) } }
            images?.let { Fact(it) }
        }
    } else {
        Column(whole.padding(vertical = 16.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (images != null) {
                    Glyph(Glyphs.FRAMES, Tones.Body, size = 17.dp, stroke = 2f)
                    Fact(review.facts.images.toString())
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // Le bandeau est étroit : chaque valeur se coupe entre le nombre et son unité.
                facts.reversed().forEach { Fact(it.replace(' ', '\n')) }
            }
        }
    }
}

@Composable
private fun facts(facts: PhotoFacts): List<String> = listOfNotNull(
    facts.focal?.let { stringResource(R.string.focal_value, it) },
    facts.aperture?.let { stringResource(R.string.aperture_value, decimalText(it)) },
    facts.exposureNs?.let { shutterText(it) },
    facts.iso?.let { stringResource(R.string.iso_value, it) },
)

@Composable
private fun Fact(text: String) = Text(text, style = Type.Strip, color = Tones.Body, textAlign = TextAlign.Center)

/**
 * La réglette d'une photo : son rendu, ou l'assemblage tant qu'elle se fait.
 *
 * @param making les photos de la file.
 */
@Composable
fun ReviewRuler(review: Review, making: List<Making>, lay: Lay, actions: ReviewHandler, modifier: Modifier = Modifier) {
    val recipe = review.recipe
    when {
        review.uri == null -> MergeRuler(making.firstOrNull { it.id == review.making }, lay, modifier)
        recipe != null -> Dial(sections(recipe, actions), lay, remember { Glide() }, modifier)
        review.loaded -> Settled(lay, modifier)
        else -> EmptyRuler(modifier)
    }
}

@Composable
private fun sections(recipe: Recipe, actions: ReviewHandler) = listOf(
    Section(stringResource(R.string.hdr), HdrLevel.entries.map { Stop(stringResource(it.label), stringResource(it.say), it == recipe.hdr) { actions.hdr(it) } }),
    Section(stringResource(R.string.rendering), Rendering.entries.map { Stop(stringResource(it.label), stringResource(it.say), it == recipe.rendering) { actions.rendering(it) } }),
)

/** L'app n'a plus les images d'origine : elle le dit, à la place des crans. */
@Composable
private fun Settled(lay: Lay, modifier: Modifier) {
    Box(modifier.background(Tones.Recess).testTag(TestTags.DIAL).padding(horizontal = if (lay.upright) 20.dp else 8.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.look_settled, CacheRollStore.MOST), style = Type.Help, color = Tones.Body, textAlign = if (lay.upright) TextAlign.Start else TextAlign.Center)
    }
}

/** Une graduation par image : le repère avance avec l'assemblage. */
@Composable
private fun MergeRuler(making: Making?, lay: Lay, modifier: Modifier) {
    val images = making?.images ?: 0
    val merged = making?.merged ?: 0
    val title = if (images > 0) pluralStringResource(R.plurals.merging, images, images) else stringResource(R.string.processing)
    val span = lay.length.value - 2 * MARKS_EDGE
    val step = if (images > 1) span / (images - 1) else 0f
    fun at(image: Int) = MARKS_EDGE + (image - 1).coerceAtLeast(0) * step
    val here by animateFloatAsState(at(merged), label = "assemblage")
    Box(
        modifier.background(Tones.Recess).testTag(TestTags.MERGING).clearAndSetSemantics {
            contentDescription = title
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        if (images > 0) RulerCanvas(lay, Modifier.fillMaxSize()) {
            for (image in 1..images) {
                val done = image <= merged
                tick(at(image), color = if (done) Tones.Ink else Tones.Tick)
                label(image.toString(), at(image), RulerDraw.NUMBERS, if (done) Type.NumberStrong else Type.Number, if (done) Tones.Ink else Tones.Faint)
            }
            trail(at(1), here)
            needle(here)
        }
        DialTitle(title, if (lay.upright) TITLE_AT else lay.length.value - TITLE_AT, lay)
    }
}

/** Ce qu'on peut faire de la photo. Tant qu'elle n'est pas dans la galerie, il n'y a rien à partager ni à effacer. */
@Composable
fun ReviewBar(review: Review, lay: Lay, actions: ReviewHandler, modifier: Modifier = Modifier) {
    val saved = review.uri != null
    val before = review.shows == Review.Shows.BEFORE
    val cells = listOf(
        cell(TestTags.BEFORE, R.string.before, R.string.say_before, Glyphs.BEFORE, Glyphs.BEFORE_HALF, enabled = review.before != null, usual = !before) to { actions.before(!before) },
        cell(TestTags.SHARE, R.string.share, R.string.share, Glyphs.SHARE, enabled = saved) to actions::share,
        cell(TestTags.DELETE, R.string.delete, R.string.delete, Glyphs.DELETE, enabled = saved) to actions::delete,
        cell(TestTags.GALLERY_APP, R.string.gallery_app, R.string.say_gallery_app, Glyphs.GALLERY, enabled = saved) to actions::gallery,
    )
    Box(modifier) {
        val length = lay.length / cells.size
        cells.forEachIndexed { index, (cell, act) ->
            BarCell(cell, open = false, lay, lay.place(length * index, 0.dp, length, lay.depth), Modifier.clickable(enabled = cell.enabled, role = Role.Button) { act() })
        }
    }
}

@Composable
private fun cell(tag: String, value: Int, says: Int, icon: String, fill: String? = null, enabled: Boolean = true, usual: Boolean = true) =
    Cell(tag, stringResource(says), stringResource(value), icon, usual, fill, enabled)

private const val MARKS_EDGE = 36f
private const val TITLE_AT = 20f
