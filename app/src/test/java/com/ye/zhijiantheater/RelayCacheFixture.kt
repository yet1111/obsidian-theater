package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.*
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals

internal abstract class RelayCacheFixture : LocalPromptReplayFixture() {
    protected val key = "sk-cache-secret-fixture-9988"

    protected fun readRequestJson(request: Request): JsonObject {
        val buf = Buffer()
        requireNotNull(request.body).writeTo(buf)
        return json.parseToJsonElement(buf.readUtf8()).jsonObject
    }

    protected fun httpResponse(request: Request, code: Int, body: String, contentType: String = "application/json"): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .header("Content-Type", contentType)
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    protected val profile = RelayProfile(id = "fixture", baseUrl = "https://route.example/Case/v1", defaultModel = "claude-Fixture")
    protected val control = DirectRelayOptionalField.OPENAI_CACHE_CONTROL
    protected val stickyUser = DirectRelayOptionalField.STICKY_USER
    protected val routing = DirectRelayOptionalField.PROMPT_CACHE_KEY
    protected val headers = DirectRelayOptionalField.SESSION_HEADERS
    protected val metadata = DirectRelayOptionalField.ANTHROPIC_METADATA_USER
    protected val fields = setOf(control, stickyUser, routing, headers)
    protected val context = DirectRelayCacheContext("sticky-route", "sticky-user", fields, "local:reader")

    protected fun target(p: RelayProfile = profile, owner: String = context.ownerKey, model: String = p.defaultModel) =
        RelayCacheIdentity(RelayChannelKey.of(owner, p), model)

    protected fun request(p: RelayProfile = profile) =
        DirectRelayRequest(p, p.defaultModel, "static", listOf(DirectRelayTurn("user", "first")), cacheContext = context)

    protected fun reply(text: String = "ZJABCD", usage: String = "{}"): String =
        """{"choices":[{"message":{"content":""" + JsonPrimitive(text) + """},"finish_reason":"stop"}],"usage":""" + usage + "}"

    protected fun unknown(field: String) = """{"error":{"message":"Unknown field '$field'","param":"$field"}}"""

    protected fun assertSessionHeaders(request: Request, expected: String?) {
        for (name in listOf("X-Session-Id", "session_id", "conversation_id")) {
            assertEquals(name, listOfNotNull(expected), request.headers.values(name))
        }
    }

    protected fun protocolReply(protocol: DirectRelayProtocol): String = when (protocol) {
        DirectRelayProtocol.OPENAI -> reply()
        DirectRelayProtocol.GEMINI -> """{"candidates":[{"content":{"parts":[{"text":"ZJABCD"}]}}]}"""
        DirectRelayProtocol.ANTHROPIC -> """{"content":[{"type":"text","text":"ZJABCD"}]}"""
    }

    protected fun http(respond: (Request, JsonObject) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { respond(it.request(), readRequestJson(it.request())) }.build()
}
