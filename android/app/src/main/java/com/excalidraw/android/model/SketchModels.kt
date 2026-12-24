package com.excalidraw.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class ToolType {
    PEN,
    ERASER,
    RECTANGLE,
    ELLIPSE,
    DIAMOND,
    ARROW,
    LINE,
    TEXT,
    SELECT
}

@Serializable
enum class ShapeKind {
    RECTANGLE,
    ELLIPSE,
    DIAMOND
}

@Serializable
enum class StrokeStyle {
    SOLID,
    DASHED,
    DOTTED
}

@Serializable
enum class FillStyle {
    NONE,
    SOLID,
    HACHURE
}

@Serializable
enum class CanvasMode {
    INFINITE,
    PAGE
}

@Serializable
enum class CanvasPattern {
    DOTTED,
    LINES,
    SQUARE,
    BLANK;

    fun coerceFor(mode: CanvasMode): CanvasPattern =
        if (mode == CanvasMode.INFINITE && this == LINES) DOTTED else this

    companion object {
        fun availableFor(mode: CanvasMode): List<CanvasPattern> = when (mode) {
            CanvasMode.PAGE -> listOf(DOTTED, LINES, SQUARE, BLANK)
            CanvasMode.INFINITE -> listOf(DOTTED, SQUARE, BLANK)
        }
    }
}

enum class InputMode {
    /** S Pen draws; finger pans & pinches to zoom (palm-safe default). */
    SPEN_PRIORITY,
    /** Both S Pen and single finger draw; two fingers pan & zoom. */
    TOUCH_AND_SPEN
}

@Serializable
data class SketchPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f
)

data class Bounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isEmpty: Boolean get() = right < left || bottom < top

    fun expanded(margin: Float): Bounds = Bounds(
        left = left - margin,
        top = top - margin,
        right = right + margin,
        bottom = bottom + margin
    )

    fun contains(x: Float, y: Float, padding: Float = 0f): Boolean {
        return x >= left - padding && x <= right + padding &&
            y >= top - padding && y <= bottom + padding
    }

    fun union(other: Bounds): Bounds = Bounds(
        left = min(left, other.left),
        top = min(top, other.top),
        right = max(right, other.right),
        bottom = max(bottom, other.bottom)
    )
}

@Serializable
sealed class SketchElement {
    abstract val id: String
    abstract val x: Float
    abstract val y: Float
    abstract val width: Float
    abstract val height: Float
    abstract val strokeColor: Int
    abstract val strokeWidth: Float
    abstract val opacity: Float
    abstract val roughness: Int
    abstract val seed: Int

    abstract fun boundingBox(): Bounds
    abstract fun translated(dx: Float, dy: Float): SketchElement

    @Serializable
    @SerialName("freedraw")
    data class FreeDraw(
        override val id: String = newElementId(),
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        /** Points stored relative to (x, y) to mirror Excalidraw's coordinate model. */
        val points: List<SketchPoint>,
        override val strokeColor: Int,
        override val strokeWidth: Float,
        override val opacity: Float = 1f,
        override val roughness: Int = 0,
        override val seed: Int = Random.nextInt(1, Int.MAX_VALUE),
        val simulatePressure: Boolean = false
    ) : SketchElement() {
        override fun boundingBox(): Bounds {
            if (points.isEmpty()) return Bounds(x, y, x, y)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (pt in points) {
                val wx = x + pt.x
                val wy = y + pt.y
                if (wx < minX) minX = wx
                if (wy < minY) minY = wy
                if (wx > maxX) maxX = wx
                if (wy > maxY) maxY = wy
            }
            return Bounds(minX, minY, maxX, maxY).expanded(strokeWidth)
        }

        override fun translated(dx: Float, dy: Float): FreeDraw =
            copy(x = x + dx, y = y + dy)

        companion object {
            fun fromWorldPoints(
                worldPoints: List<SketchPoint>,
                strokeColor: Int,
                strokeWidth: Float,
                opacity: Float = 1f,
                simulatePressure: Boolean = false
            ): FreeDraw {
                if (worldPoints.isEmpty()) {
                    return FreeDraw(
                        x = 0f,
                        y = 0f,
                        width = 0f,
                        height = 0f,
                        points = emptyList(),
                        strokeColor = strokeColor,
                        strokeWidth = strokeWidth,
                        opacity = opacity,
                        simulatePressure = simulatePressure
                    )
                }
                val originX = worldPoints.first().x
                val originY = worldPoints.first().y
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                val rel = ArrayList<SketchPoint>(worldPoints.size)
                for (pt in worldPoints) {
                    val rx = pt.x - originX
                    val ry = pt.y - originY
                    if (rx < minX) minX = rx
                    if (ry < minY) minY = ry
                    if (rx > maxX) maxX = rx
                    if (ry > maxY) maxY = ry
                    rel.add(SketchPoint(rx, ry, pt.pressure))
                }
                return FreeDraw(
                    x = originX,
                    y = originY,
                    width = max(1f, maxX - minX),
                    height = max(1f, maxY - minY),
                    points = rel,
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    opacity = opacity,
                    simulatePressure = simulatePressure
                )
            }
        }
    }

