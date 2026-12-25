package com.excalidraw.android.canvas

import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.render.HitTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin Procreate-style QuickShape recognizer.
 *
 * Stage 1 (hold ~420 ms): Snaps a hand-drawn stroke to the closest matching geometric primitive
 * keeping the user's drawn aspect ratio:
 *  - Line (straight segment)
 *  - Ellipse (ovals)
 *  - Rectangle (4-sided boxes)
 *  - Triangle (3-sided upright triangle)
 *
 * Stage 2 (keep holding ~480 ms OR touch a second finger): Regularizes the shape:
 *  - Ellipse -> perfect Circle (1:1)
 *  - Rectangle -> perfect Square (1:1)
 *  - Triangle -> equilateral Triangle
 *  - Line -> angle snapped to nearest 15 degrees
 */
sealed class QuickShapeResult {
    abstract val isRegular: Boolean
    abstract fun regularized(): QuickShapeResult
    abstract fun resizedByDrag(worldX: Float, worldY: Float, originX: Float, originY: Float): QuickShapeResult
    abstract fun toSketchElement(
        strokeColor: Int,
        fillColor: Int,
        fillStyle: FillStyle,
        strokeWidth: Float,
        strokeStyle: StrokeStyle,
        roughness: Int
    ): SketchElement

    abstract fun badgeText(): String

    abstract fun anchorTopCenter(): Pair<Float, Float>

    data class Line(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        override val isRegular: Boolean = false
    ) : QuickShapeResult() {

        override fun regularized(): Line {
            val dx = endX - startX
            val dy = endY - startY
            val len = hypot(dx, dy)
            if (len < 1f) return copy(isRegular = true)
            val angle = atan2(dy.toDouble(), dx.toDouble())
            val step = PI / 12.0 // 15 degrees
            val snapped = round(angle / step) * step
            return copy(
                endX = startX + (cos(snapped) * len).toFloat(),
                endY = startY + (sin(snapped) * len).toFloat(),
                isRegular = true
            )
        }

        override fun resizedByDrag(worldX: Float, worldY: Float, originX: Float, originY: Float): Line {
            val next = copy(endX = worldX, endY = worldY)
            return if (isRegular) next.regularized() else next
        }

        override fun toSketchElement(
            strokeColor: Int,
            fillColor: Int,
            fillStyle: FillStyle,
            strokeWidth: Float,
            strokeStyle: StrokeStyle,
            roughness: Int
        ): SketchElement = SketchElement.Linear.fromEndpoints(
            startX = startX,
            startY = startY,
            endX = endX,
            endY = endY,
            isArrow = false,
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
            strokeStyle = strokeStyle,
            roughness = roughness
        )

        override fun badgeText(): String =
            if (isRegular) "Đường thẳng (khóa góc) ✓" else "Đường thẳng • giữ thêm để khóa góc"

        override fun anchorTopCenter(): Pair<Float, Float> =
            ((startX + endX) * 0.5f) to min(startY, endY)
    }

