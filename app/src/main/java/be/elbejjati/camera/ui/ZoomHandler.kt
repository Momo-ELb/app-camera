package be.elbejjati.camera.ui

import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Sharpness
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Journal
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.MacroWatch
import be.elbejjati.camera.model.Patience
import be.elbejjati.camera.model.ZoomScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Le zoom, l'objectif actif et la macro. */
class ZoomHandler(
    private val screen: ScreenStore,
    private val engine: CameraEngine,
    private val notes: Notes,
    private val clock: Clock,
    private val journal: Journal,
    private val scope: CoroutineScope,
) {
    private var scale: ZoomScale? = null
    private var macro: MacroWatch? = null

    /** Focale sous le doigt, avant l'arrêt sur une focale gravée. */
    private var raw = 0f
    private var glide: Job? = null
    private var settling: Job? = null

    /** La macro a été coupée à la main : elle ne revient pas tant que le même sujet est là. */
    private var macroCut = false
    private val replaced = Patience(REPLACED_MS)
    private val blurred = Patience(BLURRED_MS)

    /** Dernière focale de chaque caméra : revenir du selfie retrouve son cadrage. */
    private val remembered = HashMap<String, Float>()

    val macroFocal: Float get() = macro?.focal ?: 0f

    /** @param kept focale à garder, ou null pour retrouver la dernière de cette caméra. */
    fun use(camera: CameraInfo, kept: Float? = null) {
        glide?.cancel()
        settling?.cancel()
        screen.now.camera?.takeIf { it.id != camera.id }?.let { remembered[it.id] = screen.now.zoom.mm }
        scale = ZoomScale(camera.focals, camera.lenses)
        macro = MacroWatch(camera)
        macroCut = false
        val mm = (kept ?: remembered[camera.id] ?: camera.focal.toFloat()).coerceIn(camera.focals)
        screen.edit { copy(camera = camera, zoom = ZoomState(mm = mm, part = camera.part(mm))) }
    }

    fun restart() {
        remembered.clear()
        screen.now.camera?.let(::use)
    }

    fun dragStart() {
        glide?.cancel()
        raw = screen.now.zoom.mm
        settleLater()
    }

    /** @param distance glissement, en part de la longueur de la réglette. */
    fun drag(distance: Float) {
        val scale = scale ?: return
        raw = scale.drag(raw, distance * screen.now.settings.zoomSpeed.factor)
        settle(scale.snap(raw, DETENT))
    }

    /** Écarter ou rapprocher deux doigts sur l'image. */
    fun pinch(factor: Float) {
        val scale = scale ?: return
        raw = (raw * factor).coerceIn(scale.range)
        settle(scale.snap(raw, DETENT))
    }

    private fun settle(mm: Float) {
        val before = screen.now.zoom.mm
        if (mm == before) return
        change(mm)
        // Une petite secousse à chaque focale gravée, comme le cran d'une bague.
        if (mm != raw && scale?.marks?.any { it.focal == mm } == true) screen.cue(Cue.NOTCH)
    }

    /** Un doigt posé sur la réglette va à la focale gravée la plus proche. */
    fun touch(position: Float) = scale?.let { glideTo(it.nearest(position).focal) }

    /** Focale gravée suivante, pour les touches de volume et TalkBack. */
    fun step(up: Boolean) = scale?.let { glideTo(it.next(screen.now.zoom.mm, up)) }

    private fun glideTo(target: Float) {
        val scale = scale ?: return
        glide?.cancel()
        settling?.cancel()
        // Vers un autre objectif, le mouvement dure le temps qu'il s'ouvre : l'image ne paraît pas s'arrêter.
        val steps = if (screen.now.run { at(target).aimed?.id == aimed?.id }) GLIDE_STEPS else LENS_STEPS
        glide = scope.launch {
            val start = scale.position(screen.now.zoom.mm)
            val end = scale.position(target)
            for (step in 1 until steps) {
                val part = step / steps.toFloat()
                change(scale.focalAt(start + (end - start) * part * (2 - part)), target)
                delay(GLIDE_STEP_MS)
            }
            change(target, target)
            screen.cue(Cue.NOTCH)
        }
    }

    /** @param goal focale où va le zoom, ou null quand il suit un doigt. */
    private fun change(mm: Float, goal: Float? = null) {
        screen.edit { at(mm, goal).copy(panel = null) }
        if (goal == null) settleLater()
    }

    private fun ScreenState.at(mm: Float, goal: Float? = mm): ScreenState {
        val close = zoom.macro && macro?.covers(goal ?: mm) == true
        return zoomed(zoom.copy(mm = mm, single = zoom.single?.takeIf { it.shows(mm) }, macro = close), goal ?: mm, moving = goal == null)
    }

    /** Le doigt s'arrête : l'objectif qui convient le mieux prend la place. */
    private fun settleLater() {
        settling?.cancel()
        settling = scope.launch {
            delay(SETTLED_MS)
            // Une rafale garde son objectif jusqu'au bout.
            screen.state.first { it.burst == null }
            screen.edit { zoomed(zoom) }
        }
    }

    /** Impose l'objectif actif, ou rend le choix à l'app. */
    fun toggleLens() {
        val zoom = screen.now.zoom
        if (zoom.single != null) screen.edit { zoomed(this.zoom.copy(single = null)) } else zoom.lens?.let(::force)
    }

    fun force(lens: Lens) {
        val single = engine.alone(lens) ?: return
        screen.edit { zoomed(zoom.copy(single = single, macro = false, mm = zoom.mm.coerceIn(single.focals))).run { copy(zoom = zoom.copy(lens = lens), note = null) } }
        screen.cue(Cue.HOLD)
    }

    val canForce: Boolean get() = screen.now.zoom.let { it.single != null || it.lens?.let(engine::alone) != null }

    fun macroOff() {
        macroCut = true
        screen.edit { zoomed(zoom.copy(macro = false)) }
    }

    /** Le cadrage ne change pas, sauf s'il est trop serré pour la macro. */
    fun macroOn() {
        val camera = screen.now.camera ?: return
        macroCut = false
        screen.edit {
            val mm = zoom.mm.takeIf { macro?.covers(it) == true } ?: camera.focal.toFloat()
            zoomed(zoom.copy(mm = mm, single = null, macro = true)).copy(note = null)
        }
    }

    /**
     * Suit ce que dit la caméra : quel objectif sert, et si le sujet est trop près.
     *
     * @return true s'il faut regarder à nouveau bientôt : pendant qu'une situation dure, la caméra dit toujours la même chose.
     */
    fun follow(state: CameraState): Boolean {
        val camera = screen.now.aimed ?: return false
        val lens = camera.lens(state.lens) ?: camera.expectedLens(screen.now.zoom.mm)
        if (lens != screen.now.zoom.lens) screen.edit { copy(zoom = zoom.copy(lens = lens)) }
        if (!screen.now.live || screen.now.burst != null) return false
        val close = watchMacro(state)
        val other = watchReplaced(camera, state)
        val blurry = watchBlur(state)
        return close || other || blurry
    }

    private fun watchMacro(state: CameraState): Boolean {
        val macro = macro ?: return false
        val now = screen.now
        if (!now.settings.macro && !now.zoom.macro || now.zoom.single != null || now.mark != null) return false
        // Un objectif qui vient de s'ouvrir cherche encore sa mise au point : seule une image nette dit que le sujet est loin.
        val sharp = state.focus == Sharpness.SHARP
        val sure = state.distance?.takeIf { sharp }
        if (macroCut && sure != null && sure < macro.far) macroCut = false
        if (macroCut) return false
        val distance = if (now.zoom.macro) sure else state.distance
        macro.next(now.zoom.macro, distance, now.zoom.mm, clock.elapsed, sharp)?.let { close ->
            journal.note("Macro ${if (close) "commencée" else "finie"} à ${state.distance} dioptries, ${now.zoom.mm.roundToInt()} mm")
            screen.edit { zoomed(zoom.copy(macro = close)) }
        }
        return macro.unsure
    }

    /** La caméra préfère parfois un autre objectif que celui de la focale : l'app le dit au lieu de le cacher. */
    private fun watchReplaced(camera: CameraInfo, state: CameraState): Boolean {
        val now = screen.now
        val expected = camera.expectedLens(now.zoom.mm)
        val other = expected?.role == LensRole.TELE && state.lens != null && state.lens != expected.id && !camera.single && glide?.isActive != true
        if (!replaced.passed(other, clock.elapsed) || expected == null) return replaced.unsure
        if (engine.alone(expected) == null) return false
        val dark = (state.brightness ?: 0f) < DARK_EV
        notes.advise(Note(if (dark) NoteKind.TELE_DARK else NoteKind.TELE_CLOSE, lens = expected))
        return false
    }

    private fun watchBlur(state: CameraState): Boolean {
        val advice = tooClose(state)
        if (blurred.passed(advice != null && !screen.now.zoom.macro, clock.elapsed) && advice != null) notes.advise(Note(advice))
        return blurred.unsure
    }

    /** Conseil à donner quand le sujet est plus près que ce que l'objectif sait faire. Null s'il est à bonne distance. */
    fun tooClose(state: CameraState): NoteKind? {
        val lens = screen.now.zoom.lens ?: return null
        val near = lens.nearest > 0f && (state.distance ?: 0f) >= lens.nearest * AT_LIMIT && state.focus != Sharpness.SHARP
        val better = macro?.possible == true && lens.role != LensRole.ULTRA_WIDE
        return if (!near) null else if (better) NoteKind.TOO_CLOSE else NoteKind.STEP_BACK
    }

    private companion object {
        /** Zone d'arrêt autour d'une focale gravée, en part de la réglette : 4 dp sur le Xperia. */
        const val DETENT = 0.012f
        const val GLIDE_STEPS = 12
        const val LENS_STEPS = 38
        const val GLIDE_STEP_MS = 16L

        /** Le doigt n'a plus bougé : il a trouvé son cadrage, ou il hésite. */
        const val SETTLED_MS = 300L
        const val REPLACED_MS = 900L
        const val BLURRED_MS = 900L

        /** En dessous, le téléphone quitte le téléobjectif parce qu'il fait sombre ; au-dessus, parce que le sujet est trop près. */
        const val DARK_EV = 6f
        const val AT_LIMIT = 0.93f
    }
}
