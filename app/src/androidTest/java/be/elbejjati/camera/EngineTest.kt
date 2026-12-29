package be.elbejjati.camera

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraManager
import android.media.ExifInterface
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import be.elbejjati.camera.engine.Aim
import be.elbejjati.camera.engine.Camera2Engine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.Controls
import be.elbejjati.camera.engine.Darkroom
import be.elbejjati.camera.engine.FlashUse
import be.elbejjati.camera.engine.Fusion
import be.elbejjati.camera.engine.Layout
import be.elbejjati.camera.engine.Lookout
import be.elbejjati.camera.engine.Outcome
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Step
import be.elbejjati.camera.engine.Surveyor
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.engine.Trials
import be.elbejjati.camera.engine.Verdict
import be.elbejjati.camera.engine.Watchman
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Journal
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.Roll
import be.elbejjati.camera.model.RollJson
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Le moteur seul, sur la caméra de l'émulateur : l'analyse reçoit bien des images. La scène de l'émulateur n'a ni visage ni
 * QR code, donc l'écran ne peut pas le dire.
 */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    /** Durée d'une recherche : un modèle lent laisse à la session le temps de se fermer pendant qu'il lit l'image. */
    @Volatile
    private var slowness = 0L
    private val searches = AtomicInteger()
    private val scans = AtomicInteger()
    private val size = MutableStateFlow(0 to 0)
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val watchman = Watchman(
        faces = { planes, _ ->
            size.value = planes.width to planes.height
            SystemClock.sleep(slowness)
            planes.light(ByteArray(planes.lightSize))
            searches.incrementAndGet()
            emptyList()
        },
        codes = {
            scans.incrementAndGet()
            null
        },
    )
    private val exif = ExifWriter("Test", "Test", "Test")
    private val fusion = Fusion()
    private val darkroom by lazy { Darkroom(fusion, exif, Journal { Log.i("Camera", it) }) }

    /** Ce que l'app retient d'une ouverture à l'autre. */
    private val pages = object : Trials.Pages {
        @Volatile
        var written = emptyMap<String, Verdict>()

        override fun load() = written
        override fun save(all: Map<String, Verdict>) {
            written = all.toMap()
        }
    }
    private val lines = CopyOnWriteArrayList<String>()

    private fun engine(patience: (Layout) -> Long = { OPEN_MS }): Camera2Engine {
        val journal = Journal {
            Log.i("Camera", it)
            lines += it
        }
        return Camera2Engine(
            app.getSystemService(CameraManager::class.java), watchman, Surveyor(fusion, watchman, journal), Darkroom(fusion, exif, journal), exif,
            Trials(pages, boot = 1, journal), journal, patience,
        )
    }

    private var engine = engine()
    private val handler = Handler(HandlerThread("viseur").apply { start() }.looper)
    private lateinit var viewfinder: ImageReader

    @Before
    fun open(): Unit = runBlocking {
        val camera = withTimeout(OPEN_MS) { engine.cameras.filterNotNull().first() }.run { back ?: front }!!
        viewfinder = ImageReader.newInstance(camera.preview.width, camera.preview.height, ImageFormat.PRIVATE, 4, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        viewfinder.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
        engine.aim(Aim(camera, Format.FOUR_THIRDS))
        engine.look(Lookout(faces = true, codes = true, rotation = 90))
        engine.show(viewfinder.surface)
        engine.open()
        withTimeout(OPEN_MS) { engine.state.first { it.live } }
    }

    @After
    fun close() {
        engine.close()
        engine.show(null)
        viewfinder.close()
    }

    /** Ferme l'app, puis la rouvre avec ce moteur. */
    private fun relaunch(with: Camera2Engine) {
        close()
        lines.clear()
        engine = with
        open()
    }

    private fun seesAgain(moment: String) {
        val (faces, codes) = searches.get() to scans.get()
        val limit = SystemClock.elapsedRealtime() + SIGHT_MS
        while (searches.get() < faces + 3 || scans.get() < codes + 3) {
            assertTrue("$moment : ${searches.get() - faces} recherches de visages, ${scans.get() - codes} de QR codes", SystemClock.elapsedRealtime() < limit)
            SystemClock.sleep(50)
        }
    }

    @Test
    fun lAnalyseRecoitDesImagesAvantEtApresUnePhoto() = runBlocking {
        seesAgain("à l'ouverture")
        val (width, height) = size.value
        assertTrue("$width × $height", width in 320..960 && height in 240..width)
        assertTrue("une vraie photo", engine.photo(PhotoRequest(90)).jpeg.size > 10_000)
        seesAgain("après une photo")
    }

    @Test
    fun uneRafaleSuspendLAnalysePuisLaRend() = runBlocking {
        seesAgain("à l'ouverture")
        val speed = MutableStateFlow<BurstSpeed?>(BurstSpeed.SLOW)
        val taken = AtomicInteger()
        val photos = async { engine.burst(PhotoRequest(90), speed) { if (taken.incrementAndGet() >= 3) speed.value = null }.toList() }
        val kept = withTimeout(BURST_MS) { photos.await() }.size
        assertTrue("$kept photos", kept >= 3)
        assertEquals("autant de photos que d'images prises", taken.get(), kept)
        withTimeout(OPEN_MS) { engine.state.first { it.live } }
        seesAgain("après la rafale")
    }

    /** Garde une photo dans Download : la CI l'affiche dans son journal. */
    private fun keep(name: String, jpeg: ByteArray) {
        val place = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "photo-$name.jpg") }
        app.contentResolver.run { insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, place)?.let { openOutputStream(it) }?.use { it.write(jpeg) } }
    }

    /** Clarté d'une photo, de 0 à 1, sur une petite grille. */
    private fun light(jpeg: ByteArray): FloatArray {
        val small = Bitmap.createScaledBitmap(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size), GRID, GRID, true)
        return FloatArray(GRID * GRID) { small.getPixel(it % GRID, it / GRID).let { color -> (0.3f * Color.red(color) + 0.6f * Color.green(color) + 0.1f * Color.blue(color)) / 255 } }
    }

    /** La même, d'une moyenne nulle : deux photos de la même scène se ressemblent. */
    private fun shape(jpeg: ByteArray): FloatArray = light(jpeg).let { light -> light.average().toFloat().let { mean -> FloatArray(light.size) { light[it] - mean } } }

    private fun likeness(a: FloatArray, b: FloatArray): Double {
        fun product(x: FloatArray, y: FloatArray) = x.indices.sumOf { x[it].toDouble() * y[it] }
        return product(a, b) / sqrt(product(a, a) * product(b, b))
    }

    @Test
    fun laPhotoAutoEstFaiteDesImagesDejaEnMemoire() = runBlocking {
        engine.look(Lookout(faces = true, codes = true, scene = true, rotation = 90))
        engine.control(Controls(ready = true))
        // Le temps que la mémoire se remplisse.
        SystemClock.sleep(1_000)
        val pressed = SystemClock.elapsedRealtime()
        var shutter = 0L
        val auto = engine.photo(PhotoRequest(90, recipe = Recipe())) { if (it == Step.Shot) shutter = SystemClock.elapsedRealtime() - pressed }.jpeg
        val done = SystemClock.elapsedRealtime() - pressed
        Log.i("EngineTest", "Photo Auto : image choisie en $shutter ms, photo finie en $done ms, ${auto.size / 1000} ko")
        assertTrue("l'image est choisie sans attendre : $shutter ms", shutter < 250)
        val size = engine.cameras.value!!.run { back ?: front }!!.photos.getValue(Format.FOUR_THIRDS)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(auto, 0, auto.size, it) }
        assertEquals("tous les pixels", size.width to size.height, bounds.outWidth to bounds.outHeight)
        val exif = ExifInterface(ByteArrayInputStream(auto))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertTrue("la pose est inscrite", exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) > 0)
        val story = story(auto)
        Log.i("EngineTest", story)
        assertTrue("la façon dont elle est faite aussi : $story", "Auto" in story)
        // Le téléphone ne fait pas de photo dans la session du mode Auto : l'app passe à une autre, puis revient.
        val phone = engine.photo(PhotoRequest(90)).jpeg
        waitFor("la session Auto revient") { lines.count { "session AUTO" in it && "première image" in it } >= 2 }
        keep("auto", auto)
        keep("telephone", phone)
        val alike = likeness(shape(auto), shape(phone))
        Log.i("EngineTest", "Ressemblance avec la photo du téléphone : $alike")
        // La photo de l'émulateur est agrandie, tremble et dédouble ses couleurs : elle ne ressemble que de loin.
        assertTrue("la même scène que la photo du téléphone : $alike", alike > 0.65)
        val middle = light(auto).sorted()[GRID * GRID / 2]
        Log.i("EngineTest", "Clarté du viseur ${watchman.middle}, de la photo $middle")
        assertEquals("aussi claire que le viseur", watchman.middle!!, middle, 0.2f)
        seesAgain("après une photo Auto")
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val limit = SystemClock.elapsedRealtime() + OPEN_MS
        while (!done()) {
            assertTrue("$what. Journal :\n${lines.joinToString("\n")}", SystemClock.elapsedRealtime() < limit)
            SystemClock.sleep(50)
        }
    }

    private fun story(jpeg: ByteArray) = ExifInterface(ByteArrayInputStream(jpeg)).getAttribute(ExifInterface.TAG_USER_COMMENT).orEmpty()

    /** Une photo gardée se refait plus tard, sans la caméra, et sans rien perdre de ce qu'on savait d'elle. */
    @Test
    fun unePhotoAutoSeRefaitAvecUnAutreRendu() = runBlocking {
        engine.look(Lookout(scene = true))
        engine.control(Controls(ready = true))
        SystemClock.sleep(1_000)
        val steps = CopyOnWriteArrayList<Step>()
        val taken = withTimeout(BURST_MS) { engine.photo(PhotoRequest(90, recipe = Recipe(), keep = true)) { steps += it } }
        assertEquals("une seule photo se fait entendre", 1, steps.count { it == Step.Shot })
        assertEquals(Step.Shot, steps.first())
        val glimpse = steps.filterIsInstance<Step.Glimpse>().single()
        assertTrue("l'image seule est déjà droite", glimpse.image.height > glimpse.image.width)
        val merged = steps.filterIsInstance<Step.Merged>().map { it.done }
        assertEquals("toutes assemblées : $merged", glimpse.images, merged.last())
        assertEquals("l'une après l'autre", merged.sorted(), merged)
        engine.close()

        val roll = taken.roll!!
        val pixels = roll.sheet.size.area
        Log.i("EngineTest", "Rafale gardée : ${roll.negative.size / 1000} ko, ${roll.before.size / 1000} ko pour l'image d'avant, ${roll.negative.size * 8 / pixels} bits par pixel")
        assertTrue("${roll.negative.size} octets", roll.negative.size < pixels * 9 / 8)
        val again = Roll(RollJson.read(RollJson.write(roll.sheet))!!, roll.before, roll.negative)
        val reprint = darkroom.open(again)
        val proof = reprint.proof(Recipe(), 1_600)
        assertTrue("l'aperçu aussi est droit", proof.height > proof.width)
        val same = reprint.photo(Recipe()).jpeg
        assertEquals("le même rendu redonne la même photo", 1.0, likeness(shape(taken.jpeg), shape(same)), 0.02)
        val strong = reprint.photo(Recipe(HdrLevel.STRONG, Rendering.CONTRASTED))
        reprint.close()
        assertEquals(taken.millis, strong.millis)
        keep("refaite", strong.jpeg)
        keep("avant", roll.before)
        assertTrue("un autre rendu se voit", light(strong.jpeg).zip(light(taken.jpeg)).any { (a, b) -> abs(a - b) > 0.02f })
        val (before, after) = listOf(taken.jpeg, strong.jpeg).map { ExifInterface(ByteArrayInputStream(it)) }
        for (tag in listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)) {
            assertEquals(tag, before.getAttribute(tag), after.getAttribute(tag))
        }
        assertTrue(story(strong.jpeg), "again" in story(strong.jpeg) && "STRONG" in story(strong.jpeg))
        val broken = Roll(again.sheet, again.before, again.negative.copyOf(5_000))
        assertTrue("une rafale abîmée se dit, sans faire tomber l'app", runCatching { darkroom.open(broken) }.exceptionOrNull() is CameraFailure)
    }

    /**
     * La caméra avant de l'émulateur en réunit deux, comme la caméra arrière du Xperia : avec du RAW, elle ne changerait plus d'objectif. L'app
     * y fait ses photos et ses rafales avec les images entières de la même session, demandées le temps qu'il faut.
     */
    @Test
    fun uneCameraCombineeFaitSesPhotosSansRaw() = runBlocking {
        val front = engine.cameras.value!!.front
        assumeTrue(front != null)
        engine.look(Lookout(scene = true))
        engine.control(Controls(camera = front!!.id, ready = true))
        engine.aim(Aim(front, Format.FOUR_THIRDS))
        waitFor("la caméra avant s'ouvre avec des images entières en réserve") { lines.any { "session FULL, caméra ${front.id}" in it && "première image" in it } }
        assertTrue("l'app fait elle-même les photos", withTimeout(OPEN_MS) { engine.state.first { it.live && it.camera == front.id } }.own)
        SystemClock.sleep(1_000)
        val steps = CopyOnWriteArrayList<Step>()
        val taken = withTimeout(BURST_MS) { engine.photo(PhotoRequest(90, recipe = Recipe(), keep = true)) { steps += it } }
        val story = story(taken.jpeg)
        Log.i("EngineTest", story)
        assertTrue(story, ", developed" in story && "RAW" !in story)
        val size = front.photos.getValue(Format.FOUR_THIRDS)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(taken.jpeg, 0, taken.jpeg.size, it) }
        assertEquals("tous les pixels", size.width to size.height, bounds.outWidth to bounds.outHeight)
        keep("combinee", taken.jpeg)
        steps.filterIsInstance<Step.Glimpse>().single().let { glimpse ->
            assertTrue("une seule image se montre d'abord", glimpse.images > 1 && glimpse.image.height > glimpse.image.width)
        }
        val again = darkroom.open(taken.roll!!).use { it.photo(Recipe(HdrLevel.STRONG)) }.jpeg
        assertEquals("elle se refait aussi", 1.0, likeness(shape(taken.jpeg), shape(again)), 0.1)
        assertEquals("aussi claire que le viseur", watchman.middle!!, light(taken.jpeg).sorted()[GRID * GRID / 2], 0.2f)

        val speed = MutableStateFlow<BurstSpeed?>(BurstSpeed.SLOW)
        val counted = AtomicInteger()
        val photos = async { engine.burst(PhotoRequest(90), speed) { if (counted.incrementAndGet() >= 3) speed.value = null }.toList() }
        assertTrue("la rafale part de la même session", withTimeout(BURST_MS) { photos.await() }.size >= 3)
        assertTrue(lines.joinToString("\n"), lines.none { "session BURST" in it || "perdue" in it })
        SystemClock.sleep(1_500)
        assertTrue("puis l'app reprend la main", ", developed" in story(engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg))
    }

    /**
     * L'image ne s'arrête plus d'un objectif à l'autre : la même session les sert tous. Ouverte au téléobjectif, celle du Xperia est restée
     * vide : elle part donc de ×1, sans le montrer.
     */
    @Test
    fun uneCameraCombineeChangeDObjectifSansChangerDeSession() = runBlocking {
        val front = engine.cameras.value!!.front?.takeIf { it.zoom.endInclusive >= 2f }
        assumeTrue(front != null)
        engine.control(Controls(camera = front!!.id, zoom = 2f, ready = true))
        engine.aim(Aim(front, Format.FOUR_THIRDS))
        val long = withTimeout(OPEN_MS) { engine.state.first { it.live && it.camera == front.id } }.lens
        assertTrue("l'image se montre une fois arrivée : $lines", lines.any { "Zoom 2.0 rejoint" in it })
        val far = story(engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg)
        assertTrue("au zoom voulu : $far", "lens $long " in far && "x1.00," !in far)

        engine.control(Controls(camera = front.id, zoom = 1f, ready = true))
        val wide = withTimeout(OPEN_MS) { engine.state.first { it.lens != long } }.lens
        val near = story(engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg)
        assertTrue("tout le champ de l'autre objectif : $near", "lens $wide x1.00," in near)
        assertTrue("la caméra a supporté ce changement après une photo : $lines", lines.any { "images entières à la demande" in it && "marche" in it })

        // Un zoom demandé pendant la photo attend qu'elle ait ses images.
        val during = async { story(engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg) }
        delay(50)
        engine.control(Controls(camera = front.id, zoom = 2f, ready = true))
        assertTrue("la photo garde le cadrage de l'appui", "lens $wide x1.00," in during.await())
        withTimeout(OPEN_MS) { engine.state.first { it.lens == long } }
        assertEquals("$lines", 1, lines.count { "caméra ${front.id}" in it && "première image" in it })
        assertTrue("$lines", lines.none { "perdue" in it })
    }

    /** Sur le Xperia, une session acceptée n'a jamais rien envoyé : l'écran est resté vide (0.2.0-essai1). */
    @Test
    fun uneSessionMuetteCedeLaPlaceEtNEstPlusEssayee() = runBlocking {
        // Aucune caméra n'est aussi rapide : la session du mode Auto paraît muette.
        relaunch(engine { if (it == Layout.AUTO) 1 else OPEN_MS })
        waitFor("une autre session donne l'image") { lines.any { "session AUTO" !in it && "première image" in it } }
        assertTrue("$lines", lines.any { "perdue : aucune image" in it })
        val photo = engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg
        assertTrue("la photo se fait quand même", photo.size > 10_000)
        assertFalse("le téléphone l'a faite", "Auto" in story(photo))
        assertEquals(Outcome.FAILS, pages.written.entries.single { "session AUTO" in it.key }.value.outcome)

        relaunch(engine())
        waitFor("l'image revient") { lines.any { "première image" in it } }
        assertTrue("la session muette n'est plus essayée : $lines", lines.none { "session AUTO" in it })
    }

    @Test
    fun unePhotoAuFlashSortAussiDuMoteurAuto() = runBlocking {
        val camera = engine.cameras.value!!.run { back ?: front }!!
        assumeTrue("la caméra a un flash", camera.hasFlash)
        engine.look(Lookout(scene = true))
        engine.control(Controls(ready = true, flash = FlashUse.ON))
        SystemClock.sleep(1_000)
        var clicks = 0
        val photo = withTimeout(BURST_MS) { engine.photo(PhotoRequest(90, recipe = Recipe())) { if (it == Step.Shot) clicks++ } }.jpeg
        keep("flash", photo)
        assertTrue(story(photo), story(photo).startsWith("Auto 1+0 images, flash"))
        assertTrue("elle suit la clarté que le téléphone donne à l'image de l'éclair : ${story(photo)}", Regex("seen (0\\.[1-9]|1)").containsMatchIn(story(photo)))
        assertEquals("l'écran ne cligne qu'une fois", 1, clicks)
        // La suivante, sans flash, n'emprunte pas l'image de l'éclair.
        engine.control(Controls(ready = true))
        SystemClock.sleep(100)
        val next = engine.photo(PhotoRequest(90, recipe = Recipe())).jpeg
        assertFalse(story(next), "flash" in story(next))
    }

    @Test
    fun desPhotosAutoSeSuiventSansSePerdre() = runBlocking {
        engine.look(Lookout(scene = true))
        engine.control(Controls(ready = true, zoom = 1.6f))
        SystemClock.sleep(1_000)
        val recipes = listOf(Recipe(HdrLevel.OFF), Recipe(HdrLevel.STRONG, Rendering.CONTRASTED), Recipe(), Recipe())
        val photos = recipes.map { recipe ->
            async { engine.photo(PhotoRequest(0, recipe = recipe)) }.also { SystemClock.sleep(120) }
        }
        val sizes = withTimeout(BURST_MS) { photos.map { it.await().jpeg.size } }
        assertTrue("$sizes", sizes.all { it > 10_000 })
        // Quitter pendant qu'une photo se développe ne la perd pas.
        val last = async { engine.photo(PhotoRequest(0, recipe = Recipe())) }
        delay(60)
        engine.close()
        assertTrue(withTimeout(BURST_MS) { last.await() }.jpeg.size > 10_000)
    }

    /** Comme quand le zoom passe d'un objectif à l'autre : chacun a sa caméra, et n'entend que ses propres réglages. */
    @Test
    fun unePhotoDemandeeEnChangeantDeCameraVientDeLaNouvelle() = runBlocking {
        val (back, front) = engine.cameras.value!!
        assumeTrue("le téléphone a deux caméras", back != null && front != null)
        engine.look(Lookout(scene = true))
        /** L'objectif de cette photo. Sur la caméra avant de l'émulateur, qui en combine deux, il n'a pas le numéro de la caméra. */
        fun Taken.lens() = Regex("lens (\\S+) x1\\.50").find(story(jpeg))?.groupValues?.get(1)
        for (camera in listOf(front!!, back!!, front)) {
            engine.aim(Aim(camera, Format.FOUR_THIRDS))
            engine.control(Controls(camera = camera.id, ready = true, zoom = 1.5f))
            val asked = SystemClock.elapsedRealtime()
            val photo = withTimeout(BURST_MS) { engine.photo(PhotoRequest(90, recipe = Recipe())) }
            Log.i("EngineTest", "Caméra ${camera.id} : photo faite ${SystemClock.elapsedRealtime() - asked} ms après le changement")
            val now = engine.state.value
            assertEquals(camera.id, now.camera)
            assertEquals("${story(photo.jpeg)}\n${lines.joinToString("\n")}", now.lens, photo.lens())
            assertFalse("elle suit la clarté du viseur, même à peine ouvert : ${story(photo.jpeg)}", "seen -1" in story(photo.jpeg))
        }
        engine.control(Controls(camera = back.id, zoom = 3f))
        SystemClock.sleep(500)
        val photo = engine.photo(PhotoRequest(90, recipe = Recipe()))
        assertEquals("un réglage destiné à une autre caméra ne change rien : ${story(photo.jpeg)}", engine.state.value.lens, photo.lens())
        assertTrue("changer de caméra n'est pas une panne : ${pages.written}", pages.written.values.all { it.outcome == Outcome.WORKS })
    }

    @Test
    fun fermerPendantUneRechercheNeFaitRienTomber() = runBlocking {
        slowness = 70
        repeat(8) {
            seesAgain("tour $it")
            engine.close()
            withTimeout(OPEN_MS) { engine.state.first { state -> !state.live } }
            assertTrue("quitter l'app n'est pas une panne : ${pages.written}", pages.written.values.all { verdict -> verdict.outcome == Outcome.WORKS })
            engine.open()
            withTimeout(OPEN_MS) { engine.state.first { state -> state.live } }
        }
        seesAgain("à la fin")
    }

    private companion object {
        const val OPEN_MS = 30_000L
        const val SIGHT_MS = 15_000L
        const val BURST_MS = 40_000L
        const val GRID = 24
    }
}
