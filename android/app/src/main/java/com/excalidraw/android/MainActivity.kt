package com.excalidraw.android

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.excalidraw.android.io.AppUpdater
import com.excalidraw.android.io.HandwritingRecognizerManager
import com.excalidraw.android.io.HandwritingTextConverter
import com.excalidraw.android.io.ProjectRepository
import com.excalidraw.android.io.ReleaseUpdateInfo
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.TextFontStyle
import com.excalidraw.android.render.SketchRenderer
import com.excalidraw.android.spen.ShizukuSPenManager
import com.excalidraw.android.ui.AppUpdateDialog
import com.excalidraw.android.ui.ExcalidrawAndroidTheme
import com.excalidraw.android.ui.FileMenuActions
import com.excalidraw.android.ui.ProjectsScreen
import com.excalidraw.android.ui.SettingsBottomSheet
import com.excalidraw.android.ui.SketchScreen
import com.excalidraw.android.viewmodel.PendingImageImport
import com.excalidraw.android.viewmodel.ScreenRoute
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: SketchViewModel by viewModels()
    private lateinit var repository: ProjectRepository
    private lateinit var exportRenderer: SketchRenderer
    private var autoSaveJob: Job? = null
    private var autoHandwritingJob: Job? = null

    /** Single-thread dispatcher so project saves / archive / restore run strictly in order. */
    private val repoDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private val hasImagePermissionState = mutableStateOf(false)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val imagePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasImagePermissionState.value = granted ||
            com.excalidraw.android.io.ScreenshotAutoImporter.hasImagePermission(applicationContext)
    }

    private val roleNotesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (Build.VERSION.SDK_INT >= 34) {
            val rm = getSystemService(RoleManager::class.java)
            val held = rm?.isRoleHeld(RoleManager.ROLE_NOTES) == true
            viewModel.showMessage(
                if (held) "Đã đặt Excalidraw Sketch làm App Ghi chú mặc định!"
                else "Chưa cấp quyền App Ghi chú mặc định"
            )
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri ?: return@registerForActivityResult
        loadImageFromUri(uri)
    }

    private val saveProjectLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri ?: return@registerForActivityResult
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.writeNativeProjectToUri(uri, doc) }
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (result.isSuccess) "Đã lưu file dự án giữ nguyên Layer & Trang"
                    else "Lỗi lưu dự án: ${result.exceptionOrNull()?.localizedMessage}"
                )
            }
        }
    }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        importUri(uri)
    }

    private val saveExcalidrawLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri ?: return@registerForActivityResult
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.writeExcalidrawToUri(uri, doc) }
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (result.isSuccess) "Đã xuất .excalidraw (flatten theo z-index)"
                    else "Lỗi xuất .excalidraw: ${result.exceptionOrNull()?.localizedMessage}"
                )
            }
        }
    }

    private val savePngLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        uri ?: return@registerForActivityResult
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.writePngToUri(uri, doc, exportRenderer) }
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (result.isSuccess) "Đã xuất ảnh PNG (gộp các layer đang hiện)"
                    else "Lỗi xuất PNG: ${result.exceptionOrNull()?.localizedMessage}"
                )
            }
        }
    }

    private val saveSvgLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/svg+xml")
    ) { uri ->
        uri ?: return@registerForActivityResult
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.writeSvgToUri(uri, doc) }
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (result.isSuccess) "Đã xuất file vector SVG"
                    else "Lỗi xuất SVG: ${result.exceptionOrNull()?.localizedMessage}"
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        repository = ProjectRepository(applicationContext)
        exportRenderer = SketchRenderer(applicationContext)
        ShizukuSPenManager.init(applicationContext)

        // Load saved theme preference (defaults to SYSTEM) & finger gesture settings
        val initialSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        viewModel.applyInitialPreferences(
            themePref = repository.loadThemePreference(),
            gestures = repository.loadGestureSettings(),
            systemIsDark = initialSystemDark
        )

        viewModel.onPreferencesChanged = { themePref, gestures ->
            repository.saveThemePreference(themePref)
            repository.saveGestureSettings(gestures)
        }

        viewModel.onDocumentAutoSaveRequested = { doc ->
            autoSaveJob?.cancel()
            autoSaveJob = lifecycleScope.launch(repoDispatcher) {
                delay(400L)
                repository.saveProject(doc)
                val updatedList = repository.listProjects()
                withContext(Dispatchers.Main) {
                    viewModel.setProjectsList(updatedList)
                }
            }
        }

        viewModel.onDocumentImmediateSaveRequested = { doc ->
            autoSaveJob?.cancel()
            lifecycleScope.launch(repoDispatcher) {
                repository.saveProject(doc)
                val updatedList = repository.listProjects()
                withContext(Dispatchers.Main) {
                    viewModel.setProjectsList(updatedList)
                }
            }
        }

        // Load projects list (+ archived) & handle incoming launch intent
        lifecycleScope.launch(repoDispatcher) {
            val list = repository.listProjects()
            val archived = repository.listArchivedProjects()
            withContext(Dispatchers.Main) {
                viewModel.setProjectsList(list)
                viewModel.setArchivedProjectsList(archived)
                handleLaunchIntent(intent, list)
            }
        }

        viewModel.onHandwritingAutoConvertRequested = { strokeIds ->
            autoHandwritingJob?.cancel()
            autoHandwritingJob = lifecycleScope.launch {
                delay(1250L)
                convertPendingHandwriting(strokeIds, silent = true)
            }
        }

        // Check offline handwriting model state on startup
        lifecycleScope.launch(Dispatchers.IO) {
            HandwritingRecognizerManager.refreshModelState()
        }

        // Silent background check for newer GitHub Releases
        checkUpdates(silent = true)

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val shizukuStatus by ShizukuSPenManager.status.collectAsState()
            val handwritingModelState by HandwritingRecognizerManager.modelState.collectAsState()
            var showSettingsSheet by remember { mutableStateOf(false) }

            val systemDark = isSystemInDarkTheme()
            LaunchedEffect(systemDark) {
                viewModel.updateSystemDarkTheme(systemDark)
            }

            LaunchedEffect(uiState.isImmersiveMode, uiState.effectiveDarkTheme, uiState.screenRoute) {
                applySystemBars(
                    immersive = uiState.screenRoute == ScreenRoute.EDITOR && uiState.isImmersiveMode,
                    darkTheme = uiState.effectiveDarkTheme
                )
            }

            val fileActions = remember {
                FileMenuActions(
                    onBackToProjects = { viewModel.exitEditorToProjects() },
                    onOpenSettings = { showSettingsSheet = true },
                    onInsertImage = { pickImageLauncher.launch("image/*") },
                    onSaveProject = { saveProjectLauncher.launch("${safeBaseName()}.excalidrawproj.json") },
                    onOpenProject = { openDocumentLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                    onExportExcalidrawSave = { saveExcalidrawLauncher.launch("${safeBaseName()}.excalidraw") },
                    onExportExcalidrawShare = {
                        shareExport("application/json", "Chia sẻ file .excalidraw") {
                            repository.createShareableExcalidrawUri(viewModel.uiState.value.document)
                        }
                    },
                    onExportPngSave = { savePngLauncher.launch("${safeBaseName()}.png") },
                    onExportPngShare = {
                        shareExport("image/png", "Chia sẻ ảnh PNG") {
                            repository.createShareablePngUri(viewModel.uiState.value.document, exportRenderer)
                        }
                    },
                    onExportSvgSave = { saveSvgLauncher.launch("${safeBaseName()}.svg") },
                    onExportSvgShare = {
                        shareExport("image/svg+xml", "Chia sẻ file SVG") {
                            repository.createShareableSvgUri(viewModel.uiState.value.document)
                        }
                    },
                    onCheckUpdates = { checkUpdates(silent = false) },
                    onDownloadUpdate = { info -> downloadAndInstallUpdate(info) },
                    onInstallUpdate = { apkPath -> triggerInstallApk(apkPath) },
                    onClearActiveLayer = { viewModel.clearActiveLayer() },
                    onResetZoom = { viewModel.resetViewport() },
                    onConvertHandwriting = {
                        autoHandwritingJob?.cancel()
                        val ids = viewModel.uiState.value.pendingHandwritingStrokeIds
                        convertPendingHandwriting(ids, silent = false)
                    }
                )
            }

            ExcalidrawAndroidTheme(darkTheme = uiState.effectiveDarkTheme) {
                when (uiState.screenRoute) {
                    ScreenRoute.PROJECTS -> {
                        ProjectsScreen(
                            projects = uiState.projects,
                            archivedProjects = uiState.archivedProjects,
                            updateState = uiState.updateState,
                            onOpenProject = { projId -> openSavedProject(projId) },
                            onCreateProject = { title, mode -> viewModel.createAndOpenProject(title, mode) },
                            onRenameProject = { projId, newTitle -> renameSavedProject(projId, newTitle) },
                            onDeleteProject = { projId -> deleteSavedProject(projId) },
                            onRestoreProject = { projId -> restoreArchivedProject(projId) },
                            onDeleteArchivedPermanently = { projId -> deleteArchivedPermanently(projId) },
                            onImportExternalFile = {
                                openDocumentLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                            },
                            onOpenSettings = { showSettingsSheet = true },
                            onCheckUpdates = { checkUpdates(silent = false) },
                            statusMessage = uiState.statusMessage,
                            onMessageShown = { viewModel.clearMessage() }
                        )
                    }

                    ScreenRoute.EDITOR -> {
                        SketchScreen(
                            viewModel = viewModel,
                            fileActions = fileActions
                        )
                    }
                }

                if (showSettingsSheet) {
                    SettingsBottomSheet(
                        themePreference = uiState.themePreference,
                        gestureSettings = uiState.gestureSettings,
                        shizukuStatus = shizukuStatus,
                        handwritingModelState = handwritingModelState,
                        hasImagePermission = hasImagePermissionState.value,
                        onDismiss = { showSettingsSheet = false },
                        onSelectTheme = { viewModel.setThemePreference(it) },
                        onUpdateGestures = { viewModel.updateGestureSettings(it) },
                        onDownloadHandwritingModel = { downloadHandwritingModel() },
                        onRequestImagePermission = {
                            imagePermLauncher.launch(
                                com.excalidraw.android.io.ScreenshotAutoImporter.requiredImagePermission()
                            )
                        },
                        onToggleShizukuAutoLaunch = { enable ->
                            if (enable && Build.VERSION.SDK_INT >= 33 &&
                                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            ShizukuSPenManager.setEnabled(this@MainActivity, enable)
                        },
                        onRequestShizukuPermission = { ShizukuSPenManager.requestPermission() },
                        onToggleShizukuWake = { ShizukuSPenManager.setWakeScreen(this@MainActivity, it) },
                        onToggleShizukuInvert = { ShizukuSPenManager.setInvertPolarity(this@MainActivity, it) },
                        onRequestNotesRole = { requestNotesRole() }
                    )
                }

                AppUpdateDialog(
                    updateState = uiState.updateState,
                    onDismiss = { viewModel.setUpdateState(UpdateUiState.Idle) },
                    onDownload = { info -> downloadAndInstallUpdate(info) },
                    onInstall = { path -> triggerInstallApk(path) }
                )
            }
        }
    }

    private fun downloadHandwritingModel() {
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = HandwritingRecognizerManager.ensureModelReady()
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (ok) "Đã tải xong gói nhận diện chữ Việt + Anh (dùng Offline!)"
                    else "Không thể tải gói nhận diện — kiểm tra kết nối mạng"
                )
            }
        }
    }

    private fun convertPendingHandwriting(strokeIds: List<String>, silent: Boolean) {
        if (strokeIds.isEmpty()) return
        val idSet = strokeIds.toSet()
        val strokes = viewModel.uiState.value.document.activeLayer.elements
            .filterIsInstance<SketchElement.FreeDraw>()
            .filter { it.id in idSet }
        if (strokes.isEmpty()) {
            viewModel.clearPendingHandwriting()
            return
        }

        viewModel.setRecognizingHandwriting(true)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = HandwritingRecognizerManager.recognizeStrokes(strokes)
            withContext(Dispatchers.Main) {
                viewModel.setRecognizingHandwriting(false)
                result.onSuccess { recognizedText ->
                    val textEl = HandwritingTextConverter.buildTextElement(
                        strokes = strokes,
                        recognizedText = recognizedText
                    ) { t, size ->
                        exportRenderer.measureTextBounds(t, size, TextFontStyle.SCRIPT)
                    }
                    if (textEl != null) {
                        viewModel.replaceElementsWithText(idSet, textEl)
                    } else if (!silent) {
                        viewModel.showMessage("Không nhận diện được chữ từ các nét vừa viết")
                    }
                }.onFailure { err ->
                    if (!silent) {
                        viewModel.showMessage(err.localizedMessage ?: "Không thể nhận diện chữ viết tay")
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent, viewModel.uiState.value.projects)
    }

    override fun onResume() {
        super.onResume()
        ShizukuSPenManager.refresh()
        hasImagePermissionState.value =
            com.excalidraw.android.io.ScreenshotAutoImporter.hasImagePermission(applicationContext)
        // Catch S Pen detach even if Android brought an existing task to front without calling onNewIntent
        if (ShizukuSPenManager.consumeRecentDetach()) {
            triggerQuickSketchOrScreenshot(viewModel.uiState.value.projects)
        }
    }

    override fun onPause() {
        super.onPause()
        if (viewModel.uiState.value.screenRoute == ScreenRoute.EDITOR) {
            val doc = viewModel.uiState.value.document
            lifecycleScope.launch(repoDispatcher) {
                repository.saveProject(doc)
            }
        }
    }

    private fun handleLaunchIntent(intent: Intent?, existingProjects: List<com.excalidraw.android.model.ProjectSummary>) {
        if (intent == null) return

        // 1. Direct Share of screenshot / image from Android screenshot bar or Gallery -> Infinite Mode
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            @Suppress("DEPRECATION")
            val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (sharedUri != null) {
                openScreenWriteFromUri(sharedUri)
                return
            }
        }

        // 2. Opening external .excalidraw / .excalidrawproj.json file
        val incomingUri = intent.data
        if (incomingUri != null) {
            importUri(incomingUri)
            return
        }

        // 3. Instant jump when triggered by S Pen detach (Shizuku) or Lockscreen Note shortcut (ROLE_NOTES)
        val isQuickSketchLaunch = intent.action == Intent.ACTION_CREATE_NOTE ||
            intent.getBooleanExtra("spen_auto_launch", false)
        if (isQuickSketchLaunch) {
            // Consume in-memory detach flag so onResume doesn't double-trigger
            ShizukuSPenManager.consumeRecentDetach()
            triggerQuickSketchOrScreenshot(existingProjects)
        }
    }

    private fun triggerQuickSketchOrScreenshot(existingProjects: List<com.excalidraw.android.model.ProjectSummary>) {
        val autoImportEnabled = viewModel.uiState.value.gestureSettings.autoImportScreenshotOnSPen
        val canReadViaMediaOrShizuku =
            com.excalidraw.android.io.ScreenshotAutoImporter.hasImagePermission(applicationContext) ||
                ShizukuSPenManager.status.value.isListening ||
                ShizukuSPenManager.status.value.permissionGranted

        if (autoImportEnabled && canReadViaMediaOrShizuku) {
            val darkTheme = viewModel.uiState.value.effectiveDarkTheme
            val alreadyInEditor = viewModel.uiState.value.screenRoute == ScreenRoute.EDITOR
            val currentDoc = if (alreadyInEditor) viewModel.uiState.value.document else null
            lifecycleScope.launch(Dispatchers.IO) {
                // Retry briefly (0ms, 400ms, 900ms) in case Android 16 SystemUI is still finalizing IS_PENDING screenshot file
                val retryDelays = longArrayOf(0L, 400L, 500L)
                var screenWriteDoc: SketchDocument? = null
                for (waitMs in retryDelays) {
                    if (waitMs > 0L) delay(waitMs)
                    screenWriteDoc = com.excalidraw.android.io.ScreenshotAutoImporter
                        .findAndBuildRecentScreenshotProject(
                            context = applicationContext,
                            isDarkTheme = darkTheme,
                            windowMs = com.excalidraw.android.io.ScreenshotProjectBuilder.DEFAULT_WINDOW_MS
                        )
                    if (screenWriteDoc != null) break
                }

                if (screenWriteDoc != null) {
                    withContext(repoDispatcher) {
                        if (currentDoc != null) repository.saveProject(currentDoc)
                        repository.saveProject(screenWriteDoc)
                    }
                    val updatedList = withContext(repoDispatcher) { repository.listProjects() }
                    withContext(Dispatchers.Main) {
                        viewModel.setProjectsList(updatedList)
                        viewModel.openDocumentInEditor(screenWriteDoc)
                        viewModel.selectTool(com.excalidraw.android.model.ToolType.PEN)
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    openFallbackQuickSketch(existingProjects)
                }
            }
        } else {
            openFallbackQuickSketch(existingProjects)
        }
    }

    private fun openFallbackQuickSketch(existingProjects: List<com.excalidraw.android.model.ProjectSummary>) {
        if (viewModel.uiState.value.screenRoute == ScreenRoute.EDITOR) return
        val lastId = repository.getLastOpenedProjectId() ?: existingProjects.firstOrNull()?.id
        if (lastId != null) {
            openSavedProject(lastId)
        } else {
            viewModel.createAndOpenProject("Ghi chú nhanh", CanvasMode.PAGE)
        }
    }

    private fun openScreenWriteFromUri(uri: Uri) {
        val darkTheme = viewModel.uiState.value.effectiveDarkTheme
        lifecycleScope.launch(Dispatchers.IO) {
            val doc = com.excalidraw.android.io.ScreenshotAutoImporter.buildProjectFromImageUri(
                context = applicationContext,
                uri = uri,
                isDarkTheme = darkTheme
            ) ?: return@launch
            withContext(repoDispatcher) {
                repository.saveProject(doc)
            }
            val updatedList = withContext(repoDispatcher) { repository.listProjects() }
            withContext(Dispatchers.Main) {
                viewModel.setProjectsList(updatedList)
                viewModel.openDocumentInEditor(doc)
                viewModel.selectTool(com.excalidraw.android.model.ToolType.PEN)
            }
        }
    }

    private fun openSavedProject(projectId: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val doc = repository.loadProject(projectId)
            withContext(Dispatchers.Main) {
                if (doc != null) {
                    viewModel.openDocumentInEditor(doc)
                } else {
                    viewModel.showMessage("Không tìm thấy file dự án")
                }
            }
        }
    }

    private fun renameSavedProject(projectId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        lifecycleScope.launch(repoDispatcher) {
            val doc = repository.loadProject(projectId) ?: return@launch
            repository.saveProject(doc.copy(title = trimmed))
            val updated = repository.listProjects()
            withContext(Dispatchers.Main) {
                viewModel.setProjectsList(updated)
                if (viewModel.uiState.value.document.id == projectId) {
                    viewModel.renameCurrentDocument(trimmed)
                }
            }
        }
    }

    private fun deleteSavedProject(projectId: String) {
        // Soft delete -> Archive. Cancel any pending debounced save first so it can't recreate the file.
        autoSaveJob?.cancel()
        lifecycleScope.launch(repoDispatcher) {
            repository.archiveProject(projectId)
            refreshProjectLists()
            withContext(Dispatchers.Main) {
                viewModel.showMessage("Đã chuyển vào Lưu trữ — có thể khôi phục bất cứ lúc nào")
            }
        }
    }

    private fun restoreArchivedProject(projectId: String) {
        lifecycleScope.launch(repoDispatcher) {
            repository.restoreArchivedProject(projectId)
            refreshProjectLists()
            withContext(Dispatchers.Main) { viewModel.showMessage("Đã khôi phục dự án") }
        }
    }

    private fun deleteArchivedPermanently(projectId: String) {
        lifecycleScope.launch(repoDispatcher) {
            repository.deleteArchivedProjectPermanently(projectId)
            refreshProjectLists()
        }
    }

    private suspend fun refreshProjectLists() {
        val active = repository.listProjects()
        val archived = repository.listArchivedProjects()
        withContext(Dispatchers.Main) {
            viewModel.setProjectsList(active)
            viewModel.setArchivedProjectsList(archived)
        }
    }

    private fun requestNotesRole() {
        if (Build.VERSION.SDK_INT < 34) {
            viewModel.showMessage("App Ghi chú mặc định cần Android 14+")
            return
        }
        val rm = getSystemService(RoleManager::class.java)
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_NOTES)) {
            viewModel.showMessage("Hãy bật 'Force enable Notes role' trong Tùy chọn nhà phát triển trước")
            return
        }
        roleNotesLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_NOTES))
    }

    private fun loadImageFromUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Không thể đọc ảnh")
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
                val maxEdge = 1600
                var sample = 1
                while ((boundsOpts.outWidth / sample) > maxEdge * 2 || (boundsOpts.outHeight / sample) > maxEdge * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: error("Định dạng ảnh không hỗ trợ")

                val longest = max(decoded.width, decoded.height)
                val finalBmp = if (longest > maxEdge) {
                    val ratio = maxEdge.toFloat() / longest.toFloat()
                    val nw = max(1, (decoded.width * ratio).roundToInt())
                    val nh = max(1, (decoded.height * ratio).roundToInt())
                    Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }

                val hasAlpha = finalBmp.hasAlpha()
                val out = ByteArrayOutputStream()
                val mime = if (hasAlpha) {
                    finalBmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                    "image/png"
                } else {
                    finalBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    "image/jpeg"
                }
                val w = finalBmp.width
                val h = finalBmp.height
                finalBmp.recycle()

                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                PendingImageImport(b64, mime, w, h)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { pending ->
                    viewModel.stageImageImport(pending)
                }.onFailure { err ->
                    viewModel.showMessage("Lỗi chèn ảnh: ${err.localizedMessage}")
                }
            }
        }
    }

    private fun checkUpdates(silent: Boolean) {
        if (!silent) {
            viewModel.setUpdateState(UpdateUiState.Checking)
            viewModel.showMessage("Đang kiểm tra bản cập nhật mới từ GitHub...")
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { AppUpdater.checkLatestRelease(BuildConfig.VERSION_NAME) }
            withContext(Dispatchers.Main) {
                result.onSuccess { releaseInfo ->
                    if (releaseInfo != null) {
                        viewModel.setUpdateState(UpdateUiState.Available(releaseInfo))
                    } else if (!silent) {
                        viewModel.setUpdateState(UpdateUiState.UpToDate(BuildConfig.VERSION_NAME))
                    }
                }.onFailure { err ->
                    if (!silent) {
                        viewModel.setUpdateState(
                            UpdateUiState.Error(err.localizedMessage ?: "Không kết nối được GitHub")
                        )
                    }
                }
            }
        }
    }

    private fun downloadAndInstallUpdate(info: ReleaseUpdateInfo) {
        viewModel.setUpdateState(UpdateUiState.Downloading(info, 0))
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                AppUpdater.downloadApk(applicationContext, info) { pct ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        viewModel.setUpdateState(UpdateUiState.Downloading(info, pct))
                    }
                }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { apkFile ->
                    viewModel.setUpdateState(UpdateUiState.ReadyToInstall(info, apkFile.absolutePath))
                    triggerInstallApk(apkFile.absolutePath)
                }.onFailure { err ->
                    viewModel.setUpdateState(
                        UpdateUiState.Error("Lỗi tải bản cập nhật: ${err.localizedMessage}")
                    )
                }
            }
        }
    }

    private fun triggerInstallApk(apkPath: String) {
        val file = File(apkPath)
        if (!file.exists()) {
            viewModel.showMessage("Không tìm thấy file cài đặt, vui lòng tải lại")
            return
        }
        val launched = runCatching { AppUpdater.installApk(this, file) }
            .onFailure { err -> viewModel.showMessage("Lỗi mở trình cài đặt: ${err.localizedMessage}") }
            .getOrDefault(false)
        if (!launched) {
            viewModel.showMessage("Bật 'Cho phép từ nguồn này' rồi quay lại bấm Cài đặt ngay")
        }
    }

    private fun importUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.readDocumentFromUri(uri) }
            withContext(Dispatchers.Main) {
                result.onSuccess { doc ->
                    viewModel.openDocumentInEditor(doc, "Đã mở bản vẽ (${doc.layers.size} layer)")
                    lifecycleScope.launch(repoDispatcher) {
                        repository.saveProject(doc)
                        val list = repository.listProjects()
                        withContext(Dispatchers.Main) { viewModel.setProjectsList(list) }
                    }
                }.onFailure { err ->
                    viewModel.showMessage("Không thể mở file: ${err.localizedMessage}")
                }
            }
        }
    }

    private fun shareExport(mimeType: String, chooserTitle: String, uriProvider: () -> Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { uriProvider() }
            withContext(Dispatchers.Main) {
                result.onSuccess { shareUri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, chooserTitle))
                }.onFailure { err ->
                    viewModel.showMessage("Lỗi chia sẻ: ${err.localizedMessage}")
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val isStylusKey = event.keyCode == android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY ||
            event.keyCode == android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ||
            event.keyCode == android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL
        if (isStylusKey && viewModel.uiState.value.screenRoute == ScreenRoute.EDITOR) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (viewModel.handleSPenSideButtonClick()) {
                    window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    return true
                }
            }
            if (event.action == android.view.KeyEvent.ACTION_UP) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val state = viewModel.uiState.value
            applySystemBars(
                immersive = state.screenRoute == ScreenRoute.EDITOR && state.isImmersiveMode,
                darkTheme = state.effectiveDarkTheme
            )
        }
    }

    private fun applySystemBars(immersive: Boolean, darkTheme: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !darkTheme
        controller.isAppearanceLightNavigationBars = !darkTheme
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // Always hide status bar across the app (covers status bar & keeps below punch hole)
        controller.hide(WindowInsetsCompat.Type.statusBars())
        if (immersive) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun safeBaseName(): String {
        val title = viewModel.uiState.value.document.title
        return title.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').ifEmpty { "sketch" }
    }
}
