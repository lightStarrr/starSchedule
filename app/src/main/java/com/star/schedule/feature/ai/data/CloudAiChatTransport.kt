package com.star.schedule.feature.ai.data

import com.star.schedule.core.network.ApiClient
import com.star.schedule.core.network.ApiJson
import com.star.schedule.core.network.ApiRequest
import com.star.schedule.core.network.ApiResult
import com.star.schedule.core.network.ApiUrlValidator
import com.star.schedule.core.network.RetryPolicy
import com.star.schedule.core.network.readSseEvents
import com.star.schedule.feature.ai.domain.AiChatCompletion
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatMeta
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiContentPart
import com.star.schedule.feature.ai.domain.AiTokenUsage
import com.star.schedule.feature.ai.domain.AiTool
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.ai.domain.AiToolChoice
import com.star.schedule.feature.ai.domain.ResolvedCloudChatOptions
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 云端 `/ai/chat/completions` 传输实现，同时支持非流式与 SSE 流式转发。
 *
 * 契约要求 `/ai/chat/completions` 严禁自动重试；SSE 端在没有收到 `[DONE]` 或 `event: error`
 * 就遇到 EOF 时必须返回失败，并开启 45 秒帧空闲看门狗主动断开僵尸连接。
 */
internal class CloudAiChatTransport(
    private val baseUrl: String,
    private val nonStreamClientProvider: () -> ApiClient,
    private val streamClientProvider: () -> ApiClient,
    private val idleTimeoutMillis: Long = DEFAULT_SSE_IDLE_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val watchdogDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockNanos: () -> Long = System::nanoTime,
) {
    private val nonStreamClient by lazy(nonStreamClientProvider)
    private val streamClient by lazy(streamClientProvider)

    suspend fun complete(
        request: AiChatRequest,
        options: ResolvedCloudChatOptions,
    ): AiChatResult {
        if (!ApiUrlValidator.isUsable(baseUrl)) {
            return AiChatResult.Failure(AiChatError.Network("API 地址不可用"))
        }
        AiChatRequestValidator.validate(request)?.let { return AiChatResult.Failure(it) }

        val payload = encodeRequest(request, options, stream = false)
        val apiRequest = ApiRequest(
            method = "POST",
            path = PATH_CHAT_COMPLETIONS,
            body = payload,
            retryPolicy = RetryPolicy.None,
        )
        return when (
            val result = nonStreamClient.call(apiRequest) { body ->
                ApiJson.decodeFromString<CloudChatResponseDto>(body)
            }
        ) {
            is ApiResult.Success -> toCompletionResult(result.value)
            is ApiResult.Failure -> AiChatResult.Failure(mapApiErrorToAiChatError(result.error))
        }
    }

    fun stream(
        request: AiChatRequest,
        options: ResolvedCloudChatOptions,
    ): Flow<AiChatStreamEvent> = channelFlow {
        if (!ApiUrlValidator.isUsable(baseUrl)) {
            send(AiChatStreamEvent.Failed(AiChatError.Network("API 地址不可用")))
            return@channelFlow
        }
        AiChatRequestValidator.validate(request)?.let {
            send(AiChatStreamEvent.Failed(it))
            return@channelFlow
        }

        val payload = encodeRequest(request, options, stream = true)
        val apiRequest = ApiRequest(
            method = "POST",
            path = PATH_CHAT_COMPLETIONS,
            body = payload,
            retryPolicy = RetryPolicy.None,
            headers = mapOf(HEADER_ACCEPT to MEDIA_TYPE_EVENT_STREAM),
        )

        val stream = when (val opened = streamClient.openStream(apiRequest)) {
            is ApiResult.Success -> opened.value
            is ApiResult.Failure -> {
                send(AiChatStreamEvent.Failed(mapApiErrorToAiChatError(opened.error)))
                return@channelFlow
            }
        }

        var effectiveRequestId = stream.requestId
        var lastFinishReason: String? = null
        var lastUsage: AiTokenUsage? = null
        val toolCallAccumulator = AiToolCallAccumulator()
        val terminated = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val lastActivityNanos = AtomicLong(clockNanos())

        // 阻塞在 OkHttp readUtf8Line 时不会自动响应协程取消，必须由旁路协程在取消瞬间主动 cancel() 断流。
        val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!terminated.get()) {
                    stream.cancel()
                }
            }
        }

        val watchdogJob = launch(watchdogDispatcher) {
            while (true) {
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(clockNanos() - lastActivityNanos.get())
                val remainingMs = idleTimeoutMillis - elapsedMs
                if (remainingMs <= 0L) {
                    timedOut.set(true)
                    stream.cancel()
                    break
                }
                delay(remainingMs)
            }
        }

        try {
            stream.use { openedStream ->
                withContext(ioDispatcher) {
                    readSseEvents(
                        source = openedStream.body.source(),
                        onLineRead = { lastActivityNanos.set(clockNanos()) },
                        onEvent = { event ->
                            when {
                                event.event == EVENT_ERROR -> {
                                    terminated.set(true)
                                    send(
                                        AiChatStreamEvent.Failed(
                                            mapSseErrorEvent(event.data, effectiveRequestId),
                                        ),
                                    )
                                    false
                                }

                                event.data == DONE_SENTINEL -> {
                                    terminated.set(true)
                                    send(
                                        AiChatStreamEvent.Completed(
                                            finishReason = lastFinishReason,
                                            usage = lastUsage,
                                            requestId = effectiveRequestId,
                                            toolCalls = toolCallAccumulator.build(),
                                        ),
                                    )
                                    false
                                }

                                event.event == EVENT_META -> {
                                    runCatching { ApiJson.decodeFromString<CloudSseMetaDto>(event.data) }
                                        .getOrNull()
                                        ?.let { meta ->
                                            if (meta.requestId.isNotBlank()) {
                                                effectiveRequestId = meta.requestId
                                            }
                                            send(
                                                AiChatStreamEvent.Meta(
                                                    AiChatMeta(
                                                        id = meta.id,
                                                        model = meta.model,
                                                        alias = meta.alias,
                                                        requestId = meta.requestId,
                                                    ),
                                                ),
                                            )
                                        }
                                    true
                                }

                                else -> {
                                    val chunk = runCatching {
                                        ApiJson.decodeFromString<CloudSseChunkDto>(event.data)
                                    }.getOrNull()
                                    if (chunk != null) {
                                        for (choice in chunk.choices) {
                                            val reasoning = choice.delta.reasoningContent
                                                ?: choice.delta.reasoning
                                            if (!reasoning.isNullOrEmpty()) {
                                                send(AiChatStreamEvent.ReasoningDelta(reasoning))
                                            }
                                            val content = choice.delta.content
                                            if (!content.isNullOrEmpty()) {
                                                send(AiChatStreamEvent.ContentDelta(content))
                                            }
                                            for (toolDelta in choice.delta.toolCalls) {
                                                val fnName = toolDelta.function?.name
                                                val fnArgs = toolDelta.function?.arguments
                                                toolCallAccumulator.append(
                                                    index = toolDelta.index,
                                                    id = toolDelta.id,
                                                    type = toolDelta.type,
                                                    name = fnName,
                                                    argumentsDelta = fnArgs,
                                                    extraContent = toolDelta.extraContent,
                                                )
                                                send(
                                                    AiChatStreamEvent.ToolCallDelta(
                                                        index = toolDelta.index,
                                                        id = toolDelta.id,
                                                        type = toolDelta.type,
                                                        name = fnName,
                                                        argumentsDelta = fnArgs,
                                                        extraContent = toolDelta.extraContent,
                                                    ),
                                                )
                                            }
                                            choice.finishReason?.takeIf { it.isNotBlank() }?.let {
                                                lastFinishReason = it
                                            }
                                        }
                                        chunk.usage?.toDomain()?.let { usage ->
                                            lastUsage = usage
                                            send(AiChatStreamEvent.Usage(usage))
                                        }
                                    }
                                    true
                                }
                            }
                        },
                    )
                }
            }

            if (!terminated.get()) {
                val error = if (timedOut.get()) {
                    AiChatError.Timeout("模型响应超时，请重试", effectiveRequestId)
                } else {
                    AiChatError.StreamInterrupted("模型连接已中断，回答未完整生成，请重试", effectiveRequestId)
                }
                send(AiChatStreamEvent.Failed(error))
            }
        } catch (cancel: CancellationException) {
            stream.cancel()
            throw cancel
        } catch (_: IOException) {
            if (!terminated.get()) {
                val error = if (timedOut.get()) {
                    AiChatError.Timeout("模型响应超时，请重试", effectiveRequestId)
                } else {
                    AiChatError.StreamInterrupted("模型连接已中断，回答未完整生成，请重试", effectiveRequestId)
                }
                send(AiChatStreamEvent.Failed(error))
            }
        } finally {
            watchdogJob.cancel()
            cancellationWatcher.cancel()
            if (!terminated.get()) {
                stream.cancel()
            }
        }
    }.flowOn(ioDispatcher)

    private fun encodeRequest(
        request: AiChatRequest,
        options: ResolvedCloudChatOptions,
        stream: Boolean,
    ): String {
        val dto = CloudChatRequestDto(
            messages = request.messages.map { it.toDto() },
            tools = request.tools.takeIf { it.isNotEmpty() }?.map { it.toDto() },
            toolChoice = request.toolChoice?.toJsonElement(),
            parallelToolCalls = request.parallelToolCalls,
            model = options.modelAlias,
            reasoningEffort = options.reasoningEffort?.wireValue,
            topP = request.topP,
            stop = request.stop.takeIf { it.isNotEmpty() },
            stream = stream,
        )
        return ApiJson.encodeToString(dto)
    }

    private fun AiChatMessage.toDto(): CloudChatMessageDto {
        // 多模态消息编码为 JSON 数组；assistant 仅带 tool_calls 时写 "content":null；其余保持纯文本字符串。
        val serializedContent: JsonElement = when {
            parts.isNotEmpty() -> parts.toJsonArray()
            role == AiChatRole.Assistant && content.isEmpty() && toolCalls.isNotEmpty() -> JsonNull
            else -> JsonPrimitive(content)
        }
        return CloudChatMessageDto(
            role = role.wireValue,
            content = serializedContent,
            reasoningContent = reasoningContent,
            name = name,
            toolCallId = toolCallId,
            toolCalls = toolCalls.takeIf { it.isNotEmpty() }?.map { it.toDto() },
        )
    }

    private fun List<AiContentPart>.toJsonArray(): JsonArray = buildJsonArray {
        for (part in this@toJsonArray) {
            when (part) {
                is AiContentPart.Text -> add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", part.text)
                    },
                )

                is AiContentPart.ImageUrl -> add(
                    buildJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") {
                            put("url", part.url)
                            part.detail?.let { detail ->
                                put("detail", detail.wireValue)
                            }
                        }
                    },
                )
            }
        }
    }

    private fun AiTool.toDto() = CloudToolDto(
        type = type,
        function = CloudToolFunctionDto(
            name = function.name,
            description = function.description,
            parameters = function.parameters,
            strict = function.strict,
        ),
    )

    private fun AiToolCall.toDto() = CloudRequestToolCallDto(
        id = id,
        type = type,
        function = CloudRequestToolCallFunctionDto(
            name = function.name,
            arguments = function.arguments,
        ),
        extraContent = extraContent,
    )

    private fun AiToolChoice.toJsonElement(): JsonElement = when (this) {
        AiToolChoice.None -> JsonPrimitive("none")
        AiToolChoice.Auto -> JsonPrimitive("auto")
        AiToolChoice.Required -> JsonPrimitive("required")
        is AiToolChoice.Function -> buildJsonObject {
            put("type", AiTool.TYPE_FUNCTION)
            putJsonObject("function") { put("name", name) }
        }
    }

    private fun toCompletionResult(dto: CloudChatResponseDto): AiChatResult {
        val firstChoice = dto.choices.firstOrNull()
            ?: return AiChatResult.Failure(
                AiChatError.Parse("服务端返回结果为空", dto.requestId),
            )
        val completion = AiChatCompletion(
            id = dto.id,
            model = dto.model,
            content = firstChoice.message.content.orEmpty(),
            reasoningContent = firstChoice.message.reasoningContent ?: firstChoice.message.reasoning,
            finishReason = firstChoice.finishReason,
            usage = dto.usage?.toDomain(),
            requestId = dto.requestId,
            toolCalls = firstChoice.message.toolCalls.map { it.toDomain() },
        )
        return AiChatResult.Success(completion)
    }

    private fun CloudToolCallDto.toDomain() = AiToolCall(
        id = id,
        function = AiToolCallFunction(
            name = function.name,
            arguments = function.arguments,
        ),
        type = type.ifBlank { AiTool.TYPE_FUNCTION },
        extraContent = extraContent,
    )

    private fun CloudTokenUsageDto.toDomain() = AiTokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        estimated = estimated,
        cachedTokens = cachedTokens,
    )

    companion object {
        const val DEFAULT_SSE_IDLE_TIMEOUT_MS = 45_000L
        private const val PATH_CHAT_COMPLETIONS = "ai/chat/completions"
        private const val HEADER_ACCEPT = "Accept"
        private const val MEDIA_TYPE_EVENT_STREAM = "text/event-stream"
        private const val EVENT_META = "meta"
        private const val EVENT_ERROR = "error"
        private const val DONE_SENTINEL = "[DONE]"
    }
}
