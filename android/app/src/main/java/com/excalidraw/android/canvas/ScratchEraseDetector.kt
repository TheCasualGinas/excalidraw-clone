package com.excalidraw.android.canvas

import com.excalidraw.android.model.Bounds
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.TextFontStyle
import com.excalidraw.android.render.HitTest
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Result of a Notes-style scratch-to-erase scribble gesture.
 * - [eraseIds]: elements completely covered by the scribble and removed.
 * - [updatedTexts]: multi-word [SketchElement.Text] elements where only specific scratched words
 *   were removed while keeping the untouched words on the line.
 */
data class ScratchEraseOutcome(
    val eraseIds: Set<String> = emptySet(),
    val updatedTexts: List<SketchElement.Text> = emptyList()
) {
    val hasChanges: Boolean get() = eraseIds.isNotEmpty() || updatedTexts.isNotEmpty()
}

/**
 * Pure-Kotlin detector for Apple Notes / Samsung Notes-style "scratch-out to erase"
 * (gạch xóa che chữ / nét vẽ) using the regular Pen tool.
 *
 * Designed to avoid false positives on normal cursive writing (`m`, `w`, `s`, `8`, `z`)
 * by requiring:
 * 1. Dense back-and-forth zig-zag reversals (>= 4 sharp turns > ~107°, or >= 3 turns with high ink density).
 * 2. Direct overlap over existing elements on the active layer (scribbling on blank canvas never triggers).
 */
object ScratchEraseDetector {

    fun detect(
        worldPoints: List<SketchPoint>,
        elements: List<SketchElement>,
        measureText: (String, Float, TextFontStyle) -> Pair<Float, Float> = { t, size, _ ->
            max(t.length * size * 0.56f, 12f) to (size * 1.25f)
        }
    ): ScratchEraseOutcome {
        if (worldPoints.size < 8 || elements.isEmpty()) return ScratchEraseOutcome()

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var totalLen = 0f

        for (i in worldPoints.indices) {
            val pt = worldPoints[i]
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
            if (i > 0) {
                val prev = worldPoints[i - 1]
                totalLen += hypot(pt.x - prev.x, pt.y - prev.y)
            }
        }

        val bw = maxX - minX
        val bh = maxY - minY
        val diag = hypot(bw, bh)
        if (diag < 20f) return ScratchEraseOutcome()

        val density = totalLen / diag
        if (density < 2.15f) return ScratchEraseOutcome()

        // Simplify into directional legs so tiny hand tremor doesn't count as reversals
        val minStep = max(8f, min(22f, diag * 0.075f))
        val simplified = ArrayList<SketchPoint>(32)
        simplified.add(worldPoints.first())
        var anchor = worldPoints.first()
        for (i in 1 until worldPoints.size) {
            val pt = worldPoints[i]
            if (hypot(pt.x - anchor.x, pt.y - anchor.y) >= minStep) {
                simplified.add(pt)
                anchor = pt
            }
        }
        val lastPt = worldPoints.last()
        if (hypot(lastPt.x - anchor.x, lastPt.y - anchor.y) >= minStep * 0.4f) {
            simplified.add(lastPt)
        }
        if (simplified.size < 5) return ScratchEraseOutcome()

        var sharpReversals = 0
        for (i in 1 until simplified.size - 1) {
            val p0 = simplified[i - 1]
            val p1 = simplified[i]
            val p2 = simplified[i + 1]
            val v1x = p1.x - p0.x
            val v1y = p1.y - p0.y
            val v2x = p2.x - p1.x
            val v2y = p2.y - p1.y
            val len1 = hypot(v1x, v1y)
            val len2 = hypot(v2x, v2y)
            if (len1 < 1e-3f || len2 < 1e-3f) continue
            val dot = (v1x * v2x + v1y * v2y) / (len1 * len2)
            // Turn angle > ~107 degrees counts as a back-and-forth scratch reversal
            if (dot < -0.30f) {
                sharpReversals++
            }
        }

        val isScratchGesture = sharpReversals >= 4 || (sharpReversals >= 3 && density >= 2.65f)
        if (!isScratchGesture) return ScratchEraseOutcome()

        val scribbleBounds = Bounds(minX, minY, maxX, maxY)
        val radius = max(10f, min(24f, diag * 0.06f))
        val expandedScribble = scribbleBounds.expanded(radius)

        val eraseIds = LinkedHashSet<String>()
        val updatedTexts = ArrayList<SketchElement.Text>()

        for (el in elements) {
            val elBounds = el.boundingBox()
            if (elBounds.right < expandedScribble.left || elBounds.left > expandedScribble.right ||
                elBounds.bottom < expandedScribble.top || elBounds.top > expandedScribble.bottom
            ) {
                continue
            }

            var hitLegs = 0
            for (i in 0 until simplified.size - 1) {
                val a = simplified[i]
                val b = simplified[i + 1]
                if (HitTest.strokeIntersectsElement(el, a.x, a.y, b.x, b.y, radius)) {
                    hitLegs++
                }
            }

            val elCenterX = (elBounds.left + elBounds.right) * 0.5f
            val elCenterY = (elBounds.top + elBounds.bottom) * 0.5f
            val centerInside = scribbleBounds.contains(elCenterX, elCenterY, radius * 0.5f)

            when (el) {
                is SketchElement.Image -> {
                    // Protect large background/reference photos when scratching small notes on top
                    val coversSubstantially = bw >= elBounds.width * 0.28f && bh >= elBounds.height * 0.28f
                    if (hitLegs >= 3 && coversSubstantially) {
                        eraseIds.add(el.id)
                    }
                }

                is SketchElement.Text -> {
                    if (hitLegs >= 2 || (hitLegs >= 1 && centerInside)) {
                        val partial = eraseScratchedWordsFromText(el, scribbleBounds, measureText)
                        if (partial == null) {
                            eraseIds.add(el.id)
                        } else if (partial.text != el.text) {
                            updatedTexts.add(partial)
                        }
                    }
                }

                is SketchElement.FreeDraw,
                is SketchElement.Shape,
                is SketchElement.Linear -> {
                    val isSmallContained = centerInside && max(elBounds.width, elBounds.height) <= diag * 1.2f
                    if (hitLegs >= 2 || (hitLegs >= 1 && isSmallContained)) {
                        eraseIds.add(el.id)
                    }
                }
            }
        }

        return ScratchEraseOutcome(eraseIds = eraseIds, updatedTexts = updatedTexts)
    }

