package com.ye.zhijiantheater.data.vault

import androidx.room.withTransaction
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.relay.CustomUsageRate
import com.ye.zhijiantheater.data.relay.LocalUsagePricingConfig
import com.ye.zhijiantheater.data.relay.LocalUsagePricingLogic
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class LocalUsagePricingStore(
    private val db: OfflineDb,
    private val json: Json,
) {
    private val states get() = db.localStateDao()

    private fun stateKey(ownerKey: String): String = "local_usage_pricing:${ownerKey.length}:$ownerKey"

    suspend fun read(ownerKey: String): LocalUsagePricingConfig {
        val raw = states.get(stateKey(ownerKey))?.json ?: return LocalUsagePricingConfig()
        return decode(raw)
    }

    suspend fun updateRate(
        ownerKey: String,
        modelKey: String?,
        rate: CustomUsageRate?,
        now: Long = System.currentTimeMillis(),
    ): LocalUsagePricingConfig = db.withTransaction {
        val key = stateKey(ownerKey)
        val current = states.get(key)?.json?.let(::decode) ?: LocalUsagePricingConfig()
        val next = LocalUsagePricingLogic.withUpdatedRate(current, modelKey, rate)
        if (next.isEmpty()) {
            states.delete(key)
        } else {
            states.put(LocalStateEntity(key, json.encodeToString(next), now))
        }
        next
    }

    private fun decode(raw: String): LocalUsagePricingConfig = try {
        json.decodeFromString<LocalUsagePricingConfig>(raw)
    } catch (invalid: IllegalArgumentException) {
        LocalUsagePricingConfig()
    }
}
