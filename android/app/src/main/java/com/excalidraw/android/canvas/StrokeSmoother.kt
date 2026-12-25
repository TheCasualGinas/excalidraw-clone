package com.excalidraw.android.canvas

import com.excalidraw.android.model.SketchPoint
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin Procreate-inspired stroke stabilization engine (JVM unit-testable):
 *
 * 1. [OneEuroStreamLineFilter]: Real-time speed-adaptive coordinate & pressure stabilizer.
 *    - At `streamline == 0f`: ZERO spatial lag (raw coordinates + light pressure anti-jitter only).
 *    - At `streamline in 0.01f..1f`: Slow strokes (where hand tremor shows) are strongly damped,
 *      while fast handwriting automatically raises cutoff frequency so ink stays glued to the nib.
 *    - Emits smooth catch-up points on pen lift so strokes never stop short of the tip.
 *
 * 2. [postSmoothStroke]: Zero-delay post-lift corner-preserving smoothing + 3-tap pressure filter
 *    + gentle Douglas-Peucker cleanup. Runs in < 0.1ms on ACTION_UP to eliminate micro-jitter
 *    while preserving sharp handwriting corners (`M`, `W`, `7`, Vietnamese accents).
 */
class OneEuroStreamLineFilter {

    private var initialized = false
    private var x = 0f
    private var y = 0f
    private var pressure = 0.5f

    private var rawX = 0f
    private var rawY = 0f
    private var rawPressure = 0.5f

    private var vx = 0f
    private var vy = 0f
    private var lastTimestampMs = 0L

    fun reset(wx: Float, wy: Float, p: Float, timestampMs: Long) {
        initialized = true
        x = wx
        y = wy
        pressure = p.coerceIn(0.05f, 1f)
        rawX = wx
        rawY = wy
        rawPressure = pressure
        vx = 0f
        vy = 0f
        lastTimestampMs = timestampMs
    }

    fun clear() {
        initialized = false
    }

    fun filter(
        wx: Float,
        wy: Float,
        p: Float,
        timestampMs: Long,
        streamline: Float,
        zoom: Float
    ): SketchPoint {
        val clampedP = p.coerceIn(0.05f, 1f)
        if (!initialized) {
            reset(wx, wy, clampedP, timestampMs)
            return SketchPoint(wx, wy, clampedP)
        }

        rawX = wx
        rawY = wy
        rawPressure = clampedP

        // Always lightly damp raw S Pen pressure micro-jitter (zero spatial delay)
        pressure += (clampedP - pressure) * 0.32f

        val s = streamline.coerceIn(0f, 1f)
        if (s <= 0.005f) {
            x = wx
            y = wy
            lastTimestampMs = timestampMs
            return SketchPoint(wx, wy, pressure)
        }

        val dtMs = (timestampMs - lastTimestampMs).coerceIn(2L, 50L)
        val dtSec = dtMs / 1000f
        val safeZoom = max(0.2f, zoom)

        // Screen-space velocity (px/sec) drives One-Euro adaptive cutoff
        val instVx = ((wx - x) * safeZoom) / dtSec
        val instVy = ((wy - y) * safeZoom) / dtSec
        val alphaD = alphaForCutoff(dtSec, cutoffHz = 2.0f)
        vx += (instVx - vx) * alphaD
        vy += (instVy - vy) * alphaD
        val speedPxPerSec = hypot(vx, vy)

        // Adaptive One-Euro + StreamLine curve:
        // s=0.25 -> minCutoff ~9.3Hz (snappy writing, steady slow curves)
        // s=0.75 -> minCutoff ~2.3Hz (silky Procreate inking)
        val oneMinusS = 1f - s
        val minCutoff = 14.0f * oneMinusS * oneMinusS + 1.4f
        val beta = 0.045f * oneMinusS + 0.003f
        val cutoff = minCutoff + beta * speedPxPerSec
        val alpha = alphaForCutoff(dtSec, cutoff).coerceIn(0.08f, 0.94f)

        x += (wx - x) * alpha
        y += (wy - y) * alpha
        lastTimestampMs = timestampMs
        return SketchPoint(x, y, pressure)
    }

    /**
     * Generates 1-2 smooth catch-up points from the filtered tail to the actual pen-lift coordinate
     * so high StreamLine values never leave the stroke visually cut short on ACTION_UP.
     */
    fun buildCatchUpTail(zoom: Float): List<SketchPoint> {
        if (!initialized) return emptyList()
        val dx = rawX - x
        val dy = rawY - y
        val dist = hypot(dx, dy)
        val minGap = 1.5f / max(0.2f, zoom)
        if (dist <= minGap) return emptyList()

        val dp = rawPressure - pressure
        return if (dist > minGap * 3.5f) {
            listOf(
                SketchPoint(x + dx * 0.55f, y + dy * 0.55f, (pressure + dp * 0.55f).coerceIn(0.05f, 1f)),
                SketchPoint(rawX, rawY, (pressure + dp).coerceIn(0.05f, 1f))
            )
        } else {
            listOf(SketchPoint(rawX, rawY, (pressure + dp).coerceIn(0.05f, 1f)))
        }
    }

