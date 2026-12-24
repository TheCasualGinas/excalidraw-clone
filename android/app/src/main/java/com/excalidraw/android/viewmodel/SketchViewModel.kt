package com.excalidraw.android.viewmodel

import androidx.lifecycle.ViewModel
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.InputMode
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ToolType
import com.excalidraw.android.model.ViewportState
import com.excalidraw.android.model.newElementId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.max
import kotlin.math.min

data class PendingTextRequest(
    val worldX: Float,
    val worldY: Float,
    val editingElement: SketchElement.Text? = null
)

data class PendingImageImport(
    val base64Data: String,
    val mimeType: String,
    val pixelWidth: Int,
    val pixelHeight: Int
)

data class SketchUiState(
    val document: SketchDocument = SketchDocument(),
    val activeTool: ToolType = ToolType.PEN,
    val inputMode: InputMode = InputMode.SPEN_PRIORITY,
    val isStylusSideButtonEraser: Boolean = false,
    val strokeColor: Int = ExcalidrawPalette.strokeColors.first(),
    val fillColor: Int = ExcalidrawPalette.fillColors.first(),
    val fillStyle: FillStyle = FillStyle.NONE,
    val strokeWidth: Float = 4f,
    val strokeStyle: StrokeStyle = StrokeStyle.SOLID,
    val roughness: Int = 1,
    val selectedElementId: String? = null,
    val viewport: ViewportState = ViewportState(),
    val isImmersiveMode: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val pendingTextRequest: PendingTextRequest? = null,
    val pendingImageImport: PendingImageImport? = null,
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val statusMessage: String? = null
)

class SketchViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(SketchUiState())
    val uiState: StateFlow<SketchUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<SketchDocument>()
    private val redoStack = ArrayDeque<SketchDocument>()
    private var revisionCounter = 2L

    private companion object {
        const val MAX_HISTORY = 60
    }

    var onDocumentAutoSaveRequested: ((SketchDocument) -> Unit)? = null

    fun loadDocument(doc: SketchDocument, message: String? = null) {
        undoStack.clear()
        redoStack.clear()
        val normalized = normalizeDocument(doc)
        val nextStrokeColor = if (normalized.isDarkTheme && _uiState.value.strokeColor == 0xFF1E1E1E.toInt()) {
            0xFFF8F9FA.toInt()
        } else if (!normalized.isDarkTheme && _uiState.value.strokeColor == 0xFFF8F9FA.toInt()) {
            0xFF1E1E1E.toInt()
        } else {
            _uiState.value.strokeColor
        }
        _uiState.update {
            it.copy(
                document = normalized,
                strokeColor = nextStrokeColor,
                selectedElementId = null,
                viewport = ViewportState(),
                canUndo = false,
                canRedo = false,
                statusMessage = message
            )
        }
    }

    fun newDocument() {
        val current = _uiState.value.document
        val fresh = SketchDocument(
            title = "Untitled Sketch",
            backgroundColor = if (current.isDarkTheme) ExcalidrawPalette.DARK_BG else ExcalidrawPalette.LIGHT_BG,
            isDarkTheme = current.isDarkTheme,
            canvasMode = current.canvasMode,
            canvasPattern = current.effectivePattern,
            layers = listOf(Layer(id = newElementId(), name = "Layer 1", zIndex = 0, revision = nextRevision()))
        ).let { it.copy(activeLayerId = it.layers.first().id) }
        commitDocumentMutation(fresh)
        _uiState.update { it.copy(selectedElementId = null, viewport = ViewportState(), statusMessage = "Đã tạo bản vẽ mới") }
    }

    fun selectTool(tool: ToolType) {
        _uiState.update {
            it.copy(
                activeTool = tool,
                selectedElementId = if (tool == ToolType.SELECT) it.selectedElementId else null
            )
        }
    }

    fun toggleInputMode() {
        _uiState.update { state ->
            val next = if (state.inputMode == InputMode.SPEN_PRIORITY) {
                InputMode.TOUCH_AND_SPEN
            } else {
                InputMode.SPEN_PRIORITY
            }
            val msg = if (next == InputMode.SPEN_PRIORITY) {
                "Chế độ S Pen: Bút để vẽ, ngón tay để pan/zoom"
            } else {
                "Chế độ Touch + S Pen: Ngón tay và bút đều vẽ được"
            }
            state.copy(inputMode = next, statusMessage = msg)
        }
    }

    fun setStylusSideButtonEraser(active: Boolean) {
        if (_uiState.value.isStylusSideButtonEraser != active) {
            _uiState.update { it.copy(isStylusSideButtonEraser = active) }
        }
    }

    fun setCanvasMode(mode: CanvasMode) {
        val current = _uiState.value.document
        if (current.canvasMode == mode) return
        val coercedPattern = current.canvasPattern.coerceFor(mode)
        val nextDoc = current.copy(canvasMode = mode, canvasPattern = coercedPattern)
        val msg = if (mode == CanvasMode.PAGE) {
            "Chế độ Page Mode (hỗ trợ Dotted, Lines, Square, Blank)"
        } else {
            "Chế độ Infinite Mode"
        }
        _uiState.update { it.copy(document = nextDoc, statusMessage = msg) }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun setCanvasPattern(pattern: CanvasPattern) {
        val current = _uiState.value.document
        val safePattern = pattern.coerceFor(current.canvasMode)
        if (current.canvasPattern == safePattern) return
        val nextDoc = current.copy(canvasPattern = safePattern)
        _uiState.update { it.copy(document = nextDoc) }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun setStrokeColor(color: Int) {
        _uiState.update { it.copy(strokeColor = color) }
    }

    fun setFillColor(color: Int) {
        _uiState.update { state ->
            val nextStyle = when {
                color == 0x00000000 -> FillStyle.NONE
                state.fillStyle == FillStyle.NONE -> FillStyle.HACHURE
                else -> state.fillStyle
            }
            state.copy(fillColor = color, fillStyle = nextStyle)
        }
    }

    fun setFillStyle(style: FillStyle) {
        _uiState.update { it.copy(fillStyle = style) }
    }

    fun setStrokeWidth(width: Float) {
        _uiState.update { it.copy(strokeWidth = width.coerceIn(1.5f, 24f)) }
    }

    fun setStrokeStyle(style: StrokeStyle) {
        _uiState.update { it.copy(strokeStyle = style) }
    }

    fun toggleRoughness() {
        _uiState.update { it.copy(roughness = if (it.roughness == 0) 1 else 0) }
    }

    fun toggleDarkCanvas() {
        val current = _uiState.value.document
        val nextDark = !current.isDarkTheme
        val nextBg = if (nextDark) ExcalidrawPalette.DARK_BG else ExcalidrawPalette.LIGHT_BG
        val nextStroke = when {
            nextDark && _uiState.value.strokeColor == 0xFF1E1E1E.toInt() -> 0xFFF8F9FA.toInt()
            !nextDark && _uiState.value.strokeColor == 0xFFF8F9FA.toInt() -> 0xFF1E1E1E.toInt()
            else -> _uiState.value.strokeColor
        }
        val nextDoc = current.copy(isDarkTheme = nextDark, backgroundColor = nextBg)
        _uiState.update { it.copy(document = nextDoc, strokeColor = nextStroke) }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun toggleImmersiveMode() {
        _uiState.update { it.copy(isImmersiveMode = !it.isImmersiveMode) }
    }

    fun updateViewport(viewport: ViewportState) {
        _uiState.update { it.copy(viewport = viewport) }
    }

    fun resetViewport(targetViewport: ViewportState = ViewportState()) {
        _uiState.update { it.copy(viewport = targetViewport, statusMessage = "Đã đặt lại góc nhìn") }
    }

    fun selectElement(id: String?) {
        _uiState.update { it.copy(selectedElementId = id) }
    }

    fun deleteSelectedElement() {
        val id = _uiState.value.selectedElementId ?: return
        eraseElements(setOf(id))
        _uiState.update { it.copy(selectedElementId = null) }
    }

    fun addElementToActiveLayer(element: SketchElement) {
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(
                    elements = layer.elements + element,
                    revision = nextRevision()
                )
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.copy(layers = updatedLayers))
    }

    fun eraseElements(ids: Set<String>) {
        if (ids.isEmpty()) return
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val remaining = active.elements.filterNot { it.id in ids }
        if (remaining.size == active.elements.size) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(elements = remaining, revision = nextRevision())
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.copy(layers = updatedLayers))
    }

    fun moveElementInActiveLayer(elementId: String, dx: Float, dy: Float) {
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(
                    elements = layer.elements.map { el ->
                        if (el.id == elementId) el.translated(dx, dy) else el
                    },
                    revision = nextRevision()
                )
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.copy(layers = updatedLayers))
    }

    fun resizeElementInActiveLayer(elementId: String, newWidth: Float, newHeight: Float) {
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(
                    elements = layer.elements.map { el ->
                        if (el.id != elementId) {
                            el
                        } else when (el) {
                            is SketchElement.Image -> el.resized(newWidth, newHeight)
                            is SketchElement.Shape -> el.copy(
                                width = max(24f, newWidth),
                                height = max(24f, newHeight)
                            )
                            else -> el
                        }
                    },
                    revision = nextRevision()
                )
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.copy(layers = updatedLayers))
    }

    // ==================== Image Insertion ====================

    fun stageImageImport(pending: PendingImageImport) {
        _uiState.update { it.copy(pendingImageImport = pending) }
    }

    fun dismissImageImport() {
        _uiState.update { it.copy(pendingImageImport = null) }
    }

    fun confirmInsertImage(
        createNewLayer: Boolean,
        layerOpacity: Float,
        worldCenterX: Float,
        worldCenterY: Float
    ) {
        val pending = _uiState.value.pendingImageImport ?: return
        _uiState.update { it.copy(pendingImageImport = null) }

        val doc = _uiState.value.document
        val clampedOpacity = layerOpacity.coerceIn(0.05f, 1f)

        // Fit inserted image comfortably into the page or viewport while preserving aspect ratio
        val maxSpan = if (doc.canvasMode == CanvasMode.PAGE) {
            min(doc.pageWidth * 0.78f, 640f)
        } else {
            540f
        }
        val pw = max(1, pending.pixelWidth).toFloat()
        val ph = max(1, pending.pixelHeight).toFloat()
        val scale = min(maxSpan / pw, maxSpan / ph).coerceAtMost(1f)
        val drawW = max(64f, pw * scale)
        val drawH = max(64f, ph * scale)

        val cx = if (doc.canvasMode == CanvasMode.PAGE) doc.pageWidth * 0.5f else worldCenterX
        val cy = if (doc.canvasMode == CanvasMode.PAGE) doc.pageHeight * 0.5f else worldCenterY

        val imageElement = SketchElement.Image(
            x = cx - drawW * 0.5f,
            y = cy - drawH * 0.5f,
            width = drawW,
            height = drawH,
            imageDataBase64 = pending.base64Data,
            mimeType = pending.mimeType
        )

        if (createNewLayer) {
            val sorted = doc.sortedLayers
            val activeIdx = sorted.indexOfFirst { it.id == doc.activeLayerId }.coerceAtLeast(0)
            val imageLayerCount = doc.layers.count { it.name.startsWith("Ảnh") } + 1
            val newLayer = Layer(
                id = newElementId(),
                name = "Ảnh $imageLayerCount",
                zIndex = activeIdx + 1,
                isVisible = true,
                isLocked = false,
                opacity = clampedOpacity,
                elements = listOf(imageElement),
                revision = nextRevision()
            )
            val mutable = sorted.toMutableList()
            mutable.add(activeIdx + 1, newLayer)
            val reindexed = mutable.mapIndexed { i, l -> l.copy(zIndex = i) }
            commitDocumentMutation(doc.copy(layers = reindexed, activeLayerId = newLayer.id))
            _uiState.update {
                it.copy(
                    activeTool = ToolType.SELECT,
                    selectedElementId = imageElement.id,
                    statusMessage = "Đã chèn ảnh vào layer mới \"${newLayer.name}\" (Opacity ${(clampedOpacity * 100).toInt()}%)"
                )
            }
        } else {
            val active = doc.activeLayer
            if (active.isLocked) {
                showMessage("Layer \"${active.name}\" đang bị khóa — hãy chọn tạo layer mới hoặc mở khóa")
                return
            }
            val updatedLayers = doc.layers.map { layer ->
                if (layer.id == active.id) {
                    layer.copy(
                        isVisible = true,
                        opacity = clampedOpacity,
                        elements = layer.elements + imageElement,
                        revision = nextRevision()
                    )
                } else {
                    layer
                }
            }
            commitDocumentMutation(doc.copy(layers = updatedLayers))
            _uiState.update {
                it.copy(
                    activeTool = ToolType.SELECT,
                    selectedElementId = imageElement.id,
                    statusMessage = "Đã chèn ảnh vào \"${active.name}\" — kéo góc tròn để đổi kích thước"
                )
            }
        }
    }

    // ==================== Text Input ====================

    fun requestTextInput(worldX: Float, worldY: Float, editing: SketchElement.Text?) {
        _uiState.update { it.copy(pendingTextRequest = PendingTextRequest(worldX, worldY, editing)) }
    }

    fun dismissTextInput() {
        _uiState.update { it.copy(pendingTextRequest = null) }
    }

    fun commitText(text: String, fontSize: Float, measuredWidth: Float, measuredHeight: Float) {
        val req = _uiState.value.pendingTextRequest ?: return
        _uiState.update { it.copy(pendingTextRequest = null) }
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return

        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val editing = req.editingElement
        val updatedLayers = doc.layers.map { layer ->
            if (layer.id != active.id) {
                layer
            } else if (editing != null) {
                layer.copy(
                    elements = layer.elements.map { el ->
                        if (el.id == editing.id) {
                            editing.copy(
                                text = trimmed,
                                fontSize = fontSize,
                                width = measuredWidth,
                                height = measuredHeight,
                                strokeColor = _uiState.value.strokeColor
                            )
                        } else {
                            el
                        }
                    },
                    revision = nextRevision()
                )
            } else {
                val newText = SketchElement.Text(
                    x = req.worldX,
                    y = req.worldY,
                    width = measuredWidth,
                    height = measuredHeight,
                    text = trimmed,
                    fontSize = fontSize,
                    strokeColor = _uiState.value.strokeColor
                )
                layer.copy(elements = layer.elements + newText, revision = nextRevision())
            }
        }
        commitDocumentMutation(doc.copy(layers = updatedLayers))
    }

    // ==================== Layer Management ====================

    fun addLayer() {
        val doc = _uiState.value.document
        val sorted = doc.sortedLayers
        val activeIdx = sorted.indexOfFirst { it.id == doc.activeLayerId }.coerceAtLeast(0)
        val nextNum = doc.layers.size + 1
        val newLayer = Layer(
            id = newElementId(),
            name = "Layer $nextNum",
            zIndex = activeIdx + 1,
            revision = nextRevision()
        )
        val mutable = sorted.toMutableList()
        mutable.add(activeIdx + 1, newLayer)
        val reindexed = mutable.mapIndexed { idx, l -> l.copy(zIndex = idx) }
        commitDocumentMutation(doc.copy(layers = reindexed, activeLayerId = newLayer.id))
    }

    fun selectLayer(layerId: String) {
        val doc = _uiState.value.document
        if (doc.layers.none { it.id == layerId }) return
        val nextDoc = doc.copy(activeLayerId = layerId)
        _uiState.update { it.copy(document = nextDoc, selectedElementId = null) }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun renameLayer(layerId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val doc = _uiState.value.document
        val updated = doc.layers.map { if (it.id == layerId) it.copy(name = trimmed) else it }
        commitDocumentMutation(doc.copy(layers = updated))
    }

    fun toggleLayerVisibility(layerId: String) {
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(isVisible = !layer.isVisible) else layer
        }
        commitDocumentMutation(doc.copy(layers = updated))
    }

    fun toggleLayerLock(layerId: String) {
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(isLocked = !layer.isLocked) else layer
        }
        commitDocumentMutation(doc.copy(layers = updated))
    }

    fun setLayerOpacity(layerId: String, opacity: Float, recordHistory: Boolean = false) {
        val clamped = opacity.coerceIn(0f, 1f)
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(opacity = clamped) else layer
        }
        val nextDoc = doc.copy(layers = updated)
        if (recordHistory) {
            commitDocumentMutation(nextDoc)
        } else {
            _uiState.update { it.copy(document = nextDoc) }
            onDocumentAutoSaveRequested?.invoke(nextDoc)
        }
    }

    fun duplicateLayer(layerId: String) {
        val doc = _uiState.value.document
        val sorted = doc.sortedLayers
        val idx = sorted.indexOfFirst { it.id == layerId }
        if (idx < 0) return
        val src = sorted[idx]
        val clonedElements = src.elements.map { el ->
            when (el) {
                is SketchElement.FreeDraw -> el.copy(id = newElementId())
                is SketchElement.Shape -> el.copy(id = newElementId())
                is SketchElement.Linear -> el.copy(id = newElementId())
                is SketchElement.Text -> el.copy(id = newElementId())
                is SketchElement.Image -> el.copy(id = newElementId())
            }
        }
        val copy = src.copy(
            id = newElementId(),
            name = "${src.name} (Copy)",
            isLocked = false,
            elements = clonedElements,
            revision = nextRevision()
        )
        val mutable = sorted.toMutableList()
        mutable.add(idx + 1, copy)
        val reindexed = mutable.mapIndexed { i, l -> l.copy(zIndex = i) }
        commitDocumentMutation(doc.copy(layers = reindexed, activeLayerId = copy.id))
    }

    fun mergeLayerDown(layerId: String) {
        val doc = _uiState.value.document
        val sorted = doc.sortedLayers
        val idx = sorted.indexOfFirst { it.id == layerId }
        if (idx <= 0) return
        val top = sorted[idx]
        val bottom = sorted[idx - 1]
        if (bottom.isLocked) {
            showMessage("Layer bên dưới đang bị khóa")
            return
        }
        val adjustedTopElements = top.elements.map { el ->
            val mergedOpacity = (el.opacity * top.opacity).coerceIn(0f, 1f)
            when (el) {
                is SketchElement.FreeDraw -> el.copy(opacity = mergedOpacity)
                is SketchElement.Shape -> el.copy(opacity = mergedOpacity)
                is SketchElement.Linear -> el.copy(opacity = mergedOpacity)
                is SketchElement.Text -> el.copy(opacity = mergedOpacity)
                is SketchElement.Image -> el.copy(opacity = mergedOpacity)
            }
        }
        val mergedBottom = bottom.copy(
            elements = bottom.elements + adjustedTopElements,
            revision = nextRevision()
        )
        val mutable = sorted.toMutableList()
        mutable[idx - 1] = mergedBottom
        mutable.removeAt(idx)
        val reindexed = mutable.mapIndexed { i, l -> l.copy(zIndex = i) }
        commitDocumentMutation(doc.copy(layers = reindexed, activeLayerId = mergedBottom.id))
    }

    fun deleteLayer(layerId: String) {
        val doc = _uiState.value.document
        if (doc.layers.size <= 1) {
            showMessage("Cần giữ lại ít nhất 1 layer")
            return
        }
        val sorted = doc.sortedLayers
        val idx = sorted.indexOfFirst { it.id == layerId }
        if (idx < 0) return
        val remaining = sorted.filterNot { it.id == layerId }
            .mapIndexed { i, l -> l.copy(zIndex = i) }
        val nextActiveId = if (doc.activeLayerId == layerId) {
            remaining[idx.coerceAtMost(remaining.lastIndex)].id
        } else {
            doc.activeLayerId
        }
        commitDocumentMutation(doc.copy(layers = remaining, activeLayerId = nextActiveId))
    }

    fun reorderLayersDisplayOrder(fromDisplayIndex: Int, toDisplayIndex: Int) {
        val doc = _uiState.value.document
        val topToBottom = doc.sortedLayers.asReversed().toMutableList()
        if (fromDisplayIndex !in topToBottom.indices || toDisplayIndex !in topToBottom.indices) return
        if (fromDisplayIndex == toDisplayIndex) return

        val moved = topToBottom.removeAt(fromDisplayIndex)
        topToBottom.add(toDisplayIndex, moved)

        val bottomToTop = topToBottom.asReversed()
            .mapIndexed { idx, layer -> layer.copy(zIndex = idx) }
        commitDocumentMutation(doc.copy(layers = bottomToTop))
    }

    fun clearActiveLayer() {
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked) {
            showMessage("Layer \"${active.name}\" đang bị khóa")
            return
        }
        if (active.elements.isEmpty()) return
        val updated = doc.layers.map {
            if (it.id == active.id) it.copy(elements = emptyList(), revision = nextRevision()) else it
        }
        commitDocumentMutation(doc.copy(layers = updated))
    }

    // ==================== Update State ====================

    fun setUpdateState(state: UpdateUiState) {
        _uiState.update { it.copy(updateState = state) }
    }

    // ==================== Undo / Redo ====================

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _uiState.value.document
        redoStack.addLast(current)
        val previous = undoStack.removeLast()
        _uiState.update {
            it.copy(
                document = previous,
                selectedElementId = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        onDocumentAutoSaveRequested?.invoke(previous)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _uiState.value.document
        undoStack.addLast(current)
        val next = redoStack.removeLast()
        _uiState.update {
            it.copy(
                document = next,
                selectedElementId = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        onDocumentAutoSaveRequested?.invoke(next)
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun commitDocumentMutation(nextDoc: SketchDocument) {
        val current = _uiState.value.document
        undoStack.addLast(current)
        while (undoStack.size > MAX_HISTORY) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        _uiState.update {
            it.copy(
                document = nextDoc,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false
            )
        }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    private fun normalizeDocument(doc: SketchDocument): SketchDocument {
        val safeLayers = if (doc.layers.isEmpty()) {
            listOf(Layer(id = "layer-1", name = "Layer 1", zIndex = 0, revision = nextRevision()))
        } else {
            doc.layers.sortedBy { it.zIndex }.mapIndexed { idx, l ->
                l.copy(zIndex = idx, revision = if (l.revision <= 0L) nextRevision() else l.revision)
            }
        }
        val activeId = if (safeLayers.any { it.id == doc.activeLayerId }) {
            doc.activeLayerId
        } else {
            safeLayers.last().id
        }
        return doc.copy(
            canvasPattern = doc.canvasPattern.coerceFor(doc.canvasMode),
            layers = safeLayers,
            activeLayerId = activeId
        )
    }

    private fun nextRevision(): Long = revisionCounter++
}
