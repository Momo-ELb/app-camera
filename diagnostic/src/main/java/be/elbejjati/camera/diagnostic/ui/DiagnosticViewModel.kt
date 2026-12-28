package be.elbejjati.camera.diagnostic.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.elbejjati.camera.diagnostic.di.Background
import be.elbejjati.camera.diagnostic.engine.Journal
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.Outcome
import be.elbejjati.camera.diagnostic.engine.Probe
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.engine.ProbeRecord
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.engine.Report
import be.elbejjati.camera.diagnostic.engine.RunStep
import be.elbejjati.camera.diagnostic.model.Evidence
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.KeyPress
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.ShutterKey
import be.elbejjati.camera.diagnostic.model.Verdicts
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.toJson
import be.elbejjati.camera.diagnostic.phone.AccessoryScan
import be.elbejjati.camera.diagnostic.phone.LaunchWatch
import be.elbejjati.camera.diagnostic.phone.PhoneIdentity
import be.elbejjati.camera.diagnostic.phone.ReportExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.ceil

@HiltViewModel
class DiagnosticViewModel @Inject constructor(
    private val plan: ProbePlan,
    private val journal: Journal,
    private val runner: ProbeRunner,
    private val files: MeasureFiles,
    private val phone: PhoneIdentity,
    private val launchWatch: LaunchWatch,
    private val accessories: AccessoryScan,
    private val exporter: ReportExporter,
    @param:Background private val background: CoroutineDispatcher,
) : ViewModel() {
    private val current = MutableStateFlow(DiagnosticState(phone.name))
    val state: StateFlow<DiagnosticState> = current.asStateFlow()

    private val outgoing = Channel<DiagnosticEvent>(Channel.BUFFERED)
    val events: Flow<DiagnosticEvent> = outgoing.receiveAsFlow()

    private var lenses: List<Lens> = emptyList()
    private var probes: List<Probe> = emptyList()
    private val records = LinkedHashMap<String, ProbeRecord>()
    private val presses = ArrayList<KeyPress>()
    private var run: Job? = null

    private var visible = false
    private var offered = false

    /** Un carnet est déjà ouvert pour ce diagnostic. */
    private var begun = false

    /** L'app est tombée pendant un test : il faut reprendre, et non recommencer, sinon elle retomberait au même endroit. */
    private var crashed = false

    /** Étapes à la main de cette séance, dans l'ordre. */
    private var steps: List<HandStep> = emptyList()

    init {
        viewModelScope.launch {
            restore()
            launchWatch.launched.filterNotNull().collect { answerLaunch(Word.OTHER_APP, it) }
        }
    }

    /**
     * Retrouve un diagnostic interrompu par un plantage, un appel ou une fermeture. Après une mise à jour de l'app, garde les
     * réponses encore valables : seules les autres questions sont reposées.
     */
    private suspend fun restore() {
        val saved = withContext(background) {
            lenses = plan.lenses()
            probes = plan.automatic(lenses)
            journal.read()?.takeIf { phone.isSameSystem(it.stamp) }
        }
        begun = saved?.stamp == phone.stamp
        crashed = begun && saved?.crashed != null
        saved?.records?.filterValues { begun || isStillValid(it) }?.let(records::putAll)
        publish(if (begun && missingSteps().isEmpty() && remaining().isEmpty()) Stage.Finished() else ready())
    }

    private fun isStillValid(record: ProbeRecord): Boolean {
        val revision = probes.firstOrNull { it.id == record.id }?.revision
            ?: HandStep.entries.firstOrNull { it.record == record.id }?.revision
            ?: return false
        return record.outcome == Outcome.DONE && record.data.isNotEmpty() && record.revision >= revision
    }

    private fun remaining() = probes.filter { it.id !in records }

    private fun missingSteps() = HandStep.entries.filter { it.record !in records && isPossible(it) }

    private fun minutes() = ceil(remaining().sumOf { it.expectedSeconds } / SECONDS_PER_MINUTE).toInt()

    private fun ready(cameraDenied: Boolean = false) = Stage.Ready(
        resumable = records.isNotEmpty() || crashed,
        minutes = minutes(),
        missing = if (!begun && records.isNotEmpty()) missingQuestions() else null,
        cameraDenied = cameraDenied,
    )

    private fun missingQuestions(): Int {
        val waiting = remaining().map { it.id } + missingSteps().map { it.record }
        return Question.entries.count { question -> waiting.any(question::dependsOn) }
    }

    /** Lance le diagnostic, ou le reprend là où il s'était arrêté : d'abord les gestes, puis les tests automatiques. */
    fun start() {
        if (run?.isActive == true) return
        run = viewModelScope.launch {
            if (!begun) {
                withContext(background) {
                    if (records.isEmpty()) files.clear()
                    journal.begin(phone.stamp, kept = records.values.toList())
                }
                begun = true
            }
            steps = missingSteps()
            next()
        }
    }

    /** Le téléphone est posé : les tests automatiques s'enchaînent jusqu'au dernier. */
    fun launchTests() {
        if (run?.isActive == true) return
        run = viewModelScope.launch {
            var blocked = false
            runner.run(probes, plan::cameraAnswers).flowOn(background).collect { step ->
                blocked = step.blocked
                onStep(step)
            }
            // Un test tombé avec l'app est ajouté au carnet par le lanceur, sans passer par le flux.
            withContext(background) { journal.read() }?.records?.let(records::putAll)
            when {
                remaining().isEmpty() -> publish(Stage.Finished(blocked))
                blocked -> publish(Stage.Blocked)
                else -> next()
            }
        }
    }

    private fun onStep(step: RunStep) {
        step.record?.let { records[it.id] = it }
        publish(
            Stage.Running(
                title = step.probe.title,
                lens = lenses.firstOrNull { it.id == step.probe.lensId }?.role,
                done = step.done,
                count = step.count,
                progress = 1f - step.secondsLeft.toFloat() / probes.sumOf { it.expectedSeconds }.coerceAtLeast(1),
                secondsLeft = step.secondsLeft,
                questions = Question.entries.filter { it.dependsOn(step.probe.id) }.toSet(),
            ),
        )
    }

    /** Arrêt demandé, ou app passée à l'arrière-plan : Android y coupe la caméra. Les réponses sont gardées. */
    fun pause() {
        if (current.value.stage !is Stage.Running) return
        run?.cancel()
        publish(ready())
    }

    fun restart() {
        run?.cancel()
        records.clear()
        begun = false
        crashed = false
        viewModelScope.launch {
            withContext(background) { journal.clear() }
            publish(ready())
        }
    }

    fun cameraDenied() = publish(ready(cameraDenied = true))

    fun cameraAllowed() {
        if ((current.value.stage as? Stage.Ready)?.cameraDenied == true) publish(ready())
    }

    // --- Étapes à la main ---

    /** Prochaine étape à la main ; quand il n'y en a plus, on pose le téléphone pour les tests automatiques. */
    private fun next() {
        val step = missingSteps().firstOrNull()
        presses.clear()
        publish(
            when {
                step != null -> Stage.Hand(step, number = steps.indexOf(step) + 1, total = steps.size)
                remaining().isNotEmpty() -> Stage.Stand(minutes())
                else -> Stage.Finished()
            },
        )
        updateOffer()
    }

    /**
     * L'app se présente comme app photo pendant l'étape « Lancement » seulement. Elle ne se retire qu'une fois revenue à
     * l'écran : Android fermerait aussitôt le message affiché à la place de l'app photo.
     */
    private fun updateOffer() {
        val launching = (current.value.stage as? Stage.Hand)?.step == HandStep.KEY_LAUNCH
        if (launching == offered || (!launching && !visible)) return
        offered = launching
        launchWatch.offer(launching)
    }

    fun onVisible(nowVisible: Boolean) {
        visible = nowVisible
        if (nowVisible) updateOffer() else pause()
    }

    private fun isPossible(step: HandStep) = step != HandStep.FACE || plan.face(lenses) != null

    /** Étape passée : la question reste sans réponse. */
    fun skip() = answer(JsonObject(emptyMap()))

    private fun answer(data: JsonObject) {
        val hand = current.value.stage as? Stage.Hand ?: return
        val record = ProbeRecord(hand.step.record, Outcome.DONE, durationMs = 0, data = data, revision = hand.step.revision)
        records[record.id] = record
        viewModelScope.launch {
            withContext(background) { journal.finished(record) }
            next()
        }
    }

    /** @return vrai si la touche sert au diagnostic : elle ne doit alors rien faire d'autre. */
    fun onKey(press: KeyPress, external: Boolean): Boolean {
        val hand = current.value.stage as? Stage.Hand ?: return false
        return when (hand.step) {
            HandStep.SHUTTER_KEY -> onShutterKey(hand, press)
            HandStep.ACCESSORIES -> external.also { if (it && press.down) checkAccessories() }
            else -> false
        }
    }

    private fun onShutterKey(hand: Stage.Hand, press: KeyPress): Boolean {
        if (press.code != ShutterKey.HALF_PRESS && press.code != ShutterKey.FULL_PRESS) return false
        presses += press
        val key = ShutterKey.of(presses)
        publish(hand.copy(key = key))
        if (key.complete && !press.down && !hand.busy) {
            publish(hand.copy(key = key, busy = true))
            viewModelScope.launch {
                // Le temps de voir les deux coches avant de passer à la suite.
                delay(SEEN_MS)
                answer(presses.toList().toJson())
            }
        }
        return true
    }

    /** La touche ne donne qu'un seul des deux crans : la réponse est gardée telle quelle. */
    fun keepShutterKey() = answer(if (presses.isEmpty()) JsonObject(emptyMap()) else presses.toList().toJson())

    fun answerLaunch(opened: Word, action: String? = null) {
        if ((current.value.stage as? Stage.Hand)?.step != HandStep.KEY_LAUNCH) return
        answer(
            buildJsonObject {
                put("opened", opened.name)
                action?.let { put("action", it) }
            },
        )
    }

    fun startFace() {
        val hand = current.value.stage as? Stage.Hand ?: return
        val probe = plan.face(lenses) ?: return
        if (hand.busy) return
        publish(hand.copy(busy = true))
        viewModelScope.launch {
            runner.run(listOf(probe)).flowOn(background).collect { step -> step.record?.let { records[it.id] = it } }
            next()
        }
    }

    fun checkAccessories() {
        val hand = current.value.stage as? Stage.Hand ?: return
        val found = accessories.scan()
        if ((found.number("devices") ?: 0.0) > 0) answer(found) else publish(hand.copy(nothingFound = true))
    }

    fun noAccessories() = answer(buildJsonObject { put("none", true) })

    // --- Rapport ---

    fun includePhotos(include: Boolean) = current.update { it.copy(withPhotos = include) }

    fun share() {
        if (current.value.exporting) return
        current.update { it.copy(exporting = true, exportFailed = false) }
        viewModelScope.launch {
            try {
                val name = "Diagnostic-camera-${LocalDate.now()}.zip"
                val uri = withContext(background) { exporter.export(report(), files.list(current.value.withPhotos), name) }
                outgoing.send(DiagnosticEvent.Share(uri))
            } catch (_: IOException) {
                current.update { it.copy(exportFailed = true) }
            }
            current.update { it.copy(exporting = false) }
        }
    }

    fun copySummary() {
        outgoing.trySend(DiagnosticEvent.Copy(report().summary()))
    }

    private fun report() = Report(phone.name, phone.stamp, lenses, records.values.toList(), findings())

    private fun findings(): List<Finding> {
        val evidence = Evidence(records, lenses)
        val waiting = remaining()
        return Question.entries.map { question ->
            // Une réponse partielle changerait sous les yeux de l'utilisateur : on attend le dernier test.
            if (waiting.any { question.dependsOn(it.id) }) Finding.unknown(question) else Verdicts.of(question, evidence)
        }
    }

    private fun publish(stage: Stage) = current.update { it.copy(stage = stage, findings = findings()) }

    override fun onCleared() {
        if (offered) launchWatch.offer(false)
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
        const val SEEN_MS = 900L
    }
}
