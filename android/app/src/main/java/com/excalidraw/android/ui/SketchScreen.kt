package com.excalidraw.android.ui

import android.graphics.Bitmap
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.TouchApp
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
import com.excalidraw.android.model.InputMode
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.ToolType
import com.excalidraw.android.model.ViewportState
import com.excalidraw.android.viewmodel.PendingImageImport
import com.excalidraw.android.viewmodel.PendingTextRequest
import com.excalidraw.android.viewmodel.SketchUiState
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlin.math.roundToInt

data class FileMenuActions(
    val onNewDocument: () -> Unit,
    val onInsertImage: () -> Unit,
    val onSaveProject: () -> Unit,
    val onOpenProject: () -> Unit,
    val onImportExcalidraw: () -> Unit,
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

@Composable
fun SketchScreen(
    viewModel: SketchViewModel,
    fileActions: FileMenuActions
) {
    val uiState by viewModel.uiState.collectAsState()
    var showLayersSheet by remember { mutableStateOf(false) }
    var showStylePanel by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    var canvasViewRef by remember { mutableStateOf<SketchCanvasView?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    val resetViewHandler = {
        val targetVp = if (uiState.document.canvasMode == CanvasMode.PAGE) {
            canvasViewRef?.computeFitPageViewport() ?: ViewportState()
        } else {
            ViewportState()
        }
        viewModel.resetViewport(targetVp)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Full-bleed native S Pen Canvas View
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
                    onActiveLayerBlocked = { reason -> viewModel.showMessage(reason) }
                    canvasViewRef = this
                }
            },
            update = { view ->
                canvasViewRef = view
                view.updateState(
                    document = uiState.document,
                    tool = uiState.activeTool,
                    inputMode = uiState.inputMode,
                    strokeColor = uiState.strokeColor,
                    fillColor = uiState.fillColor,
                    fillStyle = uiState.fillStyle,
                    strokeWidth = uiState.strokeWidth,
                    strokeStyle = uiState.strokeStyle,
                    roughness = uiState.roughness,
                    selectedElementId = uiState.selectedElementId,
                    viewport = uiState.viewport
                )
            }
        )

        // 2. Compact Floating Top Bar (412dp portrait safe-area layout)
        AnimatedVisibility(
            visible = !uiState.isImmersiveMode,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            CompactTopBar(
                uiState = uiState,
                onOpenFileMenu = { showFileMenu = true },
                onUndo = { viewModel.undo() },
                onRedo = { viewModel.redo() },
                onToggleInputMode = { viewModel.toggleInputMode() },
                onOpenLayers = {
                    showStylePanel = false
                    showLayersSheet = true
                },
                onToggleImmersive = {
                    showStylePanel = false
                    viewModel.toggleImmersiveMode()
                }
            )
        }

        // Tiny exit button when in Zen / Immersive Fullscreen mode
        AnimatedVisibility(
            visible = uiState.isImmersiveMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(10.dp)
        ) {
            Surface(
                onClick = { viewModel.toggleImmersiveMode() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                shadowElevation = 2.dp
            ) {
                Icon(
                    imageVector = Icons.Rounded.FullscreenExit,
                    contentDescription = "Thoát toàn màn hình",
                    modifier = Modifier
                        .padding(8.dp)
                        .size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Subtle active layer indicator pill when active layer is locked or hidden
        val activeLayer = uiState.document.activeLayer
        if (!uiState.isImmersiveMode && (activeLayer.isLocked || !activeLayer.isVisible)) {
            Surface(
                onClick = { showLayersSheet = true },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.92f),
                shadowElevation = 3.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (activeLayer.isLocked) "${activeLayer.name} đang khóa" else "${activeLayer.name} đang ẩn",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }

        // Selected element quick action bar (Delete + hint to drag corner knob)
        if (!uiState.isImmersiveMode && uiState.selectedElementId != null) {
            Surface(
                onClick = { viewModel.deleteSelectedElement() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 74.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.error,
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Xóa đối tượng",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Xóa đối tượng", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }

        // 3. Expandable Style + Canvas Mode/Pattern Popover & Compact Floating Bottom Tool Dock
        AnimatedVisibility(
            visible = !uiState.isImmersiveMode,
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
                AnimatedVisibility(
                    visible = showStylePanel,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 }
                ) {
                    CompactStylePanel(
                        uiState = uiState,
                        onStrokeColor = { viewModel.setStrokeColor(it) },
                        onFillColor = { viewModel.setFillColor(it) },
                        onFillStyle = { viewModel.setFillStyle(it) },
                        onStrokeWidth = { viewModel.setStrokeWidth(it) },
                        onStrokeStyle = { viewModel.setStrokeStyle(it) },
                        onToggleRoughness = { viewModel.toggleRoughness() },
                        onToggleDarkCanvas = { viewModel.toggleDarkCanvas() },
                        onSelectCanvasMode = { viewModel.setCanvasMode(it) },
                        onSelectCanvasPattern = { viewModel.setCanvasPattern(it) },
                        onResetZoom = resetViewHandler,
                        onClose = { showStylePanel = false }
                    )
                }

                Spacer(Modifier.height(6.dp))

                CompactBottomToolDock(
                    activeTool = if (uiState.isStylusSideButtonEraser) ToolType.ERASER else uiState.activeTool,
                    strokeColor = uiState.strokeColor,
                    strokeWidth = uiState.strokeWidth,
                    isStyleOpen = showStylePanel,
                    onSelectTool = { tool -> viewModel.selectTool(tool) },
                    onToggleStyle = { showStylePanel = !showStylePanel }
                )
            }
        }

        // Snackbar
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 70.dp)
        )
    }

    // 4. Slide-out Layer Panel Sheet
    if (showLayersSheet) {
        LayerPanelSheet(
            document = uiState.document,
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
        FileExportBottomSheet(
            uiState = uiState,
            onDismiss = { showFileMenu = false },
            onSelectCanvasMode = { viewModel.setCanvasMode(it) },
            onSelectCanvasPattern = { viewModel.setCanvasPattern(it) },
            onResetZoom = resetViewHandler,
            actions = fileActions
        )
    }

    // 6. Text input dialog
    uiState.pendingTextRequest?.let { req ->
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

    // 7. Insert Image options dialog (Current layer vs New layer + Layer Opacity slider)
    uiState.pendingImageImport?.let { pending ->
        InsertImageOptionsDialog(
            pending = pending,
            activeLayerName = uiState.document.activeLayer.name,
            activeLayerLocked = uiState.document.activeLayer.isLocked,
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

    // 8. In-App Auto Update Dialog
    AppUpdateDialog(
        updateState = uiState.updateState,
        onDismiss = { viewModel.setUpdateState(UpdateUiState.Idle) },
        onDownload = { info -> fileActions.onDownloadUpdate(info) },
        onInstall = { path -> fileActions.onInstallUpdate(path) }
    )
}

@Composable
private fun CompactTopBar(
    uiState: SketchUiState,
    onOpenFileMenu: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleInputMode: () -> Unit,
    onOpenLayers: () -> Unit,
    onToggleImmersive: () -> Unit
) {
    val hasUpdateBadge = uiState.updateState is UpdateUiState.Available ||
        uiState.updateState is UpdateUiState.ReadyToInstall

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left pill: Menu + Undo + Redo
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 3.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 2.dp)
            ) {
                Box {
                    IconButton(onClick = onOpenFileMenu, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Rounded.Menu, contentDescription = "Menu file", modifier = Modifier.size(20.dp))
                    }
                    if (hasUpdateBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 7.dp, end = 7.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error)
                        )
                    }
                }
                IconButton(
                    onClick = onUndo,
                    enabled = uiState.canUndo,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo",
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onRedo,
                    enabled = uiState.canRedo,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "Redo",
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // Center pill: S Pen Mode / Live Side-Button Eraser indicator
        val isSideEraser = uiState.isStylusSideButtonEraser
        val pillBg = when {
            isSideEraser -> MaterialTheme.colorScheme.error
            uiState.inputMode == InputMode.SPEN_PRIORITY -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
        }
        val pillFg = when {
            isSideEraser -> Color.White
            uiState.inputMode == InputMode.SPEN_PRIORITY -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
        Surface(
            onClick = onToggleInputMode,
            shape = RoundedCornerShape(20.dp),
            color = pillBg,
            shadowElevation = 3.dp,
            border = BorderStroke(
                1.dp,
                if (isSideEraser) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (uiState.inputMode == InputMode.SPEN_PRIORITY || isSideEraser) {
                        Icons.Rounded.Draw
                    } else {
                        Icons.Rounded.TouchApp
                    },
                    contentDescription = "Chế độ bút",
                    tint = pillFg,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = when {
                        isSideEraser -> "Eraser"
                        uiState.inputMode == InputMode.SPEN_PRIORITY -> "S Pen"
                        else -> "Touch"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = pillFg,
                    maxLines = 1
                )
            }
        }

        // Right pill: Layers (with count badge) + Fullscreen
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 3.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenLayers)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = "Quản lý Layer",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "${uiState.document.layers.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = onToggleImmersive, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.Fullscreen,
                        contentDescription = "Toàn màn hình",
                        modifier = Modifier.size(20.dp)
                    )
                }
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
        shadowElevation = 5.dp,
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
                    contentDescription = "Hình chữ nhật",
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
                    selected = activeTool == ToolType.DIAMOND,
                    contentDescription = "Hình thoi",
                    onClick = { onSelectTool(ToolType.DIAMOND) }
                ) { tint ->
                    Icon(Icons.Rounded.Diamond, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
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
private fun CompactStylePanel(
    uiState: SketchUiState,
    onStrokeColor: (Int) -> Unit,
    onFillColor: (Int) -> Unit,
    onFillStyle: (FillStyle) -> Unit,
    onStrokeWidth: (Float) -> Unit,
    onStrokeStyle: (StrokeStyle) -> Unit,
    onToggleRoughness: () -> Unit,
    onToggleDarkCanvas: () -> Unit,
    onSelectCanvasMode: (CanvasMode) -> Unit,
    onSelectCanvasPattern: (CanvasPattern) -> Unit,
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
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng", modifier = Modifier.size(16.dp))
                }
            }

            // Stroke color palette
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

            // Stroke width presets + fine slider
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

            // Fill color row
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

            // Canvas Mode (Infinite / Page) & Pattern selector (Lines strictly only in Page Mode)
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
                    leadingIcon = {
                        Icon(Icons.Rounded.AllInclusive, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text("Infinite", style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = mode == CanvasMode.PAGE,
                    onClick = { onSelectCanvasMode(CanvasMode.PAGE) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text("Page", style = MaterialTheme.typography.labelSmall) }
                )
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

            // Quick toggles: Rough/Smooth, Dashed, Fill style, Theme, Zoom reset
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
                    selected = uiState.document.isDarkTheme,
                    onClick = onToggleDarkCanvas,
                    leadingIcon = {
                        Icon(
                            if (uiState.document.isDarkTheme) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    label = { Text(if (uiState.document.isDarkTheme) "Tối" else "Sáng", style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = false,
                    onClick = onResetZoom,
                    leadingIcon = {
                        Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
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
    onResetZoom: () -> Unit,
    actions: FileMenuActions
) {
    val mode = uiState.document.canvasMode
    val pattern = uiState.document.effectivePattern
    val zoomPercent = (uiState.viewport.zoom * 100f).roundToInt()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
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

            // Quick Canvas Mode & Pattern selector inside Menu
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

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            FileMenuItem(
                icon = Icons.Rounded.AddPhotoAlternate,
                title = "Chèn ảnh vào Layer / Tạo Layer mới",
                subtitle = "Hỗ trợ chọn ảnh từ máy, tùy chỉnh độ mờ (opacity) & phóng to/thu nhỏ"
            ) {
                onDismiss()
                actions.onInsertImage()
            }

            FileMenuItem(
                icon = Icons.Rounded.Add,
                title = "Bản vẽ mới",
                subtitle = "Tạo tài liệu trống mới"
            ) {
                onDismiss()
                actions.onNewDocument()
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            FileMenuItem(
                icon = Icons.Rounded.Save,
                title = "Lưu file dự án gốc (giữ nguyên Layer)",
                subtitle = "Lưu file .excalidrawproj.json đầy đủ tên, z-index, ảnh, khóa & opacity"
            ) {
                onDismiss()
                actions.onSaveProject()
            }

            FileMenuItem(
                icon = Icons.Rounded.FolderOpen,
                title = "Mở file dự án / .excalidraw",
                subtitle = "Mở file dự án gốc hoặc file .excalidraw chuẩn"
            ) {
                onDismiss()
                actions.onOpenProject()
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            ExportRowItem(
                icon = Icons.Rounded.Image,
                title = "Xuất ảnh PNG (gộp các layer đang hiện)",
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
                else -> "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} (tự kiểm tra từ GitHub)"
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
                Slider(
                    value = opacity,
                    onValueChange = { opacity = it },
                    valueRange = 0.1f..1f
                )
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
        confirmButton = {
            Button(onClick = { onConfirm(createNewLayer, opacity) }) { Text("Chèn ảnh") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun AppUpdateDialog(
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
            } else {
                ""
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Có bản cập nhật mới ${info.tagName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} → Mới: ${info.tagName}" +
                                if (sizeMb.isNotEmpty()) " ($sizeMb)" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (info.releaseNotes.isNotBlank()) {
                            Text(
                                text = info.releaseNotes.take(400),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { onDownload(info) }) { Text("Tải & Cài đặt") }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Để sau") }
                }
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
                        Text(
                            text = "${updateState.progressPercent}%",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                },
                confirmButton = {}
            )
        }

        is UpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Sẵn sàng cài đặt ${updateState.info.tagName}") },
                text = {
                    Text(
                        "File cập nhật đã tải xong. Bấm Cài đặt để nâng cấp trực tiếp ngay trong app.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    Button(onClick = { onInstall(updateState.apkFilePath) }) { Text("Cài đặt ngay") }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Đóng") }
                }
            )
        }

        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Đã là phiên bản mới nhất") },
                text = { Text("Bạn đang dùng Excalidraw Clone v${updateState.currentVersion}.") },
                confirmButton = {
                    TextButton(onClick = onDismiss) { Text("OK") }
                }
            )
        }

        is UpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Không kiểm tra được cập nhật") },
                text = { Text(updateState.message) },
                confirmButton = {
                    TextButton(onClick = onDismiss) { Text("Đóng") }
                }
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
        leadingContent = {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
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
            Icon(Icons.Rounded.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(19.dp))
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
                    Slider(
                        value = fontSize,
                        onValueChange = { fontSize = it },
                        valueRange = 14f..72f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text, fontSize) }) { Text("Xong") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

private fun CanvasPattern.displayLabel(): String = when (this) {
    CanvasPattern.DOTTED -> "Dotted"
    CanvasPattern.LINES -> "Lines"
    CanvasPattern.SQUARE -> "Square"
    CanvasPattern.BLANK -> "Blank"
}
