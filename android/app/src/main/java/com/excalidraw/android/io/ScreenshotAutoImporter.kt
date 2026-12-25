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
import com.excalidraw.android.spen.ShizukuSPenManager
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
 * - Builds an Infinite Mode [SketchDocument] placing the screenshot on locked background Layer 1
 *   ("Ảnh chụp màn hình") and activating unlocked Layer 2 ("Ghi chú") so you can annotate and zoom/pan
 *   infinitely around the screenshot while erasing never touches the screenshot background.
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
        windowMs: Long = DEFAULT_WINDOW_MS,
        bucketName: String? = null
    ): Boolean {
        if (mediaId <= 0L || mediaId == lastImportedId) return false
        val pathLower = relativePath.orEmpty().lowercase(Locale.ROOT)
        val nameLower = displayName.orEmpty().lowercase(Locale.ROOT)
        val bucketLower = bucketName.orEmpty().lowercase(Locale.ROOT)
        if (nameLower.startsWith(".") || nameLower.contains(".pending")) return false
        val looksLikeScreenshot = pathLower.contains("screenshot") ||
            nameLower.startsWith("screenshot") ||
            bucketLower.contains("screenshot")
        if (!looksLikeScreenshot) return false
        val ageMs = nowMs - capturedAtMs
        // Allow up to 3s clock skew forward, and up to windowMs (30s) backward
        return ageMs in -3_000L..windowMs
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
        val imgW = SketchDocument.DEFAULT_PAGE_WIDTH
        val imgH = (imgW * aspect).coerceIn(360f, 2600f)

        val bgImage = SketchElement.Image(
            x = 0f,
            y = 0f,
            width = imgW,
            height = imgH,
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
        return SketchDocument(
            id = newElementId(),
            title = title,
            updatedAt = System.currentTimeMillis(),
            backgroundColor = if (isDarkTheme) ExcalidrawPalette.DARK_BG else ExcalidrawPalette.LIGHT_BG,
            isDarkTheme = isDarkTheme,
            canvasMode = CanvasMode.INFINITE,
            canvasPattern = CanvasPattern.DOTTED,
            pageWidth = imgW,
            pageHeight = imgH,
            layers = page1.layers,
            activeLayerId = notesLayer.id,
            pages = listOf(page1),
            currentPageIndex = 0
        )
    }
}

/**
 * Android MediaStore + Shizuku fallback loader for Screen Write:
 * 1. Tries standard MediaStore when image permission is granted.
 * 2. Falls back seamlessly to Shizuku UID 2000 screenshot reader when Shizuku is running
 *    (so pulling S Pen after a screenshot works immediately even without extra storage permission!).
 * 3. Supports direct ACTION_SEND image sharing into Infinite Mode.
 */
object ScreenshotAutoImporter {

    private const val PREFS = "excalidraw_prefs"
    private const val KEY_LAST_SCREENSHOT_KEY = "last_auto_imported_screenshot_key"

    fun requiredImagePermission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasImagePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, requiredImagePermission()) == PackageManager.PERMISSION_GRANTED

    /**
     * Searches MediaStore (and Shizuku fallback) for a fresh unimported screenshot taken within [windowMs].
     * Returns a newly built Infinite Mode 2-layer [SketchDocument] or null if none found.
     */
    fun findAndBuildRecentScreenshotProject(
        context: Context,
        isDarkTheme: Boolean,
        windowMs: Long = ScreenshotProjectBuilder.DEFAULT_WINDOW_MS
    ): SketchDocument? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastKey = prefs.getString(KEY_LAST_SCREENSHOT_KEY, null)

        // Path 1: Standard Android MediaStore (if permission granted)
        if (hasImagePermission(context)) {
            val found = queryMediaStoreScreenshot(context, lastKey, windowMs)
            if (found != null) {
                val (key, uri) = found
                val doc = buildProjectFromImageUri(context, uri, isDarkTheme)
                if (doc != null) {
                    prefs.edit().putString(KEY_LAST_SCREENSHOT_KEY, key).apply()
                    return doc
                }
            }
        }

        // Path 2: Shizuku UID 2000 direct fallback (reads Pictures/Screenshots & DCIM/Screenshots)
        val shizukuResult = ShizukuSPenManager.copyRecentScreenshotToCache(
            context = context,
            maxAgeSeconds = (windowMs / 1000L).coerceAtLeast(10L)
        )
        if (shizukuResult != null) {
            val (meta, tempFile) = shizukuResult
            val key = "fs:$meta"
            if (key != lastKey) {
                val bytes = runCatching { tempFile.readBytes() }.getOrNull()
                runCatching { tempFile.delete() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val doc = buildProjectFromBytes(bytes, isDarkTheme)
                    if (doc != null) {
                        prefs.edit().putString(KEY_LAST_SCREENSHOT_KEY, key).apply()
                        return doc
                    }
                }
            } else {
                runCatching { tempFile.delete() }
            }
        }

        return null
    }

    private fun queryMediaStoreScreenshot(
        context: Context,
        lastKey: String?,
        windowMs: Long
    ): Pair<String, Uri>? {
        val nowMs = System.currentTimeMillis()
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.DATE_TAKEN)
            add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= 29) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val relCol = if (Build.VERSION.SDK_INT >= 29) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    -1
                }
                if (idCol < 0) return@use null

                var checked = 0
                while (cursor.moveToNext() && checked < 15) {
                    checked++
                    val id = cursor.getLong(idCol)
                    val key = "ms:$id"
                    if (key == lastKey) continue
                    val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                    val relPath = if (relCol >= 0) cursor.getString(relCol) else null
                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val addedMs = if (addedCol >= 0) cursor.getLong(addedCol) * 1000L else 0L
                    val modMs = if (modCol >= 0) cursor.getLong(modCol) * 1000L else 0L
                    val takenMs = if (takenCol >= 0 && !cursor.isNull(takenCol)) cursor.getLong(takenCol) else 0L
                    val bestMs = max(max(addedMs, modMs), takenMs)

                    if (ScreenshotProjectBuilder.isRecentScreenshot(
                            relativePath = relPath,
                            displayName = name,
                            capturedAtMs = bestMs,
                            nowMs = nowMs,
                            mediaId = id,
                            lastImportedId = -1L,
                            windowMs = windowMs,
                            bucketName = bucket
                        )
                    ) {
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        return@use (key to contentUri)
                    }
                }
                null
            }
        }.getOrNull()
    }

    fun buildProjectFromImageUri(
        context: Context,
        uri: Uri,
        isDarkTheme: Boolean
    ): SketchDocument? {
        val rawBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return null
        return buildProjectFromBytes(rawBytes, isDarkTheme)
    }

    private fun buildProjectFromBytes(
        rawBytes: ByteArray,
        isDarkTheme: Boolean
    ): SketchDocument? {
        return runCatching {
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