    @Serializable
    @SerialName("shape")
    data class Shape(
        override val id: String = newElementId(),
        val kind: ShapeKind,
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        override val strokeColor: Int,
        val fillColor: Int = 0x00000000,
        val fillStyle: FillStyle = FillStyle.NONE,
        override val strokeWidth: Float = 4f,
        val strokeStyle: StrokeStyle = StrokeStyle.SOLID,
        override val opacity: Float = 1f,
        override val roughness: Int = 1,
        override val seed: Int = Random.nextInt(1, Int.MAX_VALUE)
    ) : SketchElement() {
        override fun boundingBox(): Bounds {
            val l = min(x, x + width)
            val t = min(y, y + height)
            val r = max(x, x + width)
            val b = max(y, y + height)
            return Bounds(l, t, r, b).expanded(strokeWidth)
        }

        override fun translated(dx: Float, dy: Float): Shape =
            copy(x = x + dx, y = y + dy)

        fun normalized(): Shape {
            val nx = if (width < 0f) x + width else x
            val ny = if (height < 0f) y + height else y
            return copy(x = nx, y = ny, width = abs(width), height = abs(height))
        }
    }

    @Serializable
    @SerialName("linear")
    data class Linear(
        override val id: String = newElementId(),
        val isArrow: Boolean,
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        /** Points stored relative to (x, y). First point is typically (0, 0). */
        val points: List<SketchPoint>,
        override val strokeColor: Int,
        override val strokeWidth: Float = 4f,
        val strokeStyle: StrokeStyle = StrokeStyle.SOLID,
        override val opacity: Float = 1f,
        override val roughness: Int = 1,
        override val seed: Int = Random.nextInt(1, Int.MAX_VALUE)
    ) : SketchElement() {
        override fun boundingBox(): Bounds {
            if (points.isEmpty()) return Bounds(x, y, x, y)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (pt in points) {
                val wx = x + pt.x
                val wy = y + pt.y
                if (wx < minX) minX = wx
                if (wy < minY) minY = wy
                if (wx > maxX) maxX = wx
                if (wy > maxY) maxY = wy
            }
            val headMargin = if (isArrow) max(strokeWidth * 4f, 18f) else strokeWidth
            return Bounds(minX, minY, maxX, maxY).expanded(headMargin)
        }

        override fun translated(dx: Float, dy: Float): Linear =
            copy(x = x + dx, y = y + dy)

        companion object {
            fun fromEndpoints(
                startX: Float,
                startY: Float,
                endX: Float,
                endY: Float,
                isArrow: Boolean,
                strokeColor: Int,
                strokeWidth: Float,
                strokeStyle: StrokeStyle = StrokeStyle.SOLID,
                opacity: Float = 1f,
                roughness: Int = 1
            ): Linear {
                val dx = endX - startX
                val dy = endY - startY
                return Linear(
                    isArrow = isArrow,
                    x = startX,
                    y = startY,
                    width = abs(dx),
                    height = abs(dy),
                    points = listOf(SketchPoint(0f, 0f), SketchPoint(dx, dy)),
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    strokeStyle = strokeStyle,
                    opacity = opacity,
                    roughness = roughness
                )
            }
        }
    }

    @Serializable
    @SerialName("text")
    data class Text(
        override val id: String = newElementId(),
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        val text: String,
        val fontSize: Float = 28f,
        override val strokeColor: Int,
        override val strokeWidth: Float = 1f,
        override val opacity: Float = 1f,
        override val roughness: Int = 0,
        override val seed: Int = Random.nextInt(1, Int.MAX_VALUE)
    ) : SketchElement() {
        override fun boundingBox(): Bounds = Bounds(x, y, x + max(width, 20f), y + max(height, fontSize * 1.25f))

        override fun translated(dx: Float, dy: Float): Text =
            copy(x = x + dx, y = y + dy)
    }

    @Serializable
    @SerialName("image")
    data class Image(
        override val id: String = newElementId(),
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        /** Base64-encoded JPEG/PNG payload stored offline inside the document. */
        val imageDataBase64: String,
        val mimeType: String = "image/jpeg",
        override val strokeColor: Int = 0x00000000,
        override val strokeWidth: Float = 0f,
        override val opacity: Float = 1f,
        override val roughness: Int = 0,
        override val seed: Int = Random.nextInt(1, Int.MAX_VALUE)
    ) : SketchElement() {
        override fun boundingBox(): Bounds = Bounds(x, y, x + max(width, 24f), y + max(height, 24f))

        override fun translated(dx: Float, dy: Float): Image =
            copy(x = x + dx, y = y + dy)

        fun resized(newWidth: Float, newHeight: Float): Image =
            copy(width = max(32f, newWidth), height = max(32f, newHeight))
    }
}

@Serializable
data class Layer(
    val id: String = newElementId(),
    val name: String,
    val zIndex: Int,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val opacity: Float = 1f,
    val elements: List<SketchElement> = emptyList(),
    val revision: Long = 1L
)

