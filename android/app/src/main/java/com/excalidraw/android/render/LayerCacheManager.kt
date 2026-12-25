package com.excalidraw.android.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.ViewportState
import kotlin.math.max
import kotlin.math.min

/**
 * 4-tier offscreen Bitmap caching engine for locked 120Hz S Pen drawing:
 *
 * Tiers:
 * 0. [backgroundBitmap]: Infinite/Page background, dot/line/grid pattern, paper shadows & non-active pages.
 *    Rebuilt ONLY when viewport, mode, pattern, theme, page size, or non-active pages change.
 * 1. [belowActiveBitmap]: Composite of all visible layers strictly below activeLayer (zIndex < active).
 * 2. [activeStaticBitmap]: Committed elements of activeLayer (drawn at full opacity, blitted at layer.opacity).
 *    Supports O(1) incremental append when a single new element is added!
 * 3. [aboveActiveBitmap]: Composite of all visible layers strictly above activeLayer (zIndex > active).
 *
 * During an active S Pen stroke, zero bitmaps are rebuilt: onDraw simply blits these 4 bitmaps
 * in 4 GPU texture blits and renders only the single in-progress stroke on top of [activeStaticBitmap].
 */
class LayerCacheManager(private val renderer: SketchRenderer) {

    private var width: Int = 0
    private var height: Int = 0

    private var backgroundBitmap: Bitmap? = null
    private var belowActiveBitmap: Bitmap? = null
    private var activeStaticBitmap: Bitmap? = null
    private var aboveActiveBitmap: Bitmap? = null

    private var backgroundCanvas: Canvas? = null
    private var belowCanvas: Canvas? = null
    private var activeCanvas: Canvas? = null
    private var aboveCanvas: Canvas? = null

    private var backgroundSignature: BackgroundSig? = null
    private var belowSignature: List<LayerSig> = emptyList()
    private var aboveSignature: List<LayerSig> = emptyList()
    private var activeLayerIdCached: String? = null
    private var activeRevisionCached: Long = -1L
    private var activeElementIdsCached: List<String> = emptyList()
    private var activeExcludedIdsCached: Set<String> = emptySet()
    private var cachedPageTopY: Float = 0f

    var cachedViewport: ViewportState = ViewportState()
        private set

    private val blitPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val deltaMatrix = Matrix()

    private data class BackgroundSig(
        val canvasMode: CanvasMode,
        val pattern: CanvasPattern,
        val isDarkTheme: Boolean,
        val backgroundColor: Int,
        val pageWidth: Float,
        val pageHeight: Float,
        val pageCount: Int,
        val currentPageIndex: Int,
        val otherPagesHash: Long
    )

    private data class LayerSig(
        val id: String,
        val revision: Long,
        val isVisible: Boolean,
        val opacity: Float
    )

