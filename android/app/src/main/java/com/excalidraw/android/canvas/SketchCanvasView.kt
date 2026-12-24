package com.excalidraw.android.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * High-performance low-latency native Android View tailored for Samsung S Pen & stylus sketching.
 *
 * Input priority design:
 * - TOOL_TYPE_STYLUS: Draws/erases/shapes immediately using MotionEvent historical coalescing
 *   (120Hz/240Hz smooth curves) + requestUnbufferedDispatch() to eliminate input queue delay.
 * - S Pen Side Button (BUTTON_STYLUS_PRIMARY / SECONDARY): Holding side button instantaneously
 *   switches to Eraser (even while hovering or mid-session) and restores previous tool on release.
 * - TOOL_TYPE_ERASER: Automatic Eraser.
 * - TOOL_TYPE_FINGER:
 *   * In SPEN_PRIORITY mode (default): 1-finger pans, 2-finger pinch zooms/pans (zero palm marks).
 *   * In TOUCH_AND_SPEN mode: 1-finger draws (with palm-rejection cooldown after stylus activity),
 *     2-finger pinch zooms/pans.
 */
class SketchCanvasView(
    context: Context,
    val renderer: SketchRenderer = SketchRenderer(context)
) : View(context) {

    val cacheManager = LayerCacheManager(renderer)

    // Current immutable document & tool settings synced from Compose state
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

    // Callbacks back into ViewModel
    var onElementCommitted: ((SketchElement) -> Unit)? = null
    var onElementsErased: ((Set<String>) -> Unit)? = null
    var onElementMoved: ((String, Float, Float) -> Unit)? = null
    var onElementSelected: ((String?) -> Unit)? = null
    var onTextRequested: ((Float, Float, SketchElement.Text?) -> Unit)? = null
    var onViewportChanged: ((ViewportState) -> Unit)? = null
    var onStylusSideButtonEraserChanged: ((Boolean) -> Unit)? = null
    var onActiveLayerBlocked: ((String) -> Unit)? = null

    // Live interaction state (zero-allocation during ACTION_MOVE)
    private enum class Interaction {
        NONE,
        DRAW_PEN,
        DRAW_SHAPE,
        DRAW_LINEAR,
        ERASE,
        SELECT_DRAG,
        PAN_ZOOM
    }

    private var interaction = Interaction.NONE
    private var isSideButtonEraserActive = false
    private var lastStylusTimestampMs: Long = 0L

    // Live stroke / preview buffers
    private val liveFreeDrawPoints = ArrayList<SketchPoint>(256)
    private var liveShapePreview: SketchElement.Shape? = null
    private var liveLinearPreview: SketchElement.Linear? = null
    private var dragStartWorldX = 0f
    private var dragStartWorldY = 0f

    // Eraser sweep state
    private var lastEraseWorldX = 0f
    private var lastEraseWorldY = 0f
    private val pendingEraseIds = LinkedHashSet<String>()

    // Select & drag state
    private var draggingElement: SketchElement? = null
    private var dragAccumDx = 0f
    private var dragAccumDy = 0f

    // Pan & Zoom gesture state
    private var panLastFocusX = 0f
    private var panLastFocusY = 0f
    private var pinchLastSpan = 0f
    private var panPointerCount = 0

    // Stylus hover preview state
    private var hoverVisible = false
    private var hoverScreenX = 0f
    private var hoverScreenY = 0f

    // Reusable UI overlay paints
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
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
        if (vpChanged) {
            this.viewport = viewport
        }
        if (docChanged || vpChanged) {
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
            // Eliminate Android's vsync input buffering latency for S Pen!
            if (action == MotionEvent.ACTION_DOWN) {
                requestUnbufferedDispatch(event)
            }
        }

        // Handle 2+ finger pan/zoom at any time (unless stylus is actively drawing)
        if (!isStylus && event.pointerCount >= 2) {
            if (interaction != Interaction.PAN_ZOOM) {
                cancelInProgressDrawing()
                beginPanZoom(event)
            } else {
                updatePanZoom(event)
            }
            if (action == MotionEvent.ACTION_POINTER_UP && event.pointerCount <= 2) {
                // Re-anchor focus to the remaining finger cleanly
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
                // In S Pen priority mode, finger is strictly for smooth pan & zoom!
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        beginPanZoom(event)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (interaction == Interaction.PAN_ZOOM) {
                            updatePanZoom(event)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        finishPanZoom()
                        return true
                    }
                }
                return true
            } else if (isPalmTouch && interaction == Interaction.NONE) {
                // Ignore accidental palm resting on screen in touch-and-S-Pen mode
                return true
            }
        }

        // Stylus or single-finger drawing/editing path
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

                // Check active layer lock / visibility before mutating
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
                        // Check if user tapped an existing Text element on active layer to edit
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
                        // Switch mid-stroke to eraser if user presses S Pen side button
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
                        // Coalesce ALL historical S Pen points for ultra-smooth curves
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
                                width = kotlin.math.abs(dx),
                                height = kotlin.math.abs(dy),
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
                            (kotlin.math.abs(dx) > 1f || kotlin.math.abs(dy) > 1f)
                        ) {
                            onElementMoved?.invoke(el.id, dx, dy)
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
            // Zoom cleanly around the pinch focal point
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
        // Re-rasterize crisp 1:1 vector layer caches at the new viewport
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
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 1. Background & subtle tactile dot grid
        canvas.drawColor(document.backgroundColor)
        drawSubtleDotGrid(canvas)

        // Ensure caches are initialized
        cacheManager.ensureSize(width, height)
        if (interaction != Interaction.PAN_ZOOM) {
            cacheManager.syncCaches(document, viewport, pendingEraseIds, deferForViewportGesture = false)
        }

        val activeLayer = document.activeLayer

        // 2. Tier 1: Cached layers strictly BELOW active layer (O(1) bitmap blit)
        cacheManager.drawBelowActive(canvas, viewport)

        // 3. Tier 2: Cached static elements of active layer (O(1) bitmap blit with layer opacity)
        cacheManager.drawActiveStatic(canvas, activeLayer, viewport)

        // 4. Live in-progress stroke / shape / arrow / dragged element (drawn directly in world space)
        val hasLiveOverlay = liveFreeDrawPoints.isNotEmpty() ||
            liveShapePreview != null ||
            liveLinearPreview != null ||
            draggingElement != null ||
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

            draggingElement?.let { dragged ->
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

        // 5. Tier 3: Cached layers strictly ABOVE active layer (O(1) bitmap blit)
        cacheManager.drawAboveActive(canvas, viewport)

        // 6. Live Eraser ring while erasing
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

    private fun drawSubtleDotGrid(canvas: Canvas) {
        val baseSpacing = 36f
        val step = baseSpacing * viewport.zoom
        if (step < 14f) return

        gridPaint.color = if (document.isDarkTheme) {
            Color.argb(38, 255, 255, 255)
        } else {
            Color.argb(36, 30, 30, 30)
        }
        val radius = max(1.2f, min(2.2f, viewport.zoom * 1.4f))

        val startX = ((viewport.offsetX % step) + step) % step
        val startY = ((viewport.offsetY % step) + step) % step

        var x = startX
        while (x < width) {
            var y = startY
            while (y < height) {
                canvas.drawCircle(x, y, radius, gridPaint)
                y += step
            }
            x += step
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
