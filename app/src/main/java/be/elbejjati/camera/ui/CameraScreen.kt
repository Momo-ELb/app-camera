package be.elbejjati.camera.ui

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Area
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.model.ScreenPlan
import be.elbejjati.camera.model.SensorView
import be.elbejjati.camera.model.ZoomScale
import be.elbejjati.camera.ui.controls.BarActions
import be.elbejjati.camera.ui.controls.BurstRuler
import be.elbejjati.camera.ui.controls.ControlBar
import be.elbejjati.camera.ui.controls.EmptyRuler
import be.elbejjati.camera.ui.controls.Glide
import be.elbejjati.camera.ui.controls.LensPill
import be.elbejjati.camera.ui.controls.ModesRow
import be.elbejjati.camera.ui.controls.PILL_LENGTH
import be.elbejjati.camera.ui.controls.ShutterActions
import be.elbejjati.camera.ui.controls.ShutterRow
import be.elbejjati.camera.ui.controls.SideActions
import be.elbejjati.camera.ui.controls.ZoomRuler
import be.elbejjati.camera.ui.review.ReviewBar
import be.elbejjati.camera.ui.review.ReviewPane
import be.elbejjati.camera.ui.review.ReviewRuler
import be.elbejjati.camera.ui.review.ReviewStrip
import be.elbejjati.camera.ui.sheets.MoreList
import be.elbejjati.camera.ui.sheets.SearchBar
import be.elbejjati.camera.ui.sheets.SettingsList
import be.elbejjati.camera.ui.sheets.SlidingSheet
import be.elbejjati.camera.ui.sheets.Tips
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.viewfinder.NoteCard
import be.elbejjati.camera.ui.viewfinder.SelfieGlow
import be.elbejjati.camera.ui.viewfinder.Viewfinder

/** L'écran unique. En haut on lit, en bas on touche, et chaque chose garde sa place dans tous les réglages. */
@Composable
fun CameraScreen(model: CameraViewModel, state: ScreenState) {
    val rotation = windowRotation()
    BoxWithConstraints(Modifier.fillMaxSize().background(Tones.Ground).windowInsetsPadding(WindowInsets.displayCutout)) {
        val hand = state.settings.hand
        val plan = remember(maxWidth, maxHeight, hand) { ScreenPlan.of(maxWidth.value, maxHeight.value, hand) }
        // Sur l'écran de prise de vue, la place est comptée : le texte grandit un peu, les réglages et les aides jusqu'au bout.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_TEXT))) {
            Controls(model, state, plan, rotation)
        }
        SelfieGlow(state.light, plan.viewfinder.shrunk(), Modifier.fillMaxSize())
        Sheets(model, state, plan)
        if (state.stage == Stage.TIPS) Tips(plan, hand, model::tipsRead)
    }
}

@Composable
private fun Controls(model: CameraViewModel, state: ScreenState, plan: ScreenPlan, rotation: Int) {
    val hand = state.settings.hand
    val mirrored = plan.portrait && hand == Hand.LEFT
    // Pendant une rafale, les réglages ne répondent plus : ils s'effacent.
    val calm by animateFloatAsState(if (state.burst != null) RESTING else 1f, label = "réglages")
    val review = state.review
    val strip = Lay.of(plan.strip, plan.portrait, hand)
    if (review == null) StripRow(state, strip, Modifier.area(plan.strip)) else ReviewStrip(review, strip, Modifier.area(plan.strip))
    // Sous une photo, l'image de la caméra n'est plus là pour TalkBack non plus.
    Viewfinder(state, rotation, model, Modifier.area(plan.viewfinder).then(if (review == null) Modifier else Modifier.clearAndSetSemantics {}))
    ReviewPane(state, model, Modifier.area(plan.viewfinder))
    val glide = remember { Glide() }
    Ruler(model, state, plan, mirrored, glide)
    val bar = Lay.of(plan.bar, plan.portrait, hand)
    if (review == null) {
        ControlBar(state, bar, glide, remember(model) { ModelBar(model) }, Modifier.area(plan.bar).graphicsLayer { alpha = calm })
    } else {
        ReviewBar(review, bar, model.review, Modifier.area(plan.bar))
    }
    ShutterRow(
        state, Lay.of(plan.shutter, plan.portrait, hand), mirrored, remember(model) { ModelShutter(model) }, remember(model) { ModelSides(model) },
        Modifier.area(plan.shutter),
    )
    ModesRow(
        state.settings.pinned, Lay.of(plan.modes, plan.portrait, hand), onPhoto = model::toViewfinder,
        onExtra = { model.open(it) }, onMore = { if (!state.busy) model.open(Sheet.MORE) }, Modifier.area(plan.modes).graphicsLayer { alpha = calm },
    )
    BackHandler(enabled = review != null, onBack = model::toViewfinder)
}

/** La réglette sert à tout : au zoom d'habitude, à un réglage quand il est ouvert, à la vitesse pendant une rafale, au rendu devant une photo. */
@Composable
private fun Ruler(model: CameraViewModel, state: ScreenState, plan: ScreenPlan, mirrored: Boolean, glide: Glide) {
    val camera = state.camera
    val lay = Lay.of(plan.scale, plan.portrait, state.settings.hand)
    val burst = state.burst
    val panel = state.panel
    val review = state.review
    // Couchés, les mots ont besoin de largeur : la réglette déborde un peu sur l'image, le temps du réglage.
    val wide = if (plan.portrait) plan.scale else plan.scale.widened(DIAL_EXTRA, state.settings.hand)
    val wideLay = Lay.of(wide, plan.portrait, state.settings.hand)
    when {
        review != null -> ReviewRuler(review, state.making, wideLay, model.review, Modifier.area(wide))
        camera == null -> EmptyRuler(Modifier.area(plan.scale))
        burst != null -> BurstRuler(burst, lay, mirrored, Modifier.area(plan.scale))
        panel != null -> PanelDial(panel, state, model, glide, wideLay, Modifier.area(wide))
        else -> {
            ZoomRuler(camera, state.zoom, lay, model.zoom, Modifier.area(plan.scale))
            Pill(model, state, plan, lay)
        }
    }
}

