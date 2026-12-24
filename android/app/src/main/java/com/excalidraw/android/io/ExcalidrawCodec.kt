package com.excalidraw.android.io

import com.excalidraw.android.model.ExcalidrawPalette
import com.excalidraw.android.model.FillStyle
import com.excalidraw.android.model.Layer
import com.excalidraw.android.model.ShapeKind
import com.excalidraw.android.model.SketchDocument
import com.excalidraw.android.model.SketchElement
import com.excalidraw.android.model.SketchPoint
import com.excalidraw.android.model.StrokeStyle
import com.excalidraw.android.model.newElementId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Serializable
data class NativeProjectEnvelope(
    val format: String = FORMAT_ID,
    val version: Int = 1,
    val document: SketchDocument
) {
    companion object {
        const val FORMAT_ID = "excalidraw-android-project"
    }
}

/**
 * Codec handling:
 * 1. Lossless native layered project JSON (preserves layers, images, canvasMode, canvasPattern).
 * 2. Spec-compliant Excalidraw v2 (.excalidraw) export flattening visible layers in ascending zIndex order
 *    (including embedded image binaries in `files`).
 * 3. Universal import supporting both native layered projects and standard .excalidraw v2 files.
 */
object ExcalidrawCodec {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun exportNativeProject(document: SketchDocument): String {
        return json.encodeToString(NativeProjectEnvelope(document = document))
    }

