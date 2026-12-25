package com.excalidraw.android.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RenderNode
import android.os.Build
import androidx.annotation.RequiresApi
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.ViewportState
import kotlin.math.max
import kotlin.math.min

/**
 * High-performance two-tier GPU RenderNode caching engine (API 29+):
 *
 * Eliminates BOTH full-screen CPU Bitmap uploads AND per-stroke full-screen GPU FBO thrashing:
 * 0. [backgroundNode]: Infinite/Page background, BitmapShader pattern & non-active pages.
 *    Uses an offscreen GPU compositing layer ONLY when non-active pages have heavy element counts
 *    (>= 20 elements); otherwise draws directly in <0.1ms with zero 10MB offscreen FBO overhead.
 * 1. [belowNode]: Visible layers below activeLayer — skipped completely (0 draw calls, 0 VRAM) when empty.
 * 2. Active Layer Two-Tier Split:
 *    - [activeBaseNode]: Frozen GPU cache holding elements [0 until activeBakedCount].
 *      NEVER re-recorded or re-rasterized on pen lift while writing!
 *    - [activeTailElements]: Newly appended strokes (0..48) drawn directly on hardware Canvas
 *      using pre-cached FreeDraw Path buckets (<0.2ms, zero FBO re-allocation).
 *      Quietly folded into [activeBaseNode] only during idle pauses or once tail exceeds 48 strokes.
 * 3. [aboveNode]: Visible layers above activeLayer — skipped completely when empty.
 */
class LayerCacheManager(private val renderer: SketchRenderer) {

    private companion object {
        const val MAX_TAIL_ELEMENTS = 48
        const val IDLE_FLUSH_MIN_TAIL = 12
        const val COMPOSITING_ELEMENT_THRESHOLD = 24
        const val BG_COMPOSITING_OTHER_ELEMENTS_THRESHOLD = 20
    }

    private var width: Int = 0
    private var height: Int = 0

    private var backgroundNode: RenderNode? = null
    private var belowNode: RenderNode? = null
    private var activeBaseNode: RenderNode? = null
    private var aboveNode: RenderNode? = null

    private var bgCompositingEnabled: Boolean = false
    private var belowCompositingEnabled: Boolean = false
    private var activeBaseCompositingEnabled: Boolean = false
    private var aboveCompositingEnabled: Boolean = false

    private var hasBelowContent: Boolean = false
    private var hasActiveBaseContent: Boolean = false
    private var hasAboveContent: Boolean = false

    private var lastSyncedDocument: SketchDocument? = null
    private var backgroundSignature: BackgroundSig? = null
    private var belowSignature: List<LayerSig> = emptyList()
    private var aboveSignature: List<LayerSig> = emptyList()

    private var activeLayerIdCached: String? = null
    private var activeRevisionCached: Long = -1L
    private var activeVisibleCached: Boolean = true
    private var activeOpacityCached: Float = 1f
    private var activeExcludedIdsCached: Set<String> = emptySet()
    private var activeBakedCount: Int = 0
    private var activeBakedRefs: Array<SketchElement?> = emptyArray()
    private var activeTailElements: List<SketchElement> = emptyList()
    private var cachedPageTopY: Float = 0f

    var cachedViewport: ViewportState = ViewportState()
        private set

    private val deltaMatrix = Matrix()

    private data class BackgroundSig(
        val canvasMode: CanvasMode,
        val pattern: CanvasPattern,
        val patternSpacing: Float,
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

    val pendingTailCount: Int
        get() = activeTailElements.size

    fun ensureSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == width && h == height && (Build.VERSION.SDK_INT < 29 || backgroundNode != null)) return

        width = w
        height = h