@Composable
private fun Pill(model: CameraViewModel, state: ScreenState, plan: ScreenPlan, lay: Lay) {
    val lens = state.zoom.lens ?: return
    val camera = state.camera ?: return
    // Du côté où le repère n'est pas : les deux textes ne se touchent jamais.
    val low = remember(camera) { ZoomScale(camera.focals, camera.lenses) }.position(state.zoom.mm) < 0.5f
    val length = lay.length.value
    val area = if (plan.portrait) {
        Area(if (low) plan.scale.left + length - PILL_LENGTH else plan.scale.left, plan.scale.top - PILL_RISE, PILL_LENGTH.toFloat(), PILL_TALL)
    } else {
        val left = if (lay.side == Side.RIGHT) plan.scale.left - PILL_RISE else plan.scale.right - PILL_TALL + PILL_RISE
        Area(left, if (low) plan.scale.top else plan.scale.bottom - PILL_LENGTH, PILL_TALL, PILL_LENGTH.toFloat())
    }
    LensPill(lens, state.zoom.single != null, model.zoom.canForce, plan.portrait, model.zoom::toggleLens, Modifier.area(area))
}

@Composable
private fun BoxScope.Sheets(model: CameraViewModel, state: ScreenState, plan: ScreenPlan) {
    var query by rememberSaveable { mutableStateOf("") }
    val hand = state.settings.hand
    val close = {
        query = ""
        model.closeSheet()
    }
    SlidingSheet(
        state.sheet == Sheet.SETTINGS, stringResource(R.string.settings), plan.portrait, hand, close,
        footer = { SearchBar(query) { query = it } },
        note = { NoteCard(state.note?.takeIf { it.kind.answers }, model::answer, model.notes::expire, it, ground = Tones.Raised) },
    ) { SettingsList(state, model, query) }
    SlidingSheet(state.sheet == Sheet.MORE, stringResource(R.string.more), plan.portrait, hand, close) {
        MoreList(state.settings.pinned, onOpen = { model.open(it) }, onPin = model::pin)
    }
}

/** Les gestes du déclencheur, et la courte rafale de ceux qui ne peuvent pas glisser. Devant une photo, il ramène d'abord au viseur. */
private class ModelShutter(private val model: CameraViewModel) : ShutterActions {
    override fun touch(down: Boolean) = model.shutter.arm(down)

    override fun press() {
        model.toViewfinder()
        model.shutter.press()
    }

    override fun slide(speed: BurstSpeed) {
        model.toViewfinder()
        model.shutter.slide(speed)
    }

    override fun release() = model.shutter.release()

    override fun shortBurst() {
        model.toViewfinder()
        model.shutter.shortBurst()
    }
}

private class ModelSides(private val model: CameraViewModel) : SideActions {
    override fun open() = model.review.open()
    override fun flip() = model.flip()
    override fun back() = model.toViewfinder()
    override fun previous() = model.review.turn(older = true)
}

/** La barre ne répond pas pendant une rafale ou un compte à rebours. */
private class ModelBar(private val model: CameraViewModel) : BarActions {
    private val free: Boolean get() = !model.state.value.busy

    override fun tap(panel: Panel) {
        if (free) model.toggle(panel)
    }

    override fun glide(panel: Panel): Boolean = free.also { if (it) model.open(panel) }

    override fun reset(panel: Panel) {
        if (free) model.reset(panel)
    }

    override fun settings() {
        if (free) model.open(Sheet.SETTINGS)
    }
}

private fun CameraViewModel.open(extra: Extra) {
    closeSheet()
    when (extra) {
        Extra.LENS -> lens.open()
    }
}

fun Modifier.area(area: Area): Modifier = absoluteOffset(area.left.dp, area.top.dp).size(area.width.dp, area.height.dp)

/** La fenêtre laissée au milieu de l'image pendant que l'écran éclaire le visage. */
private fun Area.shrunk() = Area(left + width * GLOW_EDGE, top + height * GLOW_EDGE, width * (1 - 2 * GLOW_EDGE), height * (1 - 2 * GLOW_EDGE))

private fun Area.widened(extra: Float, hand: Hand) = copy(left = if (hand == Hand.RIGHT) left - extra else left, width = width + extra)

/** Rotation de la fenêtre, en degrés. Un demi-tour ne change pas la configuration d'Android : il faut écouter l'écran lui-même. */
@Composable
private fun windowRotation(): Int {
    val view = LocalView.current
    LocalConfiguration.current
    var round by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        val displays = view.context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                round++
            }
        }
        displays.registerDisplayListener(listener, null)
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    return remember(round, LocalConfiguration.current) {
        when (view.display?.rotation) {
            Surface.ROTATION_90 -> SensorView.QUARTER_TURN
            Surface.ROTATION_180 -> SensorView.HALF_TURN
            Surface.ROTATION_270 -> SensorView.THREE_QUARTERS
            else -> 0
        }
    }
}

private const val LARGEST_TEXT = 1.15f
private const val RESTING = 0.3f
private const val DIAL_EXTRA = 48f
private const val PILL_RISE = 14f
private const val PILL_TALL = 44f
private const val GLOW_EDGE = 0.16f
