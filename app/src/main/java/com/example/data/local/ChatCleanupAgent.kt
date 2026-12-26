package com.example.data.local

/**
 * Local natural-language intent detector so users can tell OmniChat in the chat box:
 * "删除文件" (deletes all uploaded files/ZIPs/extracted folders/exports/cache after confirmation)
 * "把旧的文件都删掉了，保留最近两个" (keeps latest 2 versions)
 * "清理旧聊天记录，只留最新一条" (keeps latest conversation & deletes files of removed ones)
 * Always returns a previewable CleanupPlan requiring explicit confirmation before deletion.
 */
data class CleanupPlan(
    val id: String,
    val title: String,
    val description: String,
    val cleanFiles: Boolean,
    val keepLatestExports: Int,
    val keepLatestProjects: Int,
    val keepLatestAttachments: Int,
    val cleanConversations: Boolean,
    val keepLatestConversations: Int,
    val cleanTtsCache: Boolean = true
)

object ChatCleanupAgent {
    private val DELETE_VERBS = listOf(
        "删掉", "删除", "清理", "清除", "清空", "删了", "移除", "释放", "瘦身", "clean", "delete"
    )
    private val FILE_TARGETS = listOf(
        "文件", "图片", "照片", "截图", "文档", "视频", "素材", "附件",
        "测试文件", "上传的", "版本", "压缩包", "zip", "备份", "旧包", "代码包", "缓存", "迭代"
    )
    private val CHAT_TARGETS = listOf("聊天记录", "对话", "会话", "历史记录", "记录")
    private val OLD_ONLY_HINTS = listOf("旧的", "旧文件", "旧版本", "旧附件", "旧包", "旧对话", "旧记录", "历史", "多余", "冗余", "过期")

    fun detectCleanupIntent(rawPrompt: String): CleanupPlan? {
        val text = rawPrompt.trim().lowercase()
        if (text.length > 90) return null // avoid hijacking long coding prompts that happen to mention "delete"
        val hasDeleteVerb = DELETE_VERBS.any { text.contains(it) }
        if (!hasDeleteVerb) return null

        val wantsFiles = FILE_TARGETS.any { text.contains(it) }
        val wantsChats = CHAT_TARGETS.any { text.contains(it) }
        val wantsOldGeneric = OLD_ONLY_HINTS.any { text.contains(it) } || text.contains("全部清")
        if (!wantsFiles && !wantsChats && !wantsOldGeneric) return null

        val explicitlyWantsAll = text.contains("清空") ||
            text.contains("全部删除") ||
            text.contains("全删") ||
            text.contains("都删") ||
            text.contains("所有文件") ||
            text.contains("全部文件") ||
            text.contains("测试文件") ||
            text.contains("删光")

        val explicitKeepCount = extractKeepCount(text)
        val hasOldQualifier = OLD_ONLY_HINTS.any { text.contains(it) }

        val keepCount = when {
            explicitKeepCount != null -> explicitKeepCount
            explicitlyWantsAll -> 0
            // When user says "删除旧文件" / "清理旧聊天记录", keep latest 1 by default
            hasOldQualifier -> 1
            // When user simply says "删除文件" / "把图片删了" without saying "旧" or "保留",
            // default to deleting all matching files (0 kept) so test uploads are actually found!
            wantsFiles && !wantsChats -> 0
            else -> 1
        }

        val cleanFiles = wantsFiles || (wantsOldGeneric && !wantsChats) || (wantsFiles && wantsChats)
        val cleanChats = wantsChats

        val title = when {
            cleanFiles && cleanChats -> "确认清理文件与对话"
            cleanChats -> "确认清理聊天记录"
            keepCount == 0 -> "确认删除已上传文件"
            else -> "确认清理旧文件与历史版本"
        }

        val parts = mutableListOf<String>()
        if (cleanFiles) {
            if (keepCount == 0) {
                parts.add("将删除全部已上传附件（图片/文档/ZIP）、解压副本、修复打包 ZIP 与语音缓存")
            } else {
                parts.add("文件与 ZIP 导出包各保留最近 $keepCount 个版本，其余旧文件将删除")
            }
        }
        if (cleanChats) {
            if (keepCount == 0) {
                parts.add("清空全部历史对话及其关联文件")
            } else {
                parts.add("聊天记录保留最近 $keepCount 条，其余旧对话及其关联文件将删除")
            }
        }

        return CleanupPlan(
            id = "cleanup_${System.currentTimeMillis()}",
            title = title,
            description = parts.joinToString("；") + "。",
            cleanFiles = cleanFiles,
            keepLatestExports = keepCount,
            keepLatestProjects = keepCount,
            keepLatestAttachments = if (keepCount == 0) 0 else keepCount,
            cleanConversations = cleanChats,
            keepLatestConversations = keepCount.coerceAtLeast(if (explicitlyWantsAll) 0 else 1),
            cleanTtsCache = true
        )
    }

    private fun extractKeepCount(text: String): Int? {
        val digitMatch = Regex("(?:保留|留|留下|只留|只保留|最近|最新)[a-z\\s]{0,3}(\\d+)").find(text)
            ?: Regex("(\\d+)\\s*(?:个|条|份|版)").find(text)
        if (digitMatch != null) {
            return digitMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 20)
        }
        return when {
            text.contains("两个") || text.contains("两条") || text.contains("两份") || text.contains("两版") -> 2
            text.contains("三个") || text.contains("三条") || text.contains("三份") -> 3
            text.contains("五个") || text.contains("五条") -> 5
            text.contains("一个") || text.contains("一条") || text.contains("一份") || text.contains("一版") -> 1
            text.contains("最新") || text.contains("最近") -> 1
            else -> null
        }
    }
}
