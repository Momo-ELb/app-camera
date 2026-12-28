package be.elbejjati.camera.diagnostic.phone

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.view.Display
import android.view.InputDevice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import javax.inject.Inject

/** Accessoires branchés au téléphone. */
fun interface AccessoryScan {
    fun scan(): JsonObject
}

/** Le type d'un accessoire suffit : son nom peut contenir celui de son propriétaire, il n'est donc pas relevé. */
class SystemAccessoryScan @Inject constructor(@ApplicationContext private val context: Context) : AccessoryScan {

    override fun scan(): JsonObject {
        val inputs = context.getSystemService(InputManager::class.java)
        val remotes = inputs.inputDeviceIds.asSequence()
            .mapNotNull(inputs::getInputDevice)
            .filter { it.isExternal && !it.isVirtual }
            .toList()
        val screens = context.getSystemService(DisplayManager::class.java).displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
        return buildJsonObject {
            put("devices", remotes.size + screens.size)
            putJsonArray("remotes") { remotes.forEach { add(describe(it)) } }
            putJsonArray("screens") { screens.forEach { add("${it.mode.physicalWidth}x${it.mode.physicalHeight}") } }
        }
    }

    private fun describe(device: InputDevice) =
        "vendor ${device.vendorId} product ${device.productId} sources 0x${Integer.toHexString(device.sources)}"
}