    /**
     * Erases only the words overlapped by [scribbleBounds] in a multi-word [SketchElement.Text].
     * Returns null if ALL words in the text were scratched out (meaning the whole element should be deleted),
     * returns the updated [SketchElement.Text] if only a subset of words were scratched out,
     * or returns the unchanged [element] if no word overlapped enough.
     */
    private fun eraseScratchedWordsFromText(
        element: SketchElement.Text,
        scribbleBounds: Bounds,
        measureText: (String, Float, TextFontStyle) -> Pair<Float, Float>
    ): SketchElement.Text? {
        val lines = element.text.split("\n")
        val totalWords = lines.sumOf { line -> line.trim().split(Regex("\\s+")).count { it.isNotEmpty() } }
        if (totalWords <= 1) return null

        val lineHeight = element.fontSize * 1.25f
        val survivingLines = ArrayList<String>(lines.size)
        var anyWordErased = false
        var firstSurvivingWordOffsetX: Float? = null

        for (lineIdx in lines.indices) {
            val line = lines[lineIdx]
            val lineTop = element.y + lineIdx * lineHeight
            val lineBottom = lineTop + lineHeight
            val lineOverlapsY = scribbleBounds.bottom >= lineTop - 4f && scribbleBounds.top <= lineBottom + 4f

            if (!lineOverlapsY) {
                survivingLines.add(line)
                if (firstSurvivingWordOffsetX == null && line.isNotBlank()) {
                    firstSurvivingWordOffsetX = 0f
                }
                continue
            }

            val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue

            val kept = ArrayList<String>(words.size)
            val prefixBuilder = StringBuilder()

            for (wIdx in words.indices) {
                val word = words[wIdx]
                val prefixStr = prefixBuilder.toString()
                val wordStartRelX = if (prefixStr.isEmpty()) {
                    0f
                } else {
                    measureText(prefixStr, element.fontSize, element.fontStyle).first
                }
                val withWordStr = prefixStr + word
                val wordEndRelX = measureText(withWordStr, element.fontSize, element.fontStyle).first
                prefixBuilder.append(word)
                if (wIdx < words.lastIndex) prefixBuilder.append(' ')

                val wordLeft = element.x + wordStartRelX
                val wordRight = element.x + wordEndRelX
                val wordW = max(1f, wordRight - wordLeft)
                val overlap = min(wordRight, scribbleBounds.right + 4f) - max(wordLeft, scribbleBounds.left - 4f)
                val isScratched = overlap >= wordW * 0.35f

                if (isScratched) {
                    anyWordErased = true
                } else {
                    if (firstSurvivingWordOffsetX == null && lines.size == 1) {
                        firstSurvivingWordOffsetX = wordStartRelX
                    }
                    kept.add(word)
                }
            }

            if (kept.isNotEmpty()) {
                survivingLines.add(kept.joinToString(" "))
            }
        }

        if (!anyWordErased) {
            // Scribble hit the element's bounds but didn't cleanly isolate a single word -> delete whole element
            return null
        }
        val newText = survivingLines.joinToString("\n").trim()
        if (newText.isEmpty()) return null

        val (newW, newH) = measureText(newText, element.fontSize, element.fontStyle)
        val nextX = if (lines.size == 1 && firstSurvivingWordOffsetX != null && firstSurvivingWordOffsetX > 0f) {
            element.x + firstSurvivingWordOffsetX
        } else {
            element.x
        }
        return element.copy(
            x = nextX,
            text = newText,
            width = newW,
            height = newH
        )
    }
}
