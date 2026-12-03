package com.star.schedule.feature.ai.data

import com.star.schedule.core.network.ApiClient
import com.star.schedule.core.network.ApiJson
import com.star.schedule.core.network.TEST_BASE_URL
import com.star.schedule.core.network.errorBody
import com.star.schedule.core.network.fakeTransport
import com.star.schedule.core.network.responseOf
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiContentPart
import com.star.schedule.feature.ai.domain.AiImageDetail
import com.star.schedule.feature.ai.domain.AiTool
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.ai.domain.AiToolChoice
import com.star.schedule.feature.ai.domain.AiToolFunction
import com.star.schedule.feature.ai.domain.ResolvedCloudChatOptions
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAiChatTransportTest {

    @Test
    fun `complete sends whitelist JSON body without temperature or max_tokens and parses reply`() = runTest {
        var sentBody = ""
        val transport = createTransport(
            fakeTransport { request ->
                sentBody = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                responseOf(
                    request = request,
                    code = 200,
                    body = """
                        {
                          "id": "chat-1",
                          "object": "chat.completion",
                          "created": 1761896599,
                          "model": "deepseek-chat",
                          "choices": [
                            {
                              "index": 0,
                              "message": {
                                "role": "assistant",
                                "content": "已为你整理完毕",
                                "reasoning_content": "先确认周次"
                              },
                              "finish_reason": "stop"
                            }
                          ],
                          "usage": {
                            "prompt_tokens": 12,
                            "completion_tokens": 34,
                            "total_tokens": 46,
                            "estimated": false
                          },
                          "request_id": "req-100"
                        }
                    """.trimIndent(),
                )
            },
        )

        val result = transport.complete(
            request = AiChatRequest(
                messages = listOf(AiChatMessage(AiChatRole.User, "帮我整理课表")),
                topP = 0.9,
                stop = listOf("END"),
            ),
            options = ResolvedCloudChatOptions(
                modelAlias = "deepseek-chat",
                reasoningEffort = AiReasoningEffort.Medium,
            ),
        )

        val bodyJson = ApiJson.decodeFromString<JsonObject>(sentBody)
        assertFalse(bodyJson.containsKey("temperature"))
        assertFalse(bodyJson.containsKey("max_tokens"))
        assertEquals(false, bodyJson["stream"]?.jsonPrimitive?.boolean)
        assertEquals("deepseek-chat", bodyJson["model"]?.jsonPrimitive?.content)
        assertEquals("medium", bodyJson["reasoning_effort"]?.jsonPrimitive?.content)

        val success = result as AiChatResult.Success
        assertEquals("已为你整理完毕", success.completion.content)
        assertEquals("先确认周次", success.completion.reasoningContent)
        assertEquals("stop", success.completion.finishReason)
        assertEquals(46, success.completion.usage?.totalTokens)
        assertEquals("req-100", success.completion.requestId)
    }

    @Test
    fun `complete fails with Parse when choices array is empty`() = runTest {
        val transport = createTransport(
            fakeTransport { request ->
                responseOf(request, 200, """{"id":"1","model":"m","choices":[],"request_id":"r1"}""")
            },
        )

        val result = transport.complete(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        )

        assertTrue((result as AiChatResult.Failure).error is AiChatError.Parse)
    }

    @Test
    fun `stream parses meta, ping, reasoning, content, usage and DONE in order`() = runTest {
        val ssePayload = buildString {
            append("event: meta\n")
            append("data: {\"id\":\"id-1\",\"model\":\"deepseek-chat\",\"alias\":\"deepseek-chat\",\"request_id\":\"req-1\"}\n\n")
            append(": ping\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"\",\"reasoning_content\":\"思考中\"}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"你好，\"}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"世界\"}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":20,\"total_tokens\":30,\"estimated\":false}}\n\n")
            append("data: [DONE]\n\n")
        }
        val transport = createTransport(
            fakeTransport { request -> sseResponse(request, ssePayload) },
        )

        val events = transport.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()

        assertTrue(events[0] is AiChatStreamEvent.Meta)
        assertEquals(AiChatStreamEvent.ReasoningDelta("思考中"), events[1])
        assertEquals(AiChatStreamEvent.ContentDelta("你好，"), events[2])
        assertEquals(AiChatStreamEvent.ContentDelta("世界"), events[3])
        assertTrue(events[4] is AiChatStreamEvent.Usage)
        val completed = events[5] as AiChatStreamEvent.Completed
        assertEquals("stop", completed.finishReason)
        assertEquals(30, completed.usage?.totalTokens)
        assertEquals("req-1", completed.requestId)
    }

    @Test
    fun `stream fails on SSE event error and on EOF without DONE`() = runTest {
        val errorStream = buildString {
            append("event: meta\n")
            append("data: {\"id\":\"1\",\"model\":\"m\",\"alias\":\"m\",\"request_id\":\"req-err\"}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"半句\"}}]}\n\n")
            append("event: error\n")
            append("data: {\"error\":{\"code\":\"UPSTREAM_TIMEOUT\",\"message\":\"模型响应超时，请重试\",\"request_id\":\"req-err\"}}\n\n")
        }
        val transportWithErrorEvent = createTransport(
            fakeTransport { request -> sseResponse(request, errorStream) },
        )
        val errEvents = transportWithErrorEvent.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()
        assertTrue(errEvents.last() is AiChatStreamEvent.Failed)
        assertTrue((errEvents.last() as AiChatStreamEvent.Failed).error is AiChatError.Timeout)

        val truncatedStream = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"只有一半\"}}]}\n\n"
        val transportTruncated = createTransport(
            fakeTransport { request -> sseResponse(request, truncatedStream) },
        )
        val eofEvents = transportTruncated.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()
        assertEquals(2, eofEvents.size)
        assertEquals(AiChatStreamEvent.ContentDelta("只有一半"), eofEvents[0])
        assertTrue((eofEvents[1] as AiChatStreamEvent.Failed).error is AiChatError.StreamInterrupted)
    }

    @Test
    fun `stream watchdog closes stalled stream with Timeout and resets on ping`() = runBlocking {
        val stalledQueue = LinkedBlockingQueue<String>()
        val closedOnTimeout = AtomicBoolean(false)
        val stalledTransport = createBlockingTransport(
            idleTimeoutMillis = 80L,
            bodyFactory = { blockingSseBody(stalledQueue) { closedOnTimeout.set(true) } },
        )

        val timeoutEvents = stalledTransport.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()

        assertTrue(closedOnTimeout.get())
        assertTrue(timeoutEvents.last() is AiChatStreamEvent.Failed)
        assertTrue((timeoutEvents.last() as AiChatStreamEvent.Failed).error is AiChatError.Timeout)

        val keepAliveQueue = LinkedBlockingQueue<String>()
        val keepAliveTransport = createBlockingTransport(
            idleTimeoutMillis = 120L,
            bodyFactory = { blockingSseBody(keepAliveQueue) },
        )
        val feeder = launch(Dispatchers.Default) {
            Thread.sleep(50)
            keepAliveQueue.put(": ping\n")
            keepAliveQueue.put("\n")
            Thread.sleep(50)
            keepAliveQueue.put("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"活着\"}}]}\n")
            keepAliveQueue.put("\n")
            keepAliveQueue.put("data: [DONE]\n")
            keepAliveQueue.put("\n")
        }

        val aliveEvents = keepAliveTransport.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()
        feeder.join()

        assertEquals(AiChatStreamEvent.ContentDelta("活着"), aliveEvents[0])
        assertTrue(aliveEvents[1] is AiChatStreamEvent.Completed)
    }

    @Test
    fun `collector cancellation closes underlying stream immediately`() = runBlocking {
        val queue = LinkedBlockingQueue<String>()
        queue.put("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"第一段\"}}]}\n")
        queue.put("\n")
        val closed = AtomicBoolean(false)
        val transport = createBlockingTransport(
            idleTimeoutMillis = 10_000L,
            bodyFactory = { blockingSseBody(queue) { closed.set(true) } },
        )

        val collected = transport.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        ).take(1).toList()

        assertEquals(listOf(AiChatStreamEvent.ContentDelta("第一段")), collected)
        assertTrue(closed.get())
    }

    @Test
    fun `complete maps HTTP error without retrying`() = runTest {
        var calls = 0
        val transport = createTransport(
            fakeTransport { request ->
                calls++
                responseOf(request, 504, errorBody("UPSTREAM_TIMEOUT", "超时"))
            },
        )

        val result = transport.complete(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "hi"))),
            ResolvedCloudChatOptions(null, null),
        )

        assertEquals(1, calls)
        assertTrue((result as AiChatResult.Failure).error is AiChatError.Timeout)
    }

    @Test
    fun `complete parses content null with tool_calls and serializes multi-turn tool replay`() = runTest {
        val sentBodies = mutableListOf<String>()
        var round = 0
        val transport = createTransport(
            fakeTransport { request ->
                round++
                sentBodies += Buffer().also { request.body?.writeTo(it) }.readUtf8()
                if (round == 1) {
                    responseOf(
                        request = request,
                        code = 200,
                        body = """
                            {
                              "id": "chat-tc",
                              "model": "deepseek-chat",
                              "choices": [
                                {
                                  "index": 0,
                                  "message": {
                                    "role": "assistant",
                                    "content": null,
                                    "reasoning_content": "先查周三课表",
                                    "tool_calls": [
                                      {
                                        "id": "call_001",
                                        "type": "function",
                                        "function": { "name": "get_schedule", "arguments": "{\"weekday\":3}" },
                                        "extra_content": { "google": { "thought_signature": "sig1" } }
                                      }
                                    ]
                                  },
                                  "finish_reason": "tool_calls"
                                }
                              ],
                              "request_id": "req-tc-1"
                            }
                        """.trimIndent(),
                    )
                } else {
                    responseOf(
                        request = request,
                        code = 200,
                        body = """
                            {
                              "id": "chat-tc-2",
                              "model": "deepseek-chat",
                              "choices": [
                                {
                                  "index": 0,
                                  "message": { "role": "assistant", "content": "周三有高等数学。" },
                                  "finish_reason": "stop"
                                }
                              ],
                              "request_id": "req-tc-2"
                            }
                        """.trimIndent(),
                    )
                }
            },
        )

        val tools = listOf(
            AiTool(
                function = AiToolFunction(
                    name = "get_schedule",
                    description = "查询指定星期几的课程列表",
                    parameters = buildJsonObject {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("weekday") { put("type", "integer") }
                        }
                    },
                    strict = true,
                ),
            ),
        )
        val firstResult = transport.complete(
            request = AiChatRequest(
                messages = listOf(AiChatMessage(AiChatRole.User, "周三有什么课")),
                tools = tools,
                toolChoice = AiToolChoice.Function("get_schedule"),
                parallelToolCalls = false,
            ),
            options = ResolvedCloudChatOptions(null, null),
        ) as AiChatResult.Success

        assertEquals("", firstResult.completion.content)
        assertEquals("tool_calls", firstResult.completion.finishReason)
        assertEquals(1, firstResult.completion.toolCalls.size)
        val firstToolCall = firstResult.completion.toolCalls.single()
        assertEquals("call_001", firstToolCall.id)
        assertEquals("get_schedule", firstToolCall.function.name)
        assertEquals("""{"weekday":3}""", firstToolCall.function.arguments)

        val firstSentJson = ApiJson.decodeFromString<JsonObject>(sentBodies[0])
        assertEquals(1, firstSentJson["tools"]?.jsonArray?.size)
        assertEquals(
            "get_schedule",
            firstSentJson["tool_choice"]?.jsonObject?.get("function")?.jsonObject?.get("name")?.jsonPrimitive?.content,
        )
        assertEquals(false, firstSentJson["parallel_tool_calls"]?.jsonPrimitive?.boolean)

        val secondResult = transport.complete(
            request = AiChatRequest(
                messages = listOf(
                    AiChatMessage(AiChatRole.User, "周三有什么课"),
                    firstResult.completion.toAssistantMessage(),
                    AiChatMessage(
                        role = AiChatRole.Tool,
                        content = """{"courses":["高等数学"]}""",
                        toolCallId = firstToolCall.id,
                    ),
                ),
                tools = tools,
                toolChoice = AiToolChoice.Auto,
            ),
            options = ResolvedCloudChatOptions(null, null),
        ) as AiChatResult.Success

        assertEquals("周三有高等数学。", secondResult.completion.content)
        val secondSentJson = ApiJson.decodeFromString<JsonObject>(sentBodies[1])
        assertEquals("auto", secondSentJson["tool_choice"]?.jsonPrimitive?.content)
        val assistantMsg = secondSentJson["messages"]!!.jsonArray[1].jsonObject
        assertEquals(JsonNull, assistantMsg["content"])
        assertEquals("先查周三课表", assistantMsg["reasoning_content"]?.jsonPrimitive?.content)
        val replayedToolCall = assistantMsg["tool_calls"]!!.jsonArray[0].jsonObject
        assertEquals("call_001", replayedToolCall["id"]?.jsonPrimitive?.content)
        assertEquals("function", replayedToolCall["type"]?.jsonPrimitive?.content)
        val replayedFn = replayedToolCall["function"]!!.jsonObject
        assertEquals("get_schedule", replayedFn["name"]?.jsonPrimitive?.content)
        assertEquals("""{"weekday":3}""", replayedFn["arguments"]?.jsonPrimitive?.content)
        assertEquals(
            "sig1",
            replayedToolCall["extra_content"]!!
                .jsonObject["google"]!!.jsonObject["thought_signature"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `complete explicitly serializes tool_calls type function and empty arguments on replay`() = runTest {
        var sentBody = ""
        val transport = createTransport(
            fakeTransport { request ->
                sentBody = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                responseOf(
                    request = request,
                    code = 200,
                    body = """{"id":"2","model":"m","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}""",
                )
            },
        )

        transport.complete(
            request = AiChatRequest(
                messages = listOf(
                    AiChatMessage(AiChatRole.User, "查模板"),
                    AiChatMessage(
                        role = AiChatRole.Assistant,
                        content = "",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_empty_args",
                                function = AiToolCallFunction("get_lesson_time_templates", ""),
                            ),
                        ),
                    ),
                    AiChatMessage(AiChatRole.Tool, content = "{}", toolCallId = "call_empty_args"),
                ),
            ),
            options = ResolvedCloudChatOptions(null, null),
        )

        val sentJson = ApiJson.decodeFromString<JsonObject>(sentBody)
        val replayedCall = sentJson["messages"]!!.jsonArray[1].jsonObject["tool_calls"]!!.jsonArray[0].jsonObject
        assertEquals("function", replayedCall["type"]?.jsonPrimitive?.content)
        assertEquals("get_lesson_time_templates", replayedCall["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertEquals("", replayedCall["function"]?.jsonObject?.get("arguments")?.jsonPrimitive?.content)
    }

    @Test
    fun `stream emits ToolCallDelta fragments and aggregates toolCalls in Completed`() = runTest {
        val ssePayload = buildString {
            append("event: meta\n")
            append("data: {\"id\":\"id-tc\",\"model\":\"deepseek-chat\",\"alias\":\"deepseek-chat\",\"request_id\":\"req-tc-sse\"}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_001\",\"type\":\"function\",\"function\":{\"name\":\"get_schedule\",\"arguments\":\"\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"weekday\\\":\"}},{\"index\":1,\"id\":\"call_002\",\"type\":\"function\",\"function\":{\"name\":\"get_notes\",\"arguments\":\"{}\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"3}\"},\"extra_content\":{\"sig\":\"v1\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":48,\"completion_tokens\":19,\"total_tokens\":67,\"estimated\":false}}\n\n")
            append("data: [DONE]\n\n")
        }
        val transport = createTransport(
            fakeTransport { request -> sseResponse(request, ssePayload) },
        )

        val events = transport.stream(
            AiChatRequest(listOf(AiChatMessage(AiChatRole.User, "周三有什么课"))),
            ResolvedCloudChatOptions(null, null),
        ).toList()

        val deltas = events.filterIsInstance<AiChatStreamEvent.ToolCallDelta>()
        assertEquals(4, deltas.size)
        val completed = events.last() as AiChatStreamEvent.Completed
        assertEquals("tool_calls", completed.finishReason)
        assertEquals(2, completed.toolCalls.size)
        assertEquals(
            AiToolCall(
                id = "call_001",
                function = AiToolCallFunction("get_schedule", """{"weekday":3}"""),
                extraContent = buildJsonObject { put("sig", "v1") },
            ),
            completed.toolCalls[0],
        )
        assertEquals(
            AiToolCall(
                id = "call_002",
                function = AiToolCallFunction("get_notes", "{}"),
            ),
            completed.toolCalls[1],
        )
    }

    @Test
    fun `complete encodes multimodal content array and parses cached_tokens`() = runTest {
        var sentBody = ""
        val transport = createTransport(
            fakeTransport { request ->
                sentBody = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                responseOf(
                    request = request,
                    code = 200,
                    body = """
                        {
                          "id": "chat-vision",
                          "model": "qwen-vl",
                          "choices": [
                            {
                              "index": 0,
                              "message": { "role": "assistant", "content": "识别完成" },
                              "finish_reason": "stop"
                            }
                          ],
                          "usage": {
                            "prompt_tokens": 1200,
                            "completion_tokens": 80,
                            "cached_tokens": 600,
                            "total_tokens": 1280,
                            "estimated": false
                          },
                          "request_id": "req-vision"
                        }
                    """.trimIndent(),
                )
            },
        )

        val imgHigh = AiContentPart.ImageUrl.fromBytes("image/jpeg", byteArrayOf(1, 2, 3), AiImageDetail.High)
        val imgNoDetail = AiContentPart.ImageUrl.fromBytes("image/png", byteArrayOf(4, 5, 6))
        val result = transport.complete(
            request = AiChatRequest(
                messages = listOf(
                    AiChatMessage(AiChatRole.System, "提取课表"),
                    AiChatMessage(
                        role = AiChatRole.User,
                        parts = listOf(
                            AiContentPart.Text("请解析图片"),
                            imgHigh,
                            imgNoDetail,
                        ),
                    ),
                ),
            ),
            options = ResolvedCloudChatOptions("qwen-vl", null),
        ) as AiChatResult.Success

        assertEquals(600, result.completion.usage?.cachedTokens)

        val sentJson = ApiJson.decodeFromString<JsonObject>(sentBody)
        val messages = sentJson["messages"]!!.jsonArray
        assertEquals("提取课表", messages[0].jsonObject["content"]?.jsonPrimitive?.content)

        val userParts = messages[1].jsonObject["content"]!!.jsonArray
        assertEquals(3, userParts.size)
        assertEquals("text", userParts[0].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("请解析图片", userParts[0].jsonObject["text"]?.jsonPrimitive?.content)

        val highImgJson = userParts[1].jsonObject["image_url"]!!.jsonObject
        assertEquals(imgHigh.url, highImgJson["url"]?.jsonPrimitive?.content)
        assertEquals("high", highImgJson["detail"]?.jsonPrimitive?.content)

        val noDetailImgJson = userParts[2].jsonObject["image_url"]!!.jsonObject
        assertEquals(imgNoDetail.url, noDetailImgJson["url"]?.jsonPrimitive?.content)
        assertFalse(noDetailImgJson.containsKey("detail"))
    }

    private fun TestScope.createTransport(interceptor: Interceptor): CloudAiChatTransport {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val client = ApiClient(
            httpClient = OkHttpClient.Builder().addInterceptor(interceptor).build(),
            baseUrl = TEST_BASE_URL,
            tokenProvider = { "token" },
            onUnauthorized = { null },
            ioDispatcher = dispatcher,
        )
        return CloudAiChatTransport(
            baseUrl = TEST_BASE_URL,
            nonStreamClientProvider = { client },
            streamClientProvider = { client },
            idleTimeoutMillis = 5_000L,
            ioDispatcher = dispatcher,
            watchdogDispatcher = dispatcher,
        )
    }

    private fun createBlockingTransport(
        idleTimeoutMillis: Long,
        bodyFactory: () -> ResponseBody,
    ): CloudAiChatTransport {
        val client = ApiClient(
            httpClient = OkHttpClient.Builder()
                .addInterceptor(
                    fakeTransport { request ->
                        responseOf(request, 200, headers = mapOf("X-Request-Id" to "req-blk"))
                            .newBuilder()
                            .body(bodyFactory())
                            .build()
                    },
                )
                .build(),
            baseUrl = TEST_BASE_URL,
            tokenProvider = { "token" },
            onUnauthorized = { null },
            ioDispatcher = Dispatchers.IO,
        )
        return CloudAiChatTransport(
            baseUrl = TEST_BASE_URL,
            nonStreamClientProvider = { client },
            streamClientProvider = { client },
            idleTimeoutMillis = idleTimeoutMillis,
            ioDispatcher = Dispatchers.IO,
            watchdogDispatcher = Dispatchers.Default,
        )
    }

    private fun sseResponse(request: Request, body: String) =
        responseOf(request, 200, headers = mapOf("X-Request-Id" to "req-1"))
            .newBuilder()
            .body(body.toResponseBody("text/event-stream".toMediaType()))
            .build()

    private fun blockingSseBody(
        queue: BlockingQueue<String>,
        onClose: () -> Unit = {},
    ): ResponseBody {
        val closed = AtomicBoolean(false)
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (closed.get()) throw IOException("stream closed")
                return try {
                    val line = queue.take()
                    if (closed.get()) throw IOException("stream closed")
                    val bytes = line.toByteArray()
                    sink.write(bytes)
                    bytes.size.toLong()
                } catch (_: InterruptedException) {
                    throw InterruptedIOException("interrupted")
                }
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    onClose()
                    // 放入空串唤醒阻塞在 take() 的读线程，让其立刻感知 closed 退出
                    queue.offer("")
                }
            }
        }.buffer()

        return object : ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength() = -1L
            override fun source() = source
        }
    }
}
