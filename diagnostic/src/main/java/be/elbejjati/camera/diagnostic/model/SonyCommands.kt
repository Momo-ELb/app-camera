package be.elbejjati.camera.diagnostic.model

enum class SonyType { INT, LONG, FLOAT, INTS, FLOATS, FLAG, RECT }

/** Une valeur à essayer : un nombre, une liste, ou une valeur calculée d'après le téléphone au moment du test. */
sealed interface SonyValue {
    data class Numbers(val values: List<Double>) : SonyValue

    /** Zone au centre du capteur, suivie ou non d'un poids. */
    data class CenterArea(val weighted: Boolean) : SonyValue

    data object CenterPoint : SonyValue

    data object Now : SonyValue

    /** La plus haute valeur de la plage que le téléphone annonce sous ce nom. */
    data class TopOf(val characteristic: String) : SonyValue
}

/**
 * Une commande privée du téléphone (vendor tag).
 *
 * @param trials valeurs à essayer ; vide : on vérifie seulement si le téléphone l'annonce.
 * @param companions autres commandes à envoyer avec elle, sans lesquelles elle n'a pas de sens.
 */
data class SonyCommand(
    val name: String,
    val type: SonyType,
    val trials: List<SonyValue>,
    val companions: Map<String, SonyValue.Numbers>,
)

/** Résultat d'un essai, du plus fermé au plus ouvert. */
enum class CommandState { ABSENT, REFUSED, IGNORED, LISTED, ECHOED, EFFECTIVE }

/**
 * Les 98 commandes que le téléphone peut annoncer, avec ce qu'on essaie pour chacune. Ce sont des noms et des valeurs
 * d'interface, relevés pour l'interopérabilité ; aucun code du fabricant n'est repris.
 *
 * Une ligne : nom, type, valeurs séparées par « | » (une liste avec des virgules), puis « +commande=valeur ».
 * « - » : présence seulement, car la commande concerne un matériel absent (capteur de profondeur) ou l'usine (calibration).
 */
object SonyCommands {
    const val PREFIX = "com.sonymobile."

    val all: List<SonyCommand> by lazy { TABLE.trim().lines().filter { it.isNotBlank() }.map(::parse) }

    fun parse(line: String): SonyCommand {
        val parts = line.trim().split(Regex("\\s+"))
        require(parts.size >= MIN_PARTS) { "Ligne incomplète : $line" }
        return SonyCommand(
            name = parts[0],
            type = SonyType.valueOf(parts[1].uppercase()),
            trials = if (parts[2] == "-") emptyList() else parts[2].split('|').map(::parseValue),
            companions = parts.drop(MIN_PARTS).associate { companion ->
                val (name, value) = companion.removePrefix("+").split('=')
                name to numbers(value)
            },
        )
    }

    private fun parseValue(text: String): SonyValue = when {
        text == "@area" -> SonyValue.CenterArea(weighted = false)
        text == "@weighted" -> SonyValue.CenterArea(weighted = true)
        text == "@point" -> SonyValue.CenterPoint
        text == "@now" -> SonyValue.Now
        text.startsWith("@top:") -> SonyValue.TopOf(text.removePrefix("@top:"))
        else -> numbers(text)
    }

    private fun numbers(text: String) = SonyValue.Numbers(text.split(',').map { it.toDouble() })

    /** État retenu pour une commande d'après tous ses essais. */
    fun stateOf(declared: Boolean, tested: Boolean, accepted: Boolean, echoed: Boolean, changed: Boolean): CommandState = when {
        !tested -> if (declared) CommandState.LISTED else CommandState.ABSENT
        !accepted -> if (declared) CommandState.REFUSED else CommandState.ABSENT
        changed -> CommandState.EFFECTIVE
        echoed -> CommandState.ECHOED
        else -> CommandState.IGNORED
    }

    private const val MIN_PARTS = 3

