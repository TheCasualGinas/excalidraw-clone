package com.excalidraw.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.excalidraw.android.BuildConfig
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.ProjectSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Outer Projects Gallery screen (412dp portrait-optimized).
 * Displays all auto-saved projects with mode badges, page counts, create/import/rename/delete,
 * and quick access to Settings & Auto Update.
 */
@Composable
fun ProjectsScreen(
    projects: List<ProjectSummary>,
    archivedProjects: List<ProjectSummary>,
    updateState: UpdateUiState,
    onOpenProject: (String) -> Unit,
    onCreateProject: (title: String, mode: CanvasMode) -> Unit,
    onRenameProject: (projectId: String, newTitle: String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onRestoreProject: (String) -> Unit,
    onDeleteArchivedPermanently: (String) -> Unit,
    onImportExternalFile: () -> Unit,
    onOpenSettings: () -> Unit,
    onCheckUpdates: () -> Unit,
    statusMessage: String? = null,
    onMessageShown: () -> Unit = {}
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingProject by remember { mutableStateOf<ProjectSummary?>(null) }
    var archivingProject by remember { mutableStateOf<ProjectSummary?>(null) }
    var purgingProject by remember { mutableStateOf<ProjectSummary?>(null) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        onMessageShown()
    }

    val hasUpdate = updateState is UpdateUiState.Available || updateState is UpdateUiState.ReadyToInstall
    val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 2.dp
            ) {
              Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Excalidraw Sketch",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${projects.size} dự án • v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onImportExternalFile) {
                            Icon(
                                Icons.Rounded.FolderOpen,
                                contentDescription = "Mở file ngoài",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Box {
                            IconButton(onClick = onCheckUpdates) {
                                Icon(
                                    Icons.Rounded.SystemUpdate,
                                    contentDescription = "Cập nhật",
                                    tint = if (hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (hasUpdate) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 8.dp, end = 8.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "Cài đặt",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !showArchived,
                        onClick = { showArchived = false },
                        leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Dự án (${projects.size})") }
                    )
                    FilterChip(
                        selected = showArchived,
                        onClick = { showArchived = true },
                        leadingIcon = { Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Lưu trữ (${archivedProjects.size})") }
                    )
                }
              }
            }
        },
        floatingActionButton = {
            if (!showArchived) {
                ExtendedFloatingActionButton(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.navigationBarsPadding(),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text("Dự án mới") }
                )
            }
        }
    ) { innerPadding ->
        if (showArchived) {
            if (archivedProjects.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chưa có dự án nào trong Lưu trữ.\nDự án bị xóa ở tab Dự án sẽ được giữ lại ở đây.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(archivedProjects, key = { "arch_" + it.id }) { proj ->
                        ArchivedProjectCard(
                            project = proj,
                            formattedDate = dateFmt.format(Date(if (proj.archivedAt > 0L) proj.archivedAt else proj.updatedAt)),
                            onRestore = { onRestoreProject(proj.id) },
                            onPurge = { purgingProject = proj }
                        )
                    }
                }
            }
        } else if (projects.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Chưa có bản vẽ nào",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tạo dự án Page Mode (sẵn 10 trang) hoặc Infinite Mode để bắt đầu vẽ với S Pen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { onCreateProject("Sổ tay mới", CanvasMode.PAGE) }) {
                            Text("Page Mode (10 trang)")
                        }
                        OutlinedButton(onClick = { onCreateProject("Bảng vô hạn", CanvasMode.INFINITE) }) {
                            Text("Infinite Mode")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(projects, key = { it.id }) { proj ->
                    ProjectCard(
                        project = proj,
                        formattedDate = dateFmt.format(Date(proj.updatedAt)),
                        onOpen = { onOpenProject(proj.id) },
                        onRename = { renamingProject = proj },
                        onDelete = { archivingProject = proj }
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            defaultNumber = projects.size + 1,
            onDismiss = { showCreateDialog = false },
            onCreate = { title, mode ->
                showCreateDialog = false
                onCreateProject(title, mode)
            }
        )
    }

    renamingProject?.let { proj ->
        var text by remember(proj) { mutableStateOf(proj.title) }
        AlertDialog(
            onDismissRequest = { renamingProject = null },
            title = { Text("Đổi tên dự án") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Tên dự án") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameProject(proj.id, text)
                    renamingProject = null
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { renamingProject = null }) { Text("Hủy") }
            }
        )
    }

    archivingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { archivingProject = null },
            title = { Text("Xóa dự án?") },
            text = { Text("\"${proj.title}\" sẽ được chuyển vào mục Lưu trữ (không mất dữ liệu). Bạn có thể khôi phục lại bất cứ lúc nào.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteProject(proj.id)
                    archivingProject = null
                }) { Text("Chuyển vào Lưu trữ") }
            },
            dismissButton = {
                TextButton(onClick = { archivingProject = null }) { Text("Hủy") }
            }
        )
    }

    purgingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { purgingProject = null },
            title = { Text("Xóa vĩnh viễn?") },
            text = { Text("Xóa vĩnh viễn \"${proj.title}\" khỏi máy? Hành động này KHÔNG thể hoàn tác.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteArchivedPermanently(proj.id)
                    purgingProject = null
                }) { Text("Xóa vĩnh viễn", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { purgingProject = null }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun ArchivedProjectCard(
    project: ProjectSummary,
    formattedDate: String,
    onRestore: () -> Unit,
    onPurge: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${project.elementCount} nét • lưu trữ $formattedDate",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onRestore, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Rounded.Restore,
                    contentDescription = "Khôi phục",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onPurge, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Rounded.DeleteForever,
                    contentDescription = "Xóa vĩnh viễn",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
@Composable
private fun ProjectCard(
    project: ProjectSummary,
    formattedDate: String,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (project.canvasMode == CanvasMode.PAGE) {
                        Icons.Rounded.Description
                    } else {
                        Icons.Rounded.AllInclusive
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val modeStr = if (project.canvasMode == CanvasMode.PAGE) {
                    "Page • ${project.pageCount} trang"
                } else {
                    "Infinite"
                }
                Text(
                    text = "$modeStr • ${project.elementCount} nét • $formattedDate",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onRename, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = "Đổi tên",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "Xóa",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CreateProjectDialog(
    defaultNumber: Int,
    onDismiss: () -> Unit,
    onCreate: (String, CanvasMode) -> Unit
) {
    var title by remember { mutableStateOf("Dự án $defaultNumber") }
    var mode by remember { mutableStateOf(CanvasMode.PAGE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo dự án mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("Tên dự án") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Chọn chế độ bảng vẽ:", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == CanvasMode.PAGE,
                        onClick = { mode = CanvasMode.PAGE },
                        leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Page (10 trang)") }
                    )
                    FilterChip(
                        selected = mode == CanvasMode.INFINITE,
                        onClick = { mode = CanvasMode.INFINITE },
                        leadingIcon = { Icon(Icons.Rounded.AllInclusive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Infinite") }
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onCreate(title, mode) }) { Text("Tạo & Vẽ") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
