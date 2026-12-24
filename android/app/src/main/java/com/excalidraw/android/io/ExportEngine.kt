package com.excalidraw.android.io

import android.graphics.Bitmap
import android.graphics.Canvas
import com.excalidraw.android.model.Bounds
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.render.SketchRenderer
import java.io.OutputStream
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Exports visible layers composited in ascending zIndex order to PNG and standalone SVG.
 */
object ExportEngine {

    private const val MAX_EXPORT_DIM = 4096
    private const val DEFAULT_PADDING = 36f

    fun computeVisibleBounds(document: SketchDocument): Bounds {
        var combined: Bounds? = null
        for (layer in document.sortedLayers) {
            if (!layer.isVisible || layer.opacity <= 0.004f) continue
            for (el in layer.elements) {
                val b = el.boundingBox()
                combined = if (combined == null) b else combined.union(b)
            }
        }
        return combined?.expanded(DEFAULT_PADDING) ?: Bounds(0f, 0f, 800f, 1200f)
    }

    /**
     * Composites all visible layers in exact zIndex order with their opacities onto a crisp Bitmap.
     */
    fun renderCompositeBitmap(
        document: SketchDocument,
        renderer: SketchRenderer,
        desiredScale: Float = 2f
    ): Bitmap {
        val bounds = computeVisibleBounds(document)
        val contentW = max(bounds.width, 64f)
        val contentH = max(bounds.height, 64f)

        val maxScaleW = MAX_EXPORT_DIM / contentW
        val maxScaleH = MAX_EXPORT_DIM / contentH
        val scale = min(desiredScale, min(maxScaleW, maxScaleH)).coerceAtLeast(0.5f)

        val outW = max(1, (contentW * scale).roundToInt())
        val outH = max(1, (contentH * scale).roundToInt())

        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(document.backgroundColor)

        canvas.save()
        canvas.scale(scale, scale)
        canvas.translate(-bounds.left, -bounds.top)

        for (layer in document.sortedLayers) {
            if (!layer.isVisible || layer.opacity <= 0.004f) continue
            for (el in layer.elements) {
                renderer.drawElement(canvas, el, opacityMultiplier = layer.opacity)
            }
        }

        canvas.restore()
        return bitmap
    }

