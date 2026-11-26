package com.star.schedule.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatRequestValidatorTest {

    @Test
    fun `accepts valid request`() {
        val request = AiChatRequest(
            messages = listOf(
                AiChatMessage(AiChatRole.System, "你是星课表助手"),
                AiChatMessage(AiChatRole.User, "帮我整理课表"),
            ),
            topP = 0.8,
            stop = listOf("END", "STOP"),
        )

        assertNull(AiChatRequestValidator.validate(request))
    }

    @Test
    fun `rejects empty messages and over 100 messages`() {
        val emptyError = AiChatRequestValidator.validate(AiChatRequest(messages = emptyList()))
        assertTrue(emptyError is AiChatError.InvalidRequest)

        val tooMany = List(AiChatRequestValidator.MAX_MESSAGES + 1) {
            AiChatMessage(AiChatRole.User, "hi")
        }
        val countError = AiChatRequestValidator.validate(AiChatRequest(messages = tooMany))
        assertTrue(countError is AiChatError.InvalidRequest)
    }

    @Test
    fun `rejects blank message content`() {
        val error = AiChatRequestValidator.validate(
            AiChatRequest(
                messages = listOf(AiChatMessage(AiChatRole.User, "   \n\t ")),
            ),
        )
        assertTrue(error is AiChatError.InvalidRequest)
    }

    @Test
    fun `checks UTF-8 byte boundary at 131072 bytes`() {
        // 每个中文字符占 3 UTF-8 字节：43690 * 3 + 2 = 131072 刚好合法；再加 1 字节超限
        val exactText = "课".repeat(43_690) + "ab"
        assertEquals(AiChatRequestValidator.DEFAULT_MAX_INPUT_BYTES, exactText.encodeToByteArray().size)
        assertNull(
            AiChatRequestValidator.validate(
                AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, exactText))),
            ),
        )

        val overByOne = exactText + "c"
        val error = AiChatRequestValidator.validate(
            AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, overByOne))),
        )
        assertTrue(error is AiChatError.PayloadTooLarge)
        assertEquals(
            AiChatRequestValidator.DEFAULT_MAX_INPUT_BYTES,
            (error as AiChatError.PayloadTooLarge).maxInputBytes,
        )
    }

    @Test
    fun `rejects invalid topP and more than 4 stop sequences`() {
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = -0.01,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = 1.01,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = Double.NaN,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    stop = listOf("1", "2", "3", "4", "5"),
                ),
            ) is AiChatError.InvalidRequest,
        )
    }
}