    data class Shape(
        val kind: ShapeKind,
        val cx: Float,
        val cy: Float,
        val width: Float,
        val height: Float,
        override val isRegular: Boolean = false
    ) : QuickShapeResult() {

        override fun regularized(): Shape {
            val w = max(16f, width)
            val h = max(16f, height)
            return when (kind) {
                ShapeKind.ELLIPSE, ShapeKind.RECTANGLE, ShapeKind.DIAMOND -> {
                    val side = (w + h) * 0.5f
                    copy(width = side, height = side, isRegular = true)
                }
                ShapeKind.TRIANGLE -> {
                    val side = (w + h / 0.866f) * 0.5f
                    copy(width = side, height = side * 0.866f, isRegular = true)
                }
            }
        }

        override fun resizedByDrag(worldX: Float, worldY: Float, originX: Float, originY: Float): Shape {
            val origR = max(12f, hypot(originX - cx, originY - cy))
            val curR = max(12f, hypot(worldX - cx, worldY - cy))
            val scale = (curR / origR).coerceIn(0.25f, 4.5f)
            val next = copy(
                width = max(20f, width * scale),
                height = max(20f, height * scale)
            )
            return if (isRegular) next.regularized() else next
        }

        override fun toSketchElement(
            strokeColor: Int,
            fillColor: Int,
            fillStyle: FillStyle,
            strokeWidth: Float,
            strokeStyle: StrokeStyle,
            roughness: Int
        ): SketchElement = SketchElement.Shape(
            kind = kind,
            x = cx - width * 0.5f,
            y = cy - height * 0.5f,
            width = max(16f, width),
            height = max(16f, height),
            strokeColor = strokeColor,
            fillColor = fillColor,
            fillStyle = fillStyle,
            strokeWidth = strokeWidth,
            strokeStyle = strokeStyle,
            roughness = roughness
        )

        override fun badgeText(): String = when (kind) {
            ShapeKind.ELLIPSE -> if (isRegular) "Hình tròn ✓" else "Hình elip • giữ thêm → Tròn"
            ShapeKind.RECTANGLE -> if (isRegular) "Hình vuông ✓" else "Hình chữ nhật • giữ thêm → Vuông"
            ShapeKind.TRIANGLE -> if (isRegular) "Tam giác đều ✓" else "Tam giác • giữ thêm → Đều"
            ShapeKind.DIAMOND -> if (isRegular) "Hình thoi đều ✓" else "Hình thoi"
        }

        override fun anchorTopCenter(): Pair<Float, Float> = cx to (cy - height * 0.5f)
    }
}

object QuickShapeRecognizer {

    private const val RESAMPLE_COUNT = 64

    fun recognize(points: List<SketchPoint>): QuickShapeResult? {
        if (points.size < 6) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var pathLen = 0f

        for (i in points.indices) {
            val p = points[i]
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
            if (i > 0) {
                pathLen += hypot(p.x - points[i - 1].x, p.y - points[i - 1].y)
            }
        }

        val w = maxX - minX
        val h = maxY - minY
        val diag = hypot(w, h)
        if (diag < 32f || pathLen < 32f) return null

        val first = points.first()
        val last = points.last()
        val chord = hypot(last.x - first.x, last.y - first.y)

        // 1. Straight Line check
        val straightness = chord / pathLen
        if (chord >= 32f && straightness >= 0.89f) {
            var maxDev = 0f
            for (p in points) {
                val d = HitTest.pointToSegmentDistance(p.x, p.y, first.x, first.y, last.x, last.y)
                if (d > maxDev) maxDev = d
            }
            if (maxDev <= max(12f, chord * 0.09f)) {
                return QuickShapeResult.Line(
                    startX = first.x,
                    startY = first.y,
                    endX = last.x,
                    endY = last.y,
                    isRegular = false
                )
            }
        }

        // 2. Closed shape check (Ellipse / Rectangle / Triangle)
        if (w < 20f || h < 20f || diag < 42f) return null

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = max(1f, w * 0.5f)
        val ry = max(1f, h * 0.5f)

        // Angular sweep around center handles strokes that slightly overshoot or stop just short
        var totalAngle = 0.0
        for (i in 1 until points.size) {
            val a1 = atan2((points[i - 1].y - cy).toDouble(), (points[i - 1].x - cx).toDouble())
            val a2 = atan2((points[i].y - cy).toDouble(), (points[i].x - cx).toDouble())
            var diff = a2 - a1
            while (diff > PI) diff -= 2.0 * PI
            while (diff < -PI) diff += 2.0 * PI
            totalAngle += diff
        }
        val isClosedEnough = chord <= diag * 0.38f || abs(totalAngle) >= 4.55 // ~260 deg
        if (!isClosedEnough) return null

        val resampled = resample(points, RESAMPLE_COUNT)
        val normScale = max(1f, min(rx, ry))

        // Score A: Ellipse radial fit
        var ellipseSum = 0f
        for (p in resampled) {
            val nx = (p.x - cx) / rx
            val ny = (p.y - cy) / ry
            ellipseSum += abs(hypot(nx, ny) - 1f)
        }
        val ellipseScore = ellipseSum / resampled.size

        // Score B: Rectangle edge fit + 4-corner coverage
        var rectEdgeSum = 0f
        for (p in resampled) {
            val dTop = HitTest.pointToSegmentDistance(p.x, p.y, minX, minY, maxX, minY)
            val dRight = HitTest.pointToSegmentDistance(p.x, p.y, maxX, minY, maxX, maxY)
            val dBottom = HitTest.pointToSegmentDistance(p.x, p.y, maxX, maxY, minX, maxY)
            val dLeft = HitTest.pointToSegmentDistance(p.x, p.y, minX, maxY, minX, minY)
            rectEdgeSum += min(min(dTop, dRight), min(dBottom, dLeft)) / normScale
        }
        val rectCorners = arrayOf(
            minX to minY,
            maxX to minY,
            maxX to maxY,
            minX to maxY
        )
        val rectCornerMiss = averageMinCornerDistance(resampled, rectCorners) / diag
        val rectScore = (rectEdgeSum / resampled.size) + 0.52f * rectCornerMiss

        // Score C: Upright Triangle fit + 3-vertex coverage
        val triTopX = cx
        val triTopY = minY
        val triRightX = maxX
        val triRightY = maxY
        val triLeftX = minX
        val triLeftY = maxY
        var triEdgeSum = 0f
        for (p in resampled) {
            val d1 = HitTest.pointToSegmentDistance(p.x, p.y, triTopX, triTopY, triRightX, triRightY)
            val d2 = HitTest.pointToSegmentDistance(p.x, p.y, triRightX, triRightY, triLeftX, triLeftY)
            val d3 = HitTest.pointToSegmentDistance(p.x, p.y, triLeftX, triLeftY, triTopX, triTopY)
            triEdgeSum += min(d1, min(d2, d3)) / normScale
        }
        val triCorners = arrayOf(
            triTopX to triTopY,
            triRightX to triRightY,
            triLeftX to triLeftY
        )
        val triCornerMiss = averageMinCornerDistance(resampled, triCorners) / diag
        val triScore = (triEdgeSum / resampled.size) + 0.45f * triCornerMiss

        val bestKind = when {
            triScore <= ellipseScore && triScore <= rectScore -> ShapeKind.TRIANGLE to triScore
            rectScore <= ellipseScore -> ShapeKind.RECTANGLE to rectScore
            else -> ShapeKind.ELLIPSE to ellipseScore
        }

        if (bestKind.second > 0.28f) return null

        return QuickShapeResult.Shape(
            kind = bestKind.first,
            cx = cx,
            cy = cy,
            width = w,
            height = h,
            isRegular = false
        )
    }