    fun exportPngToStream(
        document: SketchDocument,
        renderer: SketchRenderer,
        outputStream: OutputStream
    ) {
        val bmp = renderCompositeBitmap(document, renderer)
        try {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            outputStream.flush()
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Generates a clean standalone SVG preserving visible layer grouping (<g>) in zIndex order.
     */
    fun exportToSvg(document: SketchDocument): String {
        val bounds = computeVisibleBounds(document)
        val w = max(bounds.width, 64f)
        val h = max(bounds.height, 64f)
        val bgHex = ExcalidrawPalette.colorIntToHex(document.backgroundColor)

        val sb = StringBuilder(2048)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append(
            String.format(
                Locale.US,
                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"%.2f %.2f %.2f %.2f\" width=\"%.0f\" height=\"%.0f\">\n",
                bounds.left, bounds.top, w, h, w, h
            )
        )
        sb.append(
            String.format(
                Locale.US,
                "  <rect x=\"%.2f\" y=\"%.2f\" width=\"%.2f\" height=\"%.2f\" fill=\"%s\" />\n",
                bounds.left, bounds.top, w, h, bgHex
            )
        )

        for (layer in document.sortedLayers) {
            if (!layer.isVisible || layer.opacity <= 0.004f) continue
            sb.append(
                String.format(
                    Locale.US,
                    "  <g id=\"layer-%s\" data-name=\"%s\" data-z-index=\"%d\" opacity=\"%.3f\">\n",
                    escapeXml(layer.id),
                    escapeXml(layer.name),
                    layer.zIndex,
                    layer.opacity.coerceIn(0f, 1f)
                )
            )
            for (el in layer.elements) {
                appendSvgElement(sb, el)
            }
            sb.append("  </g>\n")
        }

        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun appendSvgElement(sb: StringBuilder, el: SketchElement) {
        val strokeHex = ExcalidrawPalette.colorIntToHex(el.strokeColor)
        val opacity = el.opacity.coerceIn(0f, 1f)

        when (el) {
            is SketchElement.FreeDraw -> {
                if (el.points.isEmpty()) return
                val ox = el.x
                val oy = el.y
                if (el.points.size == 1) {
                    val p = el.points[0]
                    sb.append(
                        String.format(
                            Locale.US,
                            "    <circle cx=\"%.2f\" cy=\"%.2f\" r=\"%.2f\" fill=\"%s\" opacity=\"%.3f\" />\n",
                            ox + p.x, oy + p.y, max(1f, el.strokeWidth * 0.5f), strokeHex, opacity
                        )
                    )
                    return
                }
                val d = StringBuilder()
                var px = ox + el.points[0].x
                var py = oy + el.points[0].y
                d.append(String.format(Locale.US, "M %.2f %.2f", px, py))
                for (i in 1 until el.points.size) {
                    val cx = ox + el.points[i].x
                    val cy = oy + el.points[i].y
                    val mx = (px + cx) * 0.5f
                    val my = (py + cy) * 0.5f
                    d.append(String.format(Locale.US, " Q %.2f %.2f %.2f %.2f", px, py, mx, my))
                    px = cx
                    py = cy
                }
                d.append(String.format(Locale.US, " L %.2f %.2f", px, py))
                sb.append(
                    String.format(
                        Locale.US,
                        "    <path d=\"%s\" fill=\"none\" stroke=\"%s\" stroke-width=\"%.2f\" stroke-linecap=\"round\" stroke-linejoin=\"round\" opacity=\"%.3f\" />\n",
                        d.toString(), strokeHex, el.strokeWidth, opacity
                    )
                )
            }

            is SketchElement.Shape -> {
                val norm = el.normalized()
                val fillAttr = if (norm.fillStyle == FillStyle.NONE || ((norm.fillColor ushr 24) and 0xFF) == 0) {
                    "none"
                } else {
                    ExcalidrawPalette.colorIntToHex(norm.fillColor)
                }
                val dashAttr = strokeDashAttr(norm.strokeStyle, norm.strokeWidth)
                when (norm.kind) {
                    ShapeKind.RECTANGLE -> {
                        val rx = min(14f, min(norm.width, norm.height) * 0.14f)
                        sb.append(
                            String.format(
                                Locale.US,
                                "    <rect x=\"%.2f\" y=\"%.2f\" width=\"%.2f\" height=\"%.2f\" rx=\"%.2f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"%.2f\"%s opacity=\"%.3f\" />\n",
                                norm.x, norm.y, norm.width, norm.height, rx, fillAttr, strokeHex, norm.strokeWidth, dashAttr, opacity
                            )
                        )
                    }

                    ShapeKind.ELLIPSE -> {
                        sb.append(
                            String.format(
                                Locale.US,
                                "    <ellipse cx=\"%.2f\" cy=\"%.2f\" rx=\"%.2f\" ry=\"%.2f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"%.2f\"%s opacity=\"%.3f\" />\n",
                                norm.x + norm.width * 0.5f,
                                norm.y + norm.height * 0.5f,
                                norm.width * 0.5f,
                                norm.height * 0.5f,
                                fillAttr,
                                strokeHex,
                                norm.strokeWidth,
                                dashAttr,
                                opacity
                            )
                        )
                    }

                    ShapeKind.DIAMOND -> {
                        val cx = norm.x + norm.width * 0.5f
                        val cy = norm.y + norm.height * 0.5f
                        val r = norm.x + norm.width
                        val b = norm.y + norm.height
                        sb.append(
                            String.format(
                                Locale.US,
                                "    <polygon points=\"%.2f,%.2f %.2f,%.2f %.2f,%.2f %.2f,%.2f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"%.2f\"%s opacity=\"%.3f\" />\n",
                                cx, norm.y, r, cy, cx, b, norm.x, cy, fillAttr, strokeHex, norm.strokeWidth, dashAttr, opacity
                            )
                        )
                    }
                }
            }

            is SketchElement.Linear -> {
                if (el.points.size < 2) return
                val dashAttr = strokeDashAttr(el.strokeStyle, el.strokeWidth)
                val ptsStr = el.points.joinToString(" ") {
                    String.format(Locale.US, "%.2f,%.2f", el.x + it.x, el.y + it.y)
                }
                sb.append(
                    String.format(
                        Locale.US,
                        "    <polyline points=\"%s\" fill=\"none\" stroke=\"%s\" stroke-width=\"%.2f\" stroke-linecap=\"round\" stroke-linejoin=\"round\"%s opacity=\"%.3f\" />\n",
                        ptsStr, strokeHex, el.strokeWidth, dashAttr, opacity
                    )
                )
                if (el.isArrow) {
                    val pPrev = el.points[el.points.size - 2]
                    val pLast = el.points[el.points.size - 1]
                    val x1 = el.x + pPrev.x
                    val y1 = el.y + pPrev.y
                    val x2 = el.x + pLast.x
                    val y2 = el.y + pLast.y
                    val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
                    val headLen = max(16f, el.strokeWidth * 4.2f)
                    val spread = Math.toRadians(28.0)
                    val lx = x2 - (headLen * cos(angle - spread)).toFloat()
                    val ly = y2 - (headLen * sin(angle - spread)).toFloat()
                    val rx = x2 - (headLen * cos(angle + spread)).toFloat()
                    val ry = y2 - (headLen * sin(angle + spread)).toFloat()
                    sb.append(
                        String.format(
                            Locale.US,
                            "    <path d=\"M %.2f %.2f L %.2f %.2f L %.2f %.2f\" fill=\"none\" stroke=\"%s\" stroke-width=\"%.2f\" stroke-linecap=\"round\" stroke-linejoin=\"round\" opacity=\"%.3f\" />\n",
                            lx, ly, x2, y2, rx, ry, strokeHex, el.strokeWidth, opacity
                        )
                    )
                }
            }

            is SketchElement.Text -> {
                val lines = el.text.split("\n")
                val lineHeight = el.fontSize * 1.25f
                lines.forEachIndexed { idx, line ->
                    val ty = el.y + el.fontSize + idx * lineHeight
                    sb.append(
                        String.format(
                            Locale.US,
                            "    <text x=\"%.2f\" y=\"%.2f\" font-family=\"Virgil, cursive, sans-serif\" font-size=\"%.1f\" fill=\"%s\" opacity=\"%.3f\">%s</text>\n",
                            el.x, ty, el.fontSize, strokeHex, opacity, escapeXml(line)
                        )
                    )
                }
            }
        }
    }

    private fun strokeDashAttr(style: StrokeStyle, width: Float): String = when (style) {
        StrokeStyle.SOLID -> ""
        StrokeStyle.DASHED -> String.format(Locale.US, " stroke-dasharray=\"%.1f %.1f\"", width * 4f, width * 2.5f)
        StrokeStyle.DOTTED -> String.format(Locale.US, " stroke-dasharray=\"%.1f %.1f\"", width * 0.8f, width * 2.2f)
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
