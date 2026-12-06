package com.ye.zhijiantheater.data.persona

import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object PlayerPersonaImagePaths {
    private const val ENDPOINT = "/__app_api/persona_avatar"
    private val base = "http://localhost".toHttpUrl()
    internal val validHash = Regex("[0-9a-f]{64}")

    fun path(personaId: String, sha256: String): String {
        require(personaId.isNotBlank() && validHash.matches(sha256))
        val url = base.newBuilder().encodedPath(ENDPOINT)
            .addQueryParameter("id", personaId).addQueryParameter("sha", sha256).build()
        return "$ENDPOINT?${url.encodedQuery}"
    }

    fun parseQuery(urlOrPath: String): Pair<String, String>? {
        if (urlOrPath.any(Char::isISOControl)) return null
        val url = if (urlOrPath.startsWith("$ENDPOINT?")) base.resolve(urlOrPath) else urlOrPath.toHttpUrlOrNull()
        if (url?.encodedPath != ENDPOINT) return null
        val id = url.queryParameterValues("id").singleOrNull()?.takeIf(String::isNotBlank) ?: return null
        val hash = url.queryParameterValues("sha").singleOrNull()?.takeIf(validHash::matches) ?: return null
        return id to hash
    }

    internal suspend fun authorizedHash(
        owner: String, request: Pair<String, String>, find: suspend (String, String) -> VaultPlayerPersonaEntity?,
    ): String? = find(owner, request.first)?.takeIf {
        it.ownerKey == owner && it.personaId == request.first && it.avatarSha256 == request.second
    }?.avatarSha256
}