    private fun averageMinCornerDistance(
        points: List<SketchPoint>,
        corners: Array<Pair<Float, Float>>
    ): Float {
        var total = 0f
        for ((kx, ky) in corners) {
            var best = Float.POSITIVE_INFINITY
            for (p in points) {
                val d = hypot(p.x - kx, p.y - ky)
                if (d < best) best = d
            }
            total += best
        }
        return total / corners.size
    }

    private fun resample(points: List<SketchPoint>, targetCount: Int): List<SketchPoint> {
        if (points.size <= 2) return points
        val cumLen = FloatArray(points.size)
        var total = 0f
        for (i in 1 until points.size) {
            val dx = points[i].x - points[i - 1].x
            val dy = points[i].y - points[i - 1].y
            total += sqrt(dx * dx + dy * dy)
            cumLen[i] = total
        }
        if (total < 1e-3f) return points

        val step = total / (targetCount - 1)
        val out = ArrayList<SketchPoint>(targetCount)
        out.add(points.first())
        var segIdx = 0
        for (k in 1 until targetCount - 1) {
            val targetDist = k * step
            while (segIdx < points.size - 2 && cumLen[segIdx + 1] < targetDist) {
                segIdx++
            }
            val segStart = cumLen[segIdx]
            val segEnd = cumLen[segIdx + 1]
            val t = if (segEnd - segStart > 1e-5f) {
                ((targetDist - segStart) / (segEnd - segStart)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val p0 = points[segIdx]
            val p1 = points[segIdx + 1]
            out.add(
                SketchPoint(
                    x = p0.x + (p1.x - p0.x) * t,
                    y = p0.y + (p1.y - p0.y) * t,
                    pressure = p0.pressure + (p1.pressure - p0.pressure) * t
                )
            )
        }
        out.add(points.last())
        return out
    }
}
