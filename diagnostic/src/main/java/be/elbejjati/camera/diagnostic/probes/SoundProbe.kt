package be.elbejjati.camera.diagnostic.probes

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.model.flag
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.sqrt

/** Micros : lesquels une autre app peut choisir, et s'ils captent en stéréo. Le son est mesuré, jamais gardé. */
class SoundProbe(context: Context) {
    private val audio: AudioManager = context.getSystemService(AudioManager::class.java)

    suspend fun measure(): JsonObject = withContext(Dispatchers.IO) {
        val devices = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in INPUTS }
        val byDevice = devices.map { device -> attempt { record("${deviceName(device)} ${device.address}".trim()) { setPreferredDevice(device) } } }
        val byDirection = DIRECTIONS.map { (name, direction) -> attempt { record(name) { setPreferredMicrophoneDirection(direction) } } }
        buildJsonObject {
            put("microphones", JsonArray(audio.microphones.map { microphone ->
                buildJsonObject {
                    put("description", microphone.description)
                    put("address", microphone.address)
                    put("location", microphone.location)
                    put("direction", microphone.directionality)
                    put("position", "${microphone.position.x} ${microphone.position.y} ${microphone.position.z}")
                }
            }))
            put("recordings", JsonArray(byDevice))
            put("directions", JsonArray(byDirection))
            put("stereo", (byDevice + byDirection).any { (it as? JsonObject)?.flag("stereo") == true })
        }
    }

    // L'autorisation du micro est demandée par l'écran avant de lancer le moindre test.
    @SuppressLint("MissingPermission")
    private fun record(name: String, choose: AudioRecord.() -> Boolean): JsonObject {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            .setAudioFormat(format)
            .build()
        try {
            val accepted = recorder.choose()
            recorder.startRecording()
            val samples = ShortArray(RATE * CHANNELS / PARTS)
            // Le début d'un enregistrement contient le bruit de mise en route du micro : il est écarté.
            repeat(SKIPPED_PARTS) { recorder.read(samples, 0, samples.size) }
            val read = recorder.read(samples, 0, samples.size)
            val active = recorder.activeMicrophones.map { it.description }
            recorder.stop()
            return describe(name, accepted, samples.copyOf(read.coerceAtLeast(0)), active)
        } finally {
            recorder.release()
        }
    }

    private fun describe(name: String, accepted: Boolean, samples: ShortArray, active: List<String>): JsonObject {
        val left = level(samples, 0)
        val right = level(samples, 1)
        val difference = (0 until samples.size / CHANNELS).count { samples[it * CHANNELS] != samples[it * CHANNELS + 1] }
        return buildJsonObject {
            put("name", name)
            put("accepted", accepted)
            put("left", left.rounded(1))
            put("right", right.rounded(1))
            put("heard", accepted && maxOf(left, right) > SILENCE)
            put("stereo", samples.isNotEmpty() && difference > samples.size / CHANNELS / 2)
            put("active", Describe.value(active))
        }
    }

    private fun level(samples: ShortArray, channel: Int): Double {
        val values = samples.filterIndexed { index, _ -> index % CHANNELS == channel }
        if (values.isEmpty()) return 0.0
        val mean = values.sumOf { it.toDouble() } / values.size
        return sqrt(values.sumOf { abs(it - mean) * abs(it - mean) } / values.size)
    }

    private fun deviceName(device: AudioDeviceInfo) = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED"
        else -> "BLUETOOTH"
    }

    private companion object {
        const val RATE = 48_000
        const val CHANNELS = 2
        const val PARTS = 5
        const val SKIPPED_PARTS = 2
        const val SILENCE = 2.0
        val INPUTS = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        val DIRECTIONS = listOf(
            "towardsUser" to MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER,
            "awayFromUser" to MicrophoneDirection.MIC_DIRECTION_AWAY_FROM_USER,
        )
    }
}
