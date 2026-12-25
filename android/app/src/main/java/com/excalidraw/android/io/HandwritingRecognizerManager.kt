package com.excalidraw.android.io

import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

sealed class HandwritingModelState {
    data object NotDownloaded : HandwritingModelState()
    data object Downloading : HandwritingModelState()
    data object Ready : HandwritingModelState()
    data class Error(val message: String) : HandwritingModelState()
}

/**
 * Result of converting a handwritten stroke cluster into aligned Script text.
 * If [mergedExistingTextId] is non-null, the caller should replace BOTH the stroke IDs
 * and [mergedExistingTextId] with [textElement] in a single atomic Undoable edit.
 */
data class HandwritingTextPlacement(
    val textElement: SketchElement.Text,
    val mergedExistingTextId: String? = null
)

/**
 * Pure-Kotlin helper for turning recognized handwriting text & stroke cluster bounds
 * into straight, cleanly aligned Script [SketchElement.Text]. Unit-testable on JVM.
 */
object HandwritingTextConverter {

    private const val NOTEBOOK_TOP_MARGIN = 76f
    private const val NOTEBOOK_LINE_SPACING = 38f
    private const val NOTEBOOK_LEFT_MARGIN_X = 80f

    private val PUNCTUATION_NO_LEADING_SPACE = setOf('.', ',', '!', '?', ':', ';', ')', ']', '}')

