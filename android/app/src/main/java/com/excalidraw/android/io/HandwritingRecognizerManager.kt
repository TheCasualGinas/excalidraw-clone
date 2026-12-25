package com.excalidraw.android.io

import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.TextFontStyle
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max

sealed class HandwritingModelState {
    data object NotDownloaded : HandwritingModelState()
    data object Downloading : HandwritingModelState()
    data object Ready : HandwritingModelState()
    data class Error(val message: String) : HandwritingModelState()
}

/**
 * Pure-Kotlin helper for turning recognized handwriting text & stroke cluster bounds
 * into a crisp single-line Script [SketchElement.Text]. Unit-testable on JVM.
 */
object HandwritingTextConverter {

    /** Normalizes ML Kit output into a clean single line (Vietnamese + English). */
    fun normalizeSingleLine(raw: String): String =
        raw.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex(" {2,}"), " ")
            .trim()

    /**
     * Checks whether a newly drawn FreeDraw stroke belongs to the same horizontal writing line
     * as the existing pending handwriting cluster.
     */
    fun belongsToSameLineCluster(
        existingStrokes: List<SketchElement.FreeDraw>,
        newStroke: SketchElement.FreeDraw
    ): Boolean {
        if (existingStrokes.isEmpty()) return true
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (s in existingStrokes) {
            val b = s.boundingBox()
            if (b.left < minX) minX = b.left
            if (b.top < minY) minY = b.top
            if (b.right > maxX) maxX = b.right
            if (b.bottom > maxY) maxY = b.bottom
        }
        val nb = newStroke.boundingBox()
        val clusterH = max(36f, maxY - minY)
        val verticalMargin = max(68f, clusterH * 1.15f)
        val horizontalMargin = max(140f, clusterH * 3.0f)

        val verticallyAligned = nb.bottom >= (minY - verticalMargin) && nb.top <= (maxY + verticalMargin)
        val horizontallyClose = nb.left <= (maxX + horizontalMargin) && nb.right >= (minX - horizontalMargin)
        return verticallyAligned && horizontallyClose
    }

    /**
     * Builds a single-line Script [SketchElement.Text] anchored to the cluster's bounding box,
     * with font size matched naturally to the handwritten line height.
     */
    fun buildTextElement(
        strokes: List<SketchElement.FreeDraw>,
        recognizedText: String,
        measureBounds: (String, Float) -> Pair<Float, Float>
    ): SketchElement.Text? {
        val clean = normalizeSingleLine(recognizedText)
        if (clean.isEmpty() || strokes.isEmpty()) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (s in strokes) {
            val b = s.boundingBox()
            if (b.left < minX) minX = b.left
            if (b.top < minY) minY = b.top
            if (b.right > maxX) maxX = b.right
            if (b.bottom > maxY) maxY = b.bottom
        }

        val strokeHeight = max(24f, maxY - minY)
        // Handwritten Vietnamese accents add ~25% vertical span; scale fontSize cleanly to match
        val fontSize = (strokeHeight * 0.72f).coerceIn(22f, 64f)
        val (w, h) = measureBounds(clean, fontSize)
        val centerY = (minY + maxY) * 0.5f
        val yTop = centerY - h * 0.5f

        return SketchElement.Text(
            x = minX,
            y = yTop,
            width = w,
            height = h,
            text = clean,
            fontSize = fontSize,
            fontStyle = TextFontStyle.SCRIPT,
            strokeColor = strokes.last().strokeColor,
            opacity = strokes.last().opacity
        )
    }
}

/**
 * Offline Vietnamese + English handwriting-to-text manager powered by Google ML Kit Digital Ink.
 * Uses the `vi` model which recognizes full Vietnamese diacritics as well as mixed English words
 * completely offline after a one-time ~20 MB model download.
 */
object HandwritingRecognizerManager {

    private val _modelState = MutableStateFlow<HandwritingModelState>(HandwritingModelState.NotDownloaded)
    val modelState: StateFlow<HandwritingModelState> = _modelState.asStateFlow()

    @Volatile
    private var model: DigitalInkRecognitionModel? = null

    @Volatile
    private var recognizer: DigitalInkRecognizer? = null

    private fun getOrCreateModel(): DigitalInkRecognitionModel {
        model?.let { return it }
        val identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag("vi")
            ?: DigitalInkRecognitionModelIdentifier.VI
        val created = DigitalInkRecognitionModel.builder(identifier).build()
        model = created
        return created
    }

    private fun getOrCreateRecognizer(): DigitalInkRecognizer {
        recognizer?.let { return it }
        val opts = DigitalInkRecognizerOptions.builder(getOrCreateModel()).build()
        val created = DigitalInkRecognition.getClient(opts)
        recognizer = created
        return created
    }

    suspend fun refreshModelState() {
        runCatching {
            val downloaded = RemoteModelManager.getInstance()
                .isModelDownloaded(getOrCreateModel())
                .awaitTask()
            _modelState.value = if (downloaded) {
                HandwritingModelState.Ready
            } else {
                HandwritingModelState.NotDownloaded
            }
        }
    }

    suspend fun ensureModelReady(): Boolean {
        val target = getOrCreateModel()
        val manager = RemoteModelManager.getInstance()
        val alreadyDownloaded = runCatching { manager.isModelDownloaded(target).awaitTask() }.getOrDefault(false)
        if (alreadyDownloaded) {
            _modelState.value = HandwritingModelState.Ready
            return true
        }
        _modelState.value = HandwritingModelState.Downloading
        return try {
            manager.download(target, DownloadConditions.Builder().build()).awaitTask()
            _modelState.value = HandwritingModelState.Ready
            true
        } catch (e: Exception) {
            _modelState.value = HandwritingModelState.Error(
                e.localizedMessage ?: "Cần kết nối mạng lần đầu để tải gói chữ Tiếng Việt + Anh (~20 MB)"
            )
            false
        }
    }

    suspend fun recognizeStrokes(strokes: List<SketchElement.FreeDraw>): Result<String> {
        if (strokes.isEmpty()) return Result.failure(IllegalArgumentException("Không có nét chữ nào"))
        if (!ensureModelReady()) {
            val err = (_modelState.value as? HandwritingModelState.Error)?.message
                ?: "Chưa tải được gói nhận diện chữ viết tay"
            return Result.failure(IllegalStateException(err))
        }

        return try {
            val inkBuilder = Ink.builder()
            var syntheticTimeMs = 1000L
            for (stroke in strokes) {
                val strokeBuilder = Ink.Stroke.builder()
                val ox = stroke.x
                val oy = stroke.y
                for (pt in stroke.points) {
                    strokeBuilder.addPoint(Ink.Point.create(ox + pt.x, oy + pt.y, syntheticTimeMs))
                    syntheticTimeMs += 10L
                }
                inkBuilder.addStroke(strokeBuilder.build())
                syntheticTimeMs += 120L
            }
            val result = getOrCreateRecognizer().recognize(inkBuilder.build()).awaitTask()
            val topText = result.candidates.firstOrNull()?.text.orEmpty()
            val clean = HandwritingTextConverter.normalizeSingleLine(topText)
            if (clean.isEmpty()) {
                Result.failure(IllegalStateException("Không nhận diện được chữ từ các nét vừa viết"))
            } else {
                Result.success(clean)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { value ->
            if (cont.isActive) cont.resume(value)
        }
        addOnFailureListener { err ->
            if (cont.isActive) cont.resumeWithException(err)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}
