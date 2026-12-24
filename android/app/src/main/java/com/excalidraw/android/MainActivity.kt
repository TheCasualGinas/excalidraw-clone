package com.excalidraw.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.excalidraw.android.io.ProjectRepository
import com.excalidraw.android.render.SketchRenderer
import com.excalidraw.android.ui.ExcalidrawAndroidTheme
import com.excalidraw.android.ui.FileMenuActions
import com.excalidraw.android.ui.SketchScreen
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val viewModel: SketchViewModel by viewModels()
    private lateinit var repository: ProjectRepository
    private lateinit var exportRenderer: SketchRenderer
    private var autoSaveJob: Job? = null

    private val saveProjectLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri ?: return@registerForActivityResult
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.writeNativeProjectToUri(uri, doc) }
            withContext(Dispatchers.Main) {
                viewModel.showMessage(
                    if (result.isSuccess) "Đã lưu file dự án giữ nguyên toàn bộ Layer"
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

        repository = ProjectRepository(applicationContext)
        exportRenderer = SketchRenderer(applicationContext)

        // Debounced offline auto-save so closing app never loses layers
        viewModel.onDocumentAutoSaveRequested = { doc ->
            autoSaveJob?.cancel()
            autoSaveJob = lifecycleScope.launch(Dispatchers.IO) {
                delay(450L)
                repository.saveAutoSave(doc)
            }
        }

        // Restore incoming .excalidraw file intent or offline auto-save
        val incomingUri = intent?.data
        if (incomingUri != null) {
            importUri(incomingUri)
        } else {
            lifecycleScope.launch(Dispatchers.IO) {
                val saved = repository.loadAutoSave()
                if (saved != null) {
                    withContext(Dispatchers.Main) {
                        viewModel.loadDocument(saved)
                    }
                }
            }
        }

        val fileActions = FileMenuActions(
            onNewDocument = { viewModel.newDocument() },
            onSaveProject = {
                saveProjectLauncher.launch("${safeBaseName()}.excalidrawproj.json")
            },
            onOpenProject = {
                openDocumentLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
            },
            onImportExcalidraw = {
                openDocumentLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
            },
            onExportExcalidrawSave = {
                saveExcalidrawLauncher.launch("${safeBaseName()}.excalidraw")
            },
            onExportExcalidrawShare = {
                shareExport("application/json", "Chia sẻ file .excalidraw") {
                    repository.createShareableExcalidrawUri(viewModel.uiState.value.document)
                }
            },
            onExportPngSave = {
                savePngLauncher.launch("${safeBaseName()}.png")
            },
            onExportPngShare = {
                shareExport("image/png", "Chia sẻ ảnh PNG") {
                    repository.createShareablePngUri(viewModel.uiState.value.document, exportRenderer)
                }
            },
            onExportSvgSave = {
                saveSvgLauncher.launch("${safeBaseName()}.svg")
            },
            onExportSvgShare = {
                shareExport("image/svg+xml", "Chia sẻ file SVG") {
                    repository.createShareableSvgUri(viewModel.uiState.value.document)
                }
            },
            onClearActiveLayer = { viewModel.clearActiveLayer() },
            onResetZoom = { viewModel.resetViewport() }
        )

        setContent {
            val uiState by viewModel.uiState.collectAsState()

            LaunchedEffect(uiState.isImmersiveMode, uiState.document.isDarkTheme) {
                applySystemBars(
                    immersive = uiState.isImmersiveMode,
                    darkCanvas = uiState.document.isDarkTheme
                )
            }

            ExcalidrawAndroidTheme(darkTheme = uiState.document.isDarkTheme) {
                SketchScreen(
                    viewModel = viewModel,
                    fileActions = fileActions
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        val doc = viewModel.uiState.value.document
        lifecycleScope.launch(Dispatchers.IO) {
            repository.saveAutoSave(doc)
        }
    }

    private fun importUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { repository.readDocumentFromUri(uri) }
            withContext(Dispatchers.Main) {
                result.onSuccess { doc ->
                    viewModel.loadDocument(doc, "Đã mở bản vẽ (${doc.layers.size} layer)")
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

    private fun applySystemBars(immersive: Boolean, darkCanvas: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !darkCanvas
        controller.isAppearanceLightNavigationBars = !darkCanvas
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun safeBaseName(): String {
        val title = viewModel.uiState.value.document.title
        return title.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').ifEmpty { "sketch" }
    }
}