    /** Normalizes ML Kit output into a clean single line (Vietnamese + English). */
    fun normalizeSingleLine(raw: String): String =
        raw.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex(" {2,}"), " ")
            .trim()

    /**
     * Checks whether a newly drawn FreeDraw stroke belongs to the same horizontal writing line
     * as the existing pending handwriting cluster. Tight vertical thresholds keep stacked lines
     * separate while still keeping Vietnamese diacritics and i/j dots inside the same line.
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
        val clusterH = max(32f, maxY - minY)
        val clusterCenterY = (minY + maxY) * 0.5f
        val newCenterY = (nb.top + nb.bottom) * 0.5f

        val verticalMargin = max(32f, clusterH * 0.65f)
        val horizontalMargin = max(145f, clusterH * 3.0f)

        val verticallyAligned = nb.bottom >= (minY - verticalMargin) &&
            nb.top <= (maxY + verticalMargin) &&
            abs(newCenterY - clusterCenterY) <= max(46f, clusterH * 0.9f)
        val horizontallyClose = nb.left <= (maxX + horizontalMargin) && nb.right >= (minX - horizontalMargin)
        return verticallyAligned && horizontallyClose
    }

    /**
     * Builds an aligned Script [SketchElement.Text] (or merges directly onto an adjacent same-row
     * [SketchElement.Text] so words written near each other stay ruler-straight with matching size).
     */
    fun buildAlignedTextPlacement(
        strokes: List<SketchElement.FreeDraw>,
        recognizedText: String,
        existingTexts: List<SketchElement.Text> = emptyList(),
        canvasMode: CanvasMode = CanvasMode.INFINITE,
        canvasPattern: CanvasPattern = CanvasPattern.DOTTED,
        measureBounds: (String, Float) -> Pair<Float, Float>
    ): HandwritingTextPlacement? {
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
        val rawFontSize = (strokeHeight * 0.72f).coerceIn(22f, 64f)
        val clusterCenterY = (minY + maxY) * 0.5f

        // 1. Look for an existing Text on the same horizontal row
        val sameRowNeighbor = existingTexts
            .filter { t ->
                val tCenterY = t.y + t.height * 0.5f
                abs(clusterCenterY - tCenterY) <= max(46f, max(t.height, strokeHeight) * 0.85f)
            }
            .minByOrNull { t ->
                val gapRight = minX - (t.x + t.width)
                val gapLeft = t.x - maxX
                when {
                    gapRight >= -t.fontSize * 1.2f -> abs(gapRight)
                    gapLeft >= -t.fontSize * 0.8f -> abs(gapLeft) + 4f
                    else -> min(abs(minX - t.x), abs(maxX - (t.x + t.width))) + 20f
                }
            }

        if (sameRowNeighbor != null) {
            val gapRight = minX - (sameRowNeighbor.x + sameRowNeighbor.width)
            val gapLeft = sameRowNeighbor.x - maxX

            // 1A. Closely written immediately to the right of existing text -> merge cleanly onto one straight line
            if (gapRight >= -sameRowNeighbor.fontSize * 1.2f && gapRight <= max(110f, sameRowNeighbor.fontSize * 3.5f)) {
                val noSpace = clean.firstOrNull() in PUNCTUATION_NO_LEADING_SPACE
                val mergedText = if (noSpace) "${sameRowNeighbor.text}$clean" else "${sameRowNeighbor.text} $clean"
                val (mw, mh) = measureBounds(mergedText, sameRowNeighbor.fontSize)
                return HandwritingTextPlacement(
                    textElement = sameRowNeighbor.copy(
                        text = mergedText,
                        width = mw,
                        height = mh
                    ),
                    mergedExistingTextId = sameRowNeighbor.id
                )
            }

            // 1B. Closely written immediately to the left of existing text -> prepend cleanly on the same line
            if (gapLeft >= -sameRowNeighbor.fontSize * 0.8f && gapLeft <= max(90f, sameRowNeighbor.fontSize * 2.5f)) {
                val mergedText = "$clean ${sameRowNeighbor.text}"
                val (mw, mh) = measureBounds(mergedText, sameRowNeighbor.fontSize)
                return HandwritingTextPlacement(
                    textElement = sameRowNeighbor.copy(
                        x = min(minX, sameRowNeighbor.x),
                        text = mergedText,
                        width = mw,
                        height = mh
                    ),
                    mergedExistingTextId = sameRowNeighbor.id
                )
            }

            // 1C. Same row, further apart horizontally -> snap exact y and fontSize so the entire row stays straight
            if (min(abs(gapRight), abs(gapLeft)) <= 650f) {
                val fontSize = sameRowNeighbor.fontSize
                val (w, h) = measureBounds(clean, fontSize)
                val safeX = if (minX >= sameRowNeighbor.x && minX < sameRowNeighbor.x + sameRowNeighbor.width + fontSize * 0.4f) {
                    sameRowNeighbor.x + sameRowNeighbor.width + fontSize * 0.4f
                } else {
                    minX
                }
                return HandwritingTextPlacement(
                    textElement = SketchElement.Text(
                        x = safeX,
                        y = sameRowNeighbor.y,
                        width = w,
                        height = h,
                        text = clean,
                        fontSize = fontSize,
                        fontStyle = TextFontStyle.SCRIPT,
                        strokeColor = strokes.last().strokeColor,
                        opacity = strokes.last().opacity
                    )
                )
            }
        }

        // 2. Check for a line directly above (multi-line notes) -> align left margin x & fontSize cleanly
        val aboveLine = existingTexts
            .filter { t ->
                val dy = clusterCenterY - (t.y + t.height * 0.5f)
                dy in (t.height * 0.45f)..(max(150f, t.height * 3.8f)) &&
                    abs(minX - t.x) <= max(84f, t.fontSize * 2.8f)
            }
            .minByOrNull { t -> clusterCenterY - (t.y + t.height * 0.5f) }

        val useNotebookSnap = canvasMode == CanvasMode.PAGE && canvasPattern == CanvasPattern.LINES

        if (aboveLine != null) {
            val fontSize = aboveLine.fontSize
            val (w, h) = measureBounds(clean, fontSize)
            val minLineY = aboveLine.y + aboveLine.height + max(6f, fontSize * 0.18f)
            var yTop = max(clusterCenterY - h * 0.5f, minLineY)
            if (useNotebookSnap) {
                val snapped = snapYToNotebookLine(yTop, h)
                if (snapped >= aboveLine.y + aboveLine.height * 0.75f) {
                    yTop = snapped
                }
            }
            return HandwritingTextPlacement(
                textElement = SketchElement.Text(
                    x = aboveLine.x,
                    y = yTop,
                    width = w,
                    height = h,
                    text = clean,
                    fontSize = fontSize,
                    fontStyle = TextFontStyle.SCRIPT,
                    strokeColor = strokes.last().strokeColor,
                    opacity = strokes.last().opacity
                )
            )
        }

        // 3. Standalone line (snap cleanly to notebook lines & margin in Page Mode + LINES)
        val (w, h) = measureBounds(clean, rawFontSize)
        var x = minX
        var yTop = clusterCenterY - h * 0.5f
        if (useNotebookSnap) {
            yTop = snapYToNotebookLine(yTop, h)
            if (x in 48f..114f) {
                x = NOTEBOOK_LEFT_MARGIN_X
            }
        }

        return HandwritingTextPlacement(
            textElement = SketchElement.Text(
                x = x,
                y = yTop,
                width = w,
                height = h,
                text = clean,
                fontSize = rawFontSize,
                fontStyle = TextFontStyle.SCRIPT,
                strokeColor = strokes.last().strokeColor,
                opacity = strokes.last().opacity
            )
        )
    }

    private fun snapYToNotebookLine(yTop: Float, textHeight: Float): Float {
        val baseline = yTop + textHeight * 0.82f
        val rowIndex = max(0f, round((baseline - NOTEBOOK_TOP_MARGIN) / NOTEBOOK_LINE_SPACING))
        val snappedBaseline = NOTEBOOK_TOP_MARGIN + rowIndex * NOTEBOOK_LINE_SPACING
        return snappedBaseline - textHeight * 0.82f
    }

    /** Convenience single-element builder without neighbor merging. */
    fun buildTextElement(
        strokes: List<SketchElement.FreeDraw>,
        recognizedText: String,
        measureBounds: (String, Float) -> Pair<Float, Float>
    ): SketchElement.Text? = buildAlignedTextPlacement(
        strokes = strokes,
        recognizedText = recognizedText,
        measureBounds = measureBounds
    )?.textElement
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
