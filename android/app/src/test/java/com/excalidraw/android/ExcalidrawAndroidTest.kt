package com.excalidraw.android

import com.excalidraw.android.io.ExcalidrawCodec
import com.excalidraw.android.io.ExportEngine
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.render.HitTest
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExcalidrawAndroidTest {

    @Test
    fun nativeProjectRoundTripPreservesAllLayerMetadata() {
        val stroke = SketchElement.FreeDraw.fromWorldPoints(
            worldPoints = listOf(SketchPoint(10f, 20f, 0.2f), SketchPoint(50f, 80f, 0.9f)),
            strokeColor = 0xFF1E1E1E.toInt(),
            strokeWidth = 4f
        )
        val rect = SketchElement.Shape(
            kind = ShapeKind.RECTANGLE,
            x = 100f,
            y = 120f,
            width = 200f,
            height = 140f,
            strokeColor = 0xFF1971C2.toInt(),
            fillColor = 0xFFA5D8FF.toInt(),
            fillStyle = FillStyle.HACHURE
        )
        val arrow = SketchElement.Linear.fromEndpoints(
            startX = 0f,
            startY = 0f,
            endX = 150f,
            endY = 90f,
            isArrow = true,
            strokeColor = 0xFFE03131.toInt(),
            strokeWidth = 3f
        )
        val text = SketchElement.Text(
            x = 40f,
            y = 40f,
            width = 120f,
            height = 36f,
            text = "S Pen Layer",
            fontSize = 24f,
            strokeColor = 0xFF1E1E1E.toInt()
        )

        val doc = SketchDocument(
            title = "Architecture Sketch",
            layers = listOf(
                Layer(id = "bg", name = "Background Grid", zIndex = 0, isVisible = true, isLocked = true, opacity = 0.4f, elements = listOf(rect)),
                Layer(id = "ink", name = "Ink", zIndex = 1, isVisible = true, isLocked = false, opacity = 1.0f, elements = listOf(stroke, arrow)),
                Layer(id = "notes", name = "Hidden Notes", zIndex = 2, isVisible = false, isLocked = false, opacity = 0.75f, elements = listOf(text))
            ),
            activeLayerId = "ink"
        )

        val serialized = ExcalidrawCodec.exportNativeProject(doc)
        val restored = ExcalidrawCodec.importFromJson(serialized)

        assertEquals("Architecture Sketch", restored.title)
        assertEquals("ink", restored.activeLayerId)
        assertEquals(3, restored.layers.size)
        assertEquals("Background Grid", restored.layers[0].name)
        assertTrue(restored.layers[0].isLocked)
        assertEquals(0.4f, restored.layers[0].opacity, 0.001f)
        assertFalse(restored.layers[2].isVisible)
        assertEquals(2, restored.layers[1].elements.size)
        assertEquals("S Pen Layer", (restored.layers[2].elements.first() as SketchElement.Text).text)
    }

    @Test
    fun excalidrawExportFlattensVisibleLayersInAscendingZIndexOrder() {
        val bottomEl = SketchElement.Shape(
            id = "bottom-rect",
            kind = ShapeKind.RECTANGLE,
            x = 0f,
            y = 0f,
            width = 100f,
            height = 100f,
            strokeColor = 0xFF1E1E1E.toInt(),
            opacity = 1f
        )
        val hiddenEl = SketchElement.Shape(
            id = "hidden-ellipse",
            kind = ShapeKind.ELLIPSE,
            x = 10f,
            y = 10f,
            width = 50f,
            height = 50f,
            strokeColor = 0xFFE03131.toInt()
        )
        val topEl = SketchElement.Linear.fromEndpoints(
            startX = 0f,
            startY = 0f,
            endX = 80f,
            endY = 80f,
            isArrow = true,
            strokeColor = 0xFF2F9E44.toInt(),
            strokeWidth = 4f
        ).copy(id = "top-arrow")

        // Intentionally pass layers unsorted to verify zIndex sorting!
        val doc = SketchDocument(
            layers = listOf(
                Layer(id = "l-top", name = "Top", zIndex = 2, isVisible = true, opacity = 0.5f, elements = listOf(topEl)),
                Layer(id = "l-hidden", name = "Hidden", zIndex = 1, isVisible = false, opacity = 1f, elements = listOf(hiddenEl)),
                Layer(id = "l-bottom", name = "Bottom", zIndex = 0, isVisible = true, opacity = 0.8f, elements = listOf(bottomEl))
            ),
            activeLayerId = "l-top"
        )

        val excalidrawJson = ExcalidrawCodec.exportToExcalidrawV2(doc)
        val parsed = Json.parseToJsonElement(excalidrawJson).jsonObject
        assertEquals("excalidraw", parsed["type"]?.jsonPrimitive?.content)
        assertEquals(2, parsed["version"]?.jsonPrimitive?.int)

        val elements = parsed["elements"]!!.jsonArray
        assertEquals(2, elements.size)
        // Bottom zIndex=0 must appear before Top zIndex=2; hidden layer excluded
        assertEquals("bottom-rect", elements[0].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals(80, elements[0].jsonObject["opacity"]?.jsonPrimitive?.int)
        assertEquals("top-arrow", elements[1].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals(50, elements[1].jsonObject["opacity"]?.jsonPrimitive?.int)
        assertEquals("arrow", elements[1].jsonObject["endArrowhead"]?.jsonPrimitive?.content)

        // Verify standard .excalidraw re-import works cleanly
        val reimported = ExcalidrawCodec.importFromJson(excalidrawJson)
        assertEquals(1, reimported.layers.size)
        assertEquals(2, reimported.layers.first().elements.size)
    }

    @Test
    fun svgExportSkipsHiddenLayersAndPreservesZOrderGroups() {
        val el1 = SketchElement.Shape(
            id = "e1",
            kind = ShapeKind.RECTANGLE,
            x = 0f,
            y = 0f,
            width = 60f,
            height = 40f,
            strokeColor = 0xFF1E1E1E.toInt()
        )
        val el2 = SketchElement.Text(
            id = "e2",
            x = 10f,
            y = 10f,
            width = 80f,
            height = 30f,
            text = "A & B <tag>",
            strokeColor = 0xFF1971C2.toInt()
        )
        val doc = SketchDocument(
            layers = listOf(
                Layer(id = "l2", name = "Overlay", zIndex = 1, isVisible = true, opacity = 0.6f, elements = listOf(el2)),
                Layer(id = "l1", name = "Base", zIndex = 0, isVisible = true, opacity = 1f, elements = listOf(el1)),
                Layer(id = "l3", name = "Secret", zIndex = 2, isVisible = false, opacity = 1f, elements = listOf(el1))
            ),
            activeLayerId = "l2"
        )

        val svg = ExportEngine.exportToSvg(doc)
        assertTrue(svg.contains("id=\"layer-l1\""))
        assertTrue(svg.contains("id=\"layer-l2\""))
        assertFalse(svg.contains("id=\"layer-l3\""))
        assertTrue(svg.indexOf("id=\"layer-l1\"") < svg.indexOf("id=\"layer-l2\""))
        assertTrue(svg.contains("A &amp; B &lt;tag&gt;"))
    }

    @Test
    fun viewModelLayerReorderLockAndUndoWork() {
        val vm = SketchViewModel()
        val baseId = vm.uiState.value.document.activeLayerId
        vm.addLayer()
        val secondId = vm.uiState.value.document.activeLayerId
        assertEquals(2, vm.uiState.value.document.layers.size)
        assertEquals(1, vm.uiState.value.document.sortedLayers.last().zIndex)
        assertEquals(secondId, vm.uiState.value.document.sortedLayers.last().id)

        // Reorder top-most (display index 0) down to display index 1
        vm.reorderLayersDisplayOrder(0, 1)
        assertEquals(baseId, vm.uiState.value.document.sortedLayers.last().id)

        // Lock active layer -> adding element should be ignored
        vm.toggleLayerLock(secondId)
        vm.selectLayer(secondId)
        val stroke = SketchElement.FreeDraw.fromWorldPoints(
            listOf(SketchPoint(0f, 0f), SketchPoint(20f, 20f)),
            strokeColor = 0xFF1E1E1E.toInt(),
            strokeWidth = 4f
        )
        vm.addElementToActiveLayer(stroke)
        assertEquals(0, vm.uiState.value.document.activeLayer.elements.size)

        // Unlock -> adding element succeeds, then Undo removes it
        vm.toggleLayerLock(secondId)
        vm.addElementToActiveLayer(stroke)
        assertEquals(1, vm.uiState.value.document.activeLayer.elements.size)
        vm.undo()
        assertEquals(0, vm.uiState.value.document.activeLayer.elements.size)
        vm.redo()
        assertEquals(1, vm.uiState.value.document.activeLayer.elements.size)
    }

    @Test
    fun sweptHitTestCatchesFastEraserAcrossThinStroke() {
        val horizontalStroke = SketchElement.FreeDraw.fromWorldPoints(
            listOf(SketchPoint(0f, 50f), SketchPoint(100f, 50f)),
            strokeColor = 0xFF1E1E1E.toInt(),
            strokeWidth = 2f
        )
        // Fast vertical swipe crossing y=50 from y=0 to y=100
        assertTrue(HitTest.strokeIntersectsElement(horizontalStroke, 50f, 0f, 50f, 100f, 8f))
        // Swipe far away misses
        assertFalse(HitTest.strokeIntersectsElement(horizontalStroke, 50f, 0f, 50f, 20f, 8f))
    }
}
