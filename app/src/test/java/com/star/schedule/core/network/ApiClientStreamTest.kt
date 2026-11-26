package com.star.schedule.core.network

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiClientStreamTest {

    private fun apiClient(
        dispatcher: CoroutineDispatcher,
        transport: Interceptor,
        tokenProvider: suspend () -> String? = { "token-0" },
        onUnauthorized: suspend (String?) -> String? = { null },
        onBanned: suspend () -> Unit = {},
        onRefreshedToken: suspend (String?, String) -> Unit = { _, _ -> },
        requestError: suspend () -> ApiError? = { null },
    ): ApiClient {
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(CommonHeadersInterceptor({ testClientInfo }))
            .addInterceptor(transport)
            .build()
        return ApiClient(
            httpClient = httpClient,
            baseUrl = TEST_BASE_URL,
            tokenProvider = tokenProvider,
            onUnauthorized = onUnauthorized,
            ioDispatcher = dispatcher,
            onBanned = onBanned,
            onRefreshedToken = onRefreshedToken,
            requestError = requestError,
        )
    }

    @Test
    fun `openStream sends custom headers, reuses request id on 401 and refreshes token`() = runTest {
        val seen = mutableListOf<Request>()
        var refreshedPair: Pair<String?, String>? = null
        val transport = fakeTransport { request ->
            seen += request
            if (seen.size == 1) {
                responseOf(request, 401, errorBody("TOKEN_EXPIRED"))
            } else {
                responseOf(
                    request = request,
                    code = 200,
                    headers = mapOf(
                        "X-Request-Id" to (request.header("X-Request-Id") ?: ""),
                        ResponseMetadataInterceptor.HEADER_REFRESH_TOKEN to "token-refreshed",
                    ),
                ).newBuilder()
                    .body("data: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
        }
        val client = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = transport,
            onUnauthorized = { "token-1" },
            onRefreshedToken = { sent, refreshed -> refreshedPair = sent to refreshed },
        )

        val result = client.openStream(
            ApiRequest(
                method = "POST",
                path = "ai/chat/completions",
                body = """{"messages":[],"stream":true}""",
                headers = mapOf("Accept" to "text/event-stream"),
            ),
        )

        assertTrue(result is ApiResult.Success)
        val stream = (result as ApiResult.Success).value
        stream.use {
            assertEquals("text/event-stream", seen[0].header("Accept"))
            assertEquals(seen[0].header("X-Request-Id"), seen[1].header("X-Request-Id"))
            assertEquals("Bearer token-0", seen[0].header("Authorization"))
            assertEquals("Bearer token-1", seen[1].header("Authorization"))
            assertEquals("token-1" to "token-refreshed", refreshedPair)
            assertEquals("data: [DONE]\n\n", it.body.string())
        }
    }

    @Test
    fun `openStream stops after a second 401`() = runTest {
        var calls = 0
        val client = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport { request ->
                calls++
                responseOf(request, 401, errorBody("TOKEN_INVALID"))
            },
            onUnauthorized = { "token-1" },
        )

        val result = client.openStream(ApiRequest("POST", "ai/chat/completions", body = "{}"))

        assertTrue(result is ApiResult.Failure)
        assertTrue((result as ApiResult.Failure).error is ApiError.Unauthorized)
        assertEquals(2, calls)
    }

    @Test
    fun `openStream never retries 429, 5xx or network errors`() = runTest {
        var rateCalls = 0
        val rateClient = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport { request ->
                rateCalls++
                responseOf(
                    request = request,
                    code = 429,
                    body = errorBody(
                        code = "AI_QUOTA_EXCEEDED",
                        message = "今日 AI 额度已用完",
                        details = """{"daily_quota":200000,"used":200000,"reset_at":"2026-11-01T00:00:00+08:00"}""",
                    ),
                )
            },
        )
        val rateResult = rateClient.openStream(
            ApiRequest("POST", "ai/chat/completions", body = "{}", retryPolicy = RetryPolicy.Read),
        )
        assertEquals(1, rateCalls)
        val rateError = (rateResult as ApiResult.Failure).error as ApiError.Http
        assertEquals("AI_QUOTA_EXCEEDED", rateError.code)
        assertEquals("200000", rateError.details?.get("daily_quota")?.toString())

        var serverCalls = 0
        val serverClient = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport { request ->
                serverCalls++
                responseOf(request, 502, errorBody("UPSTREAM_ERROR"))
            },
        )
        val serverResult = serverClient.openStream(
            ApiRequest("POST", "ai/chat/completions", body = "{}", retryPolicy = RetryPolicy.Read),
        )
        assertEquals(1, serverCalls)
        assertTrue((serverResult as ApiResult.Failure).error is ApiError.Http)

        var ioCalls = 0
        val ioClient = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport {
                ioCalls++
                throw IOException("connection reset")
            },
        )
        val ioResult = ioClient.openStream(
            ApiRequest("POST", "ai/chat/completions", body = "{}", retryPolicy = RetryPolicy.Read),
        )
        assertEquals(1, ioCalls)
        assertTrue((ioResult as ApiResult.Failure).error is ApiError.Network)
    }

    @Test
    fun `openStream triggers onBanned on 403 DEVICE_BANNED and honors requestError gate`() = runTest {
        var bannedCount = 0
        val bannedClient = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport { request ->
                responseOf(request, 403, errorBody("DEVICE_BANNED", "设备已被禁用"))
            },
            onBanned = { bannedCount++ },
        )

        val bannedResult = bannedClient.openStream(ApiRequest("POST", "ai/chat/completions", body = "{}"))
        assertTrue((bannedResult as ApiResult.Failure).error is ApiError.Banned)
        assertEquals(1, bannedCount)

        var gatedCalls = 0
        val gatedClient = apiClient(
            dispatcher = StandardTestDispatcher(testScheduler),
            transport = fakeTransport { request ->
                gatedCalls++
                responseOf(request, 200, "{}")
            },
            requestError = { ApiError.Unauthorized("CLOUD_DISABLED") },
        )
        val gatedResult = gatedClient.openStream(ApiRequest("POST", "ai/chat/completions", body = "{}"))
        assertEquals(0, gatedCalls)
        assertEquals(ApiError.Unauthorized("CLOUD_DISABLED"), (gatedResult as ApiResult.Failure).error)
    }
}
