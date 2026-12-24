package com.excalidraw.android.io

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.excalidraw.android.model.FingerGestureAction
import com.excalidraw.android.model.GestureSettings
import com.excalidraw.android.model.ProjectSummary
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.ThemePreference
import com.excalidraw.android.render.SketchRenderer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Multi-project offline storage, user preferences (theme & finger gestures),
 * SAF document I/O, and FileProvider export URIs.
 */
class ProjectRepository(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences("excalidraw_prefs", Context.MODE_PRIVATE)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val projectsDir: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    private val exportsDir: File
        get() = File(context.cacheDir, "exports").apply { mkdirs() }

    private val legacyAutoSaveFile: File
        get() = File(projectsDir, "autosave.excalidrawproj.json")

    private val indexFile: File
        get() = File(projectsDir, "projects_index.json")

    private fun projectFile(id: String): File = File(projectsDir, "proj_$id.excalidrawproj.json")

    // ==================== Multi-Project Persistence ====================

    fun migrateLegacyAutoSaveIfNeeded() {
        if (!legacyAutoSaveFile.exists()) return
        runCatching {
            val raw = legacyAutoSaveFile.readText(Charsets.UTF_8)
            val doc = ExcalidrawCodec.importFromJson(raw)
            saveProject(doc)
            setLastOpenedProjectId(doc.id)
            legacyAutoSaveFile.delete()
        }
    }

    fun listProjects(): List<ProjectSummary> {
        migrateLegacyAutoSaveIfNeeded()
        val cached = runCatching {
            if (indexFile.exists()) {
                json.decodeFromString<List<ProjectSummary>>(indexFile.readText(Charsets.UTF_8))
            } else {
                null
            }
        }.getOrNull()

        if (cached != null) {
            val valid = cached.filter { projectFile(it.id).exists() }
                .sortedByDescending { it.updatedAt }
            if (valid.size == cached.size) return valid
            writeIndex(valid)
            return valid
        }

        // Rebuild index from project files on disk
        val scanned = projectsDir.listFiles { f ->
            f.isFile && f.name.startsWith("proj_") && f.name.endsWith(".excalidrawproj.json")
        }.orEmpty().mapNotNull { f ->
            runCatching {
                val doc = ExcalidrawCodec.importFromJson(f.readText(Charsets.UTF_8))
                doc.toSummary()
            }.getOrNull()
        }.sortedByDescending { it.updatedAt }

        writeIndex(scanned)
        return scanned
    }

    fun saveProject(document: SketchDocument) {
        runCatching {
            val stamped = document.copy(updatedAt = System.currentTimeMillis())
            val payload = ExcalidrawCodec.exportNativeProject(stamped)
            val target = projectFile(stamped.id)
            val tmp = File(projectsDir, "proj_${stamped.id}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            tmp.renameTo(target)

            val currentList = listProjects().filterNot { it.id == stamped.id }
            val updated = (listOf(stamped.toSummary()) + currentList).sortedByDescending { it.updatedAt }
            writeIndex(updated)
            setLastOpenedProjectId(stamped.id)
        }
    }

    fun loadProject(projectId: String): SketchDocument? {
        val file = projectFile(projectId)
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            ExcalidrawCodec.importFromJson(raw)
        }.getOrNull()
    }

    fun deleteProject(projectId: String) {
        runCatching {
            projectFile(projectId).delete()
            val remaining = listProjects().filterNot { it.id == projectId }
            writeIndex(remaining)
            if (getLastOpenedProjectId() == projectId) {
                setLastOpenedProjectId(remaining.firstOrNull()?.id)
            }
        }
    }

    fun getLastOpenedProjectId(): String? = prefs.getString("last_project_id", null)

    fun setLastOpenedProjectId(id: String?) {
        prefs.edit().putString("last_project_id", id).apply()
    }

    private fun writeIndex(list: List<ProjectSummary>) {
        runCatching {
            val tmp = File(projectsDir, "projects_index.tmp")
            tmp.writeText(json.encodeToString(list), Charsets.UTF_8)
            tmp.renameTo(indexFile)
        }
    }

    // ==================== App Preferences ====================

    fun loadThemePreference(): ThemePreference {
        val raw = prefs.getString("theme_pref", ThemePreference.SYSTEM.name)
        return runCatching { ThemePreference.valueOf(raw ?: "") }.getOrDefault(ThemePreference.SYSTEM)
    }

    fun saveThemePreference(pref: ThemePreference) {
        prefs.edit().putString("theme_pref", pref.name).apply()
    }

    fun loadGestureSettings(): GestureSettings {
        val stylusPriority = prefs.getBoolean("gesture_stylus_priority", true)
        val oneFinger = parseAction(prefs.getString("gesture_one_finger", null), FingerGestureAction.PAN)
        val twoTap = parseAction(prefs.getString("gesture_two_tap", null), FingerGestureAction.UNDO)
        val threeTap = parseAction(prefs.getString("gesture_three_tap", null), FingerGestureAction.REDO)
        return GestureSettings(
            stylusPriority = stylusPriority,
            oneFingerDrag = oneFinger,
            twoFingerTap = twoTap,
            threeFingerTap = threeTap
        )
    }

    fun saveGestureSettings(settings: GestureSettings) {
        prefs.edit()
            .putBoolean("gesture_stylus_priority", settings.stylusPriority)
            .putString("gesture_one_finger", settings.oneFingerDrag.name)
            .putString("gesture_two_tap", settings.twoFingerTap.name)
            .putString("gesture_three_tap", settings.threeFingerTap.name)
            .apply()
    }

    private fun parseAction(raw: String?, fallback: FingerGestureAction): FingerGestureAction =
        runCatching { FingerGestureAction.valueOf(raw ?: "") }.getOrDefault(fallback)

    // ==================== External File I/O & Sharing ====================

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
