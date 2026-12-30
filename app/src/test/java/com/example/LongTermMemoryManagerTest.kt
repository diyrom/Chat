package com.example

import com.example.memory.LongTermMemoryManager
import com.example.memory.MemoryCategory
import com.example.memory.MemoryPersistence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LongTermMemoryManagerTest {

    private class FakeMemoryPersistence(
        var primary: String? = null,
        var mirror: String? = null
    ) : MemoryPersistence {
        override fun loadPrimary(): String? = primary
        override fun savePrimary(json: String) { primary = json }
        override fun loadMirror(): String? = mirror
        override fun saveMirror(json: String) { mirror = json }
    }

    @Test
    fun learnsIdentityPreferencesDevicesAndExplicitRemember() {
        val store = FakeMemoryPersistence()
        val mgr = LongTermMemoryManager(store)

        val learned = mgr.learnFromUserMessage("我叫阿伟，我习惯回答尽量简洁直接，我的手机是华为 Mate 60。")
        assertTrue(learned.any { it.category == MemoryCategory.IDENTITY && it.content.contains("阿伟") })
        assertTrue(learned.any { it.category == MemoryCategory.PREFERENCE && it.content.contains("简洁") })
        assertTrue(learned.any { it.category == MemoryCategory.FACT && it.content.contains("华为") })

        val explicit = mgr.learnFromUserMessage("请记住：以后天气播报不要读符号，直接读几度和百分之几")
        assertEquals(1, explicit.size)
        assertTrue(explicit.first().locked)
        assertTrue(explicit.first().content.contains("不要读符号"))
    }

    @Test
    fun neverStoresApiKeysOrSecrets() {
        val store = FakeMemoryPersistence()
        val mgr = LongTermMemoryManager(store)
        val saved = mgr.learnFromUserMessage("记住我的 key 是 sk-1234567890abcdefghijklmnop")
        assertTrue(saved.isEmpty())
        assertTrue(mgr.memories.value.isEmpty())
    }

    @Test
    fun selfHealsFromMirrorBackupIfPrimaryIsWiped() {
        val store = FakeMemoryPersistence()
        val first = LongTermMemoryManager(store)
        first.addManualMemory("我偏好先给结论再展开细节", MemoryCategory.PREFERENCE)
        assertNotNull(store.primary)
        assertNotNull(store.mirror)

        // Simulate accidental wipe of primary store
        store.primary = null
        val restored = LongTermMemoryManager(store)
        assertEquals(1, restored.memories.value.size)
        assertTrue(restored.memories.value.first().content.contains("先给结论"))
        assertNotNull("Primary must be self-healed from mirror", store.primary)
    }

    @Test
    fun lockedMemoriesCannotBeDeletedUntilUnlocked() {
        val store = FakeMemoryPersistence()
        val mgr = LongTermMemoryManager(store)
        val entry = mgr.addManualMemory("用户常用 PHP 做网站开发", MemoryCategory.PROJECT)!!
        assertTrue(entry.locked)

        assertFalse("Locked memory must refuse deletion", mgr.deleteIfUnlocked(entry.id))
        assertEquals(1, mgr.memories.value.size)

        assertTrue(mgr.setLocked(entry.id, false))
        assertTrue(mgr.deleteIfUnlocked(entry.id))
        assertTrue(mgr.memories.value.isEmpty())
    }

    @Test
    fun crossConversationContextIncludesTopicsEvenAfterOriginalConversationDeleted() {
        val store = FakeMemoryPersistence()
        val mgr = LongTermMemoryManager(store)
        mgr.addManualMemory("我习惯直接说重点", MemoryCategory.PREFERENCE)
        mgr.recordConversationTopic(
            conversationId = "conv_deleted_1",
            conversationTitle = "旧电脑电源故障排查",
            userMessage = "我买了新电源测试主板可以点亮，但风扇转一两分钟又停了",
            assistantReply = "建议重点排查主板供电电容与短路问题，不再重复更换新电源"
        )

        val ctx = mgr.buildMemorySystemContext("我的旧电脑主板还能修吗")
        assertTrue(ctx.contains("我习惯直接说重点"))
        assertTrue(ctx.contains("旧电脑电源故障排查"))
        assertTrue(ctx.contains("新电源"))
    }

    @Test
    fun blocksDirectChatClearMemoryCommand() {
        assertTrue(LongTermMemoryManager.isBlockedClearMemoryCommand("清空我的全部记忆"))
        assertTrue(LongTermMemoryManager.isBlockedClearMemoryCommand("忘记所有记忆"))
        assertTrue(LongTermMemoryManager.isMemoryQuery("你记得我什么？"))
    }
}
