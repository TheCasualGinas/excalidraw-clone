package com.excalidraw.android.render

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.excalidraw.android.R
import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.StrokeStyle
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Renders Excalidraw-inspired sketch elements onto an Android Canvas.
 * Reuses Paint/Path objects where possible to avoid per-frame allocations during 120Hz S Pen drawing.
 */
class SketchRenderer(context: Context? = null) {

    val handDrawnTypeface: Typeface = run {
        if (context != null) {
            try {
                ResourcesCompat.getFont(context, R.font.virgil_regular) ?: Typeface.SANS_SERIF
            } catch (_: Exception) {
                Typeface.SANS_SERIF
            }
        } else {
            Typeface.SANS_SERIF
        }
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = handDrawnTypeface
    }

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ExcalidrawPalette.ACCENT_INDIGO
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
    }

    private val reusablePath = Path()
    private val reusableRect = RectF()

    fun measureTextBounds(text: String, fontSize: Float): Pair<Float, Float> {
        textPaint.textSize = fontSize
        val lines = text.split("\n").ifEmpty { listOf("") }
        var maxWidth = 0f
        for (line in lines) {
            val w = textPaint.measureText(line.ifEmpty { " " })
            if (w > maxWidth) maxWidth = w
        }
        val lineHeight = fontSize * 1.25f
        return max(maxWidth + 8f, 24f) to max(lines.size * lineHeight, lineHeight)
    }

    fun drawElement(
        canvas: Canvas,
        element: SketchElement,
        opacityMultiplier: Float = 1f,
        isDimmedForErase: Boolean = false
    ) {
        val effectiveOpacity = (element.opacity * opacityMultiplier * if (isDimmedForErase) 0.25f else 1f)
            .coerceIn(0f, 1f)
        if (effectiveOpacity <= 0.004f) return

        when (element) {
            is SketchElement.FreeDraw -> drawFreeDraw(canvas, element, effectiveOpacity)
            is SketchElement.Shape -> drawShape(canvas, element, effectiveOpacity)
            is SketchElement.Linear -> drawLinear(canvas, element, effectiveOpacity)
            is SketchElement.Text -> drawText(canvas, element, effectiveOpacity)
        }
    }

    /**
     * Fast direct renderer for live in-progress S Pen freehand points (world coordinates).
     * Uses quadratic midpoint smoothing + S Pen pressure modulation.
     */
    fun drawLiveFreeDraw(
        canvas: Canvas,
        worldPoints: List<SketchPoint>,
        strokeColor: Int,
        strokeWidth: Float,
        opacity: Float
    ) {
        if (worldPoints.isEmpty()) return
        val alpha = (opacity.coerceIn(0f, 1f) * 255f).toInt()
        strokePaint.pathEffect = null
        strokePaint.color = strokeColor
        strokePaint.alpha = alpha
        fillPaint.color = strokeColor
        fillPaint.alpha = alpha

        if (worldPoints.size == 1) {
            val p = worldPoints[0]
            val r = (strokeWidth * pressureScale(p.pressure)) * 0.5f
            canvas.drawCircle(p.x, p.y, max(r, 0.8f), fillPaint)
            return
        }

        var prevX = worldPoints[0].x
        var prevY = worldPoints[0].y
        var prevMidX = prevX
        var prevMidY = prevY
        var smoothedPressure = worldPoints[0].pressure

        for (i in 1 until worldPoints.size) {
            val pt = worldPoints[i]
            val midX = (prevX + pt.x) * 0.5f
            val midY = (prevY + pt.y) * 0.5f
            smoothedPressure = smoothedPressure * 0.65f + pt.pressure * 0.35f
            strokePaint.strokeWidth = max(1f, strokeWidth * pressureScale(smoothedPressure))

            reusablePath.reset()
            reusablePath.moveTo(prevMidX, prevMidY)
            reusablePath.quadTo(prevX, prevY, midX, midY)
            canvas.drawPath(reusablePath, strokePaint)

            prevX = pt.x
            prevY = pt.y
            prevMidX = midX
            prevMidY = midY
        }

        // Tail segment to final point
        val last = worldPoints.last()
        strokePaint.strokeWidth = max(1f, strokeWidth * pressureScale(smoothedPressure))
        canvas.drawLine(prevMidX, prevMidY, last.x, last.y, strokePaint)
    }

    fun drawSelectionBox(canvas: Canvas, element: SketchElement, zoom: Float) {
        val b = element.boundingBox().expanded(8f / zoom)
        selectionPaint.strokeWidth = 2f / zoom
        selectionPaint.pathEffect = DashPathEffect(floatArrayOf(10f / zoom, 6f / zoom), 0f)
        reusableRect.set(b.left, b.top, b.right, b.bottom)
        canvas.drawRoundRect(reusableRect, 6f / zoom, 6f / zoom, selectionPaint)
    }

    private fun drawFreeDraw(
        canvas: Canvas,
        element: SketchElement.FreeDraw,
        effectiveOpacity: Float
    ) {
        val pts = element.points
        if (pts.isEmpty()) return

        val alpha = (effectiveOpacity * 255f).toInt()
        strokePaint.pathEffect = null
        strokePaint.color = element.strokeColor
        strokePaint.alpha = alpha
        fillPaint.color = element.strokeColor
        fillPaint.alpha = alpha

        val ox = element.x
        val oy = element.y

        if (pts.size == 1) {
            val r = element.strokeWidth * pressureScale(pts[0].pressure) * 0.5f
            canvas.drawCircle(ox + pts[0].x, oy + pts[0].y, max(r, 0.8f), fillPaint)
            return
        }

        // Check if pressure actually varies (S Pen) or is constant (mouse/finger)
        var pressureVaries = false
        val firstP = pts[0].pressure
        for (i in 1 until pts.size) {
            if (kotlin.math.abs(pts[i].pressure - firstP) > 0.03f) {
                pressureVaries = true
                break
            }
        }

        if (!pressureVaries) {
            // Ultra-fast single-path draw when pressure is constant
            reusablePath.reset()
            var px = ox + pts[0].x
            var py = oy + pts[0].y
            reusablePath.moveTo(px, py)
            for (i in 1 until pts.size) {
                val cx = ox + pts[i].x
                val cy = oy + pts[i].y
                val mx = (px + cx) * 0.5f
                val my = (py + cy) * 0.5f
                reusablePath.quadTo(px, py, mx, my)
                px = cx
                py = cy
            }
            reusablePath.lineTo(px, py)
            strokePaint.strokeWidth = max(1f, element.strokeWidth * pressureScale(firstP))
            canvas.drawPath(reusablePath, strokePaint)
        } else {
            var prevX = ox + pts[0].x
            var prevY = oy + pts[0].y
            var prevMidX = prevX
            var prevMidY = prevY
            var smoothedP = firstP

            for (i in 1 until pts.size) {
                val cx = ox + pts[i].x
                val cy = oy + pts[i].y
                val mx = (prevX + cx) * 0.5f
                val my = (prevY + cy) * 0.5f
                smoothedP = smoothedP * 0.65f + pts[i].pressure * 0.35f
                strokePaint.strokeWidth = max(1f, element.strokeWidth * pressureScale(smoothedP))

                reusablePath.reset()
                reusablePath.moveTo(prevMidX, prevMidY)
                reusablePath.quadTo(prevX, prevY, mx, my)
                canvas.drawPath(reusablePath, strokePaint)

                prevX = cx
                prevY = cy
                prevMidX = mx
                prevMidY = my
            }
            strokePaint.strokeWidth = max(1f, element.strokeWidth * pressureScale(smoothedP))
            canvas.drawLine(prevMidX, prevMidY, prevX, prevY, strokePaint)
        }
    }

    private fun drawShape(
        canvas: Canvas,
        element: SketchElement.Shape,
        effectiveOpacity: Float
    ) {
        val norm = element.normalized()
        val l = norm.x
        val t = norm.y
        val r = norm.x + norm.width
        val b = norm.y + norm.height
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        val alpha = (effectiveOpacity * 255f).toInt()

        // 1. Fill pass
        val hasFill = ((norm.fillColor ushr 24) and 0xFF) > 0 && norm.fillStyle != FillStyle.NONE
        if (hasFill) {
            val clipPath = Path()
            buildCleanShapePath(clipPath, norm.kind, l, t, r, b)
            when (norm.fillStyle) {
                FillStyle.SOLID -> {
                    fillPaint.color = norm.fillColor
                    fillPaint.alpha = alpha
                    canvas.drawPath(clipPath, fillPaint)
                }

                FillStyle.HACHURE -> {
                    canvas.save()
                    canvas.clipPath(clipPath)
                    strokePaint.color = norm.fillColor
                    strokePaint.alpha = alpha
                    strokePaint.strokeWidth = max(2f, norm.strokeWidth * 0.7f)
                    strokePaint.pathEffect = null
                    val spacing = max(10f, norm.strokeWidth * 3.5f)
                    val span = norm.width + norm.height
                    var offset = -norm.height
                    while (offset <= span) {
                        canvas.drawLine(l + offset, t, l + offset - norm.height, b, strokePaint)
                        offset += spacing
                    }
                    canvas.restore()
                }

                FillStyle.NONE -> Unit
            }
        }

        // 2. Stroke pass
        configureStrokePaint(norm.strokeColor, norm.strokeWidth, norm.strokeStyle, alpha)

        if (norm.roughness <= 0) {
            reusablePath.reset()
            buildCleanShapePath(reusablePath, norm.kind, l, t, r, b)
            canvas.drawPath(reusablePath, strokePaint)
        } else {
            val rng = Random(norm.seed)
            val jitter = min(4.5f, max(1.2f, min(norm.width, norm.height) * 0.018f)) * norm.roughness
            val passes = 2
            for (pass in 0 until passes) {
                val passScale = if (pass == 0) 1f else 0.7f
                when (norm.kind) {
                    ShapeKind.RECTANGLE -> {
                        drawRoughSegment(canvas, l, t, r, t, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, t, r, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, b, l, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, l, b, l, t, jitter * passScale, rng)
                    }

                    ShapeKind.DIAMOND -> {
                        drawRoughSegment(canvas, cx, t, r, cy, jitter * passScale, rng)
                        drawRoughSegment(canvas, r, cy, cx, b, jitter * passScale, rng)
                        drawRoughSegment(canvas, cx, b, l, cy, jitter * passScale, rng)
                        drawRoughSegment(canvas, l, cy, cx, t, jitter * passScale, rng)
                    }

                    ShapeKind.ELLIPSE -> {
                        val rx = norm.width * 0.5f
                        val ry = norm.height * 0.5f
                        val jx = (rng.nextFloat() - 0.5f) * jitter * passScale * 1.4f
                        val jy = (rng.nextFloat() - 0.5f) * jitter * passScale * 1.4f
                        reusableRect.set(
                            cx - rx + jx,
                            cy - ry + jy,
                            cx + rx - jx * 0.6f,
                            cy + ry - jy * 0.6f
                        )
                        canvas.drawOval(reusableRect, strokePaint)
                    }
                }
            }
        }
    }

    private fun drawLinear(
        canvas: Canvas,
        element: SketchElement.Linear,
        effectiveOpacity: Float
    ) {
        val pts = element.points
        if (pts.size < 2) return
        val alpha = (effectiveOpacity * 255f).toInt()
        configureStrokePaint(element.strokeColor, element.strokeWidth, element.strokeStyle, alpha)

        val ox = element.x
        val oy = element.y
        val rng = Random(element.seed)

        for (i in 0 until pts.size - 1) {
            val x1 = ox + pts[i].x
            val y1 = oy + pts[i].y
            val x2 = ox + pts[i + 1].x
            val y2 = oy + pts[i + 1].y
            if (element.roughness > 0) {
                val len = hypot(x2 - x1, y2 - y1)
                val jitter = min(3.2f, max(0.8f, len * 0.012f)) * element.roughness
                drawRoughSegment(canvas, x1, y1, x2, y2, jitter, rng)
                drawRoughSegment(canvas, x1, y1, x2, y2, jitter * 0.65f, rng)
            } else {
                canvas.drawLine(x1, y1, x2, y2, strokePaint)
            }
        }

        if (element.isArrow) {
            strokePaint.pathEffect = null
            val pPrev = pts[pts.size - 2]
            val pLast = pts[pts.size - 1]
            val x1 = ox + pPrev.x
            val y1 = oy + pPrev.y
            val x2 = ox + pLast.x
            val y2 = oy + pLast.y
            val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            val headLen = max(16f, element.strokeWidth * 4.2f)
            val spread = Math.toRadians(28.0)

            val lx = x2 - (headLen * cos(angle - spread)).toFloat()
            val ly = y2 - (headLen * sin(angle - spread)).toFloat()
            val rx = x2 - (headLen * cos(angle + spread)).toFloat()
            val ry = y2 - (headLen * sin(angle + spread)).toFloat()

            canvas.drawLine(x2, y2, lx, ly, strokePaint)
            canvas.drawLine(x2, y2, rx, ry, strokePaint)
        }
    }

    private fun drawText(
        canvas: Canvas,
        element: SketchElement.Text,
        effectiveOpacity: Float
    ) {
        if (element.text.isEmpty()) return
        textPaint.color = element.strokeColor
        textPaint.alpha = (effectiveOpacity * 255f).toInt()
        textPaint.textSize = element.fontSize
        val lineHeight = element.fontSize * 1.25f
        val baselineOffset = -textPaint.fontMetrics.ascent
        val lines = element.text.split("\n")
        for (i in lines.indices) {
            canvas.drawText(
                lines[i],
                element.x,
                element.y + baselineOffset + i * lineHeight,
                textPaint
            )
        }
    }

    private fun buildCleanShapePath(
        path: Path,
        kind: ShapeKind,
        l: Float,
        t: Float,
        r: Float,
        b: Float
    ) {
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        when (kind) {
            ShapeKind.RECTANGLE -> {
                val radius = min(14f, min(r - l, b - t) * 0.14f)
                reusableRect.set(l, t, r, b)
                path.addRoundRect(reusableRect, radius, radius, Path.Direction.CW)
            }

            ShapeKind.ELLIPSE -> {
                reusableRect.set(l, t, r, b)
                path.addOval(reusableRect, Path.Direction.CW)
            }

            ShapeKind.DIAMOND -> {
                path.moveTo(cx, t)
                path.lineTo(r, cy)
                path.lineTo(cx, b)
                path.lineTo(l, cy)
                path.close()
            }
        }
    }

    private fun drawRoughSegment(
        canvas: Canvas,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        jitter: Float,
        rng: Random
    ) {
        val sx = x1 + (rng.nextFloat() - 0.5f) * jitter
        val sy = y1 + (rng.nextFloat() - 0.5f) * jitter
        val ex = x2 + (rng.nextFloat() - 0.5f) * jitter
        val ey = y2 + (rng.nextFloat() - 0.5f) * jitter
        val mx = (sx + ex) * 0.5f + (rng.nextFloat() - 0.5f) * jitter * 1.4f
        val my = (sy + ey) * 0.5f + (rng.nextFloat() - 0.5f) * jitter * 1.4f
        reusablePath.reset()
        reusablePath.moveTo(sx, sy)
        reusablePath.quadTo(mx, my, ex, ey)
        canvas.drawPath(reusablePath, strokePaint)
    }

    private fun configureStrokePaint(
        color: Int,
        width: Float,
        style: StrokeStyle,
        alpha: Int
    ) {
        strokePaint.color = color
        strokePaint.alpha = alpha
        strokePaint.strokeWidth = max(1f, width)
        strokePaint.pathEffect = when (style) {
            StrokeStyle.SOLID -> null
            StrokeStyle.DASHED -> DashPathEffect(floatArrayOf(width * 4f, width * 2.5f), 0f)
            StrokeStyle.DOTTED -> DashPathEffect(floatArrayOf(width * 0.8f, width * 2.2f), 0f)
        }
    }

    private fun pressureScale(pressure: Float): Float {
        val p = pressure.coerceIn(0.05f, 1.0f)
        return 0.45f + p * 1.15f
    }
}
