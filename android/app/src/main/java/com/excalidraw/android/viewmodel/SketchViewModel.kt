package com.excalidraw.android.viewmodel

import androidx.lifecycle.ViewModel
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.GestureSettings
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.ProjectSummary
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPage
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ThemePreference
import com.excalidraw.android.model.ToolType
import com.excalidraw.android.model.ViewportState
import com.excalidraw.android.model.newElementId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.max
import kotlin.math.min

enum class ScreenRoute {
    PROJECTS,
    EDITOR
}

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
    val screenRoute: ScreenRoute = ScreenRoute.PROJECTS,
    val projects: List<ProjectSummary> = emptyList(),
    val archivedProjects: List<ProjectSummary> = emptyList(),
    val document: SketchDocument = SketchDocument(),
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val systemIsDark: Boolean = false,
    val activeTool: ToolType = ToolType.PEN,
    val gestureSettings: GestureSettings = GestureSettings(),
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
) {
    val effectiveDarkTheme: Boolean
        get() = when (themePreference) {
            ThemePreference.SYSTEM -> systemIsDark
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
        }
}

class SketchViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(SketchUiState())
    val uiState: StateFlow<SketchUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<SketchDocument>()
    private val redoStack = ArrayDeque<SketchDocument>()
    private val pendingHandwritingIds = ArrayList<String>()
    private var revisionCounter = 2L

    private companion object {
        const val MAX_HISTORY = 60
    }

    var onDocumentAutoSaveRequested: ((SketchDocument) -> Unit)? = null
    var onDocumentImmediateSaveRequested: ((SketchDocument) -> Unit)? = null
    var onPreferencesChanged: ((ThemePreference, GestureSettings) -> Unit)? = null
    var onHandwritingAutoConvertRequested: ((List<String>) -> Unit)? = null

    fun getPendingHandwritingStrokeIds(): List<String> = pendingHandwritingIds.toList()

    fun setProjectsList(list: List<ProjectSummary>) {
        _uiState.update { it.copy(projects = list) }
    }

    fun setArchivedProjectsList(list: List<ProjectSummary>) {
        _uiState.update { it.copy(archivedProjects = list) }
    }

    fun applyInitialPreferences(themePref: ThemePreference, gestures: GestureSettings, systemIsDark: Boolean) {
        val dark = when (themePref) {
            ThemePreference.SYSTEM -> systemIsDark
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
        }
        _uiState.update { state ->
            val syncedDoc = syncDocumentTheme(state.document, dark)
            val syncedStroke = adjustDefaultStrokeColor(state.strokeColor, dark)
            state.copy(
                themePreference = themePref,
                systemIsDark = systemIsDark,
                gestureSettings = gestures,
                document = syncedDoc,
                strokeColor = syncedStroke
            )
        }
    }

    fun updateSystemDarkTheme(systemIsDark: Boolean) {
        val state = _uiState.value
        if (state.systemIsDark == systemIsDark) return
        val nextDark = when (state.themePreference) {
            ThemePreference.SYSTEM -> systemIsDark
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
        }
        _uiState.update { s ->
            s.copy(
                systemIsDark = systemIsDark,
                document = syncDocumentTheme(s.document, nextDark),
                strokeColor = adjustDefaultStrokeColor(s.strokeColor, nextDark)
            )
        }
    }

    fun setThemePreference(pref: ThemePreference) {
        val state = _uiState.value
        val nextDark = when (pref) {
            ThemePreference.SYSTEM -> state.systemIsDark
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
        }
        val nextDoc = syncDocumentTheme(state.document, nextDark)
        _uiState.update { s ->
            s.copy(
                themePreference = pref,
                document = nextDoc,
                strokeColor = adjustDefaultStrokeColor(s.strokeColor, nextDark)
            )
        }
        onPreferencesChanged?.invoke(pref, state.gestureSettings)
        if (state.screenRoute == ScreenRoute.EDITOR) {
            onDocumentAutoSaveRequested?.invoke(nextDoc)
        }
    }

    fun updateGestureSettings(settings: GestureSettings) {
        _uiState.update { it.copy(gestureSettings = settings) }
        onPreferencesChanged?.invoke(_uiState.value.themePreference, settings)
    }

    // ==================== Navigation & Multi-Project ====================

    fun openDocumentInEditor(doc: SketchDocument, message: String? = null) {
        undoStack.clear()
        redoStack.clear()
        pendingHandwritingIds.clear()
        val dark = _uiState.value.effectiveDarkTheme
        val normalized = syncDocumentTheme(normalizeDocument(doc), dark)
        _uiState.update { s ->
            s.copy(
                screenRoute = ScreenRoute.EDITOR,
                document = normalized,
                strokeColor = adjustDefaultStrokeColor(s.strokeColor, dark),
                selectedElementId = null,
                viewport = ViewportState(),
                canUndo = false,
                canRedo = false,
                statusMessage = message
            )
        }
    }

    fun createAndOpenProject(
        title: String,
        mode: CanvasMode,
        pageWidth: Float = SketchDocument.DEFAULT_PAGE_WIDTH,
        pageHeight: Float = SketchDocument.DEFAULT_PAGE_HEIGHT
    ) {
        val dark = _uiState.value.effectiveDarkTheme
        val clampedW = pageWidth.coerceIn(300f, 3200f)
        val clampedH = pageHeight.coerceIn(300f, 4800f)
        val doc = SketchDocument.createNew(
            title = title.trim().ifEmpty { "Bản vẽ mới" },
            canvasMode = mode,
            isDarkTheme = dark
        ).copy(pageWidth = clampedW, pageHeight = clampedH)
        openDocumentInEditor(
            doc,
            if (mode == CanvasMode.PAGE) "Đã tạo dự án Page Mode (10 trang)" else "Đã tạo dự án Infinite Mode"
        )
        onDocumentImmediateSaveRequested?.invoke(doc)
    }

    fun exitEditorToProjects() {
        val doc = _uiState.value.document
        pendingHandwritingIds.clear()
        onDocumentImmediateSaveRequested?.invoke(doc)
        _uiState.update {
            it.copy(
                screenRoute = ScreenRoute.PROJECTS,
                isImmersiveMode = false,
                selectedElementId = null
            )
        }
    }

    fun renameCurrentDocument(newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        val nextDoc = _uiState.value.document.copy(title = trimmed, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(document = nextDoc) }
        onDocumentImmediateSaveRequested?.invoke(nextDoc)
    }

    // ==================== Multi-Page Navigation (Page Mode) ====================

    fun goToPage(index: Int) {
        val doc = _uiState.value.document.ensureAtLeastPages(1)
        val clamped = index.coerceIn(0, doc.pages.lastIndex)
        if (clamped == doc.currentPageIndex) return
        pendingHandwritingIds.clear()
        val targetPage = doc.pages[clamped]
        val nextDoc = doc.copy(
            currentPageIndex = clamped,
            layers = targetPage.layers,
            activeLayerId = targetPage.effectiveActiveLayerId
        )
        _uiState.update {
            it.copy(
                document = nextDoc,
                selectedElementId = null
            )
        }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun nextPage() {
        val doc = _uiState.value.document
        if (doc.currentPageIndex < doc.pageCount - 1) {
            goToPage(doc.currentPageIndex + 1)
        }
    }

    fun prevPage() {
        val doc = _uiState.value.document
        if (doc.currentPageIndex > 0) {
            goToPage(doc.currentPageIndex - 1)
        }
    }

    fun addPage() {
        val doc = _uiState.value.document.ensureAtLeastPages(1)
        pendingHandwritingIds.clear()
        val freshLayer = Layer(id = newElementId(), name = "Layer 1", zIndex = 0, revision = nextRevision())
        val newPage = SketchPage(
            id = newElementId(),
            layers = listOf(freshLayer),
            activeLayerId = freshLayer.id
        )
        val updatedPages = doc.pages + newPage
        val newIndex = updatedPages.lastIndex
        val nextDoc = doc.copy(
            pages = updatedPages,
            currentPageIndex = newIndex,
            layers = newPage.layers,
            activeLayerId = freshLayer.id,
            updatedAt = System.currentTimeMillis()
        )
        commitDocumentMutation(nextDoc)
        _uiState.update {
            it.copy(
                selectedElementId = null,
                statusMessage = "Đã thêm Trang ${newIndex + 1}"
            )
        }
    }

    // ==================== Tools & Canvas Mode / Pattern ====================

    private var lastSPenButtonClickMs: Long = 0L
    private var lastNonEraserTool: ToolType = ToolType.PEN

    fun selectTool(tool: ToolType) {
        if (tool != ToolType.ERASER) {
            lastNonEraserTool = tool
        }
        _uiState.update {
            it.copy(
                activeTool = tool,
                selectedElementId = if (tool == ToolType.SELECT) it.selectedElementId else null
            )
        }
    }

    /**
     * Handles an S Pen side-button press (from MotionEvent or KeyEvent) with 220ms debounce
     * so Hover + KeyEvent never double-toggle.
     */
    fun handleSPenSideButtonClick(nowMs: Long = System.currentTimeMillis()): Boolean {
        val mode = _uiState.value.gestureSettings.sPenButtonMode
        if (mode == com.excalidraw.android.model.SPenButtonMode.NONE ||
            mode == com.excalidraw.android.model.SPenButtonMode.HOLD_ERASER
        ) {
            return false
        }
        if (nowMs - lastSPenButtonClickMs < 220L) return true
        lastSPenButtonClickMs = nowMs

        when (mode) {
            com.excalidraw.android.model.SPenButtonMode.TOGGLE_PEN_ERASER -> {
                val cur = _uiState.value.activeTool
                val next = if (cur == ToolType.ERASER) {
                    if (lastNonEraserTool == ToolType.ERASER) ToolType.PEN else lastNonEraserTool
                } else {
                    lastNonEraserTool = cur
                    ToolType.ERASER
                }
                _uiState.update {
                    it.copy(
                        activeTool = next,
                        selectedElementId = null,
                        statusMessage = if (next == ToolType.ERASER) "S Pen: Tẩy" else "S Pen: Bút"
                    )
                }
            }
            com.excalidraw.android.model.SPenButtonMode.UNDO -> undo()
            else -> Unit
        }
        return true
    }

    fun setStylusSideButtonEraser(active: Boolean) {
        if (_uiState.value.isStylusSideButtonEraser != active) {
            _uiState.update { it.copy(isStylusSideButtonEraser = active) }
        }
    }

    fun setPageSize(width: Float, height: Float) {
        val clampedW = width.coerceIn(300f, 3200f)
        val clampedH = height.coerceIn(300f, 4800f)
        val current = _uiState.value.document
        if (current.pageWidth == clampedW && current.pageHeight == clampedH) return
        val nextDoc = current.copy(
            pageWidth = clampedW,
            pageHeight = clampedH,
            updatedAt = System.currentTimeMillis()
        )
        commitDocumentMutation(nextDoc)
        _uiState.update {
            it.copy(statusMessage = "Kích thước trang: ${clampedW.toInt()} × ${clampedH.toInt()}")
        }
    }

    fun setCanvasMode(mode: CanvasMode) {
        val current = _uiState.value.document
        if (current.canvasMode == mode) return
        val coercedPattern = current.canvasPattern.coerceFor(mode)
        var nextDoc = current.copy(canvasMode = mode, canvasPattern = coercedPattern)
        if (mode == CanvasMode.PAGE && nextDoc.pageCount < SketchDocument.DEFAULT_PAGE_MODE_COUNT) {
            nextDoc = nextDoc.ensureAtLeastPages(SketchDocument.DEFAULT_PAGE_MODE_COUNT)
        }
        val msg = if (mode == CanvasMode.PAGE) {
            "Page Mode (${nextDoc.pageCount} trang)"
        } else {
            "Infinite Mode"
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
        val state = _uiState.value
        val doc = state.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(elements = layer.elements + element, revision = nextRevision())
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))

        // Track consecutive FreeDraw pen strokes silently (zero Compose UI updates!) when auto-convert is ON
        if (element is SketchElement.FreeDraw && state.gestureSettings.autoConvertHandwriting) {
            val existingIds = pendingHandwritingIds.toSet()
            val existingStrokes = active.elements
                .filterIsInstance<SketchElement.FreeDraw>()
                .filter { it.id in existingIds }
            if (!com.excalidraw.android.io.HandwritingTextConverter.belongsToSameLineCluster(existingStrokes, element)) {
                pendingHandwritingIds.clear()
            }
            pendingHandwritingIds.add(element.id)
            onHandwritingAutoConvertRequested?.invoke(pendingHandwritingIds.toList())
        } else if (pendingHandwritingIds.isNotEmpty()) {
            pendingHandwritingIds.clear()
        }
    }

    fun clearPendingHandwriting() {
        pendingHandwritingIds.clear()
    }

    fun removePendingHandwritingIds(ids: Set<String>) {
        pendingHandwritingIds.removeAll(ids)
    }

    /**
     * Atomically replaces handwritten stroke elements (and optionally an adjacent merged Text)
     * with a single aligned Script Text element so a single Undo restores everything cleanly.
     */
    fun replaceElementsWithText(idsToReplace: Set<String>, textElement: SketchElement.Text) {
        if (idsToReplace.isEmpty()) return
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return
        if (active.elements.none { it.id in idsToReplace }) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                val filtered = layer.elements.filterNot { it.id in idsToReplace }
                layer.copy(elements = filtered + textElement, revision = nextRevision())
            } else {
                layer
            }
        }
        pendingHandwritingIds.removeAll(idsToReplace)
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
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
        pendingHandwritingIds.removeAll(ids)
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
    }

    /**
     * Atomically applies a Notes-style scratch-to-erase outcome: removes fully scratched elements
     * and updates multi-word Text elements where only scratched words were erased.
     */
    fun applyScratchErase(eraseIds: Set<String>, updatedTexts: List<SketchElement.Text>) {
        if (eraseIds.isEmpty() && updatedTexts.isEmpty()) return
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatesById = updatedTexts.associateBy { it.id }
        var changed = false
        val nextElements = ArrayList<SketchElement>(active.elements.size)
        for (el in active.elements) {
            when {
                el.id in eraseIds -> changed = true
                el.id in updatesById -> {
                    nextElements.add(updatesById.getValue(el.id))
                    changed = true
                }
                else -> nextElements.add(el)
            }
        }
        if (!changed) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(elements = nextElements, revision = nextRevision())
            } else {
                layer
            }
        }
        pendingHandwritingIds.removeAll(eraseIds)
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
    }

    fun moveElementInActiveLayer(elementId: String, dx: Float, dy: Float) {
        val doc = _uiState.value.document
        val active = doc.activeLayer
        if (active.isLocked || !active.isVisible) return

        val updatedLayers = doc.layers.map { layer ->
            if (layer.id == active.id) {
                layer.copy(
                    elements = layer.elements.map { el -> if (el.id == elementId) el.translated(dx, dy) else el },
                    revision = nextRevision()
                )
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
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
                            is SketchElement.Shape -> el.copy(width = max(24f, newWidth), height = max(24f, newHeight))
                            else -> el
                        }
                    },
                    revision = nextRevision()
                )
            } else {
                layer
            }
        }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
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
            commitDocumentMutation(doc.withUpdatedActivePage(newLayers = reindexed, newActiveLayerId = newLayer.id))
            _uiState.update {
                it.copy(
                    activeTool = ToolType.SELECT,
                    selectedElementId = imageElement.id,
                    statusMessage = "Đã chèn ảnh vào layer mới \"${newLayer.name}\""
                )
            }
        } else {
            val active = doc.activeLayer
            if (active.isLocked) {
                showMessage("Layer \"${active.name}\" đang bị khóa — hãy chọn tạo layer mới")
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
            commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
            _uiState.update {
                it.copy(
                    activeTool = ToolType.SELECT,
                    selectedElementId = imageElement.id,
                    statusMessage = "Đã chèn ảnh vào \"${active.name}\""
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
                        } else el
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updatedLayers))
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = reindexed, newActiveLayerId = newLayer.id))
    }

    fun selectLayer(layerId: String) {
        val doc = _uiState.value.document
        if (doc.layers.none { it.id == layerId }) return
        val nextDoc = doc.withUpdatedActivePage(newActiveLayerId = layerId)
        _uiState.update { it.copy(document = nextDoc, selectedElementId = null) }
        onDocumentAutoSaveRequested?.invoke(nextDoc)
    }

    fun renameLayer(layerId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val doc = _uiState.value.document
        val updated = doc.layers.map { if (it.id == layerId) it.copy(name = trimmed) else it }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updated))
    }

    fun toggleLayerVisibility(layerId: String) {
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(isVisible = !layer.isVisible) else layer
        }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updated))
    }

    fun toggleLayerLock(layerId: String) {
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(isLocked = !layer.isLocked) else layer
        }
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updated))
    }

    fun setLayerOpacity(layerId: String, opacity: Float, recordHistory: Boolean = false) {
        val clamped = opacity.coerceIn(0f, 1f)
        val doc = _uiState.value.document
        val updated = doc.layers.map { layer ->
            if (layer.id == layerId) layer.copy(opacity = clamped) else layer
        }
        val nextDoc = doc.withUpdatedActivePage(newLayers = updated)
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = reindexed, newActiveLayerId = copy.id))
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = reindexed, newActiveLayerId = mergedBottom.id))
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = remaining, newActiveLayerId = nextActiveId))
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = bottomToTop))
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
        commitDocumentMutation(doc.withUpdatedActivePage(newLayers = updated))
    }

    // ==================== Update & Undo/Redo ====================

    fun setUpdateState(state: UpdateUiState) {
        _uiState.update { it.copy(updateState = state) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        pendingHandwritingIds.clear()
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
        pendingHandwritingIds.clear()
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
        val activeId = if (safeLayers.any { it.id == doc.activeLayerId }) doc.activeLayerId else safeLayers.last().id
        val base = doc.copy(
            canvasPattern = doc.canvasPattern.coerceFor(doc.canvasMode),
            layers = safeLayers,
            activeLayerId = activeId
        )
        return if (base.canvasMode == CanvasMode.PAGE) {
            base.ensureAtLeastPages(SketchDocument.DEFAULT_PAGE_MODE_COUNT)
        } else {
            base.ensureAtLeastPages(1)
        }
    }

    private fun syncDocumentTheme(doc: SketchDocument, dark: Boolean): SketchDocument {
        val nextBg = if (dark) ExcalidrawPalette.DARK_BG else ExcalidrawPalette.LIGHT_BG
        return doc.copy(isDarkTheme = dark, backgroundColor = nextBg)
    }

    private fun adjustDefaultStrokeColor(strokeColor: Int, dark: Boolean): Int = when {
        dark && strokeColor == 0xFF1E1E1E.toInt() -> 0xFFF8F9FA.toInt()
        !dark && strokeColor == 0xFFF8F9FA.toInt() -> 0xFF1E1E1E.toInt()
        else -> strokeColor
    }

    private fun nextRevision(): Long = revisionCounter++
}
