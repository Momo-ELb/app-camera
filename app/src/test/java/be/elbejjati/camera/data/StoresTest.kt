package be.elbejjati.camera.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Looper
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.engine.Outcome
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.engine.Trials
import be.elbejjati.camera.engine.Verdict
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Memory
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.support.FakeCrashReports
import be.elbejjati.camera.support.FakeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Ce que l'app garde dans le téléphone : réglages, sauvegarde, batterie et place libre. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class StoresTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Chaque test a ses propres dossiers, mais FileProvider retient ceux du premier qui s'en sert. */
    @Before
    fun forgetFolders() {
        val known = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
        (known as MutableMap<*, *>).clear()
    }

    @Test
    fun `les réglages se retrouvent au prochain lancement`() = runBlocking {
        val store = FileSettingsStore(context)
        assertEquals(Settings(), store.settings.first())
        store.update { it.copy(grid = Grid.GOLDEN, memory = Memory(welcomed = true, nextNumber = 12)) }
        assertEquals(Grid.GOLDEN, store.settings.first().grid)
        val written = File(context.filesDir, "settings.json").inputStream().use { SettingsSerializer.readFrom(it) }
        assertEquals(12, written.memory.nextNumber)
    }

    @Test
    fun `un fichier de réglages abîmé ne bloque pas l'app`() = runBlocking {
        File(context.filesDir, "settings.json").writeText("???")
        assertEquals(Settings(), FileSettingsStore(context).settings.first())
    }

    @Test
    fun `les réglages s'écrivent et se relisent à l'identique`() = runBlocking {
        val out = ByteArrayOutputStream()
        SettingsSerializer.writeTo(Settings(grid = Grid.SQUARE), out)
        assertEquals(Grid.SQUARE, SettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray())).grid)
    }

    @Test
    fun `une sauvegarde passe par un fichier choisi`() = runBlocking {
        val files = ContentSettingsFiles(context)
        val file = File(context.cacheDir, "sauvegarde.json")
        val uri = Uri.fromFile(file)
        assertTrue(files.save(uri, Settings(grid = Grid.DIAGONALS, memory = Memory(nextNumber = 99))))
        val loaded = files.load(uri)
        assertEquals(Grid.DIAGONALS, loaded?.grid)
        assertEquals("le compteur ne voyage pas", 1, loaded?.memory?.nextNumber)
        assertNull(files.load(Uri.fromFile(File(context.cacheDir, "absent.json"))))
    }

    @Test
    fun `une photo prêtée se lit par son adresse, et la suivante la remplace`() = runBlocking {
        val store = MediaPhotoStore(context)
        val first = store.lend(Taken(byteArrayOf(1, 2, 3), 10))
        assertEquals("image/jpeg", context.contentResolver.getType(first))
        assertArrayEquals(byteArrayOf(1, 2, 3), context.contentResolver.openInputStream(first)?.use { it.readBytes() })
        val second = store.lend(Taken(byteArrayOf(4), 20))
        assertArrayEquals(byteArrayOf(4), context.contentResolver.openInputStream(second)?.use { it.readBytes() })
        assertEquals("une seule attend dans le téléphone", listOf("20.jpg"), File(context.cacheDir, "lent").list()?.toList())
    }

    @Test
    fun `le journal garde les dernières lignes et se prête à une autre app`() = runBlocking {
        val journal = FileJournal(context)
        journal.note("Caméra 0 : ouverte en 15 ms")
        val shared = context.contentResolver.openInputStream(journal.lend())?.use { it.readBytes().decodeToString() }.orEmpty()
        assertTrue(shared, Regex("""\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} Caméra 0 : ouverte en 15 ms\n""").matches(shared))
        assertEquals("text/plain", context.contentResolver.getType(journal.lend()))
        repeat(2_500) { journal.note("ligne $it ".padEnd(100, '.')) }
        val lines = context.contentResolver.openInputStream(journal.lend())?.use { it.readBytes() }!!.decodeToString().lines()
        assertTrue("il ne grandit pas sans fin : ${lines.size} lignes", lines.size in 500..2_000)
        assertTrue("la plus récente est là", "ligne 2499 " in lines[lines.size - 2])
        assertTrue("aucune n'est coupée : ${lines.first()}", lines.first().startsWith("20"))
    }

    @Test
    fun `un essai de la caméra se retrouve au prochain lancement, et s'oublie à la mise à jour`() {
        Trials(TrialPages(context, "4"), boot = 7).run {
            begin("session A")
            works("session A")
            fail(anyway = false)
            begin("session B")
        }
        assertEquals(mapOf("session A" to Verdict(Outcome.WORKS, 7, falls = 1), "session B" to Verdict(Outcome.DOUBTFUL, 7)), TrialPages(context, "4").load())
        val next = Trials(TrialPages(context, "4"), boot = 7)
        assertFalse(next.avoids("session A"))
        assertTrue("jamais finie : elle a bloqué l'app", next.avoids("session B"))
        assertFalse("la mise à jour l'a peut-être corrigée", Trials(TrialPages(context, "5"), boot = 7).avoids("session B"))
    }

    private fun photo(id: Int): Uri = Uri.parse("content://media/external/images/media/$id")

    @Test
    fun `de quoi refaire une photo se retrouve au prochain lancement, avec son dernier rendu`() = runBlocking {
        val roll = FakeEngine.roll(Recipe())
        CacheRollStore(context).keep(photo(1), roll)
        val store = CacheRollStore(context)
        val found = store.load(photo(1))!!
        assertEquals(roll.sheet, found.sheet)
        assertArrayEquals(roll.before, found.before)
        assertArrayEquals(roll.negative, found.negative)
        val chosen = Recipe(HdrLevel.STRONG, Rendering.CONTRASTED)
        store.mark(photo(1), chosen)
        assertEquals(chosen, CacheRollStore(context).find(photo(1))?.sheet?.recipe)
        assertArrayEquals("le reste n'a pas bougé", roll.negative, store.load(photo(1))?.negative)
        store.forget(photo(1))
        assertNull(store.find(photo(1)))
    }

    @Test
    fun `seules les dernières photos se refont, et un fichier abîmé vaut un fichier absent`() = runBlocking {
        val store = CacheRollStore(context, most = 2)
        (1..3).forEach {
            store.keep(photo(it), FakeEngine.roll(Recipe()))
            File(context.cacheDir, "rolls/$it.roll").setLastModified(it * 10_000L)
        }
        store.keep(photo(4), FakeEngine.roll(Recipe()))
        assertEquals(setOf("3.roll", "4.roll"), File(context.cacheDir, "rolls").list()?.toSet())
        File(context.cacheDir, "rolls/3.roll").run { writeBytes(readBytes().copyOf(20)) }
        assertNull("coupé", store.load(photo(3)))
        File(context.cacheDir, "rolls/4.roll").writeText("autre chose, assez long pour se lire")
        assertNull("étranger", store.find(photo(4)))
        assertNull("jamais gardé", store.find(photo(9)))
        store.mark(photo(9), Recipe())
    }

    @Suppress("DEPRECATION")
    private fun battery(level: Int, scale: Int) = context.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, scale).putExtra(BatteryManager.EXTRA_PLUGGED, 0),
    )

    @Test
    fun `une carte retirée pendant que l'app est ouverte se voit tout de suite`() = runBlocking {
        battery(level = 41, scale = 50)
        val seen = Channel<PhoneState>(Channel.UNLIMITED)
        val watching = launch(Dispatchers.IO) { SystemPhoneWatch(context).phone.collect(seen::send) }
        assertEquals(82, seen.receive().battery)
        var again: PhoneState? = null
        withTimeout(5_000) {
            while (again == null) {
                context.sendBroadcast(Intent(Intent.ACTION_MEDIA_UNMOUNTED, Uri.parse("file:///storage/CARTE")))
                shadowOf(Looper.getMainLooper()).idle()
                delay(20)
                again = seen.tryReceive().getOrNull()
            }
        }
        assertEquals("la batterie n'est pas confondue avec la carte", 82, again?.battery)
        watching.cancel()
    }

    @Test
    fun `la batterie et la place libre se lisent`() = runBlocking {
        battery(level = 41, scale = 50)
        val phone = SystemPhoneWatch(context)
        phone.refresh()
        val state = phone.phone.first()
        assertEquals(82, state.battery)
        assertFalse(state.charging)
        assertFalse("pas de carte dans ce téléphone", state.hasCard)
    }

    @Test
    fun `deux visées se comparent en degrés`() {
        val straight = Pose(0f, 0f, 0f, 1f)
        val half = Math.toRadians(15.0)
        assertEquals(30f, straight.angleTo(Pose(kotlin.math.sin(half).toFloat(), 0f, 0f, kotlin.math.cos(half).toFloat())), 0.1f)
        assertEquals(0f, straight.angleTo(straight), 0.1f)
    }

    @Test
    fun `sans Firebase, aucun rapport n'est possible`() {
        val reports = AppCrashReports(context)
        reports.allow(true)
        assertFalse(reports.available)
        assertTrue(FakeCrashReports().available)
    }
}
