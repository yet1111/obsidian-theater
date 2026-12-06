package com.ye.zhijiantheater.data.local

import com.ye.zhijiantheater.data.model.TheaterAtmosphereId
import com.ye.zhijiantheater.data.workspace.AppEdition
import java.util.UUID
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "zhijian_prefs")

data class ConnectionConfig(
    val primaryUrl: String = AppEdition.defaultPrimaryUrl,
    val lanUrl: String = "",
    val accessKey: String = "",
    val gatewayId: String = "",
    val selectedModel: String = AppEdition.defaultFallbackModelId,
    val eyecareLevel: Int = 0, // 0, 20, 35
    val wakeLock: Boolean = false,
    val vibrateDone: Boolean = true,
    val lastProjectId: String = "",
    val storyTimeTintEnabled: Boolean = false,
    val atmosphereId: String = TheaterAtmosphereId.PURE_LIGHT.id,
    val showTypingToolbar: Boolean = false,
    val actionMotionEnabled: Boolean = true,
    val legacySealRequired: Boolean = false,
    val localWorkspaceId: String = "",
    val activeWorkspaceMode: String = "",
    val prologueSeededVersion: Int = 0,
    val keepTopBarVisible: Boolean = true,
    val pinnedBookIds: Set<String> = emptySet(),
    val shelfViewGrid: Boolean = true,
    val shelfSortId: String = "recent",
    val memoryModelOverride: String = "",
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val PINS = stringSetPreferencesKey("shelf_pinned_books")
        val GRID = booleanPreferencesKey("shelf_view_grid")
        val SORT = stringPreferencesKey("shelf_sort_id")
        val LOCAL_WORKSPACE_ID = stringPreferencesKey("local_workspace_id")
        val ACTIVE_WORKSPACE_MODE = stringPreferencesKey("active_workspace_mode")
        val PROLOGUE_SEEDED_VERSION = intPreferencesKey("prologue_seeded_version")
        val PRIMARY_URL = stringPreferencesKey("primary_url")
        val LAN_URL = stringPreferencesKey("lan_url")
        val ACCESS_KEY = stringPreferencesKey("access_key")
        val GATEWAY_ID = stringPreferencesKey("gateway_id")
        val SELECTED_MODEL = stringPreferencesKey("selected_model")
        val EYECARE = intPreferencesKey("eyecare_level")
        val KEEP_TOP_BAR = booleanPreferencesKey("keep_top_bar_visible")
        val WAKELOCK = booleanPreferencesKey("wake_lock")
        val VIBRATE_DONE = booleanPreferencesKey("vibrate_done")
        val LAST_PROJECT_ID = stringPreferencesKey("last_project_id")
        val ATMOSPHERE_ID = stringPreferencesKey("atmosphere_id")
        val STORY_TIME_TINT = booleanPreferencesKey("story_time_tint")
        val SHOW_TYPING_TOOLBAR = booleanPreferencesKey("show_typing_toolbar")
        val ACTION_MOTION_ENABLED = booleanPreferencesKey("action_motion_enabled")
        val LEGACY_SEAL_REQUIRED = booleanPreferencesKey("legacy_seal_required")
        val MEMORY_MODEL_OVERRIDE = stringPreferencesKey("memory_model_override")
    }

    val configFlow: Flow<ConnectionConfig> = context.dataStore.data.map { p ->
        ConnectionConfig(
            pinnedBookIds = p[Keys.PINS].orEmpty(),
            shelfViewGrid = p[Keys.GRID] ?: true,
            shelfSortId = p[Keys.SORT] ?: "recent",
            localWorkspaceId = p[Keys.LOCAL_WORKSPACE_ID].orEmpty(),
            activeWorkspaceMode = p[Keys.ACTIVE_WORKSPACE_MODE].orEmpty(),
            prologueSeededVersion = p[Keys.PROLOGUE_SEEDED_VERSION] ?: 0,
            primaryUrl = p[Keys.PRIMARY_URL] ?: AppEdition.defaultPrimaryUrl,
            lanUrl = p[Keys.LAN_URL] ?: "",
            accessKey = p[Keys.ACCESS_KEY] ?: "",
            gatewayId = p[Keys.GATEWAY_ID] ?: "",
            selectedModel = p[Keys.SELECTED_MODEL] ?: AppEdition.defaultFallbackModelId,
            eyecareLevel = p[Keys.EYECARE] ?: 0,
            keepTopBarVisible = p[Keys.KEEP_TOP_BAR] ?: true,
            wakeLock = p[Keys.WAKELOCK] ?: false,
            vibrateDone = p[Keys.VIBRATE_DONE] ?: true,
            lastProjectId = p[Keys.LAST_PROJECT_ID] ?: "",
            atmosphereId = TheaterAtmosphereId.fromId(p[Keys.ATMOSPHERE_ID]).id,
            storyTimeTintEnabled = p[Keys.STORY_TIME_TINT] ?: false,
            showTypingToolbar = p[Keys.SHOW_TYPING_TOOLBAR] ?: false,
            actionMotionEnabled = p[Keys.ACTION_MOTION_ENABLED] ?: true,
            legacySealRequired = p[Keys.LEGACY_SEAL_REQUIRED] ?: false,
            memoryModelOverride = p[Keys.MEMORY_MODEL_OVERRIDE].orEmpty(),
        )
    }

    suspend fun ensureLocalWorkspaceId(): String {
        val saved = context.dataStore.edit { p ->
            if (p[Keys.LOCAL_WORKSPACE_ID].isNullOrBlank()) p[Keys.LOCAL_WORKSPACE_ID] = UUID.randomUUID().toString()
        }
        return requireNotNull(saved[Keys.LOCAL_WORKSPACE_ID])
    }

    suspend fun setActiveWorkspaceMode(mode: String) {
        context.dataStore.edit { it[Keys.ACTIVE_WORKSPACE_MODE] = mode }
    }

    suspend fun setPrologueSeededVersion(version: Int) {
        context.dataStore.edit { it[Keys.PROLOGUE_SEEDED_VERSION] = version }
    }

    suspend fun current(): ConnectionConfig = configFlow.first()

    suspend fun saveConnection(
        primaryUrl: String,
        lanUrl: String,
        accessKey: String,
        gatewayId: String = "",
        legacySealRequired: Boolean = false,
    ) {
        context.dataStore.edit { p ->
            p[Keys.PRIMARY_URL] = primaryUrl.trim().trimEnd('/')
            p[Keys.LAN_URL] = lanUrl.trim().trimEnd('/')
            p[Keys.ACCESS_KEY] = accessKey.trim()
            ConnectionPreferencesLogic.replaceGatewayIdentity(p, Keys.GATEWAY_ID, gatewayId)
            if (legacySealRequired) p[Keys.LEGACY_SEAL_REQUIRED] = true
        }
    }

    suspend fun clearLegacySealRequired() {
        context.dataStore.edit { p -> p.remove(Keys.LEGACY_SEAL_REQUIRED) }
    }

    suspend fun setGatewayId(gatewayId: String) {
        if (gatewayId.isBlank()) return
        context.dataStore.edit { p -> p[Keys.GATEWAY_ID] = gatewayId.trim() }
    }

    suspend fun updateLanUrl(lanUrl: String) {
        context.dataStore.edit { p ->
            p[Keys.LAN_URL] = lanUrl.trim().trimEnd('/')
        }
    }

    suspend fun togglePinBook(key: String) {
        context.dataStore.edit { p ->
            val pins = p[Keys.PINS].orEmpty()
            p[Keys.PINS] = if (key in pins) pins - key else pins + key
        }
    }

    suspend fun forgetShelfBook(key: String, projectId: String) {
        context.dataStore.edit { p ->
            p[Keys.PINS] = p[Keys.PINS].orEmpty() - key
            if (p[Keys.LAST_PROJECT_ID] == projectId) p.remove(Keys.LAST_PROJECT_ID)
        }
    }

    suspend fun setShelfViewGrid(grid: Boolean) {
        context.dataStore.edit { it[Keys.GRID] = grid }
    }

    suspend fun setShelfSortId(id: String) {
        context.dataStore.edit { it[Keys.SORT] = id }
    }

    suspend fun setSelectedModel(modelId: String) {
        context.dataStore.edit { p -> p[Keys.SELECTED_MODEL] = modelId }
    }

    suspend fun cycleEyecare(): Int {
        var next = 0
        context.dataStore.edit { p ->
            val cur = p[Keys.EYECARE] ?: 0
            next = when {
                cur == 0 -> 20
                cur < 30 -> 35
                else -> 0
            }
            p[Keys.EYECARE] = next
        }
        return next
    }

    suspend fun setKeepTopBarVisible(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_TOP_BAR] = enabled }
    }

    suspend fun setEyecare(enabled: Boolean) {
        context.dataStore.edit { it[Keys.EYECARE] = if (enabled) 20 else 0 }
    }

    suspend fun setWakeLock(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.WAKELOCK] = enabled }
    }

    suspend fun setVibrateDone(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.VIBRATE_DONE] = enabled }
    }

    suspend fun setLastProjectId(projectId: String) {
        context.dataStore.edit { p -> p[Keys.LAST_PROJECT_ID] = projectId }
    }

    suspend fun setAtmosphereId(id: String) {
        context.dataStore.edit { it[Keys.ATMOSPHERE_ID] = TheaterAtmosphereId.fromId(id).id }
    }

    suspend fun setStoryTimeTintEnabled(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.STORY_TIME_TINT] = enabled }
    }

    suspend fun setShowTypingToolbar(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.SHOW_TYPING_TOOLBAR] = enabled }
    }

    suspend fun setActionMotionEnabled(enabled: Boolean) {
        context.dataStore.edit { p -> p[Keys.ACTION_MOTION_ENABLED] = enabled }
    }

    suspend fun setMemoryModelOverride(model: String) {
        val cleaned = model.trim()
        context.dataStore.edit { p ->
            if (cleaned.isEmpty()) p.remove(Keys.MEMORY_MODEL_OVERRIDE) else p[Keys.MEMORY_MODEL_OVERRIDE] = cleaned
        }
    }
}

/** Also removes the previous identity when a legacy gateway omits its ID. */
internal object ConnectionPreferencesLogic {
    fun replaceGatewayIdentity(preferences: MutablePreferences, key: Preferences.Key<String>, gatewayId: String) {
        val identity = gatewayId.trim()
        if (identity.isEmpty()) preferences.remove(key) else preferences[key] = identity
    }
}
