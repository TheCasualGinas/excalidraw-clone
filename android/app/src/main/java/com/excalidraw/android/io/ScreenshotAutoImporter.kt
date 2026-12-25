package com.excalidraw.android.io

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.ContextCompat
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPage
import com.excalidraw.android.model.newElementId
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Screen Write logic (unit-testable on JVM):
 * - Checks whether a MediaStore image is a fresh screenshot captured within [windowMs] (default 30s)
 *   and hasn't already been imported.
 * - Builds a ready-to-annotate Page Mode [SketchDocument] whose Page 1 matches the screenshot's exact
 *   aspect ratio, places the screenshot on a locked background Layer 1 ("Ảnh chụp màn hình"), and
 *   activates an unlocked Layer 2 ("Ghi chú") so erasing strokes never touches the screenshot.
 */
object ScreenshotProjectBuilder {

    const val DEFAULT_WINDOW_MS = 30_000L

    fun isRecentScreenshot(
        relativePath: String?,
        displayName: String?,
        capturedAtMs: Long,
        nowMs: Long,
        mediaId: Long,
        lastImportedId: Long,
        windowMs: Long = DEFAULT_WINDOW_MS
    ): Boolean {
        if (mediaId <= 0L || mediaId == lastImportedId) return false
        val pathLower = relativePath.orEmpty().lowercase(Locale.ROOT)
        val nameLower = displayName.orEmpty().lowercase(Locale.ROOT)
        val looksLikeScreenshot = pathLower.contains("screenshot") || nameLower.startsWith("screenshot")
        if (!looksLikeScreenshot) return false
        val ageMs = nowMs - capturedAtMs
        // Allow up to 2s clock skew forward, and up to windowMs (30s) backward
        return ageMs in -2_000L..windowMs
    }

    fun buildScreenWriteDocument(
        title: String,
        imageBase64: String,
        mimeType: String,
        pixelWidth: Int,
        pixelHeight: Int,
        isDarkTheme: Boolean
    ): SketchDocument {
        val safePxW = max(1, pixelWidth).toFloat()
        val safePxH = max(1, pixelHeight).toFloat()
        val aspect = safePxH / safePxW
        val pageW = SketchDocument.DEFAULT_PAGE_WIDTH
        val pageH = (pageW * aspect).coerceIn(360f, 2600f)

        val bgImage = SketchElement.Image(
            x = 0f,
            y = 0f,
            width = pageW,
            height = pageH,
            imageDataBase64 = imageBase64,
            mimeType = mimeType
        )
        val bgLayer = Layer(
            id = newElementId(),
            name = "Ảnh chụp màn hình",
            zIndex = 0,
            isVisible = true,
            isLocked = true,
            opacity = 1f,
            elements = listOf(bgImage)
        )
        val notesLayer = Layer(
            id = newElementId(),
            name = "Ghi chú",
            zIndex = 1,
            isVisible = true,
            isLocked = false,
            opacity = 1f,
            elements = emptyList()
        )
        val page1 = SketchPage(
            id = newElementId(),
            layers = listOf(bgLayer, notesLayer),
            activeLayerId = notesLayer.id
        )
        val extraPages = List(SketchDocument.DEFAULT_PAGE_MODE_COUNT - 1) {
            val l = Layer(id = newElementId(), name = "Layer 1", zIndex = 0)
            SketchPage(id = newElementId(), layers = listOf(l), activeLayerId = l.id)
        }
        val allPages = listOf(page1) + extraPages
        return SketchDocument(
            id = newElementId(),
            title = title,
            updatedAt = System.currentTimeMillis(),
            backgroundColor = if (isDarkTheme) ExcalidrawPalette.DARK_BG else ExcalidrawPalette.LIGHT_BG,
            isDarkTheme = isDarkTheme,
            canvasMode = CanvasMode.PAGE,
            canvasPattern = CanvasPattern.BLANK,
            pageWidth = pageW,
            pageHeight = pageH,
            layers = page1.layers,
            activeLayerId = notesLayer.id,
            pages = allPages,
            currentPageIndex = 0
        )
    }
}

