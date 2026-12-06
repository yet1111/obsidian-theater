package com.ye.zhijiantheater.data.workspace

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface Workspace {
    val ownerKey: String

    data class Local(val id: String) : Workspace {
        init { require(id.isNotBlank() && ':' !in id) { "无效的本机工作区 ID" } }
        override val ownerKey = LOCAL_PREFIX + id
    }

    data class Mac(val gatewayId: String) : Workspace {
        override val ownerKey = gatewayId.trim()
        init { require(!isLocalOwnerKey(ownerKey)) { "网关 ID 使用了本机工作区保留前缀" } }
    }

    companion object {
        const val LOCAL_PREFIX = "local:"
        fun isLocalOwnerKey(raw: String): Boolean = raw.trim().startsWith(LOCAL_PREFIX)
    }
}

class WorkspaceHolder(initial: Workspace) {
    private val state = MutableStateFlow(initial)
    val current: StateFlow<Workspace> = state.asStateFlow()
    fun ownerKey(): String = current.value.ownerKey
    private var generation = 0L
    @Synchronized fun ticket(): Pair<String, Long> = ownerKey() to generation
    @Synchronized fun invalidate(owner: String) { if (ownerKey() == owner) generation++ }
    @Synchronized fun set(workspace: Workspace) {
        if (state.value != workspace) generation++
        state.value = workspace
    }
}

data class StartupWorkspaceDecision(val workspace: Workspace, val enterPairing: Boolean, val enterStandalone: Boolean)

object WorkspaceRoutingLogic {
    fun resolveStartupWorkspace(allowMacGateway: Boolean, accessKey: String, gatewayId: String,
        localWorkspaceId: String, activeWorkspaceMode: String): StartupWorkspaceDecision = when {
        !allowMacGateway -> StartupWorkspaceDecision(Workspace.Local(localWorkspaceId), false, true)
        accessKey.isNotBlank() -> StartupWorkspaceDecision(Workspace.Mac(gatewayId), false, false)
        activeWorkspaceMode == "local" -> StartupWorkspaceDecision(Workspace.Local(localWorkspaceId), false, true)
        else -> StartupWorkspaceDecision(Workspace.Mac(""), true, false)
    }
}
