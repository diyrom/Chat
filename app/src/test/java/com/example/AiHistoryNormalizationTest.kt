package com.example

import com.example.data.local.MessageEntity
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.remote.AiApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiHistoryNormalizationTest {

    private fun msg(
        id: String,
        role: String,
        content: String,
        isError: Boolean = false,
        attachmentsJson: String = "[]",
        ts: Long = 1L
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        role = role,
        content = content,
        attachmentsJson = attachmentsJson,
        isError = isError,
        timestamp = ts
    )

    @Test
    fun dropsErrorsAndPlaceholdersAndMergesAdjacentSameRoleMessages() {
        val raw = listOf(
            msg("0", "assistant", "旧的欢迎消息", ts = 1),
            msg("1", "user", "我住桂林阳朔县", ts = 2),
            msg("2", "assistant", "接口超时", isError = true, ts = 3),
            msg("3", "user", "帮我查一下明天天气", ts = 4),
            msg("4", "assistant", "（已停止生成）", ts = 5),
            msg("5", "user", "顺便告诉我穿什么衣服", ts = 6),
            msg("6", "assistant", "明天阳朔县小雨，建议带伞。", ts = 7),
            msg("7", "user", "那后天呢？", ts = 8)
        )

        val normalized = AiApiClient.normalizeHistory(raw, requireLeadingUser = true)
        assertEquals(3, normalized.size)
        assertEquals("user", normalized[0].role)
        assertTrue(normalized[0].content.contains("我住桂林阳朔县"))
        assertTrue(normalized[0].content.contains("帮我查一下明天天气"))
        assertTrue(normalized[0].content.contains("顺便告诉我穿什么衣服"))
        assertEquals("assistant", normalized[1].role)
        assertEquals("明天阳朔县小雨，建议带伞。", normalized[1].content)
        assertEquals("user", normalized[2].role)
        assertEquals("那后天呢？", normalized[2].content)
    }

    @Test
    fun preservesAttachmentsWhenMergingConsecutiveUserTurns() {
        val att1 = ChatAttachment("a1", "shot1.jpg", "image/jpeg", AttachmentType.IMAGE, 100L, "/tmp/1.jpg")
        val att2 = ChatAttachment("a2", "shot2.jpg", "image/jpeg", AttachmentType.IMAGE, 200L, "/tmp/2.jpg")
        val raw = listOf(
            msg("1", "user", "", attachmentsJson = ChatAttachment.listToJson(listOf(att1)), ts = 1),
            msg("2", "assistant", "错误", isError = true, ts = 2),
            msg("3", "user", "对比这两张图", attachmentsJson = ChatAttachment.listToJson(listOf(att2)), ts = 3)
        )

        val normalized = AiApiClient.normalizeHistory(raw, requireLeadingUser = true)
        assertEquals(1, normalized.size)
        assertEquals("对比这两张图", normalized[0].content)
        val mergedAtts = ChatAttachment.listFromJson(normalized[0].attachmentsJson)
        assertEquals(2, mergedAtts.size)
        assertEquals(listOf("shot1.jpg", "shot2.jpg"), mergedAtts.map { it.name })
    }

    @Test
    fun capsHistoryWindowAndStartsOnUserTurn() {
        val raw = (1..50).map { i ->
            val role = if (i % 2 == 1) "user" else "assistant"
            msg("$i", role, "msg $i", ts = i.toLong())
        }
        val normalized = AiApiClient.normalizeHistory(raw, requireLeadingUser = true, maxMessages = 10)
        assertEquals("user", normalized.first().role)
        assertTrue(normalized.size <= 10)
        assertEquals("msg 50", normalized.last().content)
    }
}