    fun ensureSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == width && h == height && backgroundBitmap != null && belowActiveBitmap != null) return

        recycleBitmaps()
        width = w
        height = h

        backgroundBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        belowActiveBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        activeStaticBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        aboveActiveBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

        backgroundCanvas = Canvas(backgroundBitmap!!)
        belowCanvas = Canvas(belowActiveBitmap!!)
        activeCanvas = Canvas(activeStaticBitmap!!)
        aboveCanvas = Canvas(aboveActiveBitmap!!)

        invalidateAll()
    }

    fun invalidateAll() {
        backgroundSignature = null
        belowSignature = emptyList()
        aboveSignature = emptyList()
        activeLayerIdCached = null
        activeRevisionCached = -1L
        activeElementIdsCached = emptyList()
        activeExcludedIdsCached = emptySet()
    }

    private fun computeOtherPagesHash(document: SketchDocument): Long {
        if (document.canvasMode != CanvasMode.PAGE || document.pages.size <= 1) return 0L
        var h = 1125899906842597L
        for (idx in document.pages.indices) {
            if (idx == document.currentPageIndex) continue
            val page = document.pages[idx]
            h = h * 31L + idx
            for (layer in page.layers) {
                h = h * 31L + layer.id.hashCode()
                h = h * 31L + layer.revision
                h = h * 31L + if (layer.isVisible) 1L else 0L
                h = h * 31L + (layer.opacity * 1000f).toLong()
            }
        }
        return h
    }

    /**
     * Synchronizes only the dirty cache tiers for the current [document] and [viewport].
     * When [deferForViewportGesture] is true, existing caches are kept and transformed via matrix
     * during pan/zoom for locked 120fps responsiveness.
     */
    fun syncCaches(
        document: SketchDocument,
        viewport: ViewportState,
        excludedActiveIds: Set<String> = emptySet(),
        deferForViewportGesture: Boolean = false
    ) {
        if (width <= 0 || height <= 0) return
        if (deferForViewportGesture && activeLayerIdCached != null && backgroundSignature != null) {
            // Keep existing bitmaps during pan/zoom; they will be drawn with deltaMatrix.
            return
        }

        val pageTopY = document.pageTopY(document.currentPageIndex)
        val viewportChanged = viewport != cachedViewport || pageTopY != cachedPageTopY
        if (viewportChanged) {
            cachedViewport = viewport
            cachedPageTopY = pageTopY
            invalidateAll()
        }

        // 0. Sync background tier (patterns, page sheets & non-active pages)
        val nextBgSig = BackgroundSig(
            canvasMode = document.canvasMode,
            pattern = document.effectivePattern,
            isDarkTheme = document.isDarkTheme,
            backgroundColor = document.backgroundColor,
            pageWidth = document.pageWidth,
            pageHeight = document.pageHeight,
            pageCount = document.pageCount,
            currentPageIndex = document.currentPageIndex,
            otherPagesHash = computeOtherPagesHash(document)
        )
        if (viewportChanged || nextBgSig != backgroundSignature) {
            backgroundCanvas?.let { bgCanvas ->
                renderer.drawViewportBackground(bgCanvas, document, viewport, width, height)
            }
            backgroundSignature = nextBgSig
        }

        val sorted = document.sortedLayers
        val active = document.activeLayer
        val activeIdx = sorted.indexOfFirst { it.id == active.id }.coerceAtLeast(0)

        val belowLayers = sorted.subList(0, activeIdx)
        val aboveLayers = if (activeIdx + 1 < sorted.size) sorted.subList(activeIdx + 1, sorted.size) else emptyList()

        // 1. Sync below-active tier
        val nextBelowSig = belowLayers.map { LayerSig(it.id, it.revision, it.isVisible, it.opacity) }
        if (viewportChanged || nextBelowSig != belowSignature) {
            renderLayersIntoBuffer(belowCanvas!!, belowLayers, viewport, pageTopY)
            belowSignature = nextBelowSig
        }

        // 2. Sync active-layer static tier (with O(1) incremental append optimization!)
        val activeElements = active.elements
        val canIncrementalAppend = !viewportChanged &&
            activeLayerIdCached == active.id &&
            excludedActiveIds.isEmpty() &&
            activeExcludedIdsCached.isEmpty() &&
            activeElements.size == activeElementIdsCached.size + 1 &&
            activeElementIdsCached.indices.all { i -> activeElements[i].id == activeElementIdsCached[i] }

        if (canIncrementalAppend) {
            val added = activeElements.last()
            val canvas = activeCanvas!!
            canvas.save()
            canvas.translate(viewport.offsetX, viewport.offsetY)
            canvas.scale(viewport.zoom, viewport.zoom)
            canvas.translate(0f, pageTopY)
            renderer.drawElement(canvas, added, opacityMultiplier = 1f)
            canvas.restore()
            activeRevisionCached = active.revision
            activeElementIdsCached = activeElements.map { it.id }
        } else if (
            viewportChanged ||
            activeLayerIdCached != active.id ||
            activeRevisionCached != active.revision ||
            activeExcludedIdsCached != excludedActiveIds
        ) {
            renderActiveLayerIntoBuffer(activeCanvas!!, active, viewport, pageTopY, excludedActiveIds)
            activeLayerIdCached = active.id
            activeRevisionCached = active.revision
            activeElementIdsCached = activeElements.map { it.id }
            activeExcludedIdsCached = excludedActiveIds.toSet()
        }

        // 3. Sync above-active tier
        val nextAboveSig = aboveLayers.map { LayerSig(it.id, it.revision, it.isVisible, it.opacity) }
        if (viewportChanged || nextAboveSig != aboveSignature) {
            renderLayersIntoBuffer(aboveCanvas!!, aboveLayers, viewport, pageTopY)
            aboveSignature = nextAboveSig
        }
    }

    private fun renderLayersIntoBuffer(
        targetCanvas: Canvas,
        layers: List<Layer>,
        viewport: ViewportState,
        pageTopY: Float
    ) {
        targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (layers.isEmpty()) return

        targetCanvas.save()
        targetCanvas.translate(viewport.offsetX, viewport.offsetY)
        targetCanvas.scale(viewport.zoom, viewport.zoom)
        targetCanvas.translate(0f, pageTopY)
        for (layer in layers) {
            if (!layer.isVisible || layer.opacity <= 0.004f) continue
            for (el in layer.elements) {
                renderer.drawElement(targetCanvas, el, opacityMultiplier = layer.opacity)
            }
        }
        targetCanvas.restore()
    }

    private fun renderActiveLayerIntoBuffer(
        targetCanvas: Canvas,
        layer: Layer,
        viewport: ViewportState,
        pageTopY: Float,
        excludedIds: Set<String>
    ) {
        targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (!layer.isVisible || layer.elements.isEmpty()) return

        targetCanvas.save()
        targetCanvas.translate(viewport.offsetX, viewport.offsetY)
        targetCanvas.scale(viewport.zoom, viewport.zoom)
        targetCanvas.translate(0f, pageTopY)
        for (el in layer.elements) {
            if (el.id in excludedIds) {
                renderer.drawElement(targetCanvas, el, opacityMultiplier = 1f, isDimmedForErase = true)
            } else {
                renderer.drawElement(targetCanvas, el, opacityMultiplier = 1f)
            }
        }
        targetCanvas.restore()
    }

    private fun computeDeltaMatrix(liveViewport: ViewportState): Matrix? {
        if (liveViewport == cachedViewport) return null
        val scale = liveViewport.zoom / cachedViewport.zoom
        val dx = liveViewport.offsetX - cachedViewport.offsetX * scale
        val dy = liveViewport.offsetY - cachedViewport.offsetY * scale
        deltaMatrix.reset()
        deltaMatrix.postScale(scale, scale)
        deltaMatrix.postTranslate(dx, dy)
        return deltaMatrix
    }

    fun drawBackground(canvas: Canvas, document: SketchDocument, liveViewport: ViewportState) {
        val bmp = backgroundBitmap
        if (bmp == null || backgroundSignature == null) {
            renderer.drawViewportBackground(canvas, document, liveViewport, width, height)
            return
        }
        blitPaint.alpha = 255
        val matrix = computeDeltaMatrix(liveViewport)
        if (matrix != null) {
            val baseColor = if (document.canvasMode == CanvasMode.PAGE) {
                if (document.isDarkTheme) ExcalidrawPalette.DARK_DESK_BG else ExcalidrawPalette.LIGHT_DESK_BG
            } else {
                document.backgroundColor
            }
            canvas.drawColor(baseColor)
            canvas.drawBitmap(bmp, matrix, blitPaint)
        } else {
            canvas.drawBitmap(bmp, 0f, 0f, blitPaint)
        }
    }

    fun drawBelowActive(canvas: Canvas, liveViewport: ViewportState) {
        val bmp = belowActiveBitmap ?: return
        blitPaint.alpha = 255
        val matrix = computeDeltaMatrix(liveViewport)
        if (matrix != null) {
            canvas.drawBitmap(bmp, matrix, blitPaint)
        } else {
            canvas.drawBitmap(bmp, 0f, 0f, blitPaint)
        }
    }

    fun drawActiveStatic(canvas: Canvas, activeLayer: Layer, liveViewport: ViewportState) {
        if (!activeLayer.isVisible || activeLayer.opacity <= 0.004f) return
        val bmp = activeStaticBitmap ?: return
        blitPaint.alpha = (activeLayer.opacity.coerceIn(0f, 1f) * 255f).toInt()
        val matrix = computeDeltaMatrix(liveViewport)
        if (matrix != null) {
            canvas.drawBitmap(bmp, matrix, blitPaint)
        } else {
            canvas.drawBitmap(bmp, 0f, 0f, blitPaint)
        }
    }

    fun drawAboveActive(canvas: Canvas, liveViewport: ViewportState) {
        val bmp = aboveActiveBitmap ?: return
        blitPaint.alpha = 255
        val matrix = computeDeltaMatrix(liveViewport)
        if (matrix != null) {
            canvas.drawBitmap(bmp, matrix, blitPaint)
        } else {
            canvas.drawBitmap(bmp, 0f, 0f, blitPaint)
        }
    }

    fun renderLayerThumbnail(layer: Layer, sizePx: Int = 96): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        if (layer.elements.isEmpty()) return bmp

        var bounds = layer.elements.first().boundingBox()
        for (i in 1 until layer.elements.size) {
            bounds = bounds.union(layer.elements[i].boundingBox())
        }
        val pad = 16f
        val padded = bounds.expanded(pad)
        val bw = max(padded.width, 1f)
        val bh = max(padded.height, 1f)
        val scale = min((sizePx - 8f) / bw, (sizePx - 8f) / bh)
        val offsetX = (sizePx - bw * scale) * 0.5f - padded.left * scale
        val offsetY = (sizePx - bh * scale) * 0.5f - padded.top * scale

        val c = Canvas(bmp)
        c.save()
        c.translate(offsetX, offsetY)
        c.scale(scale, scale)
        for (el in layer.elements) {
            renderer.drawElement(c, el, opacityMultiplier = 1f)
        }
        c.restore()
        return bmp
    }

    fun recycleBitmaps() {
        backgroundBitmap?.recycle()
        belowActiveBitmap?.recycle()
        activeStaticBitmap?.recycle()
        aboveActiveBitmap?.recycle()
        backgroundBitmap = null
        belowActiveBitmap = null
        activeStaticBitmap = null
        aboveActiveBitmap = null
        backgroundCanvas = null
        belowCanvas = null
        activeCanvas = null
        aboveCanvas = null
    }
}
