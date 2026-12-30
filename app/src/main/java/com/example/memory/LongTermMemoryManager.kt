package com.example.memory

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class MemoryCategory(val label: String, val priority: Int) {
    IDENTITY("身份与称呼", 5),
    PREFERENCE("习惯与喜好", 4),
    FACT("设备与长期事实", 3),
    PROJECT("项目与常办事项", 2),
    TOPIC("聊过的事", 1);

    companion object {
        fun fromName(raw: String): MemoryCategory =
            entries.firstOrNull { it.name == raw } ?: TOPIC
    }
}

data class MemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val category: MemoryCategory,
    val content: String,
    val source: String = "自动学习", // "自动学习" | "手动添加" | "对话摘要"
    val confidence: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val locked: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("category", category.name)
        put("content", content)
        put("source", source)
        put("confidence", confidence)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("locked", locked)
    }

    companion object {
        fun fromJson(obj: JSONObject): MemoryEntry? {
            val content = obj.optString("content").trim()
            if (content.isBlank()) return null
            val created = obj.optLong("createdAt", System.currentTimeMillis())
            return MemoryEntry(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                category = MemoryCategory.fromName(obj.optString("category")),
                content = content,
                source = obj.optString("source").ifBlank { "自动学习" },
                confidence = obj.optInt("confidence", 1).coerceAtLeast(1),
                createdAt = created,
                updatedAt = obj.optLong("updatedAt", created),
                locked = obj.optBoolean("locked", true)
            )
        }
    }
}

interface MemoryPersistence {
    fun loadPrimary(): String?
    fun savePrimary(json: String)
    fun loadMirror(): String?
    fun saveMirror(json: String)
}

/**
 * Deletion-proof, self-learning local long-term memory vault.
 *
 * Stored completely separately from Room conversations DB and workspace files,
 * with dual redundant storage (SharedPreferences + atomic backup JSON file).
 * Automatically self-heals if either copy is wiped or corrupted, and protects
 * entries with a default-on lock so deleting chats or clearing history NEVER
 * erases what OmniChat learned about the user.
 */
