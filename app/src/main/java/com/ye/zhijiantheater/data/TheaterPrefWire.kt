package com.ye.zhijiantheater.data

import com.ye.zhijiantheater.data.model.TheaterPrefChange
import com.ye.zhijiantheater.data.model.TheaterPrefChange.*
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

internal fun TheaterPrefChange.toWirePatch(): Map<String, JsonElement> = when (this) {
    is Layout -> mapOf("layoutMode" to JsonPrimitive(value.id))
    is Bubbles -> mapOf("bubbleStyle" to JsonPrimitive(value.id))
    is Backdrop -> mapOf("bgEnabled" to JsonPrimitive(value))
    is Opacity -> mapOf("bgOpacity" to JsonPrimitive(value))
    is Fit -> mapOf("bgFit" to JsonPrimitive(value.id))
    is Focus -> mapOf("bgFocusX" to JsonPrimitive(value))
    is Size -> mapOf("fontSize" to JsonPrimitive(value.id))
    is Family -> mapOf("fontFamily" to JsonPrimitive(value.id))
    is Dialogue -> mapOf("dialogueAccent" to JsonPrimitive(value))
    is Night -> mapOf("nightDim" to JsonPrimitive(value))
    is Ooc -> mapOf("showOoc" to JsonPrimitive(value))
    is SceneStyle -> mapOf("sceneStyle" to JsonPrimitive(id))
    is SceneFraming -> mapOf("sceneFraming" to JsonPrimitive(id))
    is SceneAspect -> mapOf("sceneAspect" to JsonPrimitive(id))
    is BackdropImage -> mapOf("bgEnabled" to JsonPrimitive(true), "mobileBgImage" to JsonPrimitive(filename))
    is Typography -> Layout(layout).toWirePatch() + Family(family).toWirePatch()
}
