package com.excalidraw.android.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.excalidraw.android.R
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ViewportState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Renders Excalidraw-inspired sketch elements, images (with LRU decoded bitmap cache),
 * and Infinite/Page canvas background patterns onto an Android Canvas.
 */
class SketchRenderer(context: Context? = null) {

    val handDrawnTypeface: Typeface = run {
        if (context != null) {
            try {
                ResourcesCompat.getFont(context, R.font.virgil_regular) ?: Typeface.SANS_SERIF
            } catch (_: Exception) {
                Typeface.SANS_SERIF
            }
        } else {
            Typeface.SANS_SERIF
        }
    }

    /** Clean script/handwriting font with 100% Vietnamese + English glyph coverage (Mali). */
    val scriptTypeface: Typeface = run {
        if (context != null) {
            try {
                ResourcesCompat.getFont(context, R.font.mali_regular) ?: handDrawnTypeface
            } catch (_: Exception) {
                handDrawnTypeface
            }
        } else {
            handDrawnTypeface
        }
    }

    private fun typefaceFor(fontStyle: com.excalidraw.android.model.TextFontStyle): Typeface = when (fontStyle) {
        com.excalidraw.android.model.TextFontStyle.SCRIPT -> scriptTypeface
        com.excalidraw.android.model.TextFontStyle.VIRGIL -> handDrawnTypeface
    }

