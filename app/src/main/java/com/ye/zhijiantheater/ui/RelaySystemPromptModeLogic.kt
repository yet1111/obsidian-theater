package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.RelayUpsertResponse

internal fun RelayState.withSystemPromptMode(id: String, mode: String, busy: Boolean): RelayState = copy(
    busy = busy, relays = relays.map { if (it.id == id) it.copy(systemPromptMode = mode) else it },
)

internal fun RelayState.confirmSystemPromptMode(id: String, mode: String, response: RelayUpsertResponse): RelayState {
    check(response.ok) { response.error ?: "人设提示位置切换失败" }
    val listed = response.relays.firstOrNull { it.id == id }
    val saved = listed ?: response.relay?.takeIf { it.id == id }
    check(saved?.systemPromptMode == mode) { "当前网关版本未支持切换人设提示位置" }
    return if (listed != null) copy(relays = response.relays, busy = false) else withSystemPromptMode(id, mode, busy = false)
}