@Serializable
data class SketchDocument(
    val id: String = newElementId(),
    val title: String = "Untitled Sketch",
    val backgroundColor: Int = ExcalidrawPalette.LIGHT_BG,
    val isDarkTheme: Boolean = false,
    val canvasMode: CanvasMode = CanvasMode.INFINITE,
    val canvasPattern: CanvasPattern = CanvasPattern.DOTTED,
    val pageWidth: Float = DEFAULT_PAGE_WIDTH,
    val pageHeight: Float = DEFAULT_PAGE_HEIGHT,
    val layers: List<Layer> = listOf(
        Layer(id = "layer-1", name = "Layer 1", zIndex = 0)
    ),
    val activeLayerId: String = "layer-1"
) {
    val sortedLayers: List<Layer>
        get() = layers.sortedBy { it.zIndex }

    val activeLayer: Layer
        get() = layers.find { it.id == activeLayerId } ?: sortedLayers.last()

    val effectivePattern: CanvasPattern
        get() = canvasPattern.coerceFor(canvasMode)

    /**
     * Flattens visible layers in exact ascending zIndex order (bottom to top),
     * multiplying each element's opacity with its parent layer's opacity.
     */
    fun flattenVisibleElements(): List<Pair<Layer, SketchElement>> {
        val result = mutableListOf<Pair<Layer, SketchElement>>()
        for (layer in sortedLayers) {
            if (!layer.isVisible || layer.opacity <= 0f) continue
            for (element in layer.elements) {
                result.add(layer to element)
            }
        }
        return result
    }

    companion object {
        // Portrait A4 proportion (1 : sqrt(2)), crisp on 412dp phones & tablets
        const val DEFAULT_PAGE_WIDTH = 824f
        const val DEFAULT_PAGE_HEIGHT = 1166f
    }
}

data class ViewportState(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val zoom: Float = 1f
) {
    fun screenToWorldX(sx: Float): Float = (sx - offsetX) / zoom
    fun screenToWorldY(sy: Float): Float = (sy - offsetY) / zoom
    fun worldToScreenX(wx: Float): Float = wx * zoom + offsetX
    fun worldToScreenY(wy: Float): Float = wy * zoom + offsetY

    companion object {
        const val MIN_ZOOM = 0.2f
        const val MAX_ZOOM = 6.0f
    }
}

object ExcalidrawPalette {
    const val LIGHT_BG: Int = 0xFFFAFAFA.toInt()
    const val DARK_BG: Int = 0xFF121212.toInt()
    const val LIGHT_DESK_BG: Int = 0xFFE6E8EE.toInt()
    const val DARK_DESK_BG: Int = 0xFF0A0A0E.toInt()
    const val ACCENT_INDIGO: Int = 0xFF6965DB.toInt()

    val strokeColors: List<Int> = listOf(
        0xFF1E1E1E.toInt(), // Charcoal
        0xFFE03131.toInt(), // Red
        0xFF2F9E44.toInt(), // Green
        0xFF1971C2.toInt(), // Blue
        0xFFF08C00.toInt(), // Orange
        0xFF6741D9.toInt(), // Purple
        0xFF0C8599.toInt(), // Teal
        0xFFF8F9FA.toInt()  // Chalk White (for dark mode)
    )

    val fillColors: List<Int> = listOf(
        0x00000000,          // Transparent
        0xFFFFC9C9.toInt(),  // Soft Red
        0xFFB2F2BB.toInt(),  // Soft Green
        0xFFA5D8FF.toInt(),  // Soft Blue
        0xFFFFEC99.toInt(),  // Soft Yellow
        0xFFD0BFFF.toInt(),  // Soft Purple
        0xFFE9ECEF.toInt()   // Soft Gray
    )

    val strokeWidths: List<Float> = listOf(2f, 4f, 7f, 12f)

    fun colorIntToHex(color: Int): String {
        val alpha = (color ushr 24) and 0xFF
        if (alpha == 0) return "transparent"
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return String.format("#%02x%02x%02x", r, g, b)
    }

    fun hexToColorInt(hex: String, fallback: Int = 0xFF1E1E1E.toInt()): Int {
        val cleaned = hex.trim().lowercase()
        if (cleaned == "transparent" || cleaned.isEmpty()) return 0x00000000
        val digits = cleaned.removePrefix("#")
        return try {
            when (digits.length) {
                3 -> {
                    val r = digits[0].digitToInt(16) * 17
                    val g = digits[1].digitToInt(16) * 17
                    val b = digits[2].digitToInt(16) * 17
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                6 -> {
                    (0xFF shl 24) or digits.toInt(16)
                }
                8 -> {
                    val r = digits.substring(0, 2).toInt(16)
                    val g = digits.substring(2, 4).toInt(16)
                    val b = digits.substring(4, 6).toInt(16)
                    val a = digits.substring(6, 8).toInt(16)
                    (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }
}

fun newElementId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
