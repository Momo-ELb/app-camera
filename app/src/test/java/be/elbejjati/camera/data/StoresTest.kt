package be.elbejjati.camera.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.Memory
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.support.FakeCrashReports
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Ce que l'app garde dans le téléphone : réglages, sauvegarde, batterie et place libre. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class StoresTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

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
    fun `la batterie et la place libre se lisent`() = runBlocking {
        @Suppress("DEPRECATION")
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 41).putExtra(BatteryManager.EXTRA_SCALE, 50).putExtra(BatteryManager.EXTRA_PLUGGED, 0),
        )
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
