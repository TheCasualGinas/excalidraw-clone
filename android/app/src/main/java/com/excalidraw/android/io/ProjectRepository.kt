package com.excalidraw.android.io

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.render.SketchRenderer
import java.io.File

/**
 * Offline project persistence (auto-save in app private storage) and shareable export file staging.
 */
class ProjectRepository(private val context: Context) {

    private val projectsDir: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    private val exportsDir: File
        get() = File(context.cacheDir, "exports").apply { mkdirs() }

    private val autoSaveFile: File
        get() = File(projectsDir, "autosave.excalidrawproj.json")

    fun saveAutoSave(document: SketchDocument) {
        runCatching {
            val payload = ExcalidrawCodec.exportNativeProject(document)
            val tmp = File(projectsDir, "autosave.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            tmp.renameTo(autoSaveFile)
        }
    }

    fun loadAutoSave(): SketchDocument? {
        if (!autoSaveFile.exists()) return null
        return runCatching {
            val raw = autoSaveFile.readText(Charsets.UTF_8)
            ExcalidrawCodec.importFromJson(raw)
        }.getOrNull()
    }

    fun writeNativeProjectToUri(uri: Uri, document: SketchDocument) {
        val payload = ExcalidrawCodec.exportNativeProject(document)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: error("Không thể mở file để lưu")
    }

    fun writeExcalidrawToUri(uri: Uri, document: SketchDocument) {
        val payload = ExcalidrawCodec.exportToExcalidrawV2(document)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: error("Không thể mở file để xuất .excalidraw")
    }

    fun writeSvgToUri(uri: Uri, document: SketchDocument) {
        val payload = ExportEngine.exportToSvg(document)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: error("Không thể mở file để xuất SVG")
    }

    fun writePngToUri(uri: Uri, document: SketchDocument, renderer: SketchRenderer) {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            ExportEngine.exportPngToStream(document, renderer, out)
        } ?: error("Không thể mở file để xuất PNG")
    }

    fun readDocumentFromUri(uri: Uri): SketchDocument {
        val raw = context.contentResolver.openInputStream(uri)?.use { input ->
            input.bufferedReader(Charsets.UTF_8).readText()
        } ?: error("Không thể đọc file đã chọn")
        return ExcalidrawCodec.importFromJson(raw)
    }

    fun createShareablePngUri(document: SketchDocument, renderer: SketchRenderer): Uri {
        val file = File(exportsDir, "${safeFileName(document.title)}.png")
        file.outputStream().use { out ->
            ExportEngine.exportPngToStream(document, renderer, out)
        }
        return fileToShareUri(file)
    }

    fun createShareableSvgUri(document: SketchDocument): Uri {
        val file = File(exportsDir, "${safeFileName(document.title)}.svg")
        file.writeText(ExportEngine.exportToSvg(document), Charsets.UTF_8)
        return fileToShareUri(file)
    }

    fun createShareableExcalidrawUri(document: SketchDocument): Uri {
        val file = File(exportsDir, "${safeFileName(document.title)}.excalidraw")
        file.writeText(ExcalidrawCodec.exportToExcalidrawV2(document), Charsets.UTF_8)
        return fileToShareUri(file)
    }

    private fun fileToShareUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    private fun safeFileName(title: String): String =
        title.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').ifEmpty { "sketch" }
}
