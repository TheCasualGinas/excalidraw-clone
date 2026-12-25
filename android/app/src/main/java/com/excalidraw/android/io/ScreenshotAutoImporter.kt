package com.excalidraw.android.io

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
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
 * Pure-Kotlin Screen Write document builder (unit-testable on JVM):
 * Builds an Infinite Mode [SketchDocument] placing a shared screenshot/image on locked background Layer 1
 * ("Ảnh chụp màn hình") and activating unlocked Layer 2 ("Ghi chú") so you can annotate and zoom/pan
 * infinitely around the image while erasing never touches the background.
 */
object ScreenshotProjectBuilder {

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
 * Loads a shared image URI (from Android Share sheet / Screenshot preview bar) into an Infinite Mode
 * 2-layer [SketchDocument].
 */
object ScreenshotAutoImporter {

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
