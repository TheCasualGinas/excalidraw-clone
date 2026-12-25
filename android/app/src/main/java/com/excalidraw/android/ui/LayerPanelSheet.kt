package com.excalidraw.android.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.SketchDocument
import kotlin.math.roundToInt

/**
 * Compact slide-out Layer Manager BottomSheet tailored for 412dp portrait screens.
 * Lists layers top-to-bottom (highest zIndex on top), supports drag-to-reorder z-index,
 * visibility toggle, lock toggle, live opacity slider, rename, duplicate, merge down, and delete.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayerPanelSheet(
    document: SketchDocument,
    renderThumbnail: (Layer) -> Bitmap,
    onDismiss: () -> Unit,
    onAddLayer: () -> Unit,
    onInsertImageClick: () -> Unit,
    onSelectLayer: (String) -> Unit,
    onToggleVisibility: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onOpacityChange: (String, Float, Boolean) -> Unit,
    onRenameLayer: (String, String) -> Unit,
    onDuplicateLayer: (String) -> Unit,
    onMergeDownLayer: (String) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onReorderLayers: (Int, Int) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val displayLayers = remember(document.layers) { document.sortedLayers.asReversed() }
    var expandedLayerId by remember { mutableStateOf<String?>(document.activeLayerId) }
    var renamingLayer by remember { mutableStateOf<Layer?>(null) }

    // Drag-to-reorder state (index in displayLayers: 0 = topmost layer)
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 64.dp.toPx() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Compact sheet grab handle
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )

            // Header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Layers (${displayLayers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Kéo ≡ để đổi thứ tự z-index",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onInsertImageClick()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "Chèn ảnh",
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Ảnh", style = MaterialTheme.typography.labelLarge)
                    }

                    FilledTonalButton(
                        onClick = onAddLayer,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Thêm Layer",
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("Thêm", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Layer list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(
                    items = displayLayers,
                    key = { _, layer -> layer.id }
                ) { index, layer ->
                    val isActive = layer.id == document.activeLayerId
                    val isExpanded = expandedLayerId == layer.id
                    val isDragging = draggingIndex == index
                    val thumb = remember(layer.id, layer.revision) { renderThumbnail(layer) }

                    LayerRowCard(
                        layer = layer,
                        thumbnail = thumb,
                        isActive = isActive,
                        isExpanded = isExpanded,
                        isDragging = isDragging,
                        dragTranslationY = if (isDragging) dragOffsetY else 0f,
                        canDelete = displayLayers.size > 1,
                        canMergeDown = index < displayLayers.lastIndex,
                        canvasBgColor = Color(document.backgroundColor),
                        onSelect = {
                            onSelectLayer(layer.id)
                            expandedLayerId = layer.id
                        },
                        onToggleExpand = {
                            expandedLayerId = if (isExpanded) null else layer.id
                        },
                        onToggleVisibility = { onToggleVisibility(layer.id) },
                        onToggleLock = { onToggleLock(layer.id) },
                        onOpacityChange = { v, commit -> onOpacityChange(layer.id, v, commit) },
                        onRenameClick = { renamingLayer = layer },
                        onDuplicateClick = { onDuplicateLayer(layer.id) },
                        onMergeDownClick = { onMergeDownLayer(layer.id) },
                        onDeleteClick = { onDeleteLayer(layer.id) },
                        onDragStart = {
                            draggingIndex = index
                            dragOffsetY = 0f
                        },
                        onDragDelta = { deltaY ->
                            dragOffsetY += deltaY
                            val steps = (dragOffsetY / rowHeightPx).toInt()
                            if (steps != 0 && draggingIndex in displayLayers.indices) {
                                val target = (draggingIndex + steps).coerceIn(0, displayLayers.lastIndex)
                                if (target != draggingIndex) {
                                    onReorderLayers(draggingIndex, target)
                                    draggingIndex = target
                                    dragOffsetY -= steps * rowHeightPx
                                }
                            }
                        },
                        onDragEnd = {
                            draggingIndex = -1
                            dragOffsetY = 0f
                        }
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }

    renamingLayer?.let { layer ->
        RenameLayerDialog(
            initialName = layer.name,
            onDismiss = { renamingLayer = null },
            onConfirm = { newName ->
                onRenameLayer(layer.id, newName)
                renamingLayer = null
            }
        )
    }
}

@Composable
private fun LayerRowCard(
    layer: Layer,
    thumbnail: Bitmap,
    isActive: Boolean,
    isExpanded: Boolean,
    isDragging: Boolean,
    dragTranslationY: Float,
    canDelete: Boolean,
    canMergeDown: Boolean,
    canvasBgColor: Color,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onToggleVisibility: () -> Unit,
    onToggleLock: () -> Unit,
    onOpacityChange: (Float, Boolean) -> Unit,
    onRenameClick: () -> Unit,
    onDuplicateClick: () -> Unit,
    onMergeDownClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val borderColor = if (isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                translationY = dragTranslationY
                scaleX = if (isDragging) 1.02f else 1f
                scaleY = if (isDragging) 1.02f else 1f
            },
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, borderColor),
        shadowElevation = if (isDragging) 8.dp else 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Main compact row (fits comfortably inside 388dp on 412dp screen)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSelect)
                    .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Drag handle for instant z-index reordering
                Box(
                    modifier = Modifier
                        .size(width = 28.dp, height = 40.dp)
                        .pointerInput(layer.id) {
                            detectVerticalDragGestures(
                                onDragStart = { onDragStart() },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    onDragDelta(dragAmount)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = "Kéo sắp xếp layer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Live thumbnail preview
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(canvasBgColor)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .alpha(if (layer.isVisible) layer.opacity.coerceAtLeast(0.2f) else 0.25f)
                ) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Name + metadata
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = layer.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (layer.isVisible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        text = "z${layer.zIndex} • ${layer.elements.size} nét • ${(layer.opacity * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                // Visibility toggle
                IconButton(
                    onClick = onToggleVisibility,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (layer.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = if (layer.isVisible) "Ẩn layer" else "Hiện layer",
                        tint = if (layer.isVisible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Lock toggle
                IconButton(
                    onClick = onToggleLock,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (layer.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (layer.isLocked) "Mở khóa layer" else "Khóa layer",
                        tint = if (layer.isLocked) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Expand opacity & actions
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Tùy chọn layer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Expandable Opacity slider + Quick actions
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Độ mờ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(48.dp)
                        )
                        Slider(
                            value = layer.opacity,
                            onValueChange = { onOpacityChange(it, false) },
                            onValueChangeFinished = { onOpacityChange(layer.opacity, true) },
                            valueRange = 0f..1f,
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                        )
                        Text(
                            text = "${(layer.opacity * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(38.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactLayerAction(
                            icon = Icons.Rounded.Edit,
                            label = "Đổi tên",
                            onClick = onRenameClick,
                            modifier = Modifier.weight(1f)
                        )
                        CompactLayerAction(
                            icon = Icons.Rounded.ContentCopy,
                            label = "Nhân bản",
                            onClick = onDuplicateClick,
                            modifier = Modifier.weight(1f)
                        )
                        if (canMergeDown) {
                            CompactLayerAction(
                                icon = Icons.AutoMirrored.Rounded.MergeType,
                                label = "Gộp xuống",
                                onClick = onMergeDownClick,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (canDelete) {
                            CompactLayerAction(
                                icon = Icons.Rounded.Delete,
                                label = "Xóa",
                                tint = MaterialTheme.colorScheme.error,
                                onClick = onDeleteClick,
                                modifier = Modifier.weight(0.85f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactLayerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RenameLayerDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đổi tên Layer") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Tên layer") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text("Lưu") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