    private const val TABLE = """
        statistics.objectSelectTrigger int 1
        statistics.objectSelectTriggerArea ints @weighted +statistics.objectSelectTrigger=1
        statistics.faceSelectTrigger int 1
        statistics.faceSelectTriggerArea ints @area +statistics.faceSelectTrigger=1
        statistics.faceSmileScoresMode int 1
        statistics.sceneDetectMode int 1
        statistics.conditionDetectMode int 1
        statistics.rgbcirMeasureMode int 1
        statistics.tofMeasureMode int 1
        statistics.eyeDetectMode int 1|2
        statistics.histogramMode int 1|2
        statistics.peakingMode int 2
        statistics.peakingLevel int 0|2 +statistics.peakingMode=2
        control.aeMode int 5|9|13
        control.aeRegionMode int 1|2
        control.afRegionMode int 1|3
        control.afDriveMode int 0|2
        control.awbColorCompensationAb int @top:control.awbColorCompensationAbRange
        control.awbColorCompensationGm int @top:control.awbColorCompensationGmRange
        control.awbColorCompensationAbGm floats 5,0
        control.stillSkinSmoothLevel int @top:control.availableStillSkinSmoothLevelRange
        control.stillHdrMode int 1|2|3
        control.powerSaveMode int 1
        control.exposureTimeLimit long 2000000
        control.sensitivityLimit int 200
        control.distortionCorrectionMode int 1
        control.fusionMode int 2
        control.multiFrameNrMode int 1
        control.videoStabilizationMode int 1|2|3
        control.intelligentActiveTrigger int 1
        control.highQualitySnapshotMode int 1
        control.vagueControlMode int 1
        control.superSlowMode int -
        control.colorToneProfile int 3|6
        control.cinemaProfile int 1
        control.wbMode int 3|4
        control.wbCustomTrigger int 1
        control.snapshotPrepare int 2
        control.prepareBurstTrigger int 1
        control.targetBurstFrameRate int 30
        control.yuvFrameDrawMode int 1
        control.yuvFrameDrawOrientation int 90
        control.usecase int 1|2
        control.videoMultiFrameHdrMode int 1
        control.videoSensitivitySmoothingMode int 1
        control.afSpeed int 100
        control.productReviewMode int 1
        control.fps float 24
        control.lowLightShotMode int 1
        control.hybridZoomMode int 1
        control.previewStreamLutMode int 1
        control.previewStreamLutData floats -
        control.videoStreamLutMode int 1
        control.videoStreamLutData floats -
        control.videoOrientation int 1
        control.variableFpsVideoMode int 1
        control.framingMode int 1|2
        control.autoFramingOrientation int 1
        control.autoFramingSize float 0.5
        control.framingAssistObjectPositionMode int 1
        control.volumeDistortionCorrectionMode int 2
        control.aiSuggestionMode int 1
        control.saturationScaleFactor int @top:control.saturationScaleFactorRange
        control.contrastScaleFactor int @top:control.contrastScaleFactorRange
        control.digitalTripodIndicatorMode int 1
        control.bokehStrength float 1
        scaler.superResolutionZoomMode int 1|2
        scaler.focusMagnificationRatio float 4
        scaler.focusMagnificationSize ints -
        scaler.focusMagnificationPosition ints @point +scaler.focusMagnificationRatio=4
        sensor.sensitivityHint int 800 +control.aeMode=5
        sensor.exposureTimeHint long 2000000 +control.aeMode=9
        lens.focalLength float -
        lens.closeUpMode int 1
        dualCamera.targetStreamSource int -
        dualCamera.subCropRegion rect -
        logicalMultiCamera.mode int 1|2
        logicalMultiCamera.bokehStrength float 1 +logicalMultiCamera.mode=2
        logicalMultiCamera.fallbackMode int 1|2
        colorCorrection.wbRatio ints -
        colorCorrection.wbTemperature float 2800|8000 +control.wbMode=2
        external.manualDataSpace int -
        depth.mode int -
        depth.frameDuration long -
        depth.exposureTime long -
        depth.slaveControl flag -
        calibration.mode int -
        calibration.commandTrigger int -
        calibration.param int -
        calibration.additionalParam ints -
        request.shutterTimestamp long @now
        aiSuggestion.iqParameterIndex int 1 +control.aiSuggestionMode=1
        aiSuggestion.aeExposureCompensation ints -
        aiSuggestion.awbColorCompensationAbGm floats -
        aiSuggestion.colorToneProfile ints -
        aiSuggestion.saturationScaleFactor ints -
        aiSuggestion.contrastScaleFactor ints -
        aiSuggestion.bokehStrength floats -
    """
}
