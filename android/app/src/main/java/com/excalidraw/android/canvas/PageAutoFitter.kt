package com.excalidraw.android.canvas

import com.excalidraw.android.model.Bounds
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin auto-fit engine for Page Mode (JVM unit-testable):
 * Automatically shrinks and nudges overflowing handwritten lines (FreeDraw stroke groups),
 * typed Text, and resized-page content so everything stays neatly inside [pageWidth] x [pageHeight].
 */
object PageAutoFitter {

    const val DEFAULT_PAGE_PADDING = 16f

    fun fitNewElementIntoPage(
        existingElements: List<SketchElement>,
        newElement: SketchElement,
        pageWidth: Float,
        pageHeight: Float,
        padding: Float = DEFAULT_PAGE_PADDING
    ): List<SketchElement> {
        val safeLeft = padding
        val safeTop = padding
        val safeRight = max(safeLeft + 40f, pageWidth - padding)
        val safeBottom = max(safeTop + 40f, pageHeight - padding)

        val nb = newElement.boundingBox()
        if (nb.left >= safeLeft && nb.right <= safeRight && nb.top >= safeTop && nb.bottom <= safeBottom) {
            return existingElements + newElement
        }

        return when (newElement) {
            is SketchElement.FreeDraw -> fitOverflowingFreeDrawLine(
                existingElements = existingElements,
                newStroke = newElement,
                safeLeft = safeLeft,
                safeTop = safeTop,
                safeRight = safeRight,
                safeBottom = safeBottom
            )

            is SketchElement.Text -> {
                val fitted = fitTextIntoRect(newElement, safeLeft, safeTop, safeRight, safeBottom)
                existingElements + fitted
            }

            else -> {
                val fitted = fitSingleElementIntoRect(newElement, safeLeft, safeTop, safeRight, safeBottom)
                existingElements + fitted
            }
        }
    }

    /**
     * Scales down all elements on a page proportionally when the user narrows/shortens the page
     * via Page Size settings and existing content overflows the new page dimensions.
     */
    fun fitAllElementsIntoPage(
        elements: List<SketchElement>,
        pageWidth: Float,
        pageHeight: Float,
        padding: Float = DEFAULT_PAGE_PADDING
    ): List<SketchElement> {
        if (elements.isEmpty()) return elements
        val safeLeft = padding
        val safeTop = padding
        val safeRight = max(safeLeft + 40f, pageWidth - padding)
        val safeBottom = max(safeTop + 40f, pageHeight - padding)

        var union = elements.first().boundingBox()
        for (i in 1 until elements.size) {
            union = union.union(elements[i].boundingBox())
        }
        if (union.left >= safeLeft && union.right <= safeRight && union.top >= safeTop && union.bottom <= safeBottom) {
            return elements
        }

        val availW = safeRight - safeLeft
        val availH = safeBottom - safeTop
        val uW = max(1f, union.width)
        val uH = max(1f, union.height)
        val scale = min(1f, min(availW / uW, availH / uH)).coerceIn(0.15f, 1f)
        val scaledW = uW * scale
        val scaledH = uH * scale
        val targetLeft = union.left.coerceIn(safeLeft, max(safeLeft, safeRight - scaledW))
        val targetTop = union.top.coerceIn(safeTop, max(safeTop, safeBottom - scaledH))

        return elements.map { el ->
            transformElement(el, union.left, union.top, targetLeft, targetTop, scale)
        }
    }