    private fun alphaForCutoff(dtSec: Float, cutoffHz: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoffHz)
        return 1f / (1f + tau / dtSec)
    }
}

object StrokeSmoother {

    /**
     * Zero-delay post-stroke refinement run once on pen lift:
     * 1. Corner-preserving spatial Laplacian smoothing (eliminates 1-2px hand jitter while keeping
     *    sharp corners in handwriting crisp).
     * 2. 3-tap Gaussian pressure smoothing for continuous, step-free ribbon widths.
     * 3. Gentle Ramer-Douglas-Peucker cleanup to remove redundant collinear points.
     */
    fun postSmoothStroke(
        points: List<SketchPoint>,
        streamline: Float,
        zoom: Float = 1f
    ): List<SketchPoint> {
        if (points.size < 3) return points

        val s = streamline.coerceIn(0f, 1f)
        val passes = when {
            s < 0.15f -> 1
            s < 0.55f -> 2
            else -> 3
        }
        val baseStrength = (0.36f + s * 0.44f).coerceIn(0.36f, 0.80f)

        var current = points.toMutableList()
        val scratch = ArrayList<SketchPoint>(points.size)

        for (pass in 0 until passes) {
            scratch.clear()
            scratch.add(current.first())
            for (i in 1 until current.lastIndex) {
                val prev = current[i - 1]
                val curr = current[i]
                val next = current[i + 1]

                val v1x = curr.x - prev.x
                val v1y = curr.y - prev.y
                val v2x = next.x - curr.x
                val v2y = next.y - curr.y
                val len1 = hypot(v1x, v1y)
                val len2 = hypot(v2x, v2y)

                val cornerFactor = if (len1 > 1e-3f && len2 > 1e-3f) {
                    val cosAngle = ((v1x * v2x + v1y * v2y) / (len1 * len2)).coerceIn(-1f, 1f)
                    // Sharp corners (angle > ~70 deg, cos < 0.35) stay crisp; smooth curves get full smoothing
                    if (cosAngle <= 0.35f) 0f else ((cosAngle - 0.35f) / 0.65f)
                } else {
                    1f
                }

                val w = baseStrength * cornerFactor
                val targetX = prev.x * 0.25f + curr.x * 0.50f + next.x * 0.25f
                val targetY = prev.y * 0.25f + curr.y * 0.50f + next.y * 0.25f
                val sx = curr.x + (targetX - curr.x) * w
                val sy = curr.y + (targetY - curr.y) * w
                val sp = (prev.pressure * 0.25f + curr.pressure * 0.50f + next.pressure * 0.25f).coerceIn(0.05f, 1f)
                scratch.add(SketchPoint(sx, sy, sp))
            }
            scratch.add(current.last())
            val nextBuf = current
            current = ArrayList(scratch)
            scratch.clear()
            // reuse discarded ref only via GC; list is small (<500 pts) and runs once on ACTION_UP
            nextBuf.clear()
        }

        // Extra gentle pressure pass so ribbon thickness transitions stay silky
        val pressureSmoothed = ArrayList<SketchPoint>(current.size)
        pressureSmoothed.add(current.first())
        for (i in 1 until current.lastIndex) {
            val prev = current[i - 1]
            val curr = current[i]
            val next = current[i + 1]
            val sp = (prev.pressure * 0.25f + curr.pressure * 0.50f + next.pressure * 0.25f).coerceIn(0.05f, 1f)
            pressureSmoothed.add(curr.copy(pressure = sp))
        }
        pressureSmoothed.add(current.last())

        val epsilon = (0.28f + s * 0.32f) / max(0.5f, zoom)
        return simplifyRdpPreservingPressure(pressureSmoothed, epsilon)
    }

    private fun simplifyRdpPreservingPressure(
        points: List<SketchPoint>,
        epsilon: Float
    ): List<SketchPoint> {
        if (points.size <= 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue

            val a = points[start]
            val b = points[end]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val lenSq = dx * dx + dy * dy

            var maxScore = 0f
            var splitIdx = -1

            for (i in start + 1 until end) {
                val p = points[i]
                val spatialDist = if (lenSq < 1e-6f) {
                    hypot(p.x - a.x, p.y - a.y)
                } else {
                    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
                    hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
                }
                // Preserve noticeable pressure transitions too
                val frac = (i - start).toFloat() / (end - start).toFloat()
                val expectedP = a.pressure + (b.pressure - a.pressure) * frac
                val pressureErr = kotlin.math.abs(p.pressure - expectedP) * 14f * epsilon
                val score = max(spatialDist, pressureErr)
                if (score > maxScore) {
                    maxScore = score
                    splitIdx = i
                }
            }

            if (maxScore > epsilon && splitIdx > start && splitIdx < end) {
                keep[splitIdx] = true
                stack.addLast(start to splitIdx)
                stack.addLast(splitIdx to end)
            }
        }

        val out = ArrayList<SketchPoint>(points.size)
        for (i in points.indices) {
            if (keep[i]) out.add(points[i])
        }
        return out
    }
}