        if (Build.VERSION.SDK_INT >= 29) {
            ensureRenderNodesApi29(w, h)
        }
        invalidateAll()
    }

    @RequiresApi(29)
    private fun ensureRenderNodesApi29(w: Int, h: Int) {
        val bg = backgroundNode ?: RenderNode("sketch_bg").also {
            backgroundNode = it
            bgCompositingEnabled = false
        }
        val below = belowNode ?: RenderNode("sketch_below").also {
            belowNode = it
            belowCompositingEnabled = false
        }
        val active = activeBaseNode ?: RenderNode("sketch_active").also {
            activeBaseNode = it
            activeBaseCompositingEnabled = false
        }
        val above = aboveNode ?: RenderNode("sketch_above").also {
            aboveNode = it
            aboveCompositingEnabled = false
        }

        bg.setPosition(0, 0, w, h)
        below.setPosition(0, 0, w, h)
        active.setPosition(0, 0, w, h)
        above.setPosition(0, 0, w, h)
    }

    fun invalidateAll() {
        lastSyncedDocument = null
        backgroundSignature = null
        belowSignature = emptyList()
        aboveSignature = emptyList()
        activeLayerIdCached = null
        activeRevisionCached = -1L
        activeVisibleCached = true
        activeOpacityCached = 1f
        activeExcludedIdsCached = emptySet()
        activeBakedCount = 0
        activeBakedRefs = emptyArray()
        activeTailElements = emptyList()
    }

    private fun computeOtherPagesStats(document: SketchDocument): Pair<Long, Int> {
        if (document.canvasMode != CanvasMode.PAGE || document.pages.size <= 1) return 0L to 0
        var h = 1125899906842597L
        var elemCount = 0
        for (idx in document.pages.indices) {
            if (idx == document.currentPageIndex) continue
            val page = document.pages[idx]
            h = h * 31L + idx
            for (layer in page.layers) {
                h = h * 31L + layer.id.hashCode()
                h = h * 31L + layer.revision
                h = h * 31L + if (layer.isVisible) 1L else 0L
                h = h * 31L + (layer.opacity * 1000f).toLong()
                if (layer.isVisible && layer.opacity > 0.004f) {
                    elemCount += layer.elements.size
                }
            }
        }
        return h to elemCount
    }

    @RequiresApi(29)
    private fun areNodesValid(): Boolean {
        val bg = backgroundNode ?: return false
        if (!bg.hasDisplayList()) return false
        if (hasBelowContent && belowNode?.hasDisplayList() != true) return false
        if (hasActiveBaseContent && activeBaseNode?.hasDisplayList() != true) return false
        if (hasAboveContent && aboveNode?.hasDisplayList() != true) return false
        return true
    }

    fun syncCaches(
        document: SketchDocument,
        viewport: ViewportState,
        excludedActiveIds: Set<String> = emptySet(),
        deferForViewportGesture: Boolean = false
    ) {
        if (width <= 0 || height <= 0 || Build.VERSION.SDK_INT < 29) return
        if (deferForViewportGesture && activeLayerIdCached != null && backgroundSignature != null) {
            return
        }
        // Zero-allocation fast path when nothing has changed (e.g. hover/live-ink redraws)
        if (document === lastSyncedDocument &&
            viewport == cachedViewport &&
            excludedActiveIds == activeExcludedIdsCached &&
            areNodesValid()
        ) {
            return
        }
        syncRenderNodesApi29(document, viewport, excludedActiveIds, forceBakeTail = false)
    }

    /**
     * Quietly folds accumulated tail strokes into [activeBaseNode] during idle pauses between
     * sentences so active writing stays 100% stutter-free.
     */
    fun flushActiveTailIfIdle(document: SketchDocument, viewport: ViewportState, excludedActiveIds: Set<String> = emptySet()) {
        if (width <= 0 || height <= 0 || Build.VERSION.SDK_INT < 29) return
        if (activeTailElements.size < IDLE_FLUSH_MIN_TAIL) return
        if (viewport != cachedViewport) return
        syncRenderNodesApi29(document, viewport, excludedActiveIds, forceBakeTail = true)
    }

    @RequiresApi(29)
    private fun syncRenderNodesApi29(
        document: SketchDocument,
        viewport: ViewportState,
        excludedActiveIds: Set<String>,
        forceBakeTail: Boolean
    ) {
        if (backgroundNode == null) {
            ensureRenderNodesApi29(width, height)
        }

        val pageTopY = document.pageTopY(document.currentPageIndex)
        val viewportChanged = viewport != cachedViewport || pageTopY != cachedPageTopY
        if (viewportChanged) {
            cachedViewport = viewport
            cachedPageTopY = pageTopY
            invalidateAll()
        }

        // 0. Sync GPU background node
        val bgNode = backgroundNode!!
        val (otherHash, otherElemCount) = computeOtherPagesStats(document)
        val nextBgSig = BackgroundSig(
            canvasMode = document.canvasMode,
            pattern = document.effectivePattern,
            patternSpacing = document.patternSpacing,
            isDarkTheme = document.isDarkTheme,
            backgroundColor = document.backgroundColor,
            pageWidth = document.pageWidth,
            pageHeight = document.pageHeight,
            pageCount = document.pageCount,
            currentPageIndex = document.currentPageIndex,
            otherPagesHash = otherHash
        )
        if (viewportChanged || nextBgSig != backgroundSignature || !bgNode.hasDisplayList()) {
            val wantBgCompositing = otherElemCount >= BG_COMPOSITING_OTHER_ELEMENTS_THRESHOLD
            if (bgCompositingEnabled != wantBgCompositing) {
                bgNode.setUseCompositingLayer(wantBgCompositing, null)
                bgCompositingEnabled = wantBgCompositing
            }
            val rec = bgNode.beginRecording(width, height)
            try {
                renderer.drawViewportBackground(rec, document, viewport, width, height)
            } finally {
                bgNode.endRecording()
            }
            backgroundSignature = nextBgSig
        }

        val sorted = document.sortedLayers
        val active = document.activeLayer
        val activeIdx = sorted.indexOfFirst { it.id == active.id }.coerceAtLeast(0)

        val belowLayers = if (activeIdx > 0) sorted.subList(0, activeIdx) else emptyList()
        val aboveLayers = if (activeIdx + 1 < sorted.size) sorted.subList(activeIdx + 1, sorted.size) else emptyList()

        // 1. Sync below-active GPU node (0 cost when empty!)
        val nextBelowSig = if (belowLayers.isEmpty()) emptyList() else belowLayers.map {
            LayerSig(it.id, it.revision, it.isVisible, it.opacity)
        }
        val belowRenderNode = belowNode!!
        if (viewportChanged || nextBelowSig != belowSignature || (hasBelowContent && !belowRenderNode.hasDisplayList())) {
            val (hasContent, compositing) = recordLayersIntoNode(
                node = belowRenderNode,
                currentlyCompositing = belowCompositingEnabled,
                layers = belowLayers,
                viewport = viewport,
                pageTopY = pageTopY
            )
            hasBelowContent = hasContent
            belowCompositingEnabled = compositing
            belowSignature = nextBelowSig
        }

        // 2. Sync active layer (Two-tier O(1) append fast-path -> ZERO FBO rebuild on pen lift!)
        val activeRenderNode = activeBaseNode!!
        val activeDirty = forceBakeTail ||
            viewportChanged ||
            activeLayerIdCached != active.id ||
            activeRevisionCached != active.revision ||
            activeVisibleCached != active.isVisible ||
            activeOpacityCached != active.opacity ||
            activeExcludedIdsCached != excludedActiveIds ||
            (hasActiveBaseContent && !activeRenderNode.hasDisplayList())

        if (activeDirty) {
            val canAppendToTail = !forceBakeTail &&
                !viewportChanged &&
                activeLayerIdCached == active.id &&
                active.isVisible &&
                active.opacity >= 0.996f &&
                activeOpacityCached >= 0.996f &&
                excludedActiveIds.isEmpty() &&
                activeExcludedIdsCached.isEmpty() &&
                (!hasActiveBaseContent || activeRenderNode.hasDisplayList()) &&
                active.elements.size >= activeBakedCount &&
                (active.elements.size - activeBakedCount) <= MAX_TAIL_ELEMENTS &&
                prefixMatchesBakedRefs(active.elements, activeBakedCount)

            if (canAppendToTail) {
                activeTailElements = if (activeBakedCount < active.elements.size) {
                    active.elements.subList(activeBakedCount, active.elements.size)
                } else {
                    emptyList()
                }
                activeRevisionCached = active.revision
            } else {
                val (hasBase, compositing) = recordActiveBaseNode(
                    node = activeRenderNode,
                    currentlyCompositing = activeBaseCompositingEnabled,
                    layer = active,
                    viewport = viewport,
                    pageTopY = pageTopY,
                    excludedIds = excludedActiveIds
                )
                hasActiveBaseContent = hasBase
                activeBaseCompositingEnabled = compositing
                activeLayerIdCached = active.id
                activeRevisionCached = active.revision
                activeVisibleCached = active.isVisible
                activeOpacityCached = active.opacity
                activeExcludedIdsCached = if (excludedActiveIds.isEmpty()) emptySet() else excludedActiveIds.toSet()
                if (hasBase && excludedActiveIds.isEmpty()) {
                    val els = active.elements
                    activeBakedCount = els.size
                    activeBakedRefs = Array(els.size) { i -> els[i] }
                } else {
                    activeBakedCount = 0
                    activeBakedRefs = emptyArray()
                }
                activeTailElements = emptyList()
            }
        }

        // 3. Sync above-active GPU node (0 cost when empty!)
        val nextAboveSig = if (aboveLayers.isEmpty()) emptyList() else aboveLayers.map {
            LayerSig(it.id, it.revision, it.isVisible, it.opacity)
        }
        val aboveRenderNode = aboveNode!!
        if (viewportChanged || nextAboveSig != aboveSignature || (hasAboveContent && !aboveRenderNode.hasDisplayList())) {
            val (hasContent, compositing) = recordLayersIntoNode(
                node = aboveRenderNode,
                currentlyCompositing = aboveCompositingEnabled,
                layers = aboveLayers,
                viewport = viewport,
                pageTopY = pageTopY
            )
            hasAboveContent = hasContent
            aboveCompositingEnabled = compositing
            aboveSignature = nextAboveSig
        }

        lastSyncedDocument = document
    }

    private fun prefixMatchesBakedRefs(elements: List<SketchElement>, bakedCount: Int): Boolean {
        if (bakedCount == 0) return true
        val refs = activeBakedRefs
        if (refs.size < bakedCount || elements.size < bakedCount) return false
        for (i in 0 until bakedCount) {
            if (elements[i] !== refs[i]) return false
        }
        return true
    }

    @RequiresApi(29)
    private fun recordLayersIntoNode(
        node: RenderNode,
        currentlyCompositing: Boolean,
        layers: List<Layer>,
        viewport: ViewportState,
        pageTopY: Float
    ): Pair<Boolean, Boolean> {
        val hasVisibleElements = layers.any { it.isVisible && it.opacity > 0.004f && it.elements.isNotEmpty() }
        if (!hasVisibleElements) {
            if (currentlyCompositing) node.setUseCompositingLayer(false, null)
            node.discardDisplayList()
            return false to false
        }
        val totalElements = layers.sumOf { if (it.isVisible) it.elements.size else 0 }
        val wantCompositing = totalElements >= COMPOSITING_ELEMENT_THRESHOLD
        if (currentlyCompositing != wantCompositing) {
            node.setUseCompositingLayer(wantCompositing, null)
        }
        val rec = node.beginRecording(width, height)
        try {
            rec.translate(viewport.offsetX, viewport.offsetY)
            rec.scale(viewport.zoom, viewport.zoom)
            rec.translate(0f, pageTopY)
            for (layer in layers) {
                if (!layer.isVisible || layer.opacity <= 0.004f) continue
                for (el in layer.elements) {
                    renderer.drawElement(rec, el, opacityMultiplier = layer.opacity)
                }
            }
        } finally {
            node.endRecording()
        }
        return true to wantCompositing
    }

    @RequiresApi(29)
    private fun recordActiveBaseNode(
        node: RenderNode,
        currentlyCompositing: Boolean,
        layer: Layer,
        viewport: ViewportState,
        pageTopY: Float,
        excludedIds: Set<String>
    ): Pair<Boolean, Boolean> {
        if (!layer.isVisible || layer.elements.isEmpty()) {
            if (currentlyCompositing) node.setUseCompositingLayer(false, null)
            node.discardDisplayList()
            return false to false
        }
        // Only allocate an offscreen GPU FBO once the baked base is genuinely large or semi-transparent
        val wantCompositing = layer.elements.size >= COMPOSITING_ELEMENT_THRESHOLD || layer.opacity < 0.996f
        if (currentlyCompositing != wantCompositing) {
            node.setUseCompositingLayer(wantCompositing, null)
        }
        val rec = node.beginRecording(width, height)
        try {
            rec.translate(viewport.offsetX, viewport.offsetY)
            rec.scale(viewport.zoom, viewport.zoom)
            rec.translate(0f, pageTopY)
            for (el in layer.elements) {
                if (excludedIds.isNotEmpty() && el.id in excludedIds) {
                    renderer.drawElement(rec, el, opacityMultiplier = 1f, isDimmedForErase = true)
                } else {
                    renderer.drawElement(rec, el, opacityMultiplier = 1f)
                }
            }
        } finally {
            node.endRecording()
        }
        return true to wantCompositing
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
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            val node = backgroundNode
            if (node != null && backgroundSignature != null && node.hasDisplayList()) {
                val matrix = computeDeltaMatrix(liveViewport)
                if (matrix != null) {
                    val baseColor = if (document.canvasMode == CanvasMode.PAGE) {
                        if (document.isDarkTheme) ExcalidrawPalette.DARK_DESK_BG else ExcalidrawPalette.LIGHT_DESK_BG
                    } else {
                        document.backgroundColor
                    }
                    canvas.drawColor(baseColor)
                    canvas.save()
                    canvas.concat(matrix)
                    canvas.drawRenderNode(node)
                    canvas.restore()
                } else {
                    canvas.drawRenderNode(node)
                }
                return
            }
        }
        renderer.drawViewportBackground(canvas, document, liveViewport, width, height)
    }

    fun drawBelowActive(canvas: Canvas, document: SketchDocument, liveViewport: ViewportState) {
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            if (!hasBelowContent) return
            val node = belowNode ?: return
            if (!node.hasDisplayList()) return
            drawNodeWithViewport(canvas, node, liveViewport)
            return
        }
        val sorted = document.sortedLayers
        val activeIdx = sorted.indexOfFirst { it.id == document.activeLayer.id }.coerceAtLeast(0)
        if (activeIdx <= 0) return
        drawLayersDirectly(canvas, sorted.subList(0, activeIdx), document, liveViewport)
    }

    fun drawActiveStatic(
        canvas: Canvas,
        document: SketchDocument,
        activeLayer: Layer,
        liveViewport: ViewportState,
        excludedIds: Set<String> = emptySet()
    ) {
        if (!activeLayer.isVisible || activeLayer.opacity <= 0.004f) return
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            if (hasActiveBaseContent) {
                val node = activeBaseNode
                if (node != null && node.hasDisplayList()) {
                    node.alpha = activeLayer.opacity.coerceIn(0f, 1f)
                    drawNodeWithViewport(canvas, node, liveViewport)
                }
            }
            val tail = activeTailElements
            if (tail.isNotEmpty()) {
                canvas.save()
                canvas.translate(liveViewport.offsetX, liveViewport.offsetY)
                canvas.scale(liveViewport.zoom, liveViewport.zoom)
                canvas.translate(0f, document.pageTopY(document.currentPageIndex))
                for (i in tail.indices) {
                    renderer.drawElement(canvas, tail[i], opacityMultiplier = activeLayer.opacity)
                }
                canvas.restore()
            }
            return
        }
        canvas.save()
        canvas.translate(liveViewport.offsetX, liveViewport.offsetY)
        canvas.scale(liveViewport.zoom, liveViewport.zoom)
        canvas.translate(0f, document.pageTopY(document.currentPageIndex))
        for (el in activeLayer.elements) {
            renderer.drawElement(
                canvas,
                el,
                opacityMultiplier = activeLayer.opacity,
                isDimmedForErase = el.id in excludedIds
            )
        }
        canvas.restore()
    }

    fun drawAboveActive(canvas: Canvas, document: SketchDocument, liveViewport: ViewportState) {
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            if (!hasAboveContent) return
            val node = aboveNode ?: return
            if (!node.hasDisplayList()) return
            drawNodeWithViewport(canvas, node, liveViewport)
            return
        }
        val sorted = document.sortedLayers
        val activeIdx = sorted.indexOfFirst { it.id == document.activeLayer.id }.coerceAtLeast(0)
        if (activeIdx + 1 >= sorted.size) return
        drawLayersDirectly(canvas, sorted.subList(activeIdx + 1, sorted.size), document, liveViewport)
    }

    @RequiresApi(29)
    private fun drawNodeWithViewport(canvas: Canvas, node: RenderNode, liveViewport: ViewportState) {
        val matrix = computeDeltaMatrix(liveViewport)
        if (matrix != null) {
            canvas.save()
            canvas.concat(matrix)
            canvas.drawRenderNode(node)
            canvas.restore()
        } else {
            canvas.drawRenderNode(node)
        }
    }

    private fun drawLayersDirectly(
        canvas: Canvas,
        layers: List<Layer>,
        document: SketchDocument,
        viewport: ViewportState
    ) {
        canvas.save()
        canvas.translate(viewport.offsetX, viewport.offsetY)
        canvas.scale(viewport.zoom, viewport.zoom)
        canvas.translate(0f, document.pageTopY(document.currentPageIndex))
        for (layer in layers) {
            if (!layer.isVisible || layer.opacity <= 0.004f) continue
            for (el in layer.elements) {
                renderer.drawElement(canvas, el, opacityMultiplier = layer.opacity)
            }
        }
        canvas.restore()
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
        if (Build.VERSION.SDK_INT >= 29) {
            backgroundNode?.discardDisplayList()
            belowNode?.discardDisplayList()
            activeBaseNode?.discardDisplayList()
            aboveNode?.discardDisplayList()
        }
        backgroundNode = null
        belowNode = null
        activeBaseNode = null
        aboveNode = null
        bgCompositingEnabled = false
        belowCompositingEnabled = false
        activeBaseCompositingEnabled = false
        aboveCompositingEnabled = false
        hasBelowContent = false
        hasActiveBaseContent = false
        hasAboveContent = false
        invalidateAll()
    }
}