    private fun fitOverflowingFreeDrawLine(
        existingElements: List<SketchElement>,
        newStroke: SketchElement.FreeDraw,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): List<SketchElement> {
        val all = existingElements + newStroke
        val newIdx = all.lastIndex
        val groupIndices = LinkedHashSet<Int>()
        groupIndices.add(newIdx)

        var groupBounds = newStroke.boundingBox()
        var grew = true
        while (grew) {
            grew = false
            val gH = max(32f, groupBounds.height)
            val gCenterY = (groupBounds.top + groupBounds.bottom) * 0.5f
            val vMargin = max(24f, gH * 0.55f)
            val hMargin = max(96f, gH * 1.9f)

            for (i in 0 until newIdx) {
                if (i in groupIndices) continue
                val candidate = all[i] as? SketchElement.FreeDraw ?: continue
                val cb = candidate.boundingBox()
                val cCenterY = (cb.top + cb.bottom) * 0.5f

                val sameRow = cb.bottom >= groupBounds.top - vMargin &&
                    cb.top <= groupBounds.bottom + vMargin &&
                    abs(cCenterY - gCenterY) <= max(46f, gH * 0.85f)
                val horizAdjacent = cb.left <= groupBounds.right + hMargin &&
                    cb.right >= groupBounds.left - hMargin

                if (sameRow && horizAdjacent) {
                    groupIndices.add(i)
                    groupBounds = groupBounds.union(cb)
                    grew = true
                }
            }
        }

        val availW = safeRight - safeLeft
        val availH = safeBottom - safeTop
        val gL = groupBounds.left
        val gT = groupBounds.top
        val gR = groupBounds.right
        val gB = groupBounds.bottom
        val gW = max(1f, gR - gL)
        val gH = max(1f, gB - gT)
        val gCenterY = (gT + gB) * 0.5f

        val targetLeft: Float
        val scaleX: Float
        if (gL >= safeLeft && gL < safeRight - 60f && gR > safeRight) {
            val roomRight = safeRight - gL
            if (roomRight >= availW * 0.52f) {
                // Started on the left/middle of the page: anchor left edge & shrink line cleanly into page
                targetLeft = gL
                scaleX = min(1f, roomRight / gW)
            } else {
                // Started near the right margin: pull left moderately & scale so letters don't get crushed
                val desiredWidth = min(gW, availW * 0.72f)
                targetLeft = max(safeLeft, safeRight - desiredWidth)
                scaleX = min(1f, (safeRight - targetLeft) / gW)
            }
        } else {
            scaleX = min(1f, availW / gW)
            targetLeft = gL.coerceIn(safeLeft, max(safeLeft, safeRight - gW * scaleX))
        }

        val scaleY = min(1f, availH / gH)
        val scale = min(scaleX, scaleY).coerceIn(0.18f, 1f)
        val scaledW = gW * scale
        val scaledH = gH * scale
        val finalLeft = targetLeft.coerceIn(safeLeft, max(safeLeft, safeRight - scaledW))
        val finalTop = (gCenterY - scaledH * 0.5f).coerceIn(safeTop, max(safeTop, safeBottom - scaledH))

        return all.mapIndexed { idx, el ->
            if (idx in groupIndices && el is SketchElement.FreeDraw) {
                transformFreeDraw(el, gL, gT, finalLeft, finalTop, scale)
            } else {
                el
            }
        }
    }

    private fun fitTextIntoRect(
        text: SketchElement.Text,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): SketchElement.Text {
        val availW = safeRight - safeLeft
        val availH = safeBottom - safeTop
        val b = text.boundingBox()
        val w = max(1f, b.width)
        val h = max(1f, b.height)

        val targetLeft: Float
        val scaleX: Float
        if (text.x >= safeLeft && text.x < safeRight - 60f && b.right > safeRight) {
            val roomRight = safeRight - text.x
            if (roomRight >= availW * 0.52f) {
                targetLeft = text.x
                scaleX = min(1f, roomRight / w)
            } else {
                val desiredWidth = min(w, availW * 0.75f)
                targetLeft = max(safeLeft, safeRight - desiredWidth)
                scaleX = min(1f, (safeRight - targetLeft) / w)
            }
        } else {
            scaleX = min(1f, availW / w)
            targetLeft = text.x.coerceIn(safeLeft, max(safeLeft, safeRight - w * scaleX))
        }

        val scaleY = min(1f, availH / h)
        val scale = min(scaleX, scaleY).coerceIn(0.25f, 1f)
        val newW = text.width * scale
        val newH = text.height * scale
        val newFontSize = (text.fontSize * scale).coerceIn(10f, 120f)
        val finalLeft = targetLeft.coerceIn(safeLeft, max(safeLeft, safeRight - newW))
        val finalTop = text.y.coerceIn(safeTop, max(safeTop, safeBottom - newH))

        return text.copy(
            x = finalLeft,
            y = finalTop,
            width = newW,
            height = newH,
            fontSize = newFontSize
        )
    }