    /** Caches decoded Bitmaps for SketchElement.Image to keep 120Hz S Pen rendering zero-lag. */
    private val imageCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = scriptTypeface
    }

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ExcalidrawPalette.ACCENT_INDIGO
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
    }

    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ExcalidrawPalette.ACCENT_INDIGO
    }

    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val reusablePath = Path()
    private val reusableRect = RectF()

    fun measureTextBounds(
        text: String,
        fontSize: Float,
        fontStyle: com.excalidraw.android.model.TextFontStyle = com.excalidraw.android.model.TextFontStyle.SCRIPT
    ): Pair<Float, Float> {
        textPaint.typeface = typefaceFor(fontStyle)
        textPaint.textSize = fontSize
        val lines = text.split("\n").ifEmpty { listOf("") }
        var maxWidth = 0f
        for (line in lines) {
            val w = textPaint.measureText(line.ifEmpty { " " })
            if (w > maxWidth) maxWidth = w
        }
        val lineHeight = fontSize * 1.25f
        return max(maxWidth + 8f, 24f) to max(lines.size * lineHeight, lineHeight)
    }

    /**
     * Renders either Infinite Mode or Page Mode background & pattern onto the live screen Canvas.
     */
    fun drawViewportBackground(
        canvas: Canvas,
        document: SketchDocument,
        viewport: ViewportState,
        viewWidth: Int,
        viewHeight: Int
    ) {
        val pattern = document.effectivePattern
        when (document.canvasMode) {
            CanvasMode.INFINITE -> {
                canvas.drawColor(document.backgroundColor)
                drawInfinitePattern(canvas, pattern, document.isDarkTheme, viewport, viewWidth, viewHeight)
            }

            CanvasMode.PAGE -> {
                val deskColor = if (document.isDarkTheme) {
                    ExcalidrawPalette.DARK_DESK_BG
                } else {
                    ExcalidrawPalette.LIGHT_DESK_BG
                }
                canvas.drawColor(deskColor)

                val visTopWorld = viewport.screenToWorldY(0f) - 120f
                val visBottomWorld = viewport.screenToWorldY(viewHeight.toFloat()) + 120f
                val totalPages = document.pageCount
                val pageLabelColor = if (document.isDarkTheme) {
                    Color.argb(145, 226, 232, 240)
                } else {
                    Color.argb(150, 71, 85, 105)
                }

                canvas.save()
                canvas.translate(viewport.offsetX, viewport.offsetY)
                canvas.scale(viewport.zoom, viewport.zoom)

                for (pageIdx in 0 until totalPages) {
                    val topY = document.pageTopY(pageIdx)
                    if (topY + document.pageHeight < visTopWorld || topY > visBottomWorld) continue

                    canvas.save()
                    canvas.translate(0f, topY)
                    drawPageSheetWorld(
                        canvas = canvas,
                        pageWidth = document.pageWidth,
                        pageHeight = document.pageHeight,
                        backgroundColor = document.backgroundColor,
                        isDarkTheme = document.isDarkTheme,
                        pattern = pattern,
                        drawShadow = true
                    )

                    // Draw non-active visible pages' layers directly (active page uses 3-tier LayerCacheManager)
                    if (pageIdx != document.currentPageIndex && pageIdx < document.pages.size) {
                        val pageLayers = document.pages[pageIdx].layers.sortedBy { it.zIndex }
                        for (layer in pageLayers) {
                            if (!layer.isVisible || layer.opacity <= 0.004f) continue
                            for (el in layer.elements) {
                                drawElement(canvas, el, opacityMultiplier = layer.opacity)
                            }
                        }
                    }

                    // Subtle PDF page number label in bottom-right margin of sheet
                    textPaint.typeface = scriptTypeface
                    textPaint.color = pageLabelColor
                    textPaint.textSize = 20f
                    val label = "${pageIdx + 1} / $totalPages"
                    val labelW = textPaint.measureText(label)
                    canvas.drawText(label, document.pageWidth - labelW - 18f, document.pageHeight - 14f, textPaint)

                    canvas.restore()
                }
                canvas.restore()
            }
        }
    }

    /**
     * Draws a Page sheet in world coordinates (0, 0, pageWidth, pageHeight) with its chosen pattern.
     * Shared between live canvas rendering and PNG export in Page Mode.
     */
    fun drawPageSheetWorld(
        canvas: Canvas,
        pageWidth: Float,
        pageHeight: Float,
        backgroundColor: Int,
        isDarkTheme: Boolean,
        pattern: CanvasPattern,
        drawShadow: Boolean
    ) {
        if (drawShadow) {
            pageShadowPaint.color = if (isDarkTheme) Color.argb(110, 0, 0, 0) else Color.argb(38, 15, 23, 42)
            reusableRect.set(8f, 12f, pageWidth + 8f, pageHeight + 12f)
            canvas.drawRoundRect(reusableRect, 8f, 8f, pageShadowPaint)
        }

        // Paper sheet fill
        fillPaint.color = backgroundColor
        fillPaint.alpha = 255
        reusableRect.set(0f, 0f, pageWidth, pageHeight)
        canvas.drawRoundRect(reusableRect, 4f, 4f, fillPaint)

        // Clipped paper pattern
        canvas.save()
        canvas.clipRect(0f, 0f, pageWidth, pageHeight)
        drawPagePatternWorld(canvas, pageWidth, pageHeight, isDarkTheme, pattern)
        canvas.restore()

        // Crisp paper edge border
        pageBorderPaint.color = if (isDarkTheme) Color.argb(70, 255, 255, 255) else Color.argb(55, 100, 116, 139)
        pageBorderPaint.strokeWidth = 1.5f
        reusableRect.set(0f, 0f, pageWidth, pageHeight)
        canvas.drawRoundRect(reusableRect, 4f, 4f, pageBorderPaint)
    }

    private var patternBuf = FloatArray(4096)

    private fun ensurePatternBuf(needed: Int): FloatArray {
        if (patternBuf.size < needed) {
            patternBuf = FloatArray(max(needed, patternBuf.size * 2))
        }
        return patternBuf
    }

    private fun drawInfinitePattern(
        canvas: Canvas,
        pattern: CanvasPattern,
        isDarkTheme: Boolean,
        viewport: ViewportState,
        viewWidth: Int,
        viewHeight: Int
    ) {
        val safePattern = pattern.coerceFor(CanvasMode.INFINITE)
        if (safePattern == CanvasPattern.BLANK) return

        val baseSpacing = 36f
        val step = baseSpacing * viewport.zoom
        if (step < 12f) return

        val startX = ((viewport.offsetX % step) + step) % step
        val startY = ((viewport.offsetY % step) + step) % step

        when (safePattern) {
            CanvasPattern.DOTTED -> {
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.ROUND
                val radius = max(1.2f, min(2.3f, viewport.zoom * 1.4f))
                patternPaint.strokeWidth = radius * 2f
                patternPaint.color = if (isDarkTheme) Color.argb(44, 255, 255, 255) else Color.argb(42, 30, 30, 30)
                val cols = ((viewWidth - startX) / step).toInt() + 1
                val rows = ((viewHeight - startY) / step).toInt() + 1
                if (cols <= 0 || rows <= 0) return
                val buf = ensurePatternBuf(cols * rows * 2 + 8)
                var count = 0
                var x = startX
                while (x < viewWidth) {
                    var y = startY
                    while (y < viewHeight) {
                        buf[count++] = x
                        buf[count++] = y
                        y += step
                    }
                    x += step
                }
                if (count > 0) canvas.drawPoints(buf, 0, count, patternPaint)
            }

            CanvasPattern.SQUARE -> {
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.BUTT
                patternPaint.strokeWidth = 1f
                patternPaint.color = if (isDarkTheme) Color.argb(26, 255, 255, 255) else Color.argb(28, 30, 41, 59)
                val cols = ((viewWidth - startX) / step).toInt() + 1
                val rows = ((viewHeight - startY) / step).toInt() + 1
                val buf = ensurePatternBuf((max(0, cols) + max(0, rows)) * 4 + 16)
                var count = 0
                val vw = viewWidth.toFloat()
                val vh = viewHeight.toFloat()
                var x = startX
                while (x < viewWidth) {
                    buf[count++] = x
                    buf[count++] = 0f
                    buf[count++] = x
                    buf[count++] = vh
                    x += step
                }
                var y = startY
                while (y < viewHeight) {
                    buf[count++] = 0f
                    buf[count++] = y
                    buf[count++] = vw
                    buf[count++] = y
                    y += step
                }
                if (count > 0) canvas.drawLines(buf, 0, count, patternPaint)
            }

            CanvasPattern.LINES, CanvasPattern.BLANK -> Unit
        }
    }

    private fun drawPagePatternWorld(
        canvas: Canvas,
        pageWidth: Float,
        pageHeight: Float,
        isDarkTheme: Boolean,
        pattern: CanvasPattern
    ) {
        when (pattern) {
            CanvasPattern.BLANK -> Unit

            CanvasPattern.DOTTED -> {
                val spacing = 32f
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.ROUND
                patternPaint.strokeWidth = 3.6f
                patternPaint.color = if (isDarkTheme) Color.argb(56, 255, 255, 255) else Color.argb(52, 30, 41, 59)
                val cols = ((pageWidth - 8f) / spacing).toInt() + 1
                val rows = ((pageHeight - 8f) / spacing).toInt() + 1
                if (cols <= 0 || rows <= 0) return
                val buf = ensurePatternBuf(cols * rows * 2 + 8)
                var count = 0
                var x = spacing
                while (x < pageWidth - 8f) {
                    var y = spacing
                    while (y < pageHeight - 8f) {
                        buf[count++] = x
                        buf[count++] = y
                        y += spacing
                    }
                    x += spacing
                }
                if (count > 0) canvas.drawPoints(buf, 0, count, patternPaint)
            }

            CanvasPattern.SQUARE -> {
                val spacing = 32f
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.BUTT
                patternPaint.strokeWidth = 1f
                patternPaint.color = if (isDarkTheme) Color.argb(32, 255, 255, 255) else Color.argb(34, 51, 65, 85)
                val cols = (pageWidth / spacing).toInt() + 1
                val rows = (pageHeight / spacing).toInt() + 1
                val buf = ensurePatternBuf((max(0, cols) + max(0, rows)) * 4 + 16)
                var count = 0
                var x = spacing
                while (x < pageWidth) {
                    buf[count++] = x
                    buf[count++] = 0f
                    buf[count++] = x
                    buf[count++] = pageHeight
                    x += spacing
                }
                var y = spacing
                while (y < pageHeight) {
                    buf[count++] = 0f
                    buf[count++] = y
                    buf[count++] = pageWidth
                    buf[count++] = y
                    y += spacing
                }
                if (count > 0) canvas.drawLines(buf, 0, count, patternPaint)
            }

            CanvasPattern.LINES -> {
                val spacing = 38f
                val topMargin = 76f
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.BUTT
                patternPaint.strokeWidth = 1.15f
                patternPaint.color = if (isDarkTheme) Color.argb(42, 255, 255, 255) else Color.argb(44, 59, 130, 246)
                val rows = ((pageHeight - 16f - topMargin) / spacing).toInt() + 2
                val buf = ensurePatternBuf(max(1, rows) * 4 + 8)
                var count = 0
                var y = topMargin
                while (y < pageHeight - 16f) {
                    buf[count++] = 0f
                    buf[count++] = y
                    buf[count++] = pageWidth
                    buf[count++] = y
                    y += spacing
                }
                if (count > 0) canvas.drawLines(buf, 0, count, patternPaint)
                // Subtle notebook left margin line
                patternPaint.color = if (isDarkTheme) Color.argb(48, 248, 113, 113) else Color.argb(52, 239, 68, 68)
                canvas.drawLine(72f, 0f, 72f, pageHeight, patternPaint)
            }
        }
    }

    fun drawElement(
        canvas: Canvas,
        element: SketchElement,
        opacityMultiplier: Float = 1f,
        isDimmedForErase: Boolean = false
    ) {
        val effectiveOpacity = (element.opacity * opacityMultiplier * if (isDimmedForErase) 0.25f else 1f)
            .coerceIn(0f, 1f)
        if (effectiveOpacity <= 0.004f) return

        when (element) {
            is SketchElement.FreeDraw -> drawFreeDraw(canvas, element, effectiveOpacity)
            is SketchElement.Shape -> drawShape(canvas, element, effectiveOpacity)
            is SketchElement.Linear -> drawLinear(canvas, element, effectiveOpacity)
            is SketchElement.Text -> drawText(canvas, element, effectiveOpacity)
            is SketchElement.Image -> drawImage(canvas, element, effectiveOpacity)
        }
    }

    private fun drawImage(
        canvas: Canvas,
        element: SketchElement.Image,
        effectiveOpacity: Float
    ) {
        val bmp = getOrDecodeBitmap(element) ?: return
        imagePaint.alpha = (effectiveOpacity * 255f).toInt()
        reusableRect.set(element.x, element.y, element.x + element.width, element.y + element.height)
        canvas.drawBitmap(bmp, null, reusableRect, imagePaint)
    }

    private fun getOrDecodeBitmap(element: SketchElement.Image): Bitmap? {
        imageCache.get(element.id)?.let { cached ->
            if (!cached.isRecycled) return cached
        }
        return runCatching {
            val bytes = Base64.decode(element.imageDataBase64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            imageCache.put(element.id, bmp)
            bmp
        }.getOrNull()
    }

    /** Pre-built quantized-width path buckets for O(1) FreeDraw replay in RenderNodes & live ink. */
    class FreeDrawPathBucket(
        var strokeWidth: Float = 0f,
        val path: Path = Path()
    )

    /**
     * O(1) incremental live stroke builder: appends each incoming S Pen sample directly onto
     * pooled Path buckets so onDraw never re-iterates past stroke points during ACTION_MOVE.
     */
    class LiveStrokePathBuilder {
        val buckets = ArrayList<FreeDrawPathBucket>(16)
        var activeBucketCount: Int = 0
            private set
        var pointCount: Int = 0
            private set
        var firstX: Float = 0f
            private set
        var firstY: Float = 0f
            private set
        var firstPressure: Float = 0.5f
            private set
        var prevX: Float = 0f
            private set
        var prevY: Float = 0f
            private set
        var prevMidX: Float = 0f
            private set
        var prevMidY: Float = 0f
            private set
        var smoothedPressure: Float = 0.5f
            private set
        private var currentBucketWidth: Float = -1f

        fun clear() {
            activeBucketCount = 0
            pointCount = 0
            currentBucketWidth = -1f
        }

        fun start(x: Float, y: Float, pressure: Float) {
            activeBucketCount = 0
            pointCount = 1
            firstX = x
            firstY = y
            firstPressure = pressure
            prevX = x
            prevY = y
            prevMidX = x
            prevMidY = y
            smoothedPressure = pressure
            currentBucketWidth = -1f
        }

        fun addPoint(x: Float, y: Float, pressure: Float, baseStrokeWidth: Float) {
            if (pointCount == 0) {
                start(x, y, pressure)
                return
            }
            val midX = (prevX + x) * 0.5f
            val midY = (prevY + y) * 0.5f
            smoothedPressure = smoothedPressure * 0.68f + pressure * 0.32f
            val rawW = max(1f, baseStrokeWidth * (0.45f + smoothedPressure.coerceIn(0.05f, 1f) * 0.95f))
            val quantizedW = kotlin.math.round(rawW * 3f) / 3f

            if (activeBucketCount == 0 || quantizedW != currentBucketWidth) {
                val bucket = obtainBucket(activeBucketCount)
                bucket.strokeWidth = quantizedW
                bucket.path.reset()
                bucket.path.moveTo(prevMidX, prevMidY)
                bucket.path.quadTo(prevX, prevY, midX, midY)
                activeBucketCount++
                currentBucketWidth = quantizedW
            } else {
                buckets[activeBucketCount - 1].path.quadTo(prevX, prevY, midX, midY)
            }

            prevX = x
            prevY = y
            prevMidX = midX
            prevMidY = midY
            pointCount++
        }

        private fun obtainBucket(index: Int): FreeDrawPathBucket {
            if (index < buckets.size) return buckets[index]
            val created = FreeDrawPathBucket()
            buckets.add(created)
            return created
        }
    }

    /**
     * Caches pre-built Filled Ribbon Paths keyed by element ID.
     * Each committed FreeDraw stroke renders in ONE single GPU drawPath() call with continuous
     * step-free width transitions and smooth semicircular caps (Procreate / Perfect Freehand style).
     */
    private val freeDrawRibbonCache = object : LruCache<String, Path>(512) {}

    fun drawLiveStrokeBuilder(
        canvas: Canvas,
        builder: LiveStrokePathBuilder,
        strokeColor: Int,
        strokeWidth: Float,
        opacity: Float
    ) {
        if (builder.pointCount <= 0) return
        val alpha = (opacity.coerceIn(0f, 1f) * 255f).toInt()
        strokePaint.pathEffect = null
        strokePaint.color = strokeColor
        strokePaint.alpha = alpha
        fillPaint.color = strokeColor
        fillPaint.alpha = alpha

        if (builder.pointCount == 1) {
            val r = (strokeWidth * pressureScale(builder.firstPressure)) * 0.5f
            canvas.drawCircle(builder.firstX, builder.firstY, max(r, 0.8f), fillPaint)
            return
        }

        val count = builder.activeBucketCount
        for (i in 0 until count) {
            val b = builder.buckets[i]
            strokePaint.strokeWidth = b.strokeWidth
            canvas.drawPath(b.path, strokePaint)
        }
        strokePaint.strokeWidth = max(1f, strokeWidth * pressureScale(builder.smoothedPressure))
        canvas.drawLine(builder.prevMidX, builder.prevMidY, builder.prevX, builder.prevY, strokePaint)
    }

    fun drawLiveFreeDraw(
        canvas: Canvas,
        worldPoints: List<SketchPoint>,
        strokeColor: Int,
        strokeWidth: Float,
        opacity: Float
    ) {
        if (worldPoints.isEmpty()) return
        val alpha = (opacity.coerceIn(0f, 1f) * 255f).toInt()
        drawPressureStrokeBatched(
            canvas = canvas,
            points = worldPoints,
            offsetX = 0f,
            offsetY = 0f,
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
            alpha = alpha
        )
    }

    fun drawSelectionBox(canvas: Canvas, element: SketchElement, zoom: Float) {
        val b = element.boundingBox().expanded(8f / zoom)
        selectionPaint.strokeWidth = 2f / zoom
        selectionPaint.pathEffect = DashPathEffect(floatArrayOf(10f / zoom, 6f / zoom), 0f)
        reusableRect.set(b.left, b.top, b.right, b.bottom)
        canvas.drawRoundRect(reusableRect, 6f / zoom, 6f / zoom, selectionPaint)

        // Draw bottom-right resize knob for Image and Shape elements
        if (element is SketchElement.Image || element is SketchElement.Shape) {
            val r = 9f / zoom
            handleStrokePaint.strokeWidth = 2.4f / zoom
            canvas.drawCircle(b.right, b.bottom, r, handleFillPaint)
            canvas.drawCircle(b.right, b.bottom, r, handleStrokePaint)
        }
    }

    private fun drawFreeDraw(
        canvas: Canvas,
        element: SketchElement.FreeDraw,
        effectiveOpacity: Float
    ) {
        val pts = element.points
        if (pts.isEmpty()) return
        val alpha = (effectiveOpacity * 255f).toInt()
        fillPaint.color = element.strokeColor
        fillPaint.alpha = alpha

        if (pts.size == 1) {
            val r = (element.strokeWidth * pressureScale(pts[0].pressure)) * 0.5f
            canvas.drawCircle(element.x + pts[0].x, element.y + pts[0].y, max(r, 0.8f), fillPaint)
            return
        }

        val cacheKey = "${element.id}:${pts.size}:${element.strokeWidth}"
        val ribbon = freeDrawRibbonCache.get(cacheKey) ?: buildRibbonPath(pts, element.strokeWidth).also {
            freeDrawRibbonCache.put(cacheKey, it)
        }

        canvas.save()
        canvas.translate(element.x, element.y)
        canvas.drawPath(ribbon, fillPaint)
        canvas.restore()
    }

    /**
     * Constructs a closed, continuous variable-width Filled Ribbon Path (CCW winding) with
     * midpoint quadratic left/right edges, exact semicircular start/end caps, and rounded CCW
     * joint circles at sharp corners so strokes have zero thickness stair-stepping or spikes.
     */
    private fun buildRibbonPath(
        points: List<SketchPoint>,
        strokeWidth: Float
    ): Path {
        val path = Path()
        path.fillType = Path.FillType.WINDING

        // Deduplicate sub-pixel identical consecutive points so tangents stay stable
        val clean = ArrayList<SketchPoint>(points.size)
        clean.add(points[0])
        for (i in 1 until points.size) {
            val prev = clean.last()
            val cur = points[i]
            if (hypot(cur.x - prev.x, cur.y - prev.y) >= 0.15f) {
                clean.add(cur)
            }
        }

        val n = clean.size
        if (n == 1) {
            val r = max(0.5f, strokeWidth * 0.5f * pressureScale(clean[0].pressure))
            path.addCircle(clean[0].x, clean[0].y, r, Path.Direction.CCW)
            return path
        }

        val radii = FloatArray(n)
        val tx = FloatArray(n)
        val ty = FloatArray(n)
        val sharpJoint = BooleanArray(n)

        var smoothedP = clean[0].pressure
        for (i in 0 until n) {
            smoothedP = if (i == 0) clean[0].pressure else smoothedP * 0.60f + clean[i].pressure * 0.40f
            radii[i] = max(0.5f, strokeWidth * 0.5f * pressureScale(smoothedP))
        }

        for (i in 0 until n) {
            when (i) {
                0 -> {
                    val dx = clean[1].x - clean[0].x
                    val dy = clean[1].y - clean[0].y
                    val len = max(1e-4f, hypot(dx, dy))
                    tx[0] = dx / len
                    ty[0] = dy / len
                }
                n - 1 -> {
                    val dx = clean[n - 1].x - clean[n - 2].x
                    val dy = clean[n - 1].y - clean[n - 2].y
                    val len = max(1e-4f, hypot(dx, dy))
                    tx[i] = dx / len
                    ty[i] = dy / len
                }
                else -> {
                    val d1x = clean[i].x - clean[i - 1].x
                    val d1y = clean[i].y - clean[i - 1].y
                    val l1 = max(1e-4f, hypot(d1x, d1y))
                    val u1x = d1x / l1
                    val u1y = d1y / l1

                    val d2x = clean[i + 1].x - clean[i].x
                    val d2y = clean[i + 1].y - clean[i].y
                    val l2 = max(1e-4f, hypot(d2x, d2y))
                    val u2x = d2x / l2
                    val u2y = d2y / l2

                    val dot = u1x * u2x + u1y * u2y
                    if (dot < 0.30f) sharpJoint[i] = true

                    val sx = u1x + u2x
                    val sy = u1y + u2y
                    val sl = hypot(sx, sy)
                    if (sl > 0.18f) {
                        tx[i] = sx / sl
                        ty[i] = sy / sl
                    } else {
                        tx[i] = u2x
                        ty[i] = u2y
                    }
                }
            }
        }

        val lx = FloatArray(n)
        val ly = FloatArray(n)
        val rx = FloatArray(n)
        val ry = FloatArray(n)
        for (i in 0 until n) {
            val nx = -ty[i] * radii[i]
            val ny = tx[i] * radii[i]
            lx[i] = clean[i].x + nx
            ly[i] = clean[i].y + ny
            rx[i] = clean[i].x - nx
            ry[i] = clean[i].y - ny
        }

        // 1. Forward along left outline (midpoint quadratic curves)
        path.moveTo(lx[0], ly[0])
        if (n == 2) {
            path.lineTo(lx[1], ly[1])
        } else {
            path.lineTo((lx[0] + lx[1]) * 0.5f, (ly[0] + ly[1]) * 0.5f)
            for (i in 1 until n - 1) {
                val mx = (lx[i] + lx[i + 1]) * 0.5f
                val my = (ly[i] + ly[i + 1]) * 0.5f
                path.quadTo(lx[i], ly[i], mx, my)
            }
            path.lineTo(lx[n - 1], ly[n - 1])
        }

        // 2. End semicircular cap (CCW sweep -180 deg from Left around tip to Right)
        val rEnd = radii[n - 1]
        val endDeg = Math.toDegrees(atan2(ty[n - 1].toDouble(), tx[n - 1].toDouble())).toFloat()
        reusableRect.set(clean[n - 1].x - rEnd, clean[n - 1].y - rEnd, clean[n - 1].x + rEnd, clean[n - 1].y + rEnd)
        path.arcTo(reusableRect, endDeg + 90f, -180f, false)

        // 3. Backward along right outline (midpoint quadratic curves)
        if (n == 2) {
            path.lineTo(rx[0], ry[0])
        } else {
            path.lineTo((rx[n - 1] + rx[n - 2]) * 0.5f, (ry[n - 1] + ry[n - 2]) * 0.5f)
            for (i in (n - 2) downTo 1) {
                val mx = (rx[i] + rx[i - 1]) * 0.5f
                val my = (ry[i] + ry[i - 1]) * 0.5f
                path.quadTo(rx[i], ry[i], mx, my)
            }
            path.lineTo(rx[0], ry[0])
        }

        // 4. Start semicircular cap (CCW sweep -180 deg from Right around back tip to Left)
        val rStart = radii[0]
        val startDeg = Math.toDegrees(atan2(ty[0].toDouble(), tx[0].toDouble())).toFloat()
        reusableRect.set(clean[0].x - rStart, clean[0].y - rStart, clean[0].x + rStart, clean[0].y + rStart)
        path.arcTo(reusableRect, startDeg - 90f, -180f, false)
        path.close()

        // 5. Rounded CCW joint circles at sharp bends prevent outer spikes or pinches
        for (i in 1 until n - 1) {
            if (sharpJoint[i]) {
                path.addCircle(clean[i].x, clean[i].y, radii[i], Path.Direction.CCW)
            }
        }

        return path
    }

    /**
     * Batches consecutive quadratic stroke segments sharing the same quantized width
     * into a single Path draw call (used when drawing uncached point lists).
     */
    private fun drawPressureStrokeBatched(
        canvas: Canvas,
        points: List<SketchPoint>,
        offsetX: Float,
        offsetY: Float,
        strokeColor: Int,
        strokeWidth: Float,
        alpha: Int
    ) {
        strokePaint.pathEffect = null
        strokePaint.color = strokeColor
        strokePaint.alpha = alpha
        fillPaint.color = strokeColor
        fillPaint.alpha = alpha

        if (points.size == 1) {
            val p = points[0]
            val r = (strokeWidth * pressureScale(p.pressure)) * 0.5f
            canvas.drawCircle(offsetX + p.x, offsetY + p.y, max(r, 0.8f), fillPaint)
            return
        }

        var prevX = offsetX + points[0].x
        var prevY = offsetY + points[0].y
        var prevMidX = prevX
        var prevMidY = prevY
        var smoothedP = points[0].pressure

        var batchWidth = -1f
        var hasBatchSegments = false
        reusablePath.reset()

        for (i in 1 until points.size) {
            val pt = points[i]
            val cx = offsetX + pt.x
            val cy = offsetY + pt.y
            val mx = (prevX + cx) * 0.5f
            val my = (prevY + cy) * 0.5f
            smoothedP = smoothedP * 0.65f + pt.pressure * 0.35f
            val rawW = max(1f, strokeWidth * pressureScale(smoothedP))
            val quantizedW = kotlin.math.round(rawW * 1.5f) / 1.5f

            if (!hasBatchSegments) {
                batchWidth = quantizedW
                reusablePath.reset()
                reusablePath.moveTo(prevMidX, prevMidY)
                reusablePath.quadTo(prevX, prevY, mx, my)
                hasBatchSegments = true
            } else if (quantizedW == batchWidth) {
                reusablePath.quadTo(prevX, prevY, mx, my)
            } else {
                strokePaint.strokeWidth = batchWidth
                canvas.drawPath(reusablePath, strokePaint)
                batchWidth = quantizedW
                reusablePath.reset()
                reusablePath.moveTo(prevMidX, prevMidY)
                reusablePath.quadTo(prevX, prevY, mx, my)
            }

            prevX = cx
            prevY = cy
            prevMidX = mx
            prevMidY = my
        }

        if (hasBatchSegments) {
            reusablePath.lineTo(prevX, prevY)
            strokePaint.strokeWidth = batchWidth
            canvas.drawPath(reusablePath, strokePaint)
        } else {
            strokePaint.strokeWidth = max(1f, strokeWidth * pressureScale(smoothedP))
            canvas.drawLine(prevMidX, prevMidY, prevX, prevY, strokePaint)
        }
    }

    private fun drawShape(
        canvas: Canvas,
        element: SketchElement.Shape,
        effectiveOpacity: Float
    ) {
        val norm = element.normalized()
        val l = norm.x
        val t = norm.y
        val r = norm.x + norm.width
        val b = norm.y + norm.height
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        val alpha = (effectiveOpacity * 255f).toInt()

        val hasFill = ((norm.fillColor ushr 24) and 0xFF) > 0 && norm.fillStyle != FillStyle.NONE
        if (hasFill) {
            val clipPath = Path()
            buildCleanShapePath(clipPath, norm.kind, l, t, r, b)
            when (norm.fillStyle) {
                FillStyle.SOLID -> {
                    fillPaint.color = norm.fillColor
                    fillPaint.alpha = alpha
                    canvas.drawPath(clipPath, fillPaint)
                }

                FillStyle.HACHURE -> {
                    canvas.save()
                    canvas.clipPath(clipPath)
                    strokePaint.color = norm.fillColor
                    strokePaint.alpha = alpha
                    strokePaint.strokeWidth = max(2f, norm.strokeWidth * 0.7f)
                    strokePaint.pathEffect = null
                    val spacing = max(10f, norm.strokeWidth * 3.5f)
                    val span = norm.width + norm.height
                    var offset = -norm.height
                    while (offset <= span) {
                        canvas.drawLine(l + offset, t, l + offset - norm.height, b, strokePaint)
                        offset += spacing
                    }
                    canvas.restore()
                }

                FillStyle.NONE -> Unit
            }
        }

        configureStrokePaint(norm.strokeColor, norm.strokeWidth, norm.strokeStyle, alpha)

        if (norm.roughness <= 0) {
            reusablePath.reset()
            buildCleanShapePath(reusablePath, norm.kind, l, t, r, b)
            canvas.drawPath(reusablePath, strokePaint)
        } else {
            val rng = Random(norm.seed)
            val jitter = min(4.5f, max(1.2f, min(norm.width, norm.height) * 0.018f)) * norm.roughness
            for (pass in 0 until 2) {
                val passScale = if (pass == 0) 1f else 0.7f
                when (norm.kind) {
                    ShapeKind.RECTANGLE -> {
                        drawRoughSegment(canvas, l, t, r, t, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, t, r, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, b, l, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, l, b, l, t, jitter * passScale, rng)
                    }

                    ShapeKind.TRIANGLE -> {
                        drawRoughSegment(canvas, cx, t, r, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, b, l, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, l, b, cx, t, jitter * passScale, rng)
                    }

                    ShapeKind.DIAMOND -> {
                        drawRoughSegment(canvas, cx, t, r, cy, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, cy, cx, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, cx, b, l, cy, jitter * passScale, rng)
                        drawRoughSegment(canvas, l, cy, cx, t, jitter * passScale, rng)
                    }

                    ShapeKind.ELLIPSE -> {
                        val rx = norm.width * 0.5f
                        val ry = norm.height * 0.5f
                        val jx = (rng.nextFloat() - 0.5f) * jitter * passScale * 1.4f
                        val jy = (rng.nextFloat() - 0.5f) * jitter * passScale * 1.4f
                        reusableRect.set(
                            cx - rx + jx,
                            cy - ry + jy,
                            cx + rx - jx * 0.6f,
                            cy + ry - jy * 0.6f
                        )
                        canvas.drawOval(reusableRect, strokePaint)
                    }
                }
            }
        }
    }

    private fun drawLinear(
        canvas: Canvas,
        element: SketchElement.Linear,
        effectiveOpacity: Float
    ) {
        val pts = element.points
        if (pts.size < 2) return
        val alpha = (effectiveOpacity * 255f).toInt()
        configureStrokePaint(element.strokeColor, element.strokeWidth, element.strokeStyle, alpha)

        val ox = element.x
        val oy = element.y
        val rng = Random(element.seed)

        for (i in 0 until pts.size - 1) {
            val x1 = ox + pts[i].x
            val y1 = oy + pts[i].y
            val x2 = ox + pts[i + 1].x
            val y2 = oy + pts[i + 1].y
            if (element.roughness > 0) {
                val len = hypot(x2 - x1, y2 - y1)
                val jitter = min(3.2f, max(0.8f, len * 0.012f)) * element.roughness
                drawRoughSegment(canvas, x1, y1, x2, y2, jitter, rng)
                drawRoughSegment(canvas, x1, y1, x2, y2, jitter * 0.65f, rng)
            } else {
                canvas.drawLine(x1, y1, x2, y2, strokePaint)
            }
        }

        if (element.isArrow) {
            strokePaint.pathEffect = null
            val pPrev = pts[pts.size - 2]
            val pLast = pts[pts.size - 1]
            val x1 = ox + pPrev.x
            val y1 = oy + pPrev.y
            val x2 = ox + pLast.x
            val y2 = oy + pLast.y
            val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            val headLen = max(16f, element.strokeWidth * 4.2f)
            val spread = Math.toRadians(28.0)

            val lx = x2 - (headLen * cos(angle - spread)).toFloat()
            val ly = y2 - (headLen * sin(angle - spread)).toFloat()
            val rx = x2 - (headLen * cos(angle + spread)).toFloat()
            val ry = y2 - (headLen * sin(angle + spread)).toFloat()

            canvas.drawLine(x2, y2, lx, ly, strokePaint)
            canvas.drawLine(x2, y2, rx, ry, strokePaint)
        }
    }

    private fun drawText(
        canvas: Canvas,
        element: SketchElement.Text,
        effectiveOpacity: Float
    ) {
        if (element.text.isEmpty()) return
        textPaint.typeface = typefaceFor(element.fontStyle)
        textPaint.color = element.strokeColor
        textPaint.alpha = (effectiveOpacity * 255f).toInt()
        textPaint.textSize = element.fontSize
        val lineHeight = element.fontSize * 1.25f
        val baselineOffset = -textPaint.fontMetrics.ascent
        val lines = element.text.split("\n")
        for (i in lines.indices) {
            canvas.drawText(
                lines[i],
                element.x,
                element.y + baselineOffset + i * lineHeight,
                textPaint
            )
        }
    }

    private fun buildCleanShapePath(
        path: Path,
        kind: ShapeKind,
        l: Float,
        t: Float,
        r: Float,
        b: Float
    ) {
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        when (kind) {
            ShapeKind.RECTANGLE -> {
                val radius = min(14f, min(r - l, b - t) * 0.14f)
                reusableRect.set(l, t, r, b)
                path.addRoundRect(reusableRect, radius, radius, Path.Direction.CW)
            }

            ShapeKind.ELLIPSE -> {
                reusableRect.set(l, t, r, b)
                path.addOval(reusableRect, Path.Direction.CW)
            }

            ShapeKind.TRIANGLE -> {
                path.moveTo(cx, t)
                path.lineTo(r, b)
                path.lineTo(l, b)
                path.close()
            }

            ShapeKind.DIAMOND -> {
                path.moveTo(cx, t)
                path.lineTo(r, cy)
                path.lineTo(cx, b)
                path.lineTo(l, cy)
                path.close()
            }
        }
    }

    private fun drawRoughSegment(
        canvas: Canvas,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        jitter: Float,
        rng: Random
    ) {
        val sx = x1 + (rng.nextFloat() - 0.5f) * jitter
        val sy = y1 + (rng.nextFloat() - 0.5f) * jitter
        val ex = x2 + (rng.nextFloat() - 0.5f) * jitter
        val ey = y2 + (rng.nextFloat() - 0.5f) * jitter
        val mx = (sx + ex) * 0.5f + (rng.nextFloat() - 0.5f) * jitter * 1.4f
        val my = (sy + ey) * 0.5f + (rng.nextFloat() - 0.5f) * jitter * 1.4f
        reusablePath.reset()
        reusablePath.moveTo(sx, sy)
        reusablePath.quadTo(mx, my, ex, ey)
        canvas.drawPath(reusablePath, strokePaint)
    }

    private fun configureStrokePaint(
        color: Int,
        width: Float,
        style: StrokeStyle,
        alpha: Int
    ) {
        strokePaint.color = color
        strokePaint.alpha = alpha
        strokePaint.strokeWidth = max(1f, width)
        strokePaint.pathEffect = when (style) {
            StrokeStyle.SOLID -> null
            StrokeStyle.DASHED -> DashPathEffect(floatArrayOf(width * 4f, width * 2.5f), 0f)
            StrokeStyle.DOTTED -> DashPathEffect(floatArrayOf(width * 0.8f, width * 2.2f), 0f)
        }
    }

    private fun pressureScale(pressure: Float): Float {
        val p = pressure.coerceIn(0.05f, 1.0f)
        return 0.45f + p * 1.15f
    }
}
