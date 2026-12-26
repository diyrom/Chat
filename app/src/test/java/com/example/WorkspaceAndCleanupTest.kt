package com.example

import com.example.data.local.ChatCleanupAgent
import com.example.data.local.WorkspaceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceAndCleanupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractPatchAndRepackZipSafely() {
        val srcZip = tempFolder.newFile("demo_app.zip")
        ZipOutputStream(FileOutputStream(srcZip)).use { zos ->
            zos.putNextEntry(ZipEntry("src/Main.kt"))
            zos.write("fun main() { println(\"old\") }\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("README.md"))
            zos.write("# Demo\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val projectsRoot = tempFolder.newFolder("projects")
        val exportsRoot = tempFolder.newFolder("exports")

        val extractResult = WorkspaceManager.extractZipToDir(srcZip, projectsRoot, "demo_app.zip")
        assertTrue("Expected ZIP extract to succeed", extractResult.isSuccess)
        val extracted = extractResult.getOrThrow()
        assertEquals(2, extracted.fileCount)
        assertTrue(extracted.summaryForAi.contains("<<<FILE:"))

        val aiReply = """
            已修复 `src/Main.kt`：
            <<<FILE:src/Main.kt>>>
            ```kotlin
            fun main() { println("fixed!") }
            ```
            <<<END_FILE>>>
        """.trimIndent()

        val patches = WorkspaceManager.parseFilePatches(aiReply)
        assertEquals(1, patches.size)
        assertEquals("src/Main.kt", patches.first().relativePath)

        val repackResult = WorkspaceManager.applyPatchesAndRepackToDirs(
            sourceProjectDir = File(extracted.projectDirPath),
            exportsRoot = exportsRoot,
            projectId = extracted.projectId,
            projectName = "demo_app",
            patches = patches
        )
        assertTrue("Expected repack to succeed", repackResult.isSuccess)
        val repacked = repackResult.getOrThrow()
        val outZip = File(repacked.zipPath)
        assertTrue(outZip.exists())

        ZipFile(outZip).use { zf ->
            val mainEntry = zf.getEntry("src/Main.kt")
            assertNotNull(mainEntry)
            val updated = zf.getInputStream(mainEntry).bufferedReader().readText()
            assertTrue(updated.contains("fixed!"))
            assertNotNull(zf.getEntry("README.md"))
        }
    }

    @Test
    fun blocksZipSlipPathTraversal() {
        val maliciousZip = tempFolder.newFile("evil.zip")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.txt"))
            zos.write("bad".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val projectsRoot = tempFolder.newFolder("projects_safe")
        val res = WorkspaceManager.extractZipToDir(maliciousZip, projectsRoot, "evil.zip")
        assertTrue("Zip-Slip must be rejected", res.isFailure)
        assertTrue(
            "Expected Zip-Slip rejection message",
            res.exceptionOrNull()?.message?.contains("不安全") == true
        )
    }

    @Test
    fun detectsNaturalLanguageCleanupCommands() {
        val plan1 = ChatCleanupAgent.detectCleanupIntent("你可以把旧的文件都删掉了，保留最近两个版本")
        assertNotNull(plan1)
        assertTrue(plan1!!.cleanFiles)
        assertEquals(2, plan1.keepLatestExports)

        val plan2 = ChatCleanupAgent.detectCleanupIntent("把旧的聊天记录删了，只保留最新一条")
        assertNotNull(plan2)
        assertTrue(plan2!!.cleanConversations)
        assertEquals(1, plan2.keepLatestConversations)

        val normalPrompt = ChatCleanupAgent.detectCleanupIntent("请帮我写一段 Kotlin 函数用来删除列表中的重复元素")
        assertNull("Normal coding question should NOT trigger cleanup card", normalPrompt)
    }
}
