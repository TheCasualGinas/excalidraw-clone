package com.excalidraw.android.render

import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchElement
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin geometry hit-testing for Eraser sweeps and Select/Move tool.
 * Handles fast S Pen strokes via swept segment-to-segment intersection so thin lines
 * are never missed during rapid erasing.
 */
object HitTest {

    fun pointToSegmentDistance(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6f) {
            return hypot(px - x1, py - y1)
        }
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = x1 + t * dx
        val projY = y1 + t * dy
        return hypot(px - projX, py - projY)
    }

    fun segmentDistance(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float
    ): Float {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0f
        return min(
            min(
                pointToSegmentDistance(ax, ay, cx, cy, dx, dy),
                pointToSegmentDistance(bx, by, cx, cy, dx, dy)
            ),
            min(
                pointToSegmentDistance(cx, cy, ax, ay, bx, by),
                pointToSegmentDistance(dx, dy, ax, ay, bx, by)
            )
        )
    }

    fun segmentsIntersect(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float
    ): Boolean {
        val d1 = cross(cx, cy, dx, dy, ax, ay)
        val d2 = cross(cx, cy, dx, dy, bx, by)
        val d3 = cross(ax, ay, bx, by, cx, cy)
        val d4 = cross(ax, ay, bx, by, dx, dy)

        if (((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
            ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
        ) {
            return true
        }
        if (abs(d1) < 1e-5f && onSegment(cx, cy, dx, dy, ax, ay)) return true
        if (abs(d2) < 1e-5f && onSegment(cx, cy, dx, dy, bx, by)) return true
        if (abs(d3) < 1e-5f && onSegment(ax, ay, bx, by, cx, cy)) return true
        if (abs(d4) < 1e-5f && onSegment(ax, ay, bx, by, dx, dy)) return true
        return false
    }

    private fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

    private fun onSegment(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Boolean =
        px >= min(ax, bx) - 1e-4f && px <= max(ax, bx) + 1e-4f &&
            py >= min(ay, by) - 1e-4f && py <= max(ay, by) + 1e-4f

    private fun pointInTriangle(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float
    ): Boolean {
        val d1 = cross(ax, ay, bx, by, px, py)
        val d2 = cross(bx, by, cx, cy, px, py)
        val d3 = cross(cx, cy, ax, ay, px, py)
        val hasNeg = (d1 < 0f) || (d2 < 0f) || (d3 < 0f)
        val hasPos = (d1 > 0f) || (d2 > 0f) || (d3 > 0f)
        return !(hasNeg && hasPos)
    }

    fun hitTestElement(
        element: SketchElement,
        wx: Float,
        wy: Float,
        tolerance: Float = 14f
    ): Boolean = strokeIntersectsElement(element, wx, wy, wx, wy, tolerance)

    fun strokeIntersectsElement(
        element: SketchElement,
        prevX: Float,
        prevY: Float,
        currX: Float,
        currY: Float,
        radius: Float
    ): Boolean {
        val bounds = element.boundingBox()
        val segLeft = min(prevX, currX) - radius
        val segTop = min(prevY, currY) - radius
        val segRight = max(prevX, currX) + radius
        val segBottom = max(prevY, currY) + radius
        if (segRight < bounds.left || segLeft > bounds.right ||
            segBottom < bounds.top || segTop > bounds.bottom
        ) {
            return false
        }

        val threshold = radius + element.strokeWidth * 0.5f

        return when (element) {
            is SketchElement.FreeDraw -> {
                val pts = element.points
                if (pts.isEmpty()) return false
                if (pts.size == 1) {
                    val px = element.x + pts[0].x
                    val py = element.y + pts[0].y
                    pointToSegmentDistance(px, py, prevX, prevY, currX, currY) <= threshold
                } else {
                    for (i in 0 until pts.size - 1) {
                        val x1 = element.x + pts[i].x
                        val y1 = element.y + pts[i].y
                        val x2 = element.x + pts[i + 1].x
                        val y2 = element.y + pts[i + 1].y
                        if (segmentDistance(prevX, prevY, currX, currY, x1, y1, x2, y2) <= threshold) {
                            return true
                        }
                    }
                    false
                }
            }

            is SketchElement.Linear -> {
                val pts = element.points
                if (pts.size < 2) return false
                for (i in 0 until pts.size - 1) {
                    val x1 = element.x + pts[i].x
                    val y1 = element.y + pts[i].y
                    val x2 = element.x + pts[i + 1].x
                    val y2 = element.y + pts[i + 1].y
                    if (segmentDistance(prevX, prevY, currX, currY, x1, y1, x2, y2) <= threshold) {
                        return true
                    }
                }
                false
            }

            is SketchElement.Shape -> {
                val norm = element.normalized()
                val l = norm.x
                val t = norm.y
                val r = norm.x + norm.width
                val b = norm.y + norm.height
                val filled = ((norm.fillColor ushr 24) and 0xFF) > 0 && norm.fillStyle != com.excalidraw.android.model.FillStyle.NONE

                when (norm.kind) {
                    ShapeKind.RECTANGLE -> {
                        if (filled && currX in l..r && currY in t..b) return true
                        segmentDistance(prevX, prevY, currX, currY, l, t, r, t) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, r, t, r, b) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, r, b, l, b) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, l, b, l, t) <= threshold
                    }

                    ShapeKind.TRIANGLE -> {
                        val cx = (l + r) * 0.5f
                        if (filled && pointInTriangle(currX, currY, cx, t, r, b, l, b)) return true
                        segmentDistance(prevX, prevY, currX, currY, cx, t, r, b) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, r, b, l, b) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, l, b, cx, t) <= threshold
                    }

                    ShapeKind.DIAMOND -> {
                        val cx = (l + r) * 0.5f
                        val cy = (t + b) * 0.5f
                        val rx = max(1f, norm.width * 0.5f)
                        val ry = max(1f, norm.height * 0.5f)
                        if (filled && (abs(currX - cx) / rx + abs(currY - cy) / ry) <= 1f) return true
                        segmentDistance(prevX, prevY, currX, currY, cx, t, r, cy) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, r, cy, cx, b) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, cx, b, l, cy) <= threshold ||
                            segmentDistance(prevX, prevY, currX, currY, l, cy, cx, t) <= threshold
                    }

                    ShapeKind.ELLIPSE -> {
                        val cx = (l + r) * 0.5f
                        val cy = (t + b) * 0.5f
                        val rx = max(1f, norm.width * 0.5f)
                        val ry = max(1f, norm.height * 0.5f)
                        val nx = (currX - cx) / rx
                        val ny = (currY - cy) / ry
                        val distNorm = hypot(nx, ny)
                        if (filled && distNorm <= 1f) return true
                        val radialTolerance = threshold / min(rx, ry)
                        abs(distNorm - 1f) <= radialTolerance.coerceAtLeast(0.08f)
                    }
                }
            }

            is SketchElement.Text,
            is SketchElement.Image -> {
                val b = element.boundingBox()
                val mx = (prevX + currX) * 0.5f
                val my = (prevY + currY) * 0.5f
                b.contains(currX, currY, radius) || b.contains(mx, my, radius)
            }
        }
    }

    /**
     * Checks whether (wx, wy) hits the bottom-right resize corner handle of a resizable element.
     */
    fun hitTestResizeHandle(
        element: SketchElement,
        wx: Float,
        wy: Float,
        zoom: Float
    ): Boolean {
        if (element !is SketchElement.Image && element !is SketchElement.Shape) return false
        val b = element.boundingBox().expanded(8f / zoom)
        val handleRadius = 22f / zoom
        return hypot(wx - b.right, wy - b.bottom) <= handleRadius
    }
}
