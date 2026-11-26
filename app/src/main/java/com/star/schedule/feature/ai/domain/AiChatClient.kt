package com.star.schedule.feature.ai.domain

import kotlinx.coroutines.flow.Flow

interface AiChatClient {
    suspend fun complete(request: AiChatRequest): AiChatResult

    fun stream(request: AiChatRequest): Flow<AiChatStreamEvent>
}