/**
 * Android MediaStore & Uri loader for Screen Write:
 * detects a screenshot captured within the last 30 seconds when pulling out the S Pen,
 * or imports a shared screenshot directly via ACTION_SEND.
 */
object ScreenshotAutoImporter {

    private const val PREFS = "excalidraw_prefs"
    private const val KEY_LAST_SCREENSHOT_ID = "last_auto_imported_screenshot_id"

    fun requiredImagePermission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasImagePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, requiredImagePermission()) == PackageManager.PERMISSION_GRANTED

    /**
     * Checks MediaStore for the newest screenshot captured within [windowMs] (default 30s).
     * Returns a newly built 2-layer [SketchDocument] (locked screenshot + active notes layer)
     * or null if no fresh unimported screenshot exists (or permission isn't granted).
     */
    fun findAndBuildRecentScreenshotProject(
        context: Context,
        isDarkTheme: Boolean,
        windowMs: Long = ScreenshotProjectBuilder.DEFAULT_WINDOW_MS
    ): SketchDocument? {
        if (!hasImagePermission(context)) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastImportedId = prefs.getLong(KEY_LAST_SCREENSHOT_ID, -1L)
        val nowMs = System.currentTimeMillis()

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.DATE_TAKEN)
            if (Build.VERSION.SDK_INT >= 29) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        val found: Pair<Long, Uri> = runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val relCol = if (Build.VERSION.SDK_INT >= 29) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    -1
                }

                // Inspect the latest 10 images (handles cases where camera/download interleave)
                var checked = 0
                while (cursor.moveToNext() && checked < 10) {
                    checked++
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol)
                    val relPath = if (relCol >= 0) cursor.getString(relCol) else null
                    val addedMs = cursor.getLong(addedCol) * 1000L
                    val modMs = cursor.getLong(modCol) * 1000L
                    val takenMs = cursor.getLong(takenCol)
                    val bestMs = max(max(addedMs, modMs), takenMs)

                    if (ScreenshotProjectBuilder.isRecentScreenshot(
                            relativePath = relPath,
                            displayName = name,
                            capturedAtMs = bestMs,
                            nowMs = nowMs,
                            mediaId = id,
                            lastImportedId = lastImportedId,
                            windowMs = windowMs
                        )
                    ) {
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        return@use (id to contentUri)
                    }
                }
                null
            }
        }.getOrNull() ?: return null

        val (mediaId, uri) = found
        val doc = buildProjectFromImageUri(context, uri, isDarkTheme) ?: return null
        prefs.edit().putLong(KEY_LAST_SCREENSHOT_ID, mediaId).apply()
        return doc
    }

    fun buildProjectFromImageUri(
        context: Context,
        uri: Uri,
        isDarkTheme: Boolean
    ): SketchDocument? {
        return runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
            val srcW = opts.outWidth
            val srcH = opts.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            val maxEdge = 1440
            var sample = 1
            while ((srcW / sample) > maxEdge * 2 || (srcH / sample) > maxEdge * 2) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null

            val scale = minOf(1f, maxEdge.toFloat() / max(decoded.width, decoded.height))
            val finalBmp = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).roundToInt().coerceAtLeast(1),
                    (decoded.height * scale).roundToInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }

            val out = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
            val pw = finalBmp.width
            val ph = finalBmp.height
            finalBmp.recycle()

            val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            ScreenshotProjectBuilder.buildScreenWriteDocument(
                title = "Screenshot $stamp",
                imageBase64 = base64,
                mimeType = "image/jpeg",
                pixelWidth = pw,
                pixelHeight = ph,
                isDarkTheme = isDarkTheme
            )
        }.getOrNull()
    }
}
