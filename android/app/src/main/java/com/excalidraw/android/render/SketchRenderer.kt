package com.excalidraw.android.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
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
                drawInfinitePattern(
                    canvas = canvas,
                    pattern = pattern,
                    isDarkTheme = document.isDarkTheme,
                    viewport = viewport,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                    patternSpacing = document.patternSpacing
                )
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
                        drawShadow = true,
                        patternSpacing = document.patternSpacing
                    )

                    // Draw non-active visible pages' layers directly (active page uses GPU LayerCacheManager)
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
        drawShadow: Boolean,
        patternSpacing: Float = SketchDocument.DEFAULT_PATTERN_SPACING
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
        drawPagePatternWorld(canvas, pageWidth, pageHeight, isDarkTheme, pattern, patternSpacing)
        canvas.restore()

        // Crisp paper edge border
        pageBorderPaint.color = if (isDarkTheme) Color.argb(70, 255, 255, 255) else Color.argb(55, 100, 116, 139)
        pageBorderPaint.strokeWidth = 1.5f
        reusableRect.set(0f, 0f, pageWidth, pageHeight)
        canvas.drawRoundRect(reusableRect, 4f, 4f, pageBorderPaint)
    }

    private data class PatternTileKey(
        val pattern: CanvasPattern,
        val spacingPx: Int,
        val isDarkTheme: Boolean,
        val isPageMode: Boolean
    )

    private data class PatternTile(
        val key: PatternTileKey,
        val bitmap: Bitmap,
        val shader: BitmapShader,
        val tileScale: Float,
        val spacing: Float
    )

    private var cachedPatternTile: PatternTile? = null
    private val patternShaderPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val patternShaderMatrix = Matrix()

    private fun getOrCreatePatternTile(
        pattern: CanvasPattern,
        spacing: Float,
        isDarkTheme: Boolean,
        isPageMode: Boolean
    ): PatternTile? {
        val spacingInt = spacing.coerceIn(
            SketchDocument.MIN_PATTERN_SPACING,
            SketchDocument.MAX_PATTERN_SPACING
        ).toInt()
        val key = PatternTileKey(pattern, spacingInt, isDarkTheme, isPageMode)
        cachedPatternTile?.let { existing ->
            if (existing.key == key && !existing.bitmap.isRecycled) return existing
        }

        // 2x supersampled repeating tile keeps dots & grid lines razor-sharp even when zoomed in
        val tileScale = 2f
        val tileW = if (pattern == CanvasPattern.LINES) 8 else max(8, (spacingInt * tileScale).toInt())
        val tileH = max(8, (spacingInt * tileScale).toInt())

        val bmp = runCatching {
            Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null

        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        when (pattern) {
            CanvasPattern.DOTTED -> {
                p.style = Paint.Style.FILL
                p.color = if (isPageMode) {
                    if (isDarkTheme) Color.argb(56, 255, 255, 255) else Color.argb(52, 30, 41, 59)
                } else {
                    if (isDarkTheme) Color.argb(46, 255, 255, 255) else Color.argb(44, 30, 30, 30)
                }
                val radiusWorld = if (isPageMode) {
                    max(1.6f, min(2.7f, spacingInt * 0.048f))
                } else {
                    max(1.35f, min(2.4f, 1.2f + spacingInt * 0.015f))
                }
                c.drawCircle(tileW * 0.5f, tileH * 0.5f, radiusWorld * tileScale, p)
            }

            CanvasPattern.SQUARE -> {
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.BUTT
                p.strokeWidth = 1f * tileScale
                p.color = if (isPageMode) {
                    if (isDarkTheme) Color.argb(32, 255, 255, 255) else Color.argb(34, 51, 65, 85)
                } else {
                    if (isDarkTheme) Color.argb(26, 255, 255, 255) else Color.argb(28, 30, 41, 59)
                }
                val half = p.strokeWidth * 0.5f
                c.drawLine(half, 0f, half, tileH.toFloat(), p)
                c.drawLine(0f, half, tileW.toFloat(), half, p)
            }

            CanvasPattern.LINES -> {
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.BUTT
                p.strokeWidth = 1.15f * tileScale
                p.color = if (isDarkTheme) Color.argb(42, 255, 255, 255) else Color.argb(44, 59, 130, 246)
                val half = p.strokeWidth * 0.5f
                c.drawLine(0f, half, tileW.toFloat(), half, p)
            }

            CanvasPattern.BLANK -> {
                bmp.recycle()
                return null
            }
        }

        val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val created = PatternTile(key, bmp, shader, tileScale, spacingInt.toFloat())
        cachedPatternTile = created
        return created
    }

    private fun drawInfinitePattern(
        canvas: Canvas,
        pattern: CanvasPattern,
        isDarkTheme: Boolean,
        viewport: ViewportState,
        viewWidth: Int,
        viewHeight: Int,
        patternSpacing: Float
    ) {
        val safePattern = pattern.coerceFor(CanvasMode.INFINITE)
        if (safePattern == CanvasPattern.BLANK) return

        val baseSpacing = patternSpacing.coerceIn(SketchDocument.MIN_PATTERN_SPACING, SketchDocument.MAX_PATTERN_SPACING)
        val step = baseSpacing * viewport.zoom
        if (step < 12f) return

        val tile = getOrCreatePatternTile(safePattern, baseSpacing, isDarkTheme, isPageMode = false) ?: return
        val invScale = viewport.zoom / tile.tileScale
        patternShaderMatrix.reset()
        patternShaderMatrix.setScale(invScale, invScale)
        if (safePattern == CanvasPattern.DOTTED) {
            patternShaderMatrix.postTranslate(
                viewport.offsetX - step * 0.5f,
                viewport.offsetY - step * 0.5f
            )
        } else {
            patternShaderMatrix.postTranslate(viewport.offsetX, viewport.offsetY)
        }
        tile.shader.setLocalMatrix(patternShaderMatrix)
        patternShaderPaint.shader = tile.shader
        canvas.drawRect(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat(), patternShaderPaint)
    }

    private fun drawPagePatternWorld(
        canvas: Canvas,
        pageWidth: Float,
        pageHeight: Float,
        isDarkTheme: Boolean,
        pattern: CanvasPattern,
        patternSpacing: Float
    ) {
        if (pattern == CanvasPattern.BLANK) return
        val spacing = patternSpacing.coerceIn(SketchDocument.MIN_PATTERN_SPACING, SketchDocument.MAX_PATTERN_SPACING)
        val tile = getOrCreatePatternTile(pattern, spacing, isDarkTheme, isPageMode = true) ?: return
        val invScale = 1f / tile.tileScale

        when (pattern) {
            CanvasPattern.BLANK -> Unit

            CanvasPattern.DOTTED -> {
                patternShaderMatrix.reset()
                patternShaderMatrix.setScale(invScale, invScale)
                // Center tile dot lands cleanly at (spacing, spacing), (2*spacing, spacing)...
                patternShaderMatrix.postTranslate(tile.spacing * 0.5f, tile.spacing * 0.5f)
                tile.shader.setLocalMatrix(patternShaderMatrix)
                patternShaderPaint.shader = tile.shader
                val inset = tile.spacing * 0.5f
                if (pageWidth - 8f > inset && pageHeight - 8f > inset) {
                    canvas.drawRect(inset, inset, pageWidth - 8f, pageHeight - 8f, patternShaderPaint)
                }
            }

            CanvasPattern.SQUARE -> {
                patternShaderMatrix.reset()
                patternShaderMatrix.setScale(invScale, invScale)
                tile.shader.setLocalMatrix(patternShaderMatrix)
                patternShaderPaint.shader = tile.shader
                canvas.drawRect(0f, 0f, pageWidth, pageHeight, patternShaderPaint)
            }

            CanvasPattern.LINES -> {
                val topMargin = max(56f, tile.spacing * 2f)
                patternShaderMatrix.reset()
                patternShaderMatrix.setScale(invScale, invScale)
                patternShaderMatrix.postTranslate(0f, topMargin)
                tile.shader.setLocalMatrix(patternShaderMatrix)
                patternShaderPaint.shader = tile.shader
                if (pageHeight - 16f > topMargin) {
                    canvas.drawRect(0f, topMargin, pageWidth, pageHeight - 16f, patternShaderPaint)
                }
                // Subtle notebook left margin line
                patternPaint.style = Paint.Style.STROKE
                patternPaint.strokeCap = Paint.Cap.BUTT
                patternPaint.strokeWidth = 1.15f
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
        val path: Path = Path(),
        var segmentCount: Int = 0
    )

    /**
     * O(1) incremental live stroke builder: appends each incoming S Pen sample onto pooled Path
     * buckets capped at 24 segments each so completed buckets stay immutable in Skia's GPU cache
     * (preventing O(N^2) per-frame path re-tessellation on long strokes).
     */
    class LiveStrokePathBuilder {
        private companion object {
            const val MAX_SEGMENTS_PER_BUCKET = 24
        }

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
            // Heavy EMA + width hysteresis prevents 240Hz Wacom pressure noise from splitting 1 stroke into 60 tiny Paths
            smoothedPressure = smoothedPressure * 0.82f + pressure * 0.18f
            val rawW = max(1f, baseStrokeWidth * unifiedPressureScale(smoothedPressure))
            val widthHysteresis = max(0.85f, baseStrokeWidth * 0.16f)

            val curBucket = if (activeBucketCount > 0) buckets[activeBucketCount - 1] else null
            val widthChanged = curBucket == null || kotlin.math.abs(rawW - currentBucketWidth) >= widthHysteresis
            if (curBucket == null || widthChanged || curBucket.segmentCount >= MAX_SEGMENTS_PER_BUCKET) {
                val chosenW = if (widthChanged) kotlin.math.round(rawW * 2f) / 2f else currentBucketWidth
                val bucket = obtainBucket(activeBucketCount)
                bucket.strokeWidth = chosenW
                bucket.segmentCount = 1
                bucket.path.reset()
                bucket.path.moveTo(prevMidX, prevMidY)
                bucket.path.quadTo(prevX, prevY, midX, midY)
                activeBucketCount++
                currentBucketWidth = chosenW
            } else {
                curBucket.path.quadTo(prevX, prevY, midX, midY)
                curBucket.segmentCount++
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

    /** Caches pre-built FreeDraw Path buckets keyed by element ID so RenderNode re-records take < 0.2ms. */
    private val freeDrawPathCache = object : LruCache<String, List<FreeDrawPathBucket>>(512) {}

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
        strokePaint.pathEffect = null
        strokePaint.color = element.strokeColor
        strokePaint.alpha = alpha
        fillPaint.color = element.strokeColor
        fillPaint.alpha = alpha

        if (pts.size == 1) {
            val r = (element.strokeWidth * pressureScale(pts[0].pressure)) * 0.5f
            canvas.drawCircle(element.x + pts[0].x, element.y + pts[0].y, max(r, 0.8f), fillPaint)
            return
        }

        val cacheKey = "${element.id}:${pts.size}:${element.strokeWidth}:${element.width.toInt()}x${element.height.toInt()}"
        val buckets = freeDrawPathCache.get(cacheKey) ?: buildFreeDrawBuckets(pts, element.strokeWidth).also {
            freeDrawPathCache.put(cacheKey, it)
        }

        canvas.save()
        canvas.translate(element.x, element.y)
        for (i in buckets.indices) {
            val b = buckets[i]
            strokePaint.strokeWidth = b.strokeWidth
            canvas.drawPath(b.path, strokePaint)
        }
        canvas.restore()
    }

    private fun buildFreeDrawBuckets(
        points: List<SketchPoint>,
        strokeWidth: Float
    ): List<FreeDrawPathBucket> {
        val result = ArrayList<FreeDrawPathBucket>(4)
        var prevX = points[0].x
        var prevY = points[0].y
        var prevMidX = prevX
        var prevMidY = prevY
        var smoothedP = points[0].pressure
        val widthHysteresis = max(0.85f, strokeWidth * 0.16f)
        var currentBucket: FreeDrawPathBucket? = null

        for (i in 1 until points.size) {
            val pt = points[i]
            val cx = pt.x
            val cy = pt.y
            val mx = (prevX + cx) * 0.5f
            val my = (prevY + cy) * 0.5f
            smoothedP = smoothedP * 0.82f + pt.pressure * 0.18f
            val rawW = max(1f, strokeWidth * pressureScale(smoothedP))

            val cur = currentBucket
            if (cur == null || kotlin.math.abs(rawW - cur.strokeWidth) >= widthHysteresis) {
                val chosenW = kotlin.math.round(rawW * 2f) / 2f
                val p = Path()
                p.moveTo(prevMidX, prevMidY)
                p.quadTo(prevX, prevY, mx, my)
                val next = FreeDrawPathBucket(chosenW, p)
                result.add(next)
                currentBucket = next
            } else {
                cur.path.quadTo(prevX, prevY, mx, my)
            }

            prevX = cx
            prevY = cy
            prevMidX = mx
            prevMidY = my
        }
        currentBucket?.path?.lineTo(prevX, prevY)
        return result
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
        val widthHysteresis = max(0.85f, strokeWidth * 0.16f)

        var batchWidth = -1f
        var hasBatchSegments = false
        reusablePath.reset()

        for (i in 1 until points.size) {
            val pt = points[i]
            val cx = offsetX + pt.x
            val cy = offsetY + pt.y
            val mx = (prevX + cx) * 0.5f
            val my = (prevY + cy) * 0.5f
            smoothedP = smoothedP * 0.82f + pt.pressure * 0.18f
            val rawW = max(1f, strokeWidth * pressureScale(smoothedP))

            if (!hasBatchSegments) {
                batchWidth = kotlin.math.round(rawW * 2f) / 2f
                reusablePath.reset()
                reusablePath.moveTo(prevMidX, prevMidY)
                reusablePath.quadTo(prevX, prevY, mx, my)
                hasBatchSegments = true
            } else if (kotlin.math.abs(rawW - batchWidth) < widthHysteresis) {
                reusablePath.quadTo(prevX, prevY, mx, my)
            } else {
                strokePaint.strokeWidth = batchWidth
                canvas.drawPath(reusablePath, strokePaint)
                batchWidth = kotlin.math.round(rawW * 2f) / 2f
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

    private fun pressureScale(pressure: Float): Float = unifiedPressureScale(pressure)

    companion object {
        internal fun unifiedPressureScale(pressure: Float): Float {
            val p = pressure.coerceIn(0.05f, 1.0f)
            return 0.65f + p * 0.70f
        }
    }
}