    private fun fitSingleElementIntoRect(
        el: SketchElement,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): SketchElement {
        val b = el.boundingBox()
        val availW = safeRight - safeLeft
        val availH = safeBottom - safeTop
        val w = max(1f, b.width)
        val h = max(1f, b.height)
        val scale = min(1f, min(availW / w, availH / h)).coerceIn(0.18f, 1f)
        val scaledW = w * scale
        val scaledH = h * scale
        val targetLeft = b.left.coerceIn(safeLeft, max(safeLeft, safeRight - scaledW))
        val targetTop = b.top.coerceIn(safeTop, max(safeTop, safeBottom - scaledH))
        return transformElement(el, b.left, b.top, targetLeft, targetTop, scale)
    }

    private fun transformFreeDraw(
        stroke: SketchElement.FreeDraw,
        srcOriginX: Float,
        srcOriginY: Float,
        dstOriginX: Float,
        dstOriginY: Float,
        scale: Float
    ): SketchElement.FreeDraw {
        if (stroke.points.isEmpty()) return stroke
        val newOriginX = dstOriginX + (stroke.x - srcOriginX) * scale
        val newOriginY = dstOriginY + (stroke.y - srcOriginY) * scale
        val scaledPts = stroke.points.map { pt ->
            SketchPoint(pt.x * scale, pt.y * scale, pt.pressure)
        }
        return stroke.copy(
            x = newOriginX,
            y = newOriginY,
            width = max(1f, stroke.width * scale),
            height = max(1f, stroke.height * scale),
            points = scaledPts,
            strokeWidth = max(1.2f, stroke.strokeWidth * scale)
        )
    }

    private fun transformElement(
        el: SketchElement,
        srcOriginX: Float,
        srcOriginY: Float,
        dstOriginX: Float,
        dstOriginY: Float,
        scale: Float
    ): SketchElement = when (el) {
        is SketchElement.FreeDraw -> transformFreeDraw(el, srcOriginX, srcOriginY, dstOriginX, dstOriginY, scale)

        is SketchElement.Text -> el.copy(
            x = dstOriginX + (el.x - srcOriginX) * scale,
            y = dstOriginY + (el.y - srcOriginY) * scale,
            width = max(16f, el.width * scale),
            height = max(16f, el.height * scale),
            fontSize = (el.fontSize * scale).coerceIn(10f, 120f)
        )

        is SketchElement.Shape -> {
            val norm = el.normalized()
            norm.copy(
                x = dstOriginX + (norm.x - srcOriginX) * scale,
                y = dstOriginY + (norm.y - srcOriginY) * scale,
                width = max(8f, norm.width * scale),
                height = max(8f, norm.height * scale),
                strokeWidth = max(1.2f, norm.strokeWidth * scale)
            )
        }

        is SketchElement.Linear -> el.copy(
            x = dstOriginX + (el.x - srcOriginX) * scale,
            y = dstOriginY + (el.y - srcOriginY) * scale,
            width = el.width * scale,
            height = el.height * scale,
            points = el.points.map { SketchPoint(it.x * scale, it.y * scale, it.pressure) },
            strokeWidth = max(1.2f, el.strokeWidth * scale)
        )

        is SketchElement.Image -> el.copy(
            x = dstOriginX + (el.x - srcOriginX) * scale,
            y = dstOriginY + (el.y - srcOriginY) * scale,
            width = max(32f, el.width * scale),
            height = max(32f, el.height * scale)
        )
    }
}
