package com.excalidraw.android.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.InputMode
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ToolType
import com.excalidraw.android.model.ViewportState
import com.excalidraw.android.render.HitTest
import com.excalidraw.android.render.LayerCacheManager
import com.excalidraw.android.render.SketchRenderer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * High-performance low-latency native Android View tailored for Samsung S Pen & stylus sketching.
 * Supports Infinite Mode & Page Mode (dotted/lines/square/blank), 3-tier layer bitmap caching,
 * S Pen side-button instant eraser, and Select move + resize handles (for Images & Shapes).
 */
class SketchCanvasView(
    context: Context,
    val renderer: SketchRenderer = SketchRenderer(context)
) : View(context) {

    val cacheManager = LayerCacheManager(renderer)

    private var document: SketchDocument = SketchDocument()
    private var activeTool: ToolType = ToolType.PEN
    private var inputMode: InputMode = InputMode.SPEN_PRIORITY
    private var strokeColor: Int = 0xFF1E1E1E.toInt()
    private var fillColor: Int = 0x00000000
    private var fillStyle: FillStyle = FillStyle.NONE
    private var strokeWidth: Float = 4f
    private var strokeStyle: StrokeStyle = StrokeStyle.SOLID
    private var roughness: Int = 1
    private var selectedElementId: String? = null

    private var viewport: ViewportState = ViewportState()

    var onElementCommitted: ((SketchElement) -> Unit)? = null
    var onElementsErased: ((Set<String>) -> Unit)? = null
    var onElementMoved: ((String, Float, Float) -> Unit)? = null
    var onElementResized: ((String, Float, Float) -> Unit)? = null
    var onElementSelected: ((String?) -> Unit)? = null
    var onTextRequested: ((Float, Float, SketchElement.Text?) -> Unit)? = null
    var onViewportChanged: ((ViewportState) -> Unit)? = null
    var onStylusSideButtonEraserChanged: ((Boolean) -> Unit)? = null
    var onActiveLayerBlocked: ((String) -> Unit)? = null

    private enum class Interaction {
        NONE,
        DRAW_PEN,
        DRAW_SHAPE,
        DRAW_LINEAR,
        ERASE,
        SELECT_DRAG,
        SELECT_RESIZE,
        PAN_ZOOM
    }

    private var interaction = Interaction.NONE
    private var isSideButtonEraserActive = false
    private var lastStylusTimestampMs: Long = 0L

    private val liveFreeDrawPoints = ArrayList<SketchPoint>(256)
    private var liveShapePreview: SketchElement.Shape? = null
    private var liveLinearPreview: SketchElement.Linear? = null
    private var dragStartWorldX = 0f
    private var dragStartWorldY = 0f

    private var lastEraseWorldX = 0f
    private var lastEraseWorldY = 0f
    private val pendingEraseIds = LinkedHashSet<String>()

    private var draggingElement: SketchElement? = null
    private var dragAccumDx = 0f
    private var dragAccumDy = 0f

    private var resizingElement: SketchElement? = null
    private var resizePreviewWidth = 0f
    private var resizePreviewHeight = 0f

    private var panLastFocusX = 0f
    private var panLastFocusY = 0f
    private var pinchLastSpan = 0f
    private var panPointerCount = 0

    private var hoverVisible = false
    private var hoverScreenX = 0f
    private var hoverScreenY = 0f

    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val eraserTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFE03131.toInt()
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun getWorldCenter(): Pair<Float, Float> {
        val w = if (width > 0) width.toFloat() else 1080f
        val h = if (height > 0) height.toFloat() else 1920f
        return viewport.screenToWorldX(w * 0.5f) to viewport.screenToWorldY(h * 0.5f)
    }

    fun computeFitPageViewport(): ViewportState {
        if (width <= 0 || height <= 0) return ViewportState()
        val padX = width * 0.06f
        val padY = height * 0.14f
        val availW = max(100f, width - padX * 2f)
        val availH = max(100f, height - padY * 2f)
        val zoom = min(availW / document.pageWidth, availH / document.pageHeight)
            .coerceIn(ViewportState.MIN_ZOOM, ViewportState.MAX_ZOOM)
        val ox = (width - document.pageWidth * zoom) * 0.5f
        val oy = (height - document.pageHeight * zoom) * 0.5f
        return ViewportState(ox, oy, zoom)
    }

    fun updateState(
        document: SketchDocument,
        tool: ToolType,
        inputMode: InputMode,
        strokeColor: Int,
        fillColor: Int,
        fillStyle: FillStyle,
        strokeWidth: Float,
        strokeStyle: StrokeStyle,
        roughness: Int,
        selectedElementId: String?,
        viewport: ViewportState
    ) {
        val modeChangedToPage = this.document.canvasMode != CanvasMode.PAGE &&
            document.canvasMode == CanvasMode.PAGE
        val docChanged = this.document != document
        val vpChanged = this.viewport != viewport && interaction != Interaction.PAN_ZOOM
        this.document = document
        this.activeTool = tool
        this.inputMode = inputMode
        this.strokeColor = strokeColor
        this.fillColor = fillColor
        this.fillStyle = fillStyle
        this.strokeWidth = strokeWidth
        this.strokeStyle = strokeStyle
        this.roughness = roughness
        this.selectedElementId = selectedElementId
        if (modeChangedToPage && width > 0 && height > 0) {
            val fitted = computeFitPageViewport()
            this.viewport = fitted
            onViewportChanged?.invoke(fitted)
        } else if (vpChanged) {
            this.viewport = viewport
        }
        if (docChanged || vpChanged || modeChangedToPage) {
            cacheManager.syncCaches(
                document = this.document,
                viewport = this.viewport,
                excludedActiveIds = pendingEraseIds,
                deferForViewportGesture = interaction == Interaction.PAN_ZOOM
            )
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cacheManager.ensureSize(w, h)
        if (document.canvasMode == CanvasMode.PAGE && viewport == ViewportState()) {
            val fitted = computeFitPageViewport()
            viewport = fitted
            onViewportChanged?.invoke(fitted)
        }
        cacheManager.syncCaches(document, viewport, pendingEraseIds)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cacheManager.recycleBitmaps()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val toolType = if (event.pointerCount > 0) event.getToolType(0) else MotionEvent.TOOL_TYPE_UNKNOWN
        if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
            lastStylusTimestampMs = SystemClock.uptimeMillis()
            val sidePressed = isStylusSideButtonPressed(event) || toolType == MotionEvent.TOOL_TYPE_ERASER
            updateSideButtonState(sidePressed)

            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER,
                MotionEvent.ACTION_HOVER_MOVE -> {
                    hoverVisible = true
                    hoverScreenX = event.x
                    hoverScreenY = event.y
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_HOVER_EXIT -> {
                    hoverVisible = false
                    invalidate()
                    return true
                }
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val primaryToolType = event.getToolType(0)
        val isStylus = primaryToolType == MotionEvent.TOOL_TYPE_STYLUS ||
            primaryToolType == MotionEvent.TOOL_TYPE_ERASER

        if (isStylus) {
            lastStylusTimestampMs = SystemClock.uptimeMillis()
            hoverVisible = false
            if (action == MotionEvent.ACTION_DOWN) {
                requestUnbufferedDispatch(event)
            }
        }

        // 2+ finger pan/zoom
        if (!isStylus && event.pointerCount >= 2) {
            if (interaction != Interaction.PAN_ZOOM) {
                cancelInProgressDrawing()
                beginPanZoom(event)
            } else {
                updatePanZoom(event)
            }
            if (action == MotionEvent.ACTION_POINTER_UP && event.pointerCount <= 2) {
                val remainingIdx = if (event.actionIndex == 0) 1 else 0
                panLastFocusX = event.getX(remainingIdx)
                panLastFocusY = event.getY(remainingIdx)
                panPointerCount = 1
                pinchLastSpan = 0f
            }
            return true
        }

        // Single finger behavior
        if (!isStylus) {
            val isPalmTouch = primaryToolType == MotionEvent.TOOL_TYPE_FINGER &&
                (event.getTouchMajor(0) > 105f ||
                    (SystemClock.uptimeMillis() - lastStylusTimestampMs) < 350L)

            if (inputMode == InputMode.SPEN_PRIORITY) {
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        beginPanZoom(event)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (interaction == Interaction.PAN_ZOOM) updatePanZoom(event)
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        finishPanZoom()
                        return true
                    }
                }
                return true
            } else if (isPalmTouch && interaction == Interaction.NONE) {
                return true
            }
        }

        val sideButtonEraser = isStylus && (
            isStylusSideButtonPressed(event) || primaryToolType == MotionEvent.TOOL_TYPE_ERASER
            )
        updateSideButtonState(sideButtonEraser)
        val effectiveTool = if (sideButtonEraser) ToolType.ERASER else activeTool

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val wx = viewport.screenToWorldX(event.x)
                val wy = viewport.screenToWorldY(event.y)
                val pressure = extractPressure(event, isStylus)

                if (effectiveTool == ToolType.SELECT) {
                    handleSelectDown(wx, wy)
                    return true
                }

                val activeLayer = document.activeLayer
                if (activeLayer.isLocked) {
                    onActiveLayerBlocked?.invoke("Layer \"${activeLayer.name}\" đang bị khóa")
                    return true
                }
                if (!activeLayer.isVisible) {
                    onActiveLayerBlocked?.invoke("Layer \"${activeLayer.name}\" đang ẩn")
                    return true
                }

                when (effectiveTool) {
                    ToolType.PEN -> {
                        interaction = Interaction.DRAW_PEN
                        liveFreeDrawPoints.clear()
                        liveFreeDrawPoints.add(SketchPoint(wx, wy, pressure))
                        invalidate()
                    }

                    ToolType.ERASER -> {
                        interaction = Interaction.ERASE
                        pendingEraseIds.clear()
                        lastEraseWorldX = wx
                        lastEraseWorldY = wy
                        sweepErase(wx, wy, wx, wy)
                        invalidate()
                    }

                    ToolType.RECTANGLE, ToolType.ELLIPSE, ToolType.DIAMOND -> {
                        interaction = Interaction.DRAW_SHAPE
                        dragStartWorldX = wx
                        dragStartWorldY = wy
                        liveShapePreview = SketchElement.Shape(
                            kind = effectiveTool.toShapeKind(),
                            x = wx,
                            y = wy,
                            width = 0f,
                            height = 0f,
                            strokeColor = strokeColor,
                            fillColor = fillColor,
                            fillStyle = fillStyle,
                            strokeWidth = strokeWidth,
                            strokeStyle = strokeStyle,
                            roughness = roughness
                        )
                        invalidate()
                    }

                    ToolType.LINE, ToolType.ARROW -> {
                        interaction = Interaction.DRAW_LINEAR
                        dragStartWorldX = wx
                        dragStartWorldY = wy
                        liveLinearPreview = SketchElement.Linear.fromEndpoints(
                            startX = wx,
                            startY = wy,
                            endX = wx,
                            endY = wy,
                            isArrow = effectiveTool == ToolType.ARROW,
                            strokeColor = strokeColor,
                            strokeWidth = strokeWidth,
                            strokeStyle = strokeStyle,
                            roughness = roughness
                        )
                        invalidate()
                    }

                    ToolType.TEXT -> {
                        val hitText = document.activeLayer.elements
                            .asReversed()
                            .filterIsInstance<SketchElement.Text>()
                            .firstOrNull { HitTest.hitTestElement(it, wx, wy, 18f / viewport.zoom) }
                        onTextRequested?.invoke(wx, wy, hitText)
                    }

                    ToolType.SELECT -> Unit
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                when (interaction) {
                    Interaction.PAN_ZOOM -> updatePanZoom(event)

                    Interaction.DRAW_PEN -> {
                        if (sideButtonEraser) {
                            liveFreeDrawPoints.clear()
                            interaction = Interaction.ERASE
                            val wx = viewport.screenToWorldX(event.x)
                            val wy = viewport.screenToWorldY(event.y)
                            lastEraseWorldX = wx
                            lastEraseWorldY = wy
                            sweepErase(wx, wy, wx, wy)
                            invalidate()
                            return true
                        }
                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            val hx = viewport.screenToWorldX(event.getHistoricalX(0, h))
                            val hy = viewport.screenToWorldY(event.getHistoricalY(0, h))
                            val hp = if (isStylus) event.getHistoricalPressure(0, h).coerceIn(0.05f, 1f) else 0.5f
                            appendLivePointFiltered(hx, hy, hp)
                        }
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        appendLivePointFiltered(wx, wy, extractPressure(event, isStylus))
                        invalidate()
                    }

                    Interaction.ERASE -> {
                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            val hx = viewport.screenToWorldX(event.getHistoricalX(0, h))
                            val hy = viewport.screenToWorldY(event.getHistoricalY(0, h))
                            sweepErase(lastEraseWorldX, lastEraseWorldY, hx, hy)
                            lastEraseWorldX = hx
                            lastEraseWorldY = hy
                        }
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        sweepErase(lastEraseWorldX, lastEraseWorldY, wx, wy)
                        lastEraseWorldX = wx
                        lastEraseWorldY = wy
                        invalidate()
                    }

                    Interaction.DRAW_SHAPE -> {
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        liveShapePreview = liveShapePreview?.copy(
                            width = wx - dragStartWorldX,
                            height = wy - dragStartWorldY
                        )
                        invalidate()
                    }

                    Interaction.DRAW_LINEAR -> {
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        liveLinearPreview = liveLinearPreview?.let { current ->
                            val dx = wx - dragStartWorldX
                            val dy = wy - dragStartWorldY
                            current.copy(
                                width = abs(dx),
                                height = abs(dy),
                                points = listOf(SketchPoint(0f, 0f), SketchPoint(dx, dy))
                            )
                        }
                        invalidate()
                    }

                    Interaction.SELECT_DRAG -> {
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        dragAccumDx = wx - dragStartWorldX
                        dragAccumDy = wy - dragStartWorldY
                        invalidate()
                    }

                    Interaction.SELECT_RESIZE -> {
                        val el = resizingElement ?: return true
                        val wx = viewport.screenToWorldX(event.x)
                        val wy = viewport.screenToWorldY(event.y)
                        val rawW = max(36f, wx - el.x)
                        val rawH = max(36f, wy - el.y)
                        if (el is SketchElement.Image && el.width > 1f && el.height > 1f) {
                            // Keep exact aspect ratio when resizing images!
                            val ratio = el.width / el.height
                            resizePreviewWidth = rawW
                            resizePreviewHeight = max(36f, rawW / ratio)
                        } else {
                            resizePreviewWidth = rawW
                            resizePreviewHeight = rawH
                        }
                        invalidate()
                    }

                    Interaction.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (interaction) {
                    Interaction.PAN_ZOOM -> finishPanZoom()

                    Interaction.DRAW_PEN -> {
                        if (liveFreeDrawPoints.isNotEmpty() && action == MotionEvent.ACTION_UP) {
                            val el = SketchElement.FreeDraw.fromWorldPoints(
                                worldPoints = liveFreeDrawPoints.toList(),
                                strokeColor = strokeColor,
                                strokeWidth = strokeWidth,
                                opacity = 1f,
                                simulatePressure = !isStylus
                            )
                            liveFreeDrawPoints.clear()
                            interaction = Interaction.NONE
                            onElementCommitted?.invoke(el)
                        } else {
                            liveFreeDrawPoints.clear()
                            interaction = Interaction.NONE
                        }
                    }

                    Interaction.ERASE -> {
                        val toErase = pendingEraseIds.toSet()
                        pendingEraseIds.clear()
                        interaction = Interaction.NONE
                        if (toErase.isNotEmpty() && action == MotionEvent.ACTION_UP) {
                            onElementsErased?.invoke(toErase)
                        } else {
                            cacheManager.syncCaches(document, viewport, emptySet())
                        }
                    }

                    Interaction.DRAW_SHAPE -> {
                        val shape = liveShapePreview?.normalized()
                        liveShapePreview = null
                        interaction = Interaction.NONE
                        if (shape != null && action == MotionEvent.ACTION_UP &&
                            (shape.width >= 4f || shape.height >= 4f)
                        ) {
                            onElementCommitted?.invoke(shape)
                        }
                    }

                    Interaction.DRAW_LINEAR -> {
                        val linear = liveLinearPreview
                        liveLinearPreview = null
                        interaction = Interaction.NONE
                        if (linear != null && action == MotionEvent.ACTION_UP &&
                            hypot(linear.width, linear.height) >= 4f
                        ) {
                            onElementCommitted?.invoke(linear)
                        }
                    }

                    Interaction.SELECT_DRAG -> {
                        val el = draggingElement
                        val dx = dragAccumDx
                        val dy = dragAccumDy
                        draggingElement = null
                        dragAccumDx = 0f
                        dragAccumDy = 0f
                        interaction = Interaction.NONE
                        if (el != null && action == MotionEvent.ACTION_UP &&
                            (abs(dx) > 1f || abs(dy) > 1f)
                        ) {
                            onElementMoved?.invoke(el.id, dx, dy)
                        }
                    }

                    Interaction.SELECT_RESIZE -> {
                        val el = resizingElement
                        val nw = resizePreviewWidth
                        val nh = resizePreviewHeight
                        resizingElement = null
                        interaction = Interaction.NONE
                        if (el != null && action == MotionEvent.ACTION_UP && nw >= 36f && nh >= 36f) {
                            onElementResized?.invoke(el.id, nw, nh)
                        }
                    }

                    Interaction.NONE -> Unit
                }
                if (isStylus && !isStylusSideButtonPressed(event)) {
                    updateSideButtonState(false)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleSelectDown(wx: Float, wy: Float) {
        val activeLayer = document.activeLayer

        // First check if user grabbed the bottom-right resize knob of the currently selected element
        val currentSelected = selectedElementId?.let { id -> activeLayer.elements.find { it.id == id } }
        if (currentSelected != null && HitTest.hitTestResizeHandle(currentSelected, wx, wy, viewport.zoom)) {
            if (activeLayer.isLocked) {
                onActiveLayerBlocked?.invoke("Layer \"${activeLayer.name}\" đang bị khóa")
                return
            }
            interaction = Interaction.SELECT_RESIZE
            resizingElement = currentSelected
            resizePreviewWidth = currentSelected.width
            resizePreviewHeight = currentSelected.height
            invalidate()
            return
        }

        val hit = activeLayer.elements.asReversed().firstOrNull {
            HitTest.hitTestElement(it, wx, wy, 16f / viewport.zoom)
        }
        onElementSelected?.invoke(hit?.id)
        if (hit != null && !activeLayer.isLocked && activeLayer.isVisible) {
            interaction = Interaction.SELECT_DRAG
            draggingElement = hit
            dragStartWorldX = wx
            dragStartWorldY = wy
            dragAccumDx = 0f
            dragAccumDy = 0f
        } else if (hit != null && activeLayer.isLocked) {
            onActiveLayerBlocked?.invoke("Layer \"${activeLayer.name}\" đang bị khóa")
        }
        invalidate()
    }

    private fun sweepErase(x1: Float, y1: Float, x2: Float, y2: Float) {
        val eraseRadius = max(14f, strokeWidth * 2.2f) / viewport.zoom
        var addedAny = false
        for (el in document.activeLayer.elements) {
            if (el.id in pendingEraseIds) continue
            if (HitTest.strokeIntersectsElement(el, x1, y1, x2, y2, eraseRadius)) {
                pendingEraseIds.add(el.id)
                addedAny = true
            }
        }
        if (addedAny) {
            cacheManager.syncCaches(document, viewport, pendingEraseIds)
        }
    }

    private fun appendLivePointFiltered(wx: Float, wy: Float, pressure: Float) {
        val minDist = 1.5f / viewport.zoom
        if (liveFreeDrawPoints.isNotEmpty()) {
            val last = liveFreeDrawPoints.last()
            if (hypot(wx - last.x, wy - last.y) < minDist) return
        }
        liveFreeDrawPoints.add(SketchPoint(wx, wy, pressure))
    }

    private fun beginPanZoom(event: MotionEvent) {
        interaction = Interaction.PAN_ZOOM
        panPointerCount = event.pointerCount
        val (fx, fy) = computeFocus(event)
        panLastFocusX = fx
        panLastFocusY = fy
        pinchLastSpan = if (event.pointerCount >= 2) computeSpan(event) else 0f
    }

    private fun updatePanZoom(event: MotionEvent) {
        val count = event.pointerCount
        val (fx, fy) = computeFocus(event)
        val span = if (count >= 2) computeSpan(event) else 0f

        if (count != panPointerCount) {
            panPointerCount = count
            panLastFocusX = fx
            panLastFocusY = fy
            pinchLastSpan = span
            return
        }

        val dx = fx - panLastFocusX
        val dy = fy - panLastFocusY

        var newZoom = viewport.zoom
        var newOffsetX = viewport.offsetX + dx
        var newOffsetY = viewport.offsetY + dy

        if (count >= 2 && pinchLastSpan > 12f && span > 12f) {
            val scaleFactor = (span / pinchLastSpan).coerceIn(0.75f, 1.35f)
            val clampedZoom = (viewport.zoom * scaleFactor)
                .coerceIn(ViewportState.MIN_ZOOM, ViewportState.MAX_ZOOM)
            val actualScale = clampedZoom / viewport.zoom
            newOffsetX = fx - (fx - newOffsetX) * actualScale
            newOffsetY = fy - (fy - newOffsetY) * actualScale
            newZoom = clampedZoom
        }

        viewport = ViewportState(newOffsetX, newOffsetY, newZoom)
        panLastFocusX = fx
        panLastFocusY = fy
        pinchLastSpan = span
        invalidate()
    }

    private fun finishPanZoom() {
        interaction = Interaction.NONE
        panPointerCount = 0
        pinchLastSpan = 0f
        cacheManager.syncCaches(document, viewport, pendingEraseIds, deferForViewportGesture = false)
        onViewportChanged?.invoke(viewport)
        invalidate()
    }

    private fun cancelInProgressDrawing() {
        liveFreeDrawPoints.clear()
        liveShapePreview = null
        liveLinearPreview = null
        if (pendingEraseIds.isNotEmpty()) {
            pendingEraseIds.clear()
            cacheManager.syncCaches(document, viewport, emptySet())
        }
        draggingElement = null
        dragAccumDx = 0f
        dragAccumDy = 0f
        resizingElement = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 1. Infinite Mode or Page Mode background & pattern
        renderer.drawViewportBackground(canvas, document, viewport, width, height)

        cacheManager.ensureSize(width, height)
        if (interaction != Interaction.PAN_ZOOM) {
            cacheManager.syncCaches(document, viewport, pendingEraseIds, deferForViewportGesture = false)
        }

        val activeLayer = document.activeLayer

        // 2. Tier 1: Below-active layers cache blit
        cacheManager.drawBelowActive(canvas, viewport)

        // 3. Tier 2: Active layer static cache blit
        cacheManager.drawActiveStatic(canvas, activeLayer, viewport)

        // 4. Live stroke / shape / drag / resize overlay
        val hasLiveOverlay = liveFreeDrawPoints.isNotEmpty() ||
            liveShapePreview != null ||
            liveLinearPreview != null ||
            draggingElement != null ||
            resizingElement != null ||
            selectedElementId != null

        if (hasLiveOverlay) {
            canvas.save()
            canvas.translate(viewport.offsetX, viewport.offsetY)
            canvas.scale(viewport.zoom, viewport.zoom)

            if (liveFreeDrawPoints.isNotEmpty()) {
                renderer.drawLiveFreeDraw(
                    canvas = canvas,
                    worldPoints = liveFreeDrawPoints,
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    opacity = activeLayer.opacity
                )
            }

            liveShapePreview?.let { shape ->
                renderer.drawElement(canvas, shape, opacityMultiplier = activeLayer.opacity)
            }

            liveLinearPreview?.let { linear ->
                renderer.drawElement(canvas, linear, opacityMultiplier = activeLayer.opacity)
            }

            resizingElement?.let { el ->
                val preview = when (el) {
                    is SketchElement.Image -> el.resized(resizePreviewWidth, resizePreviewHeight)
                    is SketchElement.Shape -> el.copy(width = resizePreviewWidth, height = resizePreviewHeight)
                    else -> el
                }
                renderer.drawElement(canvas, preview, opacityMultiplier = activeLayer.opacity * 0.85f)
                renderer.drawSelectionBox(canvas, preview, viewport.zoom)
            } ?: draggingElement?.let { dragged ->
                val moved = dragged.translated(dragAccumDx, dragAccumDy)
                renderer.drawElement(canvas, moved, opacityMultiplier = activeLayer.opacity * 0.85f)
                renderer.drawSelectionBox(canvas, moved, viewport.zoom)
            } ?: selectedElementId?.let { selId ->
                activeLayer.elements.find { it.id == selId }?.let { sel ->
                    renderer.drawSelectionBox(canvas, sel, viewport.zoom)
                }
            }

            canvas.restore()
        }

        // 5. Tier 3: Above-active layers cache blit
        cacheManager.drawAboveActive(canvas, viewport)

        // 6. Live Eraser ring
        if (interaction == Interaction.ERASE) {
            val sx = viewport.worldToScreenX(lastEraseWorldX)
            val sy = viewport.worldToScreenY(lastEraseWorldY)
            val r = max(14f, strokeWidth * 2.2f)
            canvas.drawCircle(sx, sy, r, eraserTrailPaint)
        }

        // 7. S Pen hover nib preview
        if (hoverVisible) {
            if (isSideButtonEraserActive || activeTool == ToolType.ERASER) {
                val r = max(14f, strokeWidth * 2.2f)
                canvas.drawCircle(hoverScreenX, hoverScreenY, r, eraserTrailPaint)
            } else {
                hoverPaint.color = strokeColor
                hoverPaint.alpha = 180
                val r = max(4f, strokeWidth * viewport.zoom * 0.65f)
                canvas.drawCircle(hoverScreenX, hoverScreenY, r, hoverPaint)
            }
        }
    }

    private fun isStylusSideButtonPressed(event: MotionEvent): Boolean {
        val buttons = event.buttonState
        return (buttons and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 ||
            (buttons and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0
    }

    private fun updateSideButtonState(active: Boolean) {
        if (isSideButtonEraserActive != active) {
            isSideButtonEraserActive = active
            onStylusSideButtonEraserChanged?.invoke(active)
        }
    }

    private fun extractPressure(event: MotionEvent, isStylus: Boolean): Float {
        if (!isStylus) return 0.5f
        val p = event.pressure
        return if (p <= 0f) 0.5f else p.coerceIn(0.05f, 1.0f)
    }

    private fun computeFocus(event: MotionEvent): Pair<Float, Float> {
        var sx = 0f
        var sy = 0f
        val count = event.pointerCount
        for (i in 0 until count) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        return (sx / count) to (sy / count)
    }

    private fun computeSpan(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        return hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
    }

    private fun ToolType.toShapeKind(): ShapeKind = when (this) {
        ToolType.ELLIPSE -> ShapeKind.ELLIPSE
        ToolType.DIAMOND -> ShapeKind.DIAMOND
        else -> ShapeKind.RECTANGLE
    }
}
