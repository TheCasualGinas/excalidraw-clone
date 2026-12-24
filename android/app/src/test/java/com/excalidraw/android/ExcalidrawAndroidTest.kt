package com.excalidraw.android

import com.excalidraw.android.io.AppUpdater
import com.excalidraw.android.io.ExcalidrawCodec
import com.excalidraw.android.io.ExportEngine
import com.excalidraw.android.model.CanvasMode
import com.excalidraw.android.model.CanvasPattern
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.FingerGestureAction
import com.excalidraw.android.model.GestureSettings
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.ThemePreference
import com.excalidraw.android.render.HitTest
import com.excalidraw.android.spen.ShizukuSPenManager
import com.excalidraw.android.viewmodel.PendingImageImport
import com.excalidraw.android.viewmodel.SketchViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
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
    fun nativeProjectRoundTripPreservesAllLayerMetadataAndCanvasMode() {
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
            canvasMode = CanvasMode.PAGE,
            canvasPattern = CanvasPattern.LINES,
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
        assertEquals(CanvasMode.PAGE, restored.canvasMode)
        assertEquals(CanvasPattern.LINES, restored.canvasPattern)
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
        assertEquals("bottom-rect", elements[0].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals(80, elements[0].jsonObject["opacity"]?.jsonPrimitive?.int)
        assertEquals("top-arrow", elements[1].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals(50, elements[1].jsonObject["opacity"]?.jsonPrimitive?.int)
        assertEquals("arrow", elements[1].jsonObject["endArrowhead"]?.jsonPrimitive?.content)

        val reimported = ExcalidrawCodec.importFromJson(excalidrawJson)
        assertEquals(1, reimported.layers.size)
        assertEquals(2, reimported.layers.first().elements.size)
    }

    @Test
    fun pageModeAllowsLinesAndInfiniteModeExcludesLines() {
        val pagePatterns = CanvasPattern.availableFor(CanvasMode.PAGE)
        assertEquals(
            listOf(CanvasPattern.DOTTED, CanvasPattern.LINES, CanvasPattern.SQUARE, CanvasPattern.BLANK),
            pagePatterns
        )

        val infinitePatterns = CanvasPattern.availableFor(CanvasMode.INFINITE)
        assertEquals(
            listOf(CanvasPattern.DOTTED, CanvasPattern.SQUARE, CanvasPattern.BLANK),
            infinitePatterns
        )
        assertFalse(infinitePatterns.contains(CanvasPattern.LINES))

        // Switching from PAGE + LINES to INFINITE must coerce LINES -> DOTTED
        val vm = SketchViewModel()
        vm.setCanvasMode(CanvasMode.PAGE)
        vm.setCanvasPattern(CanvasPattern.LINES)
        assertEquals(CanvasMode.PAGE, vm.uiState.value.document.canvasMode)
        assertEquals(CanvasPattern.LINES, vm.uiState.value.document.effectivePattern)

        vm.setCanvasMode(CanvasMode.INFINITE)
        assertEquals(CanvasMode.INFINITE, vm.uiState.value.document.canvasMode)
        assertEquals(CanvasPattern.DOTTED, vm.uiState.value.document.effectivePattern)

        // Setting LINES while in INFINITE is coerced cleanly
        vm.setCanvasPattern(CanvasPattern.LINES)
        assertEquals(CanvasPattern.DOTTED, vm.uiState.value.document.effectivePattern)
    }

    @Test
    fun insertImageIntoNewOrActiveLayerWithOpacityAndExcalidrawFilesRoundTrip() {
        val vm = SketchViewModel()
        val fakeBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
        vm.stageImageImport(PendingImageImport(fakeBase64, "image/png", 400, 300))
        vm.confirmInsertImage(
            createNewLayer = true,
            layerOpacity = 0.5f,
            worldCenterX = 200f,
            worldCenterY = 200f
        )

        val doc = vm.uiState.value.document
        assertEquals(2, doc.layers.size)
        val imgLayer = doc.activeLayer
        assertEquals("Ảnh 1", imgLayer.name)
        assertEquals(0.5f, imgLayer.opacity, 0.001f)
        assertEquals(1, imgLayer.elements.size)
        val imgEl = imgLayer.elements.first() as SketchElement.Image
        assertEquals("image/png", imgEl.mimeType)

        // Verify resizing image updates dimensions cleanly
        vm.resizeElementInActiveLayer(imgEl.id, 300f, 225f)
        val resized = vm.uiState.value.document.activeLayer.elements.first() as SketchElement.Image
        assertEquals(300f, resized.width, 0.01f)
        assertEquals(225f, resized.height, 0.01f)

        // Verify .excalidraw v2 export includes `files` map and re-imports cleanly
        val exported = ExcalidrawCodec.exportToExcalidrawV2(vm.uiState.value.document)
        val parsed = Json.parseToJsonElement(exported).jsonObject
        assertTrue(parsed["files"]!!.jsonObject.containsKey(imgEl.id))
        val reimported = ExcalidrawCodec.importFromJson(exported)
        val importedImg = reimported.layers.first().elements.first() as SketchElement.Image
        assertEquals(fakeBase64, importedImg.imageDataBase64)

        // Verify SVG export embeds image data URI
        val svg = ExportEngine.exportToSvg(vm.uiState.value.document)
        assertTrue(svg.contains("href=\"data:image/png;base64,$fakeBase64\""))
    }

    @Test
    fun appUpdaterSemanticVersionComparisonWorks() {
        assertTrue(AppUpdater.isNewerVersion("v0.2.0", "0.1.0-alpha"))
        assertTrue(AppUpdater.isNewerVersion("v0.2.0", "0.2.0-alpha"))
        assertTrue(AppUpdater.isNewerVersion("v0.2.1", "0.2.0"))
        assertTrue(AppUpdater.isNewerVersion("v1.0.0", "0.9.9"))
        assertFalse(AppUpdater.isNewerVersion("v0.2.0", "0.2.0"))
        assertFalse(AppUpdater.isNewerVersion("v0.1.9", "0.2.0"))
        assertFalse(AppUpdater.isNewerVersion("v0.2.0-alpha", "0.2.0"))
    }

    @Test
    fun svgExportSkipsHiddenLayersAndPreservesPagePatternAndZOrderGroups() {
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
            canvasMode = CanvasMode.PAGE,
            canvasPattern = CanvasPattern.LINES,
            layers = listOf(
                Layer(id = "l2", name = "Overlay", zIndex = 1, isVisible = true, opacity = 0.6f, elements = listOf(el2)),
                Layer(id = "l1", name = "Base", zIndex = 0, isVisible = true, opacity = 1f, elements = listOf(el1)),
                Layer(id = "l3", name = "Secret", zIndex = 2, isVisible = false, opacity = 1f, elements = listOf(el1))
            ),
            activeLayerId = "l2"
        )

        val svg = ExportEngine.exportToSvg(doc)
        assertTrue(svg.contains("id=\"page-pattern-lines\""))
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

        vm.reorderLayersDisplayOrder(0, 1)
        assertEquals(baseId, vm.uiState.value.document.sortedLayers.last().id)

        vm.toggleLayerLock(secondId)
        vm.selectLayer(secondId)
        val stroke = SketchElement.FreeDraw.fromWorldPoints(
            listOf(SketchPoint(0f, 0f), SketchPoint(20f, 20f)),
            strokeColor = 0xFF1E1E1E.toInt(),
            strokeWidth = 4f
        )
        vm.addElementToActiveLayer(stroke)
        assertEquals(0, vm.uiState.value.document.activeLayer.elements.size)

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
        assertTrue(HitTest.strokeIntersectsElement(horizontalStroke, 50f, 0f, 50f, 100f, 8f))
        assertFalse(HitTest.strokeIntersectsElement(horizontalStroke, 50f, 0f, 50f, 20f, 8f))
    }

    @Test
    fun pageModeDefaultsToTenPagesAndKeepsPagesIndependent() {
        val doc = SketchDocument.createNew(
            title = "Notebook",
            canvasMode = CanvasMode.PAGE,
            isDarkTheme = false
        )
        assertEquals(SketchDocument.DEFAULT_PAGE_MODE_COUNT, doc.pageCount)
        assertEquals(10, doc.pageCount)
        assertEquals(0, doc.currentPageIndex)

        val vm = SketchViewModel()
        vm.openDocumentInEditor(doc)
        val strokeP1 = SketchElement.FreeDraw.fromWorldPoints(
            listOf(SketchPoint(10f, 10f), SketchPoint(40f, 40f)),
            strokeColor = 0xFF1E1E1E.toInt(),
            strokeWidth = 4f
        )
        vm.addElementToActiveLayer(strokeP1)
        assertEquals(1, vm.uiState.value.document.activeLayer.elements.size)

        // Move to page 2 -> should be empty
        vm.nextPage()
        assertEquals(1, vm.uiState.value.document.currentPageIndex)
        assertEquals(0, vm.uiState.value.document.activeLayer.elements.size)

        // Add page 11
        vm.addPage()
        assertEquals(11, vm.uiState.value.document.pageCount)
        assertEquals(10, vm.uiState.value.document.currentPageIndex)

        // Return to page 1 -> stroke still intact
        vm.goToPage(0)
        assertEquals(1, vm.uiState.value.document.activeLayer.elements.size)

        // Round-trip through native project JSON preserves all 11 pages
        val serialized = ExcalidrawCodec.exportNativeProject(vm.uiState.value.document)
        val restored = ExcalidrawCodec.importFromJson(serialized)
        assertEquals(11, restored.pageCount)
        assertEquals(1, restored.pages[0].layers.first().elements.size)
        assertEquals(0, restored.pages[1].layers.first().elements.size)
    }

    @Test
    fun triangleShapeSupportsHitTestExcalidrawV2AndSvgExport() {
        val tri = SketchElement.Shape(
            id = "tri-1",
            kind = ShapeKind.TRIANGLE,
            x = 0f,
            y = 0f,
            width = 100f,
            height = 100f,
            strokeColor = 0xFF1E1E1E.toInt(),
            fillColor = 0xFFA5D8FF.toInt(),
            fillStyle = FillStyle.SOLID
        )
        // Center of filled triangle (50, 60) is inside; top-left corner (5, 5) is outside
        assertTrue(HitTest.hitTestElement(tri, 50f, 60f, 2f))
        assertFalse(HitTest.hitTestElement(tri, 5f, 5f, 2f))

        val doc = SketchDocument(
            layers = listOf(Layer(id = "l1", name = "Layer 1", zIndex = 0, elements = listOf(tri))),
            activeLayerId = "l1"
        )
        val v2Json = ExcalidrawCodec.exportToExcalidrawV2(doc)
        val parsed = Json.parseToJsonElement(v2Json).jsonObject
        val el = parsed["elements"]!!.jsonArray.first().jsonObject
        assertEquals("line", el["type"]?.jsonPrimitive?.content)
        assertTrue(el["polygon"]?.jsonPrimitive?.boolean == true)
        assertEquals(4, el["points"]!!.jsonArray.size)

        val svg = ExportEngine.exportToSvg(doc)
        assertTrue(svg.contains("<polygon "))
    }

    @Test
    fun systemThemePreferenceSyncsDarkModeAndDefaultStrokeColor() {
        val vm = SketchViewModel()
        assertEquals(ThemePreference.SYSTEM, vm.uiState.value.themePreference)

        vm.updateSystemDarkTheme(true)
        assertTrue(vm.uiState.value.effectiveDarkTheme)
        assertEquals(0xFFF8F9FA.toInt(), vm.uiState.value.strokeColor)

        vm.updateSystemDarkTheme(false)
        assertFalse(vm.uiState.value.effectiveDarkTheme)
        assertEquals(0xFF1E1E1E.toInt(), vm.uiState.value.strokeColor)

        // Manual override ignores system dark mode changes
        vm.setThemePreference(ThemePreference.DARK)
        assertTrue(vm.uiState.value.effectiveDarkTheme)
        vm.updateSystemDarkTheme(false)
        assertTrue(vm.uiState.value.effectiveDarkTheme)
    }

    @Test
    fun gestureSettingsDefaultToStylusPriorityPanUndoRedo() {
        val defaults = GestureSettings()
        assertTrue(defaults.stylusPriority)
        assertEquals(FingerGestureAction.PAN, defaults.oneFingerDrag)
        assertEquals(FingerGestureAction.UNDO, defaults.twoFingerTap)
        assertEquals(FingerGestureAction.REDO, defaults.threeFingerTap)

        val vm = SketchViewModel()
        vm.updateGestureSettings(defaults.copy(oneFingerDrag = FingerGestureAction.DRAW))
        assertEquals(FingerGestureAction.DRAW, vm.uiState.value.gestureSettings.oneFingerDrag)
    }

    @Test
    fun shizukuSPenDetachParserHandlesNormalAndInvertedPolarity() {
        assertTrue(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SW_PEN_INSERTED", "00000000", invertPolarity = false))
        assertFalse(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SW_PEN_INSERTED", "00000001", invertPolarity = false))
        assertTrue(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SW_PEN_INSERTED", "UP", invertPolarity = false))
        assertFalse(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SW_PEN_INSERTED", "DOWN", invertPolarity = false))
        assertTrue(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SW_PEN_INSERTED", "00000001", invertPolarity = true))
        assertFalse(com.excalidraw.android.spen.SPenEventParser.isPenDetached("SYN_REPORT", "00000000", invertPolarity = false))
    }
}