class LongTermMemoryManager(
    private val persistence: MemoryPersistence,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _memories = MutableStateFlow<List<MemoryEntry>>(loadWithSelfHeal())
    val memories: StateFlow<List<MemoryEntry>> = _memories.asStateFlow()

    @Synchronized
    fun addManualMemory(
        content: String,
        category: MemoryCategory = MemoryCategory.PREFERENCE
    ): MemoryEntry? {
        val cleaned = sanitizeContent(content)
        if (cleaned.length < 2) return null
        return upsertNormalized(
            category = category,
            content = cleaned,
            source = "手动添加",
            forceLock = true
        )
    }

    /**
     * Automatically learns user identity, habits, preferences, devices, and ongoing facts
     * from a single user message. Never stores API keys, passwords, or secrets.
     */
    @Synchronized
    fun learnFromUserMessage(rawMessage: String): List<MemoryEntry> {
        val text = rawMessage.trim()
        if (text.length < 4 || containsSensitiveSecret(text)) return emptyList()
        val extracted = extractCandidates(text)
        if (extracted.isEmpty()) return emptyList()
        val added = mutableListOf<MemoryEntry>()
        extracted.forEach { (cat, fact) ->
            val cleaned = sanitizeContent(fact)
            if (cleaned.length >= 2) {
                upsertNormalized(cat, cleaned, source = "自动学习", forceLock = true)?.let {
                    added.add(it)
                }
            }
        }
        return added
    }

    /**
     * Saves a compact cross-conversation topic summary so the AI still remembers
     * what the user discussed even after the original conversation is deleted.
     */
    @Synchronized
    fun recordConversationTopic(
        conversationId: String,
        conversationTitle: String,
        userMessage: String,
        assistantReply: String = ""
    ): MemoryEntry? {
        val cleanUser = sanitizeContent(
            userMessage.replace(Regex("""\[已附带[^\]]*]"""), "").replace("\n", " ").trim()
        )
        if (cleanUser.length < 8 || containsSensitiveSecret(cleanUser)) return null
        if (isLowValueChitchat(cleanUser)) return null

        val dateTag = formatShortDate(clock())
        val titleClean = conversationTitle.trim().take(24)
        val userSnippet = cleanUser.take(80)
        val replyHint = sanitizeContent(
            assistantReply
                .replace(Regex("""```[\s\S]*?```"""), "[代码]")
                .replace(Regex("""[#*>`]+"""), "")
                .replace("\n", " ")
                .trim()
        ).take(48)

        val summaryText = buildString {
            append("[$dateTag] ")
            if (titleClean.isNotBlank() && titleClean != "新对话") {
                append("话题「").append(titleClean).append("」：")
            }
            append(userSnippet)
            if (replyHint.length >= 10) {
                append("（结论要点：").append(replyHint).append("）")
            }
        }

        val topicKey = "topic_${conversationId.ifBlank { cleanUser.take(12) }}"
        val current = _memories.value.toMutableList()
        val now = clock()
        val existingIdx = current.indexOfFirst { it.id == topicKey }
        val entry = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            prev.copy(
                content = summaryText,
                updatedAt = now,
                confidence = (prev.confidence + 1).coerceAtMost(99)
            ).also { current[existingIdx] = it }
        } else {
            MemoryEntry(
                id = topicKey,
                category = MemoryCategory.TOPIC,
                content = summaryText,
                source = "对话摘要",
                confidence = 1,
                createdAt = now,
                updatedAt = now,
                locked = true
            ).also { current.add(0, it) }
        }

        val compacted = compactList(current)
        _memories.value = compacted
        persistBoth(compacted)
        return entry
    }

    @Synchronized
    fun setLocked(id: String, locked: Boolean): Boolean {
        val current = _memories.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        current[idx] = current[idx].copy(locked = locked, updatedAt = clock())
        _memories.value = current
        persistBoth(current)
        return true
    }

    /**
     * Refuses to delete locked memories so accidental taps or bulk cleanups can never erase them.
     * Caller must explicitly unlock the entry first (or call deleteWithForceUnlock only after confirmation).
     */
    @Synchronized
    fun deleteIfUnlocked(id: String): Boolean {
        val current = _memories.value
        val target = current.firstOrNull { it.id == id } ?: return false
        if (target.locked) return false
        val updated = current.filterNot { it.id == id }
        _memories.value = updated
        persistBoth(updated)
        return true
    }

    @Synchronized
    fun clearUnlockedOnly(): Int {
        val current = _memories.value
        val remaining = current.filter { it.locked }
        val removed = current.size - remaining.size
        if (removed > 0) {
            _memories.value = remaining
            persistBoth(remaining)
        }
        return removed
    }

    /**
     * Only invoked after explicit double-confirmation inside the protected Memory Vault UI.
     */
    @Synchronized
    fun clearAllExplicitlyConfirmed() {
        _memories.value = emptyList()
        persistBoth(emptyList())
    }

    /**
     * Formats the highest-signal cross-conversation memory context to inject into
     * every chat and voice/video call system prompt.
     */
    fun buildMemorySystemContext(
        currentUserPrompt: String = "",
        maxChars: Int = 1500
    ): String {
        val all = _memories.value
        if (all.isEmpty()) return ""

        val profileMemories = all
            .filter { it.category != MemoryCategory.TOPIC }
            .sortedWith(
                compareByDescending<MemoryEntry> { it.category.priority }
                    .thenByDescending { it.confidence }
                    .thenByDescending { it.updatedAt }
            )

        val queryTokens = extractSearchTokens(currentUserPrompt)
        val topicMemories = all
            .filter { it.category == MemoryCategory.TOPIC }
            .sortedWith(
                compareByDescending<MemoryEntry> { entry ->
                    if (queryTokens.isEmpty()) 0 else queryTokens.count { tok -> entry.content.lowercase().contains(tok) }
                }.thenByDescending { it.updatedAt }
            )
            .take(10)

        return buildString {
            append("[长期记忆档案 - 跨对话永久保存，即使删除历史对话也不会丢失。请自然运用这些已知习惯、喜好与过往话题，切勿生硬复读清单；若用户明确纠正旧信息，以最新表述为准]\n")
            if (profileMemories.isNotEmpty()) {
                append("用户画像与习惯喜好：\n")
                for (m in profileMemories) {
                    val line = "• [${m.category.label}] ${m.content}\n"
                    if (length + line.length > maxChars - 360) break
                    append(line)
                }
            }
            if (topicMemories.isNotEmpty()) {
                append("跨对话聊过的事（摘要）：\n")
                for (m in topicMemories) {
                    val line = "• ${m.content}\n"
                    if (length + line.length > maxChars) break
                    append(line)
                }
            }
        }.trim()
    }

    fun buildChatSummaryReport(): String {
        val all = _memories.value
        if (all.isEmpty()) {
            return "长期记忆库目前还是空的。你在对话里提到自己的称呼、喜好、设备、项目或说「记住……」时，我都会自动学下来并永久保存（删除对话也不会丢失）。"
        }
        val grouped = all.groupBy { it.category }
        val lockedCount = all.count { it.locked }
        return buildString {
            append("### 我的永久记忆档案（共 ${all.size} 条 · $lockedCount 条已锁定保护）\n\n")
            MemoryCategory.entries.forEach { cat ->
                val list = grouped[cat].orEmpty().sortedByDescending { it.updatedAt }.take(12)
                if (list.isNotEmpty()) {
                    append("**${cat.label}（${grouped[cat]?.size ?: 0} 条）**\n")
                    list.forEach { m ->
                        val lockIcon = if (m.locked) "🔒" else "🔓"
                        append("• $lockIcon ${m.content}\n")
                    }
                    append("\n")
                }
            }
            append("提示：这些记忆独立保存在受保护的记忆库中，**删除对话框或清空全部历史记录都不会丢失**。如需管理，请前往「偏好设置 → 长期记忆库（防误删）」。")
        }.trim()
    }

    private fun upsertNormalized(
        category: MemoryCategory,
        content: String,
        source: String,
        forceLock: Boolean
    ): MemoryEntry? {
        val current = _memories.value.toMutableList()
        val norm = normalizeForDedup(content)
        if (norm.length < 2) return null

        val now = clock()
        val existingIdx = current.indexOfFirst { entry ->
            entry.category == category &&
                (normalizeForDedup(entry.content) == norm ||
                    (norm.length >= 6 && normalizeForDedup(entry.content).contains(norm)) ||
                    (normalizeForDedup(entry.content).length >= 6 && norm.contains(normalizeForDedup(entry.content))))
        }

        val saved = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            val mergedContent = if (content.length >= prev.content.length && content.length <= 160) content else prev.content
            prev.copy(
                content = mergedContent,
                confidence = (prev.confidence + 1).coerceAtMost(99),
                updatedAt = now,
                locked = prev.locked || forceLock
            ).also { current[existingIdx] = it }
        } else {
            MemoryEntry(
                category = category,
                content = content.take(160),
                source = source,
                confidence = 1,
                createdAt = now,
                updatedAt = now,
                locked = forceLock
            ).also { current.add(0, it) }
        }

        val compacted = compactList(current)
        _memories.value = compacted
        persistBoth(compacted)
        return saved
    }

    private fun compactList(list: List<MemoryEntry>): List<MemoryEntry> {
        val profile = list
            .filter { it.category != MemoryCategory.TOPIC }
            .sortedWith(
                compareByDescending<MemoryEntry> { it.locked }
                    .thenByDescending { it.category.priority }
                    .thenByDescending { it.confidence }
                    .thenByDescending { it.updatedAt }
            )
            .take(MAX_PROFILE_ENTRIES)

        val topics = list
            .filter { it.category == MemoryCategory.TOPIC }
            .sortedByDescending { it.updatedAt }
            .take(MAX_TOPIC_ENTRIES)

        return (profile + topics).sortedByDescending { it.updatedAt }
    }

    private fun loadWithSelfHeal(): List<MemoryEntry> {
        val primaryRaw = runCatching { persistence.loadPrimary() }.getOrNull()
        val mirrorRaw = runCatching { persistence.loadMirror() }.getOrNull()

        val primaryList = parseJsonArray(primaryRaw)
        val mirrorList = parseJsonArray(mirrorRaw)

        return when {
            primaryList != null && primaryList.isNotEmpty() -> {
                if (mirrorList == null || mirrorList.isEmpty()) {
                    runCatching { persistence.saveMirror(encodeJson(primaryList)) }
                }
                primaryList
            }
            mirrorList != null && mirrorList.isNotEmpty() -> {
                // Self-heal primary from redundant backup!
                runCatching { persistence.savePrimary(encodeJson(mirrorList)) }
                mirrorList
            }
            primaryList != null -> primaryList
            mirrorList != null -> mirrorList
            else -> emptyList()
        }
    }

    private fun persistBoth(list: List<MemoryEntry>) {
        val json = encodeJson(list)
        runCatching { persistence.savePrimary(json) }
        runCatching { persistence.saveMirror(json) }
    }

    private fun encodeJson(list: List<MemoryEntry>): String {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    private fun parseJsonArray(raw: String?): List<MemoryEntry>? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    MemoryEntry.fromJson(obj)?.let { add(it) }
                }
            }
        }.getOrNull()
    }

    companion object {
        const val MAX_PROFILE_ENTRIES = 80
        const val MAX_TOPIC_ENTRIES = 40
        private const val PREFS_NAME = "omnichat_permanent_memory"
        private const val KEY_MEMORIES = "memories_json_v1"

        private val SECRET_PATTERNS = Regex(
            """(sk-[A-Za-z0-9_\-]{12,}|AIza[0-9A-Za-z_\-]{20,}|Bearer\s+[A-Za-z0-9._\-]{12,}|密码[:：]?\s*\S{4,}|验证码[:：]?\s*\d{4,8})""",
            RegexOption.IGNORE_CASE
        )

        private val EXPLICIT_REMEMBER_REGEX = Regex(
            """^(?:请|帮我|麻烦)?(?:记住|记下来|记一下|别忘了|牢记|保存记忆)[：:，,\s]*(.+)$"""
        )

        private val QUERY_MEMORY_REGEX = Regex(
            """(你记得我什么|你知道我什么|我的记忆|查看记忆|记忆库|永久记忆|记住我哪些|你记住了什么)"""
        )

        private val CLEAR_MEMORY_BLOCK_REGEX = Regex(
            """(清空|删除|清除|重置|忘记)(?:我的|你的|全部|所有|一切|永久|长期|的)*记忆"""
        )

        private val IDENTITY_PATTERNS = listOf(
            Regex("""(?:我叫|叫我|我的名字是|称呼我为?)([^\n，。！？,!.?]{1,18})"""),
            Regex("""(?:我住在|我在|我目前在)([^\n，。！？,!.?]{2,20}(?:市|省|区|县|工作|上班|生活))"""),
            Regex("""(?:我是做|我的职业是|我从事)([^\n，。！？,!.?]{2,24})""")
        )

        private val PREFERENCE_PATTERNS = listOf(
            Regex("""(?:我喜欢|我偏好|我习惯|我更喜欢|我比较喜欢|我平时习惯|我只用|我常用|以后请|以后都)([^\n。！？!?]{2,48})"""),
            Regex("""(?:我不喜欢|我讨厌|我不想|不要再|别再给我|切记不要)([^\n。！？!?]{2,48})""")
        )

        private val FACT_PATTERNS = listOf(
            Regex("""(?:我的手机是|我用的是|我的电脑|我已经换了|我新买了|我买了一[台个根条套])([^\n。！？!?]{2,52})""")
        )

        private val PROJECT_PATTERNS = listOf(
            Regex("""(?:我的项目是|我正在做|我的网站是|我的应用是|我的App是|我在开发)([^\n。！？!?]{2,52})""", RegexOption.IGNORE_CASE)
        )

        fun detectExplicitRemember(rawPrompt: String): String? {
            val trimmed = rawPrompt.trim()
            if (trimmed.length > 260) return null
            val match = EXPLICIT_REMEMBER_REGEX.find(trimmed) ?: return null
            val body = match.groupValues[1].trim()
            if (body.length < 2 || containsSensitiveSecret(body)) return null
            return body
        }

        fun isMemoryQuery(rawPrompt: String): Boolean {
            val trimmed = rawPrompt.trim()
            return trimmed.length <= 40 && QUERY_MEMORY_REGEX.containsMatchIn(trimmed)
        }

        fun isBlockedClearMemoryCommand(rawPrompt: String): Boolean {
            val trimmed = rawPrompt.trim()
            return trimmed.length <= 36 && CLEAR_MEMORY_BLOCK_REGEX.containsMatchIn(trimmed)
        }

        fun extractCandidates(text: String): List<Pair<MemoryCategory, String>> {
            val results = mutableListOf<Pair<MemoryCategory, String>>()

            // Explicit "记住..." always wins
            detectExplicitRemember(text)?.let {
                val cat = when {
                    it.contains("喜欢") || it.contains("习惯") || it.contains("不要") || it.contains("偏好") ->
                        MemoryCategory.PREFERENCE
                    it.contains("我叫") || it.contains("叫我") || it.contains("住在") ->
                        MemoryCategory.IDENTITY
                    it.contains("项目") || it.contains("网站") || it.contains("app", ignoreCase = true) ->
                        MemoryCategory.PROJECT
                    else -> MemoryCategory.FACT
                }
                results.add(cat to it)
                return results
            }

            // Skip long pasted logs/code blocks when auto-learning
            if (text.contains("```") || text.contains("<?php") || text.length > 600) {
                return emptyList()
            }

            val sentences = text.split(Regex("""[。！？；\n!?]+"""))
                .map { it.trim() }
                .filter { it.length in 4..100 }

            for (s in sentences) {
                // Skip pure questions like "我喜欢什么？"
                if (s.endsWith("吗") || s.endsWith("呢") || s.contains("什么") && s.contains("?")) continue

                IDENTITY_PATTERNS.forEach { rx ->
                    rx.find(s)?.let { m ->
                        val full = m.value.trim().trim('，', ',', '、', ' ')
                        if (full.length in 3..42) results.add(MemoryCategory.IDENTITY to full)
                    }
                }
                PREFERENCE_PATTERNS.forEach { rx ->
                    rx.find(s)?.let { m ->
                        val full = m.value.trim().trim('，', ',', '、', ' ')
                        if (full.length in 4..56 && !full.contains("什么") && !full.contains("怎么")) {
                            results.add(MemoryCategory.PREFERENCE to full)
                        }
                    }
                }
                FACT_PATTERNS.forEach { rx ->
                    rx.find(s)?.let { m ->
                        val full = m.value.trim().trim('，', ',', '、', ' ')
                        if (full.length in 5..64) results.add(MemoryCategory.FACT to full)
                    }
                }
                PROJECT_PATTERNS.forEach { rx ->
                    rx.find(s)?.let { m ->
                        val full = m.value.trim().trim('，', ',', '、', ' ')
                        if (full.length in 5..64) results.add(MemoryCategory.PROJECT to full)
                    }
                }
            }

            return results.distinctBy { "${it.first.name}:${normalizeForDedup(it.second)}" }.take(6)
        }

        fun containsSensitiveSecret(text: String): Boolean = SECRET_PATTERNS.containsMatchIn(text)

        private fun sanitizeContent(raw: String): String =
            raw.replace(SECRET_PATTERNS, "***")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .trim('"', '“', '”', '。', '，', ',')

        private fun normalizeForDedup(text: String): String =
            text.lowercase().replace(Regex("""[\s\p{P}\p{S}]+"""), "")

        private fun isLowValueChitchat(text: String): Boolean {
            val low = setOf("你好", "您好", "嗨", "哈喽", "在吗", "谢谢", "好的", "可以", "嗯", "哦", "再见", "测试", "hi", "hello", "ok")
            return normalizeForDedup(text) in low
        }

        private fun extractSearchTokens(prompt: String): Set<String> {
            val clean = prompt.lowercase().trim()
            if (clean.length < 2) return emptySet()
            val latin = Regex("""[a-z0-9_.\-]{2,}""").findAll(clean).map { it.value }.toMutableSet()
            val cjk = Regex("""[\u4E00-\u9FFF]{2,}""").findAll(clean).flatMap { match ->
                val w = match.value
                if (w.length <= 4) sequenceOf(w)
                else (0..w.length - 2).asSequence().map { w.substring(it, it + 2) }.take(8)
            }
            latin.addAll(cjk)
            return latin.take(16).toSet()
        }

        private fun formatShortDate(timeMs: Long): String =
            SimpleDateFormat("MM-dd", Locale.US).format(Date(timeMs))

        fun createAndroid(context: Context): LongTermMemoryManager {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mirrorDir = File(appCtx.filesDir, "protected_memory_vault")
            val mirrorFile = File(mirrorDir, "memories_mirror.json")
            return LongTermMemoryManager(
                persistence = object : MemoryPersistence {
                    override fun loadPrimary(): String? = prefs.getString(KEY_MEMORIES, null)
                    override fun savePrimary(json: String) {
                        prefs.edit().putString(KEY_MEMORIES, json).apply()
                    }
                    override fun loadMirror(): String? =
                        if (mirrorFile.exists()) mirrorFile.readText(Charsets.UTF_8) else null
                    override fun saveMirror(json: String) {
                        mirrorDir.mkdirs()
                        val tmp = File(mirrorDir, "memories_mirror.json.tmp")
                        tmp.writeText(json, Charsets.UTF_8)
                        if (!tmp.renameTo(mirrorFile)) {
                            tmp.copyTo(mirrorFile, overwrite = true)
                            tmp.delete()
                        }
                    }
                }
            )
        }
    }
}
