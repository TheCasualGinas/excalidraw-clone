package com.excalidraw.android.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.AutoFixOff
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.excalidraw.android.BuildConfig
import com.excalidraw.android.canvas.SketchCanvasView
import com.excalidraw.android.io.ReleaseUpdateInfo
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.FingerGestureAction
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ToolType
import com.excalidraw.android.model.ViewportState
import com.excalidraw.android.viewmodel.PendingImageImport
import com.excalidraw.android.viewmodel.PendingTextRequest
import com.excalidraw.android.viewmodel.SketchUiState
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

data class FileMenuActions(
    val onBackToProjects: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onInsertImage: () -> Unit,
    val onSaveProject: () -> Unit,
    val onOpenProject: () -> Unit,
    val onExportExcalidrawSave: () -> Unit,
    val onExportExcalidrawShare: () -> Unit,
    val onExportPngSave: () -> Unit,
    val onExportPngShare: () -> Unit,
    val onExportSvgSave: () -> Unit,
    val onExportSvgShare: () -> Unit,
    val onCheckUpdates: () -> Unit,
    val onDownloadUpdate: (ReleaseUpdateInfo) -> Unit,
    val onInstallUpdate: (String) -> Unit,
    val onClearActiveLayer: () -> Unit,
    val onResetZoom: () -> Unit
)

private data class TopBarUiSlice(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val isPageMode: Boolean,
    val currentPageIndex: Int,
    val pageCount: Int,
    val hasUpdateBadge: Boolean
)

private data class BottomDockUiSlice(
    val activeTool: ToolType,
    val isStylusSideButtonEraser: Boolean,
    val strokeColor: Int,
    val strokeWidth: Float,
    val layerCount: Int
)

private data class OverlayAlertSlice(
    val isStylusSideButtonEraser: Boolean,
    val activeLayerLocked: Boolean,
    val activeLayerVisible: Boolean,
    val activeLayerName: String,
    val selectedElementId: String?
)