    fun exportToExcalidrawV2(document: SketchDocument): String {
        val now = System.currentTimeMillis()
        val flattened = document.flattenVisibleElements()
        val imageFiles = LinkedHashMap<String, SketchElement.Image>()

        val root = buildJsonObject {
            put("type", "excalidraw")
            put("version", 2)
            put("source", "https://github.com/TheCasualGinas/excalidraw-clone")
            put("elements", buildJsonArray {
                flattened.forEachIndexed { orderIdx, (layer, element) ->
                    if (element is SketchElement.Image) {
                        imageFiles[element.id] = element
                    }
                    val effectiveOpacityPct = ((element.opacity * layer.opacity) * 100f)
                        .roundToInt()
                        .coerceIn(0, 100)
                    add(encodeExcalidrawElement(element, layer, orderIdx, effectiveOpacityPct, now))
                }
            })
            put("appState", buildJsonObject {
                put("gridSize", JsonNull)
                put("viewBackgroundColor", ExcalidrawPalette.colorIntToHex(document.backgroundColor))
            })
            put("files", buildJsonObject {
                imageFiles.forEach { (fileId, img) ->
                    put(fileId, buildJsonObject {
                        put("mimeType", img.mimeType)
                        put("id", fileId)
                        put("dataURL", "data:${img.mimeType};base64,${img.imageDataBase64}")
                        put("created", now)
                        put("lastRetrieved", now)
                    })
                }
            })
        }

        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun importFromJson(rawJson: String): SketchDocument {
        val element = json.parseToJsonElement(rawJson)
        val obj = element.jsonObject

        val format = obj["format"]?.jsonPrimitive?.content
        if (format == NativeProjectEnvelope.FORMAT_ID) {
            val envelope = json.decodeFromString<NativeProjectEnvelope>(rawJson)
            return envelope.document
        }

        val appState = obj["appState"]?.jsonObject
        val bgHex = appState?.get("viewBackgroundColor")?.jsonPrimitive?.content ?: "#fafafa"
        val bgColor = ExcalidrawPalette.hexToColorInt(bgHex, ExcalidrawPalette.LIGHT_BG)
        val isDark = isColorDark(bgColor)
        val filesObj = obj["files"]?.jsonObject

        val rawElements = obj["elements"]?.jsonArray ?: JsonArray(emptyList())
        val parsedElements = mutableListOf<SketchElement>()
        for (item in rawElements) {
            val elObj = item as? JsonObject ?: continue
            if (elObj["isDeleted"]?.jsonPrimitive?.booleanOrNull == true) continue
            decodeExcalidrawElement(elObj, filesObj)?.let { parsedElements.add(it) }
        }

        val layerId = newElementId()
        return SketchDocument(
            title = "Imported Excalidraw",
            backgroundColor = bgColor,
            isDarkTheme = isDark,
            layers = listOf(
                Layer(
                    id = layerId,
                    name = "Layer 1",
                    zIndex = 0,
                    isVisible = true,
                    isLocked = false,
                    opacity = 1f,
                    elements = parsedElements,
                    revision = 1L
                )
            ),
            activeLayerId = layerId
        )
    }

    private fun encodeExcalidrawElement(
        element: SketchElement,
        layer: Layer,
        orderIdx: Int,
        opacityPct: Int,
        timestampMs: Long
    ): JsonObject {
        val indexStr = "a${orderIdx.toString(36).padStart(4, '0')}"
        return buildJsonObject {
            put("id", element.id)
            put("x", element.x.toDouble())
            put("y", element.y.toDouble())
            put("width", element.width.toDouble())
            put("height", element.height.toDouble())
            put("angle", 0)
            put("strokeColor", ExcalidrawPalette.colorIntToHex(element.strokeColor))
            put("strokeWidth", element.strokeWidth.toDouble())
            put("roughness", element.roughness)
            put("opacity", opacityPct)
            put("groupIds", buildJsonArray {})
            put("frameId", JsonNull)
            put("index", indexStr)
            put("seed", element.seed)
            put("version", 1)
            put("versionNonce", element.seed xor 0x5A5A5A)
            put("isDeleted", false)
            put("boundElements", JsonNull)
            put("updated", timestampMs)
            put("link", JsonNull)
            put("locked", layer.isLocked)

            when (element) {
                is SketchElement.FreeDraw -> {
                    put("type", "freedraw")
                    put("backgroundColor", "transparent")
                    put("fillStyle", "solid")
                    put("strokeStyle", "solid")
                    put("roundness", JsonNull)
                    put("points", buildJsonArray {
                        element.points.forEach { pt ->
                            add(buildJsonArray {
                                add(JsonPrimitive(pt.x.toDouble()))
                                add(JsonPrimitive(pt.y.toDouble()))
                            })
                        }
                    })
                    put("pressures", buildJsonArray {
                        element.points.forEach { pt ->
                            add(JsonPrimitive(pt.pressure.toDouble()))
                        }
                    })
                    put("simulatePressure", element.simulatePressure)
                    put("lastCommittedPoint", JsonNull)
                }

                is SketchElement.Shape -> {
                    val norm = element.normalized()
                    put("x", norm.x.toDouble())
                    put("y", norm.y.toDouble())
                    put("width", norm.width.toDouble())
                    put("height", norm.height.toDouble())
                    put(
                        "backgroundColor",
                        if (norm.fillStyle == FillStyle.NONE) "transparent" else ExcalidrawPalette.colorIntToHex(norm.fillColor)
                    )
                    put(
                        "fillStyle",
                        when (norm.fillStyle) {
                            FillStyle.SOLID -> "solid"
                            FillStyle.HACHURE -> "hachure"
                            FillStyle.NONE -> "hachure"
                        }
                    )
                    put("strokeStyle", norm.strokeStyle.toExcalidrawString())
                    if (norm.kind == ShapeKind.TRIANGLE) {
                        // Excalidraw v2 represents triangles as closed 4-point polygon lines
                        put("type", "line")
                        put("roundness", JsonNull)
                        put("polygon", true)
                        put("startBinding", JsonNull)
                        put("endBinding", JsonNull)
                        put("startArrowhead", JsonNull)
                        put("endArrowhead", JsonNull)
                        put("lastCommittedPoint", JsonNull)
                        put("points", buildJsonArray {
                            add(buildJsonArray { add(JsonPrimitive(norm.width * 0.5)); add(JsonPrimitive(0.0)) })
                            add(buildJsonArray { add(JsonPrimitive(norm.width.toDouble())); add(JsonPrimitive(norm.height.toDouble())) })
                            add(buildJsonArray { add(JsonPrimitive(0.0)); add(JsonPrimitive(norm.height.toDouble())) })
                            add(buildJsonArray { add(JsonPrimitive(norm.width * 0.5)); add(JsonPrimitive(0.0)) })
                        })
                    } else {
                        put(
                            "type",
                            when (norm.kind) {
                                ShapeKind.RECTANGLE -> "rectangle"
                                ShapeKind.ELLIPSE -> "ellipse"
                                ShapeKind.DIAMOND -> "diamond"
                                ShapeKind.TRIANGLE -> "line"
                            }
                        )
                        if (norm.kind == ShapeKind.RECTANGLE) {
                            put("roundness", buildJsonObject { put("type", 3) })
                        } else {
                            put("roundness", buildJsonObject { put("type", 2) })
                        }
                    }
                }

                is SketchElement.Linear -> {
                    put("type", if (element.isArrow) "arrow" else "line")
                    put("backgroundColor", "transparent")
                    put("fillStyle", "solid")
                    put("strokeStyle", element.strokeStyle.toExcalidrawString())
                    put("roundness", buildJsonObject { put("type", 2) })
                    put("points", buildJsonArray {
                        element.points.forEach { pt ->
                            add(buildJsonArray {
                                add(JsonPrimitive(pt.x.toDouble()))
                                add(JsonPrimitive(pt.y.toDouble()))
                            })
                        }
                    })
                    put("lastCommittedPoint", JsonNull)
                    put("startBinding", JsonNull)
                    put("endBinding", JsonNull)
                    put("startArrowhead", JsonNull)
                    if (element.isArrow) {
                        put("endArrowhead", "arrow")
                        put("elbowed", false)
                    } else {
                        put("endArrowhead", JsonNull)
                        put("polygon", false)
                    }
                }

                is SketchElement.Text -> {
                    put("type", "text")
                    put("backgroundColor", "transparent")
                    put("fillStyle", "solid")
                    put("strokeStyle", "solid")
                    put("roundness", JsonNull)
                    put("text", element.text)
                    put("originalText", element.text)
                    put("fontSize", element.fontSize.toDouble())
                    put("fontFamily", 1)
                    put("textAlign", "left")
                    put("verticalAlign", "top")
                    put("containerId", JsonNull)
                    put("autoResize", true)
                    put("lineHeight", 1.25)
                }

                is SketchElement.Image -> {
                    put("type", "image")
                    put("backgroundColor", "transparent")
                    put("fillStyle", "solid")
                    put("strokeStyle", "solid")
                    put("roundness", JsonNull)
                    put("status", "saved")
                    put("fileId", element.id)
                    put("scale", buildJsonArray {
                        add(JsonPrimitive(1))
                        add(JsonPrimitive(1))
                    })
                    put("crop", JsonNull)
                }
            }
        }
    }

    private fun decodeExcalidrawElement(obj: JsonObject, filesObj: JsonObject?): SketchElement? {
        val type = obj["type"]?.jsonPrimitive?.content ?: return null
        val id = obj["id"]?.jsonPrimitive?.content ?: newElementId()
        val x = obj["x"]?.jsonPrimitive?.floatOrNull ?: 0f
        val y = obj["y"]?.jsonPrimitive?.floatOrNull ?: 0f
        val width = obj["width"]?.jsonPrimitive?.floatOrNull ?: 0f
        val height = obj["height"]?.jsonPrimitive?.floatOrNull ?: 0f
        val strokeHex = obj["strokeColor"]?.jsonPrimitive?.content ?: "#1e1e1e"
        val bgHex = obj["backgroundColor"]?.jsonPrimitive?.content ?: "transparent"
        val strokeColor = ExcalidrawPalette.hexToColorInt(strokeHex)
        val fillColor = ExcalidrawPalette.hexToColorInt(bgHex, 0x00000000)
        val strokeWidth = obj["strokeWidth"]?.jsonPrimitive?.floatOrNull ?: 2f
        val roughness = obj["roughness"]?.jsonPrimitive?.intOrNull ?: 1
        val opacity = ((obj["opacity"]?.jsonPrimitive?.floatOrNull ?: 100f) / 100f).coerceIn(0f, 1f)
        val seed = obj["seed"]?.jsonPrimitive?.intOrNull ?: 1
        val strokeStyle = when (obj["strokeStyle"]?.jsonPrimitive?.content) {
            "dashed" -> StrokeStyle.DASHED
            "dotted" -> StrokeStyle.DOTTED
            else -> StrokeStyle.SOLID
        }
        val fillStyle = if (fillColor == 0x00000000) {
            FillStyle.NONE
        } else {
            when (obj["fillStyle"]?.jsonPrimitive?.content) {
                "solid" -> FillStyle.SOLID
                else -> FillStyle.HACHURE
            }
        }

        return when (type) {
            "freedraw" -> {
                val rawPts = obj["points"]?.jsonArray ?: return null
                val rawPressures = obj["pressures"]?.jsonArray
                val pts = rawPts.mapIndexedNotNull { idx, item ->
                    val arr = item as? JsonArray ?: return@mapIndexedNotNull null
                    if (arr.size < 2) return@mapIndexedNotNull null
                    val px = arr[0].jsonPrimitive.floatOrNull ?: return@mapIndexedNotNull null
                    val py = arr[1].jsonPrimitive.floatOrNull ?: return@mapIndexedNotNull null
                    val pr = rawPressures?.getOrNull(idx)?.jsonPrimitive?.floatOrNull ?: 0.5f
                    SketchPoint(px, py, pr.coerceIn(0.05f, 1f))
                }
                val simPressure = obj["simulatePressure"]?.jsonPrimitive?.booleanOrNull ?: true
                SketchElement.FreeDraw(
                    id = id,
                    x = x,
                    y = y,
                    width = max(1f, width),
                    height = max(1f, height),
                    points = pts,
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    opacity = opacity,
                    roughness = roughness,
                    seed = seed,
                    simulatePressure = simPressure
                )
            }

            "rectangle", "ellipse", "diamond" -> {
                val kind = when (type) {
                    "ellipse" -> ShapeKind.ELLIPSE
                    "diamond" -> ShapeKind.DIAMOND
                    else -> ShapeKind.RECTANGLE
                }
                SketchElement.Shape(
                    id = id,
                    kind = kind,
                    x = x,
                    y = y,
                    width = width,
                    height = height,
                    strokeColor = strokeColor,
                    fillColor = fillColor,
                    fillStyle = fillStyle,
                    strokeWidth = strokeWidth,
                    strokeStyle = strokeStyle,
                    opacity = opacity,
                    roughness = roughness,
                    seed = seed
                )
            }

            "line", "arrow" -> {
                val rawPts = obj["points"]?.jsonArray ?: return null
                val pts = rawPts.mapNotNull { item ->
                    val arr = item as? JsonArray ?: return@mapNotNull null
                    if (arr.size < 2) return@mapNotNull null
                    val px = arr[0].jsonPrimitive.floatOrNull ?: return@mapNotNull null
                    val py = arr[1].jsonPrimitive.floatOrNull ?: return@mapNotNull null
                    SketchPoint(px, py, 0.5f)
                }
                if (pts.size < 2) return null
                val hasEndArrow = type == "arrow" && obj["endArrowhead"] != JsonNull
                SketchElement.Linear(
                    id = id,
                    isArrow = hasEndArrow,
                    x = x,
                    y = y,
                    width = abs(width),
                    height = abs(height),
                    points = pts,
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    strokeStyle = strokeStyle,
                    opacity = opacity,
                    roughness = roughness,
                    seed = seed
                )
            }

            "text" -> {
                val text = obj["text"]?.jsonPrimitive?.content ?: return null
                val fontSize = obj["fontSize"]?.jsonPrimitive?.floatOrNull ?: 24f
                SketchElement.Text(
                    id = id,
                    x = x,
                    y = y,
                    width = max(width, 24f),
                    height = max(height, fontSize * 1.25f),
                    text = text,
                    fontSize = fontSize,
                    strokeColor = strokeColor,
                    opacity = opacity,
                    seed = seed
                )
            }

            "image" -> {
                val fileId = obj["fileId"]?.jsonPrimitive?.content ?: return null
                val fileEntry = filesObj?.get(fileId)?.jsonObject ?: return null
                val dataUrl = fileEntry["dataURL"]?.jsonPrimitive?.content ?: return null
                val commaIdx = dataUrl.indexOf(',')
                if (commaIdx < 0) return null
                val header = dataUrl.substring(0, commaIdx)
                val mime = header.removePrefix("data:").substringBefore(";").ifBlank { "image/png" }
                val b64 = dataUrl.substring(commaIdx + 1)
                SketchElement.Image(
                    id = id,
                    x = x,
                    y = y,
                    width = max(width, 32f),
                    height = max(height, 32f),
                    imageDataBase64 = b64,
                    mimeType = mime,
                    opacity = opacity,
                    seed = seed
                )
            }

            else -> null
        }
    }

    private fun StrokeStyle.toExcalidrawString(): String = when (this) {
        StrokeStyle.SOLID -> "solid"
        StrokeStyle.DASHED -> "dashed"
        StrokeStyle.DOTTED -> "dotted"
    }

    private fun isColorDark(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        return luma < 128.0
    }
}
