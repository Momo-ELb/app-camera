package be.elbejjati.camera.engine

import android.content.Context
import android.media.Image
import android.util.Log
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.FaceDecoder
import be.elbejjati.camera.model.FaceFrame
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.YuvPlanes
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.LiteRtException
import com.google.ai.edge.litert.TensorBuffer
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.detector.Detector

/** Cherche les visages dans une image du viseur. */
fun interface FaceFinder {
    /** @param rotation rotation qui met l'image droite. */
    fun find(planes: YuvPlanes, rotation: Int): List<Face>
}

fun interface CodeFinder {
    fun find(planes: YuvPlanes): CodeHit?
}

/**
 * Les visages, trouvés dans le téléphone par un petit modèle de Google (BlazeFace, licence Apache 2.0). Rien n'est envoyé
 * nulle part : le modèle est un fichier de l'app, et cherche où est un visage, jamais de qui il est.
 */
class BlazeFaceFinder(private val context: Context) : FaceFinder {
    private class Loaded(val model: CompiledModel, val inputs: List<TensorBuffer>, val outputs: List<TensorBuffer>)

    private val pixels = FloatArray(FaceDecoder.INPUT * FaceDecoder.INPUT * CHANNELS)
    private val loaded: Loaded? by lazy(LazyThreadSafetyMode.NONE, ::load)
    private var map = SampleMap()

    override fun find(planes: YuvPlanes, rotation: Int): List<Face> {
        val model = loaded ?: return emptyList()
        val map = map.takeIf { it.fits(planes, rotation) } ?: SampleMap(planes, rotation).also { map = it }
        map.fill(planes, pixels)
        model.inputs.first().writeFloat(pixels)
        model.model.run(model.inputs, model.outputs)
        val answers = model.outputs.map { it.readFloat() }
        val scores = answers.first { it.size == FaceDecoder.CELLS }
        val boxes = answers.first { it.size == FaceDecoder.CELLS * FaceDecoder.VALUES }
        return FaceDecoder.decode(boxes, scores).map(map.frame::toSensor)
    }

    /** Un téléphone où le modèle ne se charge pas garde une app photo entière, sans les visages. */
    private fun load(): Loaded? = try {
        val model = CompiledModel.create(context.assets, MODEL, CompiledModel.Options(Accelerator.CPU), null)
        Loaded(model, model.createInputBuffers(), model.createOutputBuffers())
    } catch (missing: LiteRtException) {
        Log.w(TAG, "Visages indisponibles", missing)
        null
    } catch (missing: UnsatisfiedLinkError) {
        Log.w(TAG, "Visages indisponibles", missing)
        null
    }

    private companion object {
        const val TAG = "Visages"
        const val MODEL = "face_detection_full_range_sparse.tflite"
        const val CHANNELS = 3
    }
}

/** Pour chaque point de l'entrée du modèle, le pixel de l'image à lire. Calculé une fois par taille et par sens. */
class SampleMap private constructor(private val width: Int, private val height: Int, private val rotation: Int) {
    constructor() : this(1, 1, 0)
    constructor(planes: YuvPlanes, rotation: Int) : this(planes.width, planes.height, rotation)

    val frame = FaceFrame(rotation, width.toFloat() / height)
    private val sources = IntArray(FaceDecoder.INPUT * FaceDecoder.INPUT) { index ->
        val x = (index % FaceDecoder.INPUT + HALF) / FaceDecoder.INPUT
        val y = (index / FaceDecoder.INPUT + HALF) / FaceDecoder.INPUT
        frame.source(x, y)?.let { (it.y * height).toInt().coerceAtMost(height - 1) * width + (it.x * width).toInt().coerceAtMost(width - 1) } ?: OUTSIDE
    }

    fun fits(planes: YuvPlanes, rotation: Int) = planes.width == width && planes.height == height && rotation == this.rotation

    fun fill(planes: YuvPlanes, into: FloatArray) {
        sources.forEachIndexed { index, source ->
            val at = index * CHANNELS
            if (source == OUTSIDE) into.fill(BLACK, at, at + CHANNELS) else planes.sample(source % width, source / width, into, at)
        }
    }

    private companion object {
        const val OUTSIDE = -1
        const val BLACK = -1f
        const val CHANNELS = 3
        const val HALF = 0.5f
    }
}

/** Les QR codes, noirs sur blanc ou blancs sur noir, lus par ZXing. */
class ZxingCodeFinder : CodeFinder {
    private var light = ByteArray(0)
    private var inverted = false

    override fun find(planes: YuvPlanes): CodeHit? {
        if (light.size != planes.lightSize) light = ByteArray(planes.lightSize)
        val source = PlanarYUVLuminanceSource(planes.light(light), planes.stride, planes.height, 0, 0, planes.width, planes.height, false)
        // Un essai sur deux en négatif : lire les deux à chaque fois doublerait le travail pour des codes rares.
        inverted = !inverted
        return read(if (inverted) source.invert() else source, planes)
    }

    private fun read(source: LuminanceSource, planes: YuvPlanes): CodeHit? = try {
        val found = Detector(HybridBinarizer(source).blackMatrix).detect()
        val text = Decoder().decode(found.bits).text
        CodeHit(CodeContent.of(text), corners(found.points.map { it.x to it.y }, found.bits, planes))
    } catch (_: ReaderException) {
        // Pas de code, ou un code flou ou à moitié caché : l'image suivante sera peut-être meilleure.
        null
    }

    /**
     * ZXing donne le centre des trois grands carrés, à trois modules et demi du bord. Le quatrième coin s'en déduit.
     *
     * @param points bas gauche, haut gauche, haut droit.
     */
    private fun corners(points: List<Pair<Float, Float>>, bits: BitMatrix, planes: YuvPlanes): List<SensorPoint> {
        val (bottomLeft, topLeft, topRight) = points
        val modules = bits.width - 2 * FINDER_CENTER
        val acrossX = (topRight.first - topLeft.first) / modules
        val acrossY = (topRight.second - topLeft.second) / modules
        val downX = (bottomLeft.first - topLeft.first) / modules
        val downY = (bottomLeft.second - topLeft.second) / modules
        fun corner(across: Float, down: Float) = SensorPoint(
            (topLeft.first + acrossX * across + downX * down) / planes.width,
            (topLeft.second + acrossY * across + downY * down) / planes.height,
        )
        val near = -FINDER_CENTER
        val far = modules + FINDER_CENTER
        return listOf(corner(near, near), corner(far, near), corner(far, far), corner(near, far))
    }

    private companion object {
        const val FINDER_CENTER = 3.5f
    }
}

/** Les plans d'une image YUV de la caméra. */
fun Image.yuv(): YuvPlanes {
    val (y, u, v) = planes
    return YuvPlanes(width, height, y.buffer, y.rowStride, u.buffer, v.buffer, u.rowStride, u.pixelStride)
}