@Composable
fun SketchScreen(
    viewModel: SketchViewModel,
    fileActions: FileMenuActions
) {
    var showLayersSheet by remember { mutableStateOf(false) }
    var showStylePanel by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    var showPageSizeDialog by remember { mutableStateOf(false) }
    var canvasViewRef by remember { mutableStateOf<SketchCanvasView?>(null) }

    val isImmersiveMode by remember(viewModel) {
        viewModel.uiState.map { it.isImmersiveMode }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.uiState.value.isImmersiveMode)

    val topBarSlice by remember(viewModel) {
        viewModel.uiState.map { st ->
            TopBarUiSlice(
                canUndo = st.canUndo,
                canRedo = st.canRedo,
                isPageMode = st.document.canvasMode == CanvasMode.PAGE,
                currentPageIndex = st.document.currentPageIndex,
                pageCount = st.document.pageCount,
                hasUpdateBadge = st.updateState is UpdateUiState.Available ||
                    st.updateState is UpdateUiState.ReadyToInstall
            )
        }.distinctUntilChanged()
    }.collectAsState(
        initial = viewModel.uiState.value.let { st ->
            TopBarUiSlice(
                canUndo = st.canUndo,
                canRedo = st.canRedo,
                isPageMode = st.document.canvasMode == CanvasMode.PAGE,
                currentPageIndex = st.document.currentPageIndex,
                pageCount = st.document.pageCount,
                hasUpdateBadge = st.updateState is UpdateUiState.Available ||
                    st.updateState is UpdateUiState.ReadyToInstall
            )
        }
    )

    val bottomDockSlice by remember(viewModel) {
        viewModel.uiState.map { st ->
            BottomDockUiSlice(
                activeTool = st.activeTool,
                isStylusSideButtonEraser = st.isStylusSideButtonEraser,
                strokeColor = st.strokeColor,
                strokeWidth = st.strokeWidth,
                layerCount = st.document.layers.size
            )
        }.distinctUntilChanged()
    }.collectAsState(
        initial = viewModel.uiState.value.let { st ->
            BottomDockUiSlice(
                activeTool = st.activeTool,
                isStylusSideButtonEraser = st.isStylusSideButtonEraser,
                strokeColor = st.strokeColor,
                strokeWidth = st.strokeWidth,
                layerCount = st.document.layers.size
            )
        }
    )

    val overlayAlertSlice by remember(viewModel) {
        viewModel.uiState.map { st ->
            val active = st.document.activeLayer
            OverlayAlertSlice(
                isStylusSideButtonEraser = st.isStylusSideButtonEraser,
                activeLayerLocked = active.isLocked,
                activeLayerVisible = active.isVisible,
                activeLayerName = active.name,
                selectedElementId = st.selectedElementId
            )
        }.distinctUntilChanged()
    }.collectAsState(
        initial = viewModel.uiState.value.let { st ->
            val active = st.document.activeLayer
            OverlayAlertSlice(
                isStylusSideButtonEraser = st.isStylusSideButtonEraser,
                activeLayerLocked = active.isLocked,
                activeLayerVisible = active.isVisible,
                activeLayerName = active.name,
                selectedElementId = st.selectedElementId
            )
        }
    )

    val pendingTextRequest by remember(viewModel) {
        viewModel.uiState.map { it.pendingTextRequest }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.uiState.value.pendingTextRequest)

    val pendingImageImport by remember(viewModel) {
        viewModel.uiState.map { it.pendingImageImport }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.uiState.value.pendingImageImport)

    // Push ViewModel updates directly into SketchCanvasView without triggering ANY Compose recomposition!
    LaunchedEffect(viewModel, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        viewModel.uiState.collect { st ->
            view.updateState(
                document = st.document,
                tool = st.activeTool,
                gestureSettings = st.gestureSettings,
                strokeColor = st.strokeColor,
                fillColor = st.fillColor,
                fillStyle = st.fillStyle,
                strokeWidth = st.strokeWidth,
                strokeStyle = st.strokeStyle,
                roughness = st.roughness,
                selectedElementId = st.selectedElementId,
                viewport = st.viewport
            )
        }
    }

    // System back button auto-saves and returns cleanly to the outer Projects Menu
    BackHandler {
        if (showStylePanel) {
            showStylePanel = false
        } else if (isImmersiveMode) {
            viewModel.toggleImmersiveMode()
        } else {
            fileActions.onBackToProjects()
        }
    }

    val resetViewHandler = remember(viewModel) {
        {
            val targetVp = if (viewModel.uiState.value.document.canvasMode == CanvasMode.PAGE) {
                canvasViewRef?.computeFitPageViewport() ?: ViewportState()
            } else {
                ViewportState()
            }
            viewModel.resetViewport(targetVp)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Full-bleed native S Pen Canvas View (never recomposed on stroke commits or scroll!)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SketchCanvasView(context).apply {
                    onElementCommitted = { el -> viewModel.addElementToActiveLayer(el) }
                    onElementsErased = { ids -> viewModel.eraseElements(ids) }
                    onElementMoved = { id, dx, dy -> viewModel.moveElementInActiveLayer(id, dx, dy) }
                    onElementResized = { id, nw, nh -> viewModel.resizeElementInActiveLayer(id, nw, nh) }
                    onElementSelected = { id -> viewModel.selectElement(id) }
                    onTextRequested = { wx, wy, editing -> viewModel.requestTextInput(wx, wy, editing) }
                    onViewportChanged = { vp -> viewModel.updateViewport(vp) }
                    onStylusSideButtonEraserChanged = { active -> viewModel.setStylusSideButtonEraser(active) }
                    onStylusSideButtonClicked = { viewModel.handleSPenSideButtonClick() }
                    onActiveLayerBlocked = { reason -> viewModel.showMessage(reason) }
                    onFingerGestureTriggered = { action ->
                        when (action) {
                            FingerGestureAction.UNDO -> viewModel.undo()
                            FingerGestureAction.REDO -> viewModel.redo()
                            FingerGestureAction.TOGGLE_LAYERS -> showLayersSheet = !showLayersSheet
                            FingerGestureAction.TOGGLE_FULLSCREEN -> viewModel.toggleImmersiveMode()
                            else -> Unit
                        }
                    }
                    onActivePageChanged = { pageIdx -> viewModel.goToPage(pageIdx) }
                    val st = viewModel.uiState.value
                    updateState(
                        document = st.document,
                        tool = st.activeTool,
                        gestureSettings = st.gestureSettings,
                        strokeColor = st.strokeColor,
                        fillColor = st.fillColor,
                        fillStyle = st.fillStyle,
                        strokeWidth = st.strokeWidth,
                        strokeStyle = st.strokeStyle,
                        roughness = st.roughness,
                        selectedElementId = st.selectedElementId,
                        viewport = st.viewport
                    )
                    canvasViewRef = this
                }
            }
        )

        // 2. Clean Floating Top Bar (zero shadowElevation overdraw over animated Canvas)
        AnimatedVisibility(
            visible = !isImmersiveMode,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            CompactTopBar(
                canUndo = topBarSlice.canUndo,
                canRedo = topBarSlice.canRedo,
                isPageMode = topBarSlice.isPageMode,
                currentPageIndex = topBarSlice.currentPageIndex,
                pageCount = topBarSlice.pageCount,
                hasUpdateBadge = topBarSlice.hasUpdateBadge,
                onBackToProjects = fileActions.onBackToProjects,
                onOpenFileMenu = { showFileMenu = true },
                onUndo = { viewModel.undo() },
                onRedo = { viewModel.redo() },
                onPrevPage = {
                    val doc = viewModel.uiState.value.document
                    val target = (doc.currentPageIndex - 1).coerceAtLeast(0)
                    viewModel.prevPage()
                    canvasViewRef?.computeViewportForPage(target)?.let { viewModel.updateViewport(it) }
                },
                onNextPage = {
                    val doc = viewModel.uiState.value.document
                    val target = (doc.currentPageIndex + 1).coerceAtMost(doc.pageCount - 1)
                    viewModel.nextPage()
                    canvasViewRef?.computeViewportForPage(target)?.let { viewModel.updateViewport(it) }
                },
                onAddPage = {
                    val newIdx = viewModel.uiState.value.document.pageCount
                    viewModel.addPage()
                    canvasViewRef?.computeViewportForPage(newIdx)?.let { viewModel.updateViewport(it) }
                },
                onToggleImmersive = {
                    showStylePanel = false
                    viewModel.toggleImmersiveMode()
                }
            )
        }

        // Distraction-free Zen Drawing Mode: hide ALL UI, show ONLY Pen <-> Eraser toggle + subtle Exit button
        AnimatedVisibility(
            visible = isImmersiveMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        ) {
            Surface(
                onClick = { viewModel.toggleImmersiveMode() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.80f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.FullscreenExit,
                    contentDescription = "Hiện lại giao diện",
                    modifier = Modifier
                        .padding(8.dp)
                        .size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        AnimatedVisibility(
            visible = isImmersiveMode,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 14.dp, vertical = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeZenTool = if (bottomDockSlice.isStylusSideButtonEraser) ToolType.ERASER else bottomDockSlice.activeTool

                    ToolButton(
                        selected = activeZenTool == ToolType.PEN,
                        contentDescription = "Bút",
                        onClick = { viewModel.selectTool(ToolType.PEN) }
                    ) { tint ->
                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    }

                    ToolButton(
                        selected = activeZenTool == ToolType.ERASER,
                        contentDescription = "Tẩy",
                        onClick = { viewModel.selectTool(ToolType.ERASER) }
                    ) { tint ->
                        EraserGlyph(tint = tint, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Subtle live indicator ONLY when S Pen side-button Eraser is actively held or active layer is locked/hidden
        val topStatusAlert: String? = when {
            overlayAlertSlice.isStylusSideButtonEraser -> "Eraser (Nút S Pen)"
            overlayAlertSlice.activeLayerLocked -> "${overlayAlertSlice.activeLayerName} đang khóa"
            !overlayAlertSlice.activeLayerVisible -> "${overlayAlertSlice.activeLayerName} đang ẩn"
            else -> null
        }
        if (!isImmersiveMode && topStatusAlert != null) {
            Surface(
                onClick = { if (!overlayAlertSlice.isStylusSideButtonEraser) showLayersSheet = true },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.94f),
                contentColor = Color.White,
                shadowElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!overlayAlertSlice.isStylusSideButtonEraser) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(text = topStatusAlert, style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        }

        // Selected element quick delete pill
        if (!isImmersiveMode && overlayAlertSlice.selectedElementId != null) {
            Surface(
                onClick = { viewModel.deleteSelectedElement() },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, bottom = 74.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.error,
                contentColor = Color.White,
                shadowElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Xóa đối tượng", tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Xóa", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }

        // 3. Bottom Area: Floating Layers button (above right of dock) + Style Popover + Bottom Tool Dock
        AnimatedVisibility(
            visible = !isImmersiveMode,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!showStylePanel) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 0.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { showLayersSheet = true },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 0.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = "Quản lý Layer",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "${bottomDockSlice.layerCount}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showStylePanel,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 }
                ) {
                    val styleUiState by viewModel.uiState.collectAsState()
                    CompactStylePanel(
                        uiState = styleUiState,
                        onStrokeColor = { viewModel.setStrokeColor(it) },
                        onFillColor = { viewModel.setFillColor(it) },
                        onFillStyle = { viewModel.setFillStyle(it) },
                        onStrokeWidth = { viewModel.setStrokeWidth(it) },
                        onStrokeStyle = { viewModel.setStrokeStyle(it) },
                        onToggleRoughness = { viewModel.toggleRoughness() },
                        onSelectCanvasMode = { viewModel.setCanvasMode(it) },
                        onSelectCanvasPattern = { viewModel.setCanvasPattern(it) },
                        onPatternSpacing = { viewModel.setPatternSpacing(it) },
                        onOpenPageSize = {
                            showStylePanel = false
                            showPageSizeDialog = true
                        },
                        onResetZoom = resetViewHandler,
                        onClose = { showStylePanel = false }
                    )
                }

                Spacer(Modifier.height(4.dp))

                CompactBottomToolDock(
                    activeTool = if (bottomDockSlice.isStylusSideButtonEraser) ToolType.ERASER else bottomDockSlice.activeTool,
                    strokeColor = bottomDockSlice.strokeColor,
                    strokeWidth = bottomDockSlice.strokeWidth,
                    isStyleOpen = showStylePanel,
                    onSelectTool = { tool -> viewModel.selectTool(tool) },
                    onToggleStyle = { showStylePanel = !showStylePanel }
                )
            }
        }
    }

    // 4. Slide-out Layer Panel Sheet
    if (showLayersSheet) {
        val layersUiState by viewModel.uiState.collectAsState()
        LayerPanelSheet(
            document = layersUiState.document,
            renderThumbnail = { layer: Layer ->
                canvasViewRef?.cacheManager?.renderLayerThumbnail(layer, 72)
                    ?: Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            },
            onDismiss = { showLayersSheet = false },
            onAddLayer = { viewModel.addLayer() },
            onInsertImageClick = { fileActions.onInsertImage() },
            onSelectLayer = { viewModel.selectLayer(it) },
            onToggleVisibility = { viewModel.toggleLayerVisibility(it) },
            onToggleLock = { viewModel.toggleLayerLock(it) },
            onOpacityChange = { id, opacity, commit -> viewModel.setLayerOpacity(id, opacity, commit) },
            onRenameLayer = { id, name -> viewModel.renameLayer(id, name) },
            onDuplicateLayer = { viewModel.duplicateLayer(it) },
            onMergeDownLayer = { viewModel.mergeLayerDown(it) },
            onDeleteLayer = { viewModel.deleteLayer(it) },
            onReorderLayers = { from, to -> viewModel.reorderLayersDisplayOrder(from, to) }
        )
    }

    // 5. File & Export Sheet
    if (showFileMenu) {
        val fileUiState by viewModel.uiState.collectAsState()
        FileExportBottomSheet(
            uiState = fileUiState,
            onDismiss = { showFileMenu = false },
            onSelectCanvasMode = { viewModel.setCanvasMode(it) },
            onSelectCanvasPattern = { viewModel.setCanvasPattern(it) },
            onOpenPageSize = {
                showFileMenu = false
                showPageSizeDialog = true
            },
            onResetZoom = resetViewHandler,
            actions = fileActions
        )
    }

    // 5b. Page Width & Height customization dialog
    if (showPageSizeDialog) {
        val pageSizeDoc = viewModel.uiState.value.document
        PageSizeDialog(
            currentWidth = pageSizeDoc.pageWidth,
            currentHeight = pageSizeDoc.pageHeight,
            onDismiss = { showPageSizeDialog = false },
            onConfirm = { newW, newH ->
                showPageSizeDialog = false
                viewModel.setPageSize(newW, newH)
            }
        )
    }

    // 6. Text input dialog
    pendingTextRequest?.let { req ->
        TextElementDialog(
            request = req,
            onDismiss = { viewModel.dismissTextInput() },
            onConfirm = { text, fontSize ->
                val measured = canvasViewRef?.renderer?.measureTextBounds(text, fontSize)
                    ?: (text.length * fontSize * 0.6f to fontSize * 1.3f)
                viewModel.commitText(text, fontSize, measured.first, measured.second)
            }
        )
    }

    // 7. Insert Image options dialog
    pendingImageImport?.let { pending ->
        val activeLayer = viewModel.uiState.value.document.activeLayer
        InsertImageOptionsDialog(
            pending = pending,
            activeLayerName = activeLayer.name,
            activeLayerLocked = activeLayer.isLocked,
            onDismiss = { viewModel.dismissImageImport() },
            onConfirm = { createNewLayer, opacity ->
                val (cx, cy) = canvasViewRef?.getWorldCenter() ?: (412f to 580f)
                viewModel.confirmInsertImage(
                    createNewLayer = createNewLayer,
                    layerOpacity = opacity,
                    worldCenterX = cx,
                    worldCenterY = cy
                )
            }
        )
    }
}

@Composable
private fun CompactTopBar(
    canUndo: Boolean,
    canRedo: Boolean,
    isPageMode: Boolean,
    currentPageIndex: Int,
    pageCount: Int,
    hasUpdateBadge: Boolean,
    onBackToProjects: () -> Unit,
    onOpenFileMenu: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onAddPage: () -> Unit,
    onToggleImmersive: () -> Unit
) {
    val iconColor = MaterialTheme.colorScheme.onSurface
    val disabledIconColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.34f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left pill: Back to Projects + Menu + Undo + Redo
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            contentColor = iconColor,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 2.dp)
            ) {
                IconButton(onClick = onBackToProjects, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Danh sách dự án",
                        tint = iconColor,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box {
                    IconButton(onClick = onOpenFileMenu, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Rounded.Menu,
                            contentDescription = "Menu",
                            tint = iconColor,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (hasUpdateBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 6.dp, end = 6.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error)
                        )
                    }
                }
                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo",
                        tint = if (canUndo) iconColor else disabledIconColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "Redo",
                        tint = if (canRedo) iconColor else disabledIconColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Center pill: Page Navigator (ONLY shown in Page Mode)
        if (isPageMode) {
            val cur = currentPageIndex + 1
            val total = pageCount
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                contentColor = iconColor,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 2.dp)
                ) {
                    IconButton(
                        onClick = onPrevPage,
                        enabled = cur > 1,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ChevronLeft,
                            contentDescription = "Trang trước",
                            tint = if (cur > 1) iconColor else disabledIconColor,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Text(
                        text = "$cur/$total",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = iconColor,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    IconButton(
                        onClick = onNextPage,
                        enabled = cur < total,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = "Trang sau",
                            tint = if (cur < total) iconColor else disabledIconColor,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onAddPage,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = "Thêm trang mới",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Right pill: Fullscreen only (Layers moved to bottom-right thumb zone!)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            contentColor = iconColor,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            IconButton(onClick = onToggleImmersive, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Rounded.Fullscreen,
                    contentDescription = "Toàn màn hình",
                    tint = iconColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun CompactBottomToolDock(
    activeTool: ToolType,
    strokeColor: Int,
    strokeWidth: Float,
    isStyleOpen: Boolean,
    onSelectTool: (ToolType) -> Unit,
    onToggleStyle: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolButton(
                    selected = activeTool == ToolType.PEN,
                    contentDescription = "Bút",
                    onClick = { onSelectTool(ToolType.PEN) }
                ) { tint ->
                    Icon(Icons.Rounded.Edit, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.ERASER,
                    contentDescription = "Tẩy",
                    onClick = { onSelectTool(ToolType.ERASER) }
                ) { tint ->
                    EraserGlyph(tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.RECTANGLE,
                    contentDescription = "Hình vuông / chữ nhật",
                    onClick = { onSelectTool(ToolType.RECTANGLE) }
                ) { tint ->
                    Icon(Icons.Rounded.CropSquare, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.ELLIPSE,
                    contentDescription = "Hình tròn / Elip",
                    onClick = { onSelectTool(ToolType.ELLIPSE) }
                ) { tint ->
                    Icon(Icons.Rounded.RadioButtonUnchecked, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.TRIANGLE,
                    contentDescription = "Hình tam giác",
                    onClick = { onSelectTool(ToolType.TRIANGLE) }
                ) { tint ->
                    TriangleGlyph(tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.ARROW,
                    contentDescription = "Mũi tên",
                    onClick = { onSelectTool(ToolType.ARROW) }
                ) { tint ->
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.LINE,
                    contentDescription = "Đường thẳng",
                    onClick = { onSelectTool(ToolType.LINE) }
                ) { tint ->
                    Icon(Icons.Rounded.HorizontalRule, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.TEXT,
                    contentDescription = "Chữ",
                    onClick = { onSelectTool(ToolType.TEXT) }
                ) { tint ->
                    Icon(Icons.Rounded.Title, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }

                ToolButton(
                    selected = activeTool == ToolType.SELECT,
                    contentDescription = "Chọn & Di chuyển",
                    onClick = { onSelectTool(ToolType.SELECT) }
                ) { tint ->
                    Icon(Icons.Rounded.NearMe, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                }
            }

            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(26.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isStyleOpen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    )
                    .clickable(onClick = onToggleStyle),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center
                ) {
                    val dotSize = (strokeWidth.coerceIn(2f, 14f) * 1.15f + 5f).dp
                    Box(
                        modifier = Modifier
                            .size(dotSize.coerceAtMost(20.dp))
                            .clip(CircleShape)
                            .background(Color(strokeColor))
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        icon(fg)
    }
}

@Composable
private fun EraserGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        rotate(degrees = -35f, pivot = Offset(w * 0.5f, h * 0.5f)) {
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.16f, h * 0.28f),
                size = Size(w * 0.68f, h * 0.44f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                style = Stroke(width = w * 0.10f)
            )
            drawRect(
                color = tint,
                topLeft = Offset(w * 0.16f, h * 0.28f),
                size = Size(w * 0.30f, h * 0.44f)
            )
        }
    }
}

@Composable
private fun TriangleGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.16f)
            lineTo(w * 0.86f, h * 0.82f)
            lineTo(w * 0.14f, h * 0.82f)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun CompactStylePanel(
    uiState: SketchUiState,
    onStrokeColor: (Int) -> Unit,
    onFillColor: (Int) -> Unit,
    onFillStyle: (FillStyle) -> Unit,
    onStrokeWidth: (Float) -> Unit,
    onStrokeStyle: (StrokeStyle) -> Unit,
    onToggleRoughness: () -> Unit,
    onSelectCanvasMode: (CanvasMode) -> Unit,
    onSelectCanvasPattern: (CanvasPattern) -> Unit,
    onPatternSpacing: (Float) -> Unit,
    onOpenPageSize: () -> Unit,
    onResetZoom: () -> Unit,
    onClose: () -> Unit
) {
    val mode = uiState.document.canvasMode
    val pattern = uiState.document.effectivePattern
    val availablePatterns = CanvasPattern.availableFor(mode)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Bút & Trang vẽ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ExcalidrawPalette.strokeColors.forEach { colorInt ->
                    val selected = uiState.strokeColor == colorInt
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(Color(colorInt))
                            .clickable { onStrokeColor(colorInt) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Cỡ nét", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(46.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExcalidrawPalette.strokeWidths.forEach { w ->
                        val active = kotlin.math.abs(uiState.strokeWidth - w) < 0.6f
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
                                )
                                .clickable { onStrokeWidth(w) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size((w.coerceIn(2f, 12f) + 2f).dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                Slider(
                    value = uiState.strokeWidth,
                    onValueChange = onStrokeWidth,
                    valueRange = 1.5f..20f,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Tô nền", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(46.dp))
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ExcalidrawPalette.fillColors.forEach { fillInt ->
                        val selected = uiState.fillColor == fillInt
                        val isTransparent = fillInt == 0x00000000
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                                .background(if (isTransparent) MaterialTheme.colorScheme.surfaceContainer else Color(fillInt))
                                .clickable { onFillColor(fillInt) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isTransparent) {
                                Text("∅", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = mode == CanvasMode.INFINITE,
                    onClick = { onSelectCanvasMode(CanvasMode.INFINITE) },
                    leadingIcon = { Icon(Icons.Rounded.AllInclusive, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = { Text("Infinite", style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = mode == CanvasMode.PAGE,
                    onClick = { onSelectCanvasMode(CanvasMode.PAGE) },
                    leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = { Text("Page", style = MaterialTheme.typography.labelSmall) }
                )
                if (mode == CanvasMode.PAGE) {
                    FilterChip(
                        selected = false,
                        onClick = onOpenPageSize,
                        leadingIcon = { Icon(Icons.Rounded.CropSquare, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        label = {
                            Text(
                                "${uiState.document.pageWidth.roundToInt()}×${uiState.document.pageHeight.roundToInt()}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                availablePatterns.forEach { pat ->
                    FilterChip(
                        selected = pattern == pat,
                        onClick = { onSelectCanvasPattern(pat) },
                        label = { Text(pat.displayLabel(), style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (pattern != CanvasPattern.BLANK) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cỡ ô nền", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(58.dp))
                    Slider(
                        value = uiState.document.patternSpacing,
                        onValueChange = onPatternSpacing,
                        valueRange = com.excalidraw.android.model.SketchDocument.MIN_PATTERN_SPACING..com.excalidraw.android.model.SketchDocument.MAX_PATTERN_SPACING,
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${uiState.document.patternSpacing.roundToInt()}px",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(40.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = uiState.roughness > 0,
                    onClick = onToggleRoughness,
                    label = { Text(if (uiState.roughness > 0) "Vẽ tay" else "Nét phẳng", style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = uiState.strokeStyle != StrokeStyle.SOLID,
                    onClick = {
                        val next = when (uiState.strokeStyle) {
                            StrokeStyle.SOLID -> StrokeStyle.DASHED
                            StrokeStyle.DASHED -> StrokeStyle.DOTTED
                            StrokeStyle.DOTTED -> StrokeStyle.SOLID
                        }
                        onStrokeStyle(next)
                    },
                    label = {
                        Text(
                            when (uiState.strokeStyle) {
                                StrokeStyle.SOLID -> "Nét liền"
                                StrokeStyle.DASHED -> "Nét đứt"
                                StrokeStyle.DOTTED -> "Nét chấm"
                            },
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
                if (uiState.fillColor != 0x00000000) {
                    FilterChip(
                        selected = uiState.fillStyle == FillStyle.HACHURE,
                        onClick = {
                            onFillStyle(
                                if (uiState.fillStyle == FillStyle.HACHURE) FillStyle.SOLID else FillStyle.HACHURE
                            )
                        },
                        label = {
                            Text(
                                if (uiState.fillStyle == FillStyle.HACHURE) "Gạch chéo" else "Tô đặc",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = onResetZoom,
                    leadingIcon = { Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = { Text("${(uiState.viewport.zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileExportBottomSheet(
    uiState: SketchUiState,
    onDismiss: () -> Unit,
    onSelectCanvasMode: (CanvasMode) -> Unit,
    onSelectCanvasPattern: (CanvasPattern) -> Unit,
    onOpenPageSize: () -> Unit,
    onResetZoom: () -> Unit,
    actions: FileMenuActions
) {
    val mode = uiState.document.canvasMode
    val pattern = uiState.document.effectivePattern
    val zoomPercent = (uiState.viewport.zoom * 100f).roundToInt()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
        ) {
            Text(
                text = uiState.document.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == CanvasMode.INFINITE,
                        onClick = { onSelectCanvasMode(CanvasMode.INFINITE) },
                        leadingIcon = { Icon(Icons.Rounded.AllInclusive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Infinite Mode") }
                    )
                    FilterChip(
                        selected = mode == CanvasMode.PAGE,
                        onClick = { onSelectCanvasMode(CanvasMode.PAGE) },
                        leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Page Mode") }
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CanvasPattern.availableFor(mode).forEach { pat ->
                        FilterChip(
                            selected = pattern == pat,
                            onClick = { onSelectCanvasPattern(pat) },
                            label = { Text(pat.displayLabel()) }
                        )
                    }
                }
            }

            if (mode == CanvasMode.PAGE) {
                FileMenuItem(
                    icon = Icons.Rounded.CropSquare,
                    title = "Đổi kích thước trang (Độ rộng × Độ dài)",
                    subtitle = "Hiện tại: ${uiState.document.pageWidth.roundToInt()} × ${uiState.document.pageHeight.roundToInt()} px (A4, A5, Vuông, Tùy chỉnh)"
                ) {
                    onOpenPageSize()
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            FileMenuItem(
                icon = Icons.Rounded.Settings,
                title = "Cài đặt Bút, Cử chỉ, Shizuku & Dark Mode",
                subtitle = "Tùy chỉnh 1/2/3 ngón tay, rút S Pen tự mở app & giao diện"
            ) {
                onDismiss()
                actions.onOpenSettings()
            }

            FileMenuItem(
                icon = Icons.Rounded.AddPhotoAlternate,
                title = "Chèn ảnh vào Layer / Tạo Layer mới",
                subtitle = "Chọn ảnh từ máy, chỉnh độ mờ (opacity) & phóng to/thu nhỏ"
            ) {
                onDismiss()
                actions.onInsertImage()
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            FileMenuItem(
                icon = Icons.Rounded.Save,
                title = "Lưu file dự án gốc (giữ nguyên Layer & Trang)",
                subtitle = "Xuất file .excalidrawproj.json ra bộ nhớ máy"
            ) {
                onDismiss()
                actions.onSaveProject()
            }

            FileMenuItem(
                icon = Icons.Rounded.FolderOpen,
                title = "Mở file dự án / .excalidraw ngoài",
                subtitle = "Nhập file dự án hoặc file .excalidraw chuẩn"
            ) {
                onDismiss()
                actions.onOpenProject()
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            ExportRowItem(
                icon = Icons.Rounded.Image,
                title = "Xuất ảnh PNG (gộp layer đang hiện)",
                onSave = {
                    onDismiss()
                    actions.onExportPngSave()
                },
                onShare = {
                    onDismiss()
                    actions.onExportPngShare()
                }
            )

            ExportRowItem(
                icon = Icons.Rounded.Code,
                title = "Xuất vector SVG",
                onSave = {
                    onDismiss()
                    actions.onExportSvgSave()
                },
                onShare = {
                    onDismiss()
                    actions.onExportSvgShare()
                }
            )

            ExportRowItem(
                icon = Icons.Rounded.Description,
                title = "Xuất .excalidraw (flatten z-index)",
                onSave = {
                    onDismiss()
                    actions.onExportExcalidrawSave()
                },
                onShare = {
                    onDismiss()
                    actions.onExportExcalidrawShare()
                }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            val updateSub = when (val st = uiState.updateState) {
                is UpdateUiState.Available -> "Có bản mới ${st.info.tagName} — bấm để cài ngay!"
                is UpdateUiState.ReadyToInstall -> "Đã tải xong ${st.info.tagName} — bấm để cài đặt"
                is UpdateUiState.Checking -> "Đang kiểm tra bản mới..."
                else -> "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME}"
            }
            FileMenuItem(
                icon = Icons.Rounded.SystemUpdate,
                title = "Kiểm tra & Cập nhật ứng dụng",
                subtitle = updateSub
            ) {
                onDismiss()
                actions.onCheckUpdates()
            }

            FileMenuItem(
                icon = Icons.Rounded.CenterFocusStrong,
                title = "Đặt lại góc nhìn ($zoomPercent%)",
                subtitle = if (mode == CanvasMode.PAGE) "Căn vừa khung trang" else "Về giữa trang vẽ"
            ) {
                onDismiss()
                onResetZoom()
            }

            FileMenuItem(
                icon = Icons.Rounded.DeleteSweep,
                title = "Xóa toàn bộ nét trên Layer hiện tại",
                subtitle = "Có thể Undo lại ngay"
            ) {
                onDismiss()
                actions.onClearActiveLayer()
            }
        }
    }
}

@Composable
private fun InsertImageOptionsDialog(
    pending: PendingImageImport,
    activeLayerName: String,
    activeLayerLocked: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (createNewLayer: Boolean, opacity: Float) -> Unit
) {
    var createNewLayer by remember { mutableStateOf(true) }
    var opacity by remember { mutableFloatStateOf(1f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chèn ảnh (${pending.pixelWidth}×${pending.pixelHeight})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { createNewLayer = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = createNewLayer, onClick = { createNewLayer = true })
                    Column {
                        Text("Tạo Layer mới cho ảnh", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("Dễ chỉnh opacity, khóa hoặc kéo xuống dưới để đồ nét", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !activeLayerLocked) { createNewLayer = false }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = !createNewLayer,
                        enabled = !activeLayerLocked,
                        onClick = { createNewLayer = false }
                    )
                    Column {
                        Text(
                            text = "Chèn vào layer \"$activeLayerName\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (activeLayerLocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                        if (activeLayerLocked) {
                            Text("Layer hiện tại đang bị khóa", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Độ mờ Layer (Opacity)", style = MaterialTheme.typography.labelMedium)
                    Text("${(opacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.1f..1f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.3f to "30%", 0.5f to "50%", 1.0f to "100%").forEach { (v, lbl) ->
                        FilterChip(
                            selected = kotlin.math.abs(opacity - v) < 0.03f,
                            onClick = { opacity = v },
                            label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(createNewLayer, opacity) }) { Text("Chèn ảnh") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

@Composable
fun AppUpdateDialog(
    updateState: UpdateUiState,
    onDismiss: () -> Unit,
    onDownload: (ReleaseUpdateInfo) -> Unit,
    onInstall: (String) -> Unit
) {
    when (updateState) {
        is UpdateUiState.Available -> {
            val info = updateState.info
            val sizeMb = if (info.apkSizeBytes > 0) {
                String.format("%.1f MB", info.apkSizeBytes / (1024.0 * 1024.0))
            } else ""
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Có bản cập nhật mới ${info.tagName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Hiện tại: v${BuildConfig.VERSION_NAME} → Mới: ${info.tagName}" +
                                if (sizeMb.isNotEmpty()) " ($sizeMb)" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (info.releaseNotes.isNotBlank()) {
                            Text(text = info.releaseNotes.take(400), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = { Button(onClick = { onDownload(info) }) { Text("Tải & Cài đặt") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Để sau") } }
            )
        }

        is UpdateUiState.Downloading -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Đang tải bản cập nhật ${updateState.info.tagName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(
                            progress = { updateState.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(text = "${updateState.progressPercent}%", style = MaterialTheme.typography.labelLarge)
                    }
                },
                confirmButton = {}
            )
        }

        is UpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Sẵn sàng cài đặt ${updateState.info.tagName}") },
                text = { Text("File cập nhật đã tải xong. Bấm Cài đặt để nâng cấp trực tiếp ngay trong app.") },
                confirmButton = { Button(onClick = { onInstall(updateState.apkFilePath) }) { Text("Cài đặt ngay") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
            )
        }

        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Đã là phiên bản mới nhất") },
                text = { Text("Bạn đang dùng Excalidraw Clone v${updateState.currentVersion}.") },
                confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
            )
        }

        is UpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Không kiểm tra được cập nhật") },
                text = { Text(updateState.message) },
                confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
            )
        }

        UpdateUiState.Idle, UpdateUiState.Checking -> Unit
    }
}

@Composable
private fun FileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle, style = MaterialTheme.typography.labelSmall) }
    )
}

@Composable
private fun ExportRowItem(
    icon: ImageVector,
    title: String,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onSave) { Text("Lưu") }
        IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Share, contentDescription = "Chia sẻ", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
private fun TextElementDialog(
    request: PendingTextRequest,
    onDismiss: () -> Unit,
    onConfirm: (String, Float) -> Unit
) {
    var text by remember(request) { mutableStateOf(request.editingElement?.text ?: "") }
    var fontSize by remember(request) { mutableFloatStateOf(request.editingElement?.fontSize ?: 28f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (request.editingElement != null) "Sửa chữ" else "Thêm chữ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Nội dung") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cỡ chữ: ${fontSize.roundToInt()}px", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 14f..72f, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text, fontSize) }) { Text("Xong") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

private fun CanvasPattern.displayLabel(): String = when (this) {
    CanvasPattern.DOTTED -> "Dotted"
    CanvasPattern.LINES -> "Lines"
    CanvasPattern.SQUARE -> "Square"
    CanvasPattern.BLANK -> "Blank"
}

private data class PageSizePreset(val label: String, val width: Float, val height: Float)

private val PAGE_SIZE_PRESETS = listOf(
    PageSizePreset("A4 Dọc", 824f, 1166f),
    PageSizePreset("A4 Ngang", 1166f, 824f),
    PageSizePreset("A5", 584f, 824f),
    PageSizePreset("Vuông 1:1", 900f, 900f),
    PageSizePreset("Trang dài", 824f, 1800f),
    PageSizePreset("9:16", 720f, 1280f)
)

@Composable
private fun PageSizeDialog(
    currentWidth: Float,
    currentHeight: Float,
    onDismiss: () -> Unit,
    onConfirm: (Float, Float) -> Unit
) {
    var widthVal by remember(currentWidth) { mutableFloatStateOf(currentWidth.coerceIn(300f, 3200f)) }
    var heightVal by remember(currentHeight) { mutableFloatStateOf(currentHeight.coerceIn(300f, 4800f)) }
    var widthText by remember(currentWidth) { mutableStateOf(currentWidth.roundToInt().toString()) }
    var heightText by remember(currentHeight) { mutableStateOf(currentHeight.roundToInt().toString()) }

    fun applySize(w: Float, h: Float) {
        val cw = w.coerceIn(300f, 3200f)
        val ch = h.coerceIn(300f, 4800f)
        widthVal = cw
        heightVal = ch
        widthText = cw.roundToInt().toString()
        heightText = ch.roundToInt().toString()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kích thước trang (Page Mode)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Chọn nhanh mẫu có sẵn:", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PAGE_SIZE_PRESETS.forEach { preset ->
                        val selected = kotlin.math.abs(widthVal - preset.width) < 4f &&
                            kotlin.math.abs(heightVal - preset.height) < 4f
                        FilterChip(
                            selected = selected,
                            onClick = { applySize(preset.width, preset.height) },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                // Visual aspect-ratio preview + Swap button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val ratio = (widthVal / heightVal).coerceIn(0.35f, 2.8f)
                    val previewH = if (ratio >= 1f) (46f / ratio).coerceAtLeast(22f) else 46f
                    val previewW = (previewH * ratio).coerceAtMost(72f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = previewW.dp, height = previewH.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        )
                        Text(
                            text = "${widthVal.roundToInt()} × ${heightVal.roundToInt()} px",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    TextButton(onClick = { applySize(heightVal, widthVal) }) {
                        Text("⇄ Đảo ngang/dọc")
                    }
                }

                // Width input + slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(4)
                            widthText = filtered
                            filtered.toFloatOrNull()?.let { v ->
                                widthVal = v.coerceIn(300f, 3200f)
                            }
                        },
                        singleLine = true,
                        label = { Text("Độ rộng") },
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(4)
                            heightText = filtered
                            filtered.toFloatOrNull()?.let { v ->
                                heightVal = v.coerceIn(300f, 4800f)
                            }
                        },
                        singleLine = true,
                        label = { Text("Độ dài") },
                        modifier = Modifier.weight(1f)
                    )
                }

                Column {
                    Text("Độ rộng: ${widthVal.roundToInt()} px", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = widthVal,
                        onValueChange = {
                            widthVal = it
                            widthText = it.roundToInt().toString()
                        },
                        valueRange = 300f..2400f
                    )
                }

                Column {
                    Text("Độ dài: ${heightVal.roundToInt()} px", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = heightVal,
                        onValueChange = {
                            heightVal = it
                            heightText = it.roundToInt().toString()
                        },
                        valueRange = 300f..3600f
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val w = widthText.toFloatOrNull() ?: widthVal
                    val h = heightText.toFloatOrNull() ?: heightVal
                    onConfirm(w.coerceIn(300f, 3200f), h.coerceIn(300f, 4800f))
                }
            ) { Text("Áp dụng") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
