package com.excalidraw.android

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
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
import com.excalidraw.android.io.AppUpdater
import com.excalidraw.android.io.ProjectRepository
import com.excalidraw.android.io.ReleaseUpdateInfo
import com.excalidraw.android.io.UpdateUiState
import com.excalidraw.android.render.SketchRenderer
import com.excalidraw.android.ui.ExcalidrawAndroidTheme
import com.excalidraw.android.ui.FileMenuActions
import com.excalidraw.android.ui.SketchScreen
import com.excalidraw.android.viewmodel.PendingImageImport
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

        viewModel.onDocumentAutoSaveRequested = { doc ->
            autoSaveJob?.cancel()
            autoSaveJob = lifecycleScope.launch(Dispatchers.IO) {
                delay(450L)
                repository.saveAutoSave(doc)
            }
        }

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

        // Silent non-blocking background check for newer GitHub Releases (gracefully skipped if offline)
        checkUpdates(silent = true)

        val fileActions = FileMenuActions(
            onNewDocument = { viewModel.newDocument() },
            onInsertImage = { pickImageLauncher.launch("image/*") },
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
            onCheckUpdates = { checkUpdates(silent = false) },
            onDownloadUpdate = { info -> downloadAndInstallUpdate(info) },
            onInstallUpdate = { apkPath -> triggerInstallApk(apkPath) },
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
