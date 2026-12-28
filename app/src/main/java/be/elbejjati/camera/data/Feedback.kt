package be.elbejjati.camera.data

import android.content.Context
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.ToneGenerator
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import be.elbejjati.camera.model.Sounds

/** Ce que l'app fait entendre et sentir. */
enum class Cue { SHUTTER, FOCUS, COUNTDOWN, NOTCH, HOLD, BURST, LEVEL_BUZZ, LEVEL_TONE }

interface Feedback {
    /** Certains pays imposent le bruit du déclencheur : il ne se coupe pas. */
    val shutterForced: Boolean

    fun play(cue: Cue, sounds: Sounds, vibrations: Boolean)
}

class PhoneFeedback(context: Context) : Feedback {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
    private val actions = MediaActionSound().apply {
        load(MediaActionSound.SHUTTER_CLICK)
        load(MediaActionSound.FOCUS_COMPLETE)
    }
    private val tones by lazy { ToneGenerator(AudioManager.STREAM_NOTIFICATION, TONE_VOLUME) }

    override val shutterForced: Boolean = MediaActionSound.mustPlayShutterSound()

    override fun play(cue: Cue, sounds: Sounds, vibrations: Boolean) {
        val silent = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        when (cue) {
            Cue.SHUTTER -> if (shutterForced || sounds != Sounds.NONE && !silent) actions.play(MediaActionSound.SHUTTER_CLICK)
            Cue.FOCUS -> if (sounds == Sounds.ALL && !silent) actions.play(MediaActionSound.FOCUS_COMPLETE)
            Cue.COUNTDOWN -> if (sounds == Sounds.ALL && !silent) tones.startTone(ToneGenerator.TONE_PROP_BEEP, TONE_MS)
            // Le signal du niveau a son propre réglage : l'avoir choisi suffit.
            Cue.LEVEL_TONE -> if (!silent) tones.startTone(ToneGenerator.TONE_PROP_ACK, TONE_MS)
            Cue.NOTCH, Cue.HOLD, Cue.BURST, Cue.LEVEL_BUZZ -> Unit
        }
        if (vibrations || cue == Cue.LEVEL_BUZZ) effect(cue)?.let { vibrator.vibrate(VibrationEffect.createPredefined(it), touch) }
    }

    private fun effect(cue: Cue): Int? = when (cue) {
        Cue.SHUTTER, Cue.COUNTDOWN, Cue.LEVEL_BUZZ -> VibrationEffect.EFFECT_CLICK
        Cue.NOTCH, Cue.BURST -> VibrationEffect.EFFECT_TICK
        Cue.HOLD -> VibrationEffect.EFFECT_HEAVY_CLICK
        Cue.FOCUS, Cue.LEVEL_TONE -> null
    }

    private companion object {
        const val TONE_VOLUME = 60
        const val TONE_MS = 90
    }
}
