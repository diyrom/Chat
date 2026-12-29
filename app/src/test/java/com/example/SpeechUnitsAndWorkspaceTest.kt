package com.example

import com.example.data.local.WorkspaceManager
import com.example.tts.SpeechTextCleaner
import com.example.weather.WeatherAssistant
import com.example.weather.WeatherForecast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpeechUnitsAndWorkspaceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cleanForSpeechNormalizesTemperaturesPercentagesAndWeatherUnits() {
        assertEquals("当前气温25度", SpeechTextCleaner.cleanForSpeech("当前气温25°C"))
        assertEquals("当前气温25度", SpeechTextCleaner.cleanForSpeech("当前气温25℃"))
        assertEquals("当前气温零下5度", SpeechTextCleaner.cleanForSpeech("当前气温-5°C"))
        assertEquals("全天气温18到26度", SpeechTextCleaner.cleanForSpeech("全天气温18°C ~ 26°C"))
        assertEquals("零下3到5度", SpeechTextCleaner.cleanForSpeech("-3~5℃"))
        assertEquals("降雨概率百分之80", SpeechTextCleaner.cleanForSpeech("降雨概率80%"))
        assertEquals("降雨概率百分之100", SpeechTextCleaner.cleanForSpeech("降雨概率100%"))
        assertEquals("降雨概率百分之30到60", SpeechTextCleaner.cleanForSpeech("降雨概率30%~60%"))
        assertEquals("风速每小时12公里", SpeechTextCleaner.cleanForSpeech("风速12 km/h"))
        assertEquals("降水量5毫米", SpeechTextCleaner.cleanForSpeech("降水量5 mm"))

        val card = """
            ### 杭州 · 今天天气预报
            - **当前气温**：22°C
            - **全天气温**：16°C ~ 24°C
            - **降水概率**：85%
            - **最大风速**：15 km/h
        """.trimIndent()
        val spoken = SpeechTextCleaner.cleanForSpeech(card)
        assertFalse(spoken.contains("°"))
        assertFalse(spoken.contains("℃"))
        assertFalse(spoken.contains("%"))
        assertTrue(spoken.contains("22度"))
        assertTrue(spoken.contains("16到24度"))
        assertTrue(spoken.contains("百分之85"))
        assertTrue(spoken.contains("每小时15公里"))
    }

    @Test
    fun formatSpokenForecastUsesNaturalChineseUnits() {
        val forecast = WeatherForecast(
            locationName = "深圳",
            date = java.time.LocalDate.of(2026, 12, 29),
            dateLabel = "今天",
            conditionText = "小雨",
            currentTempC = 21.0,
            minTempC = -2.0,
            maxTempC = 25.0,
            precipProbabilityMax = 80,
            maxWindKmh = 14.0,
            humidityPercent = 88,
            locationSource = "GPS",
            weatherCode = 61,
            careTips = listOf("出门记得带伞。")
        )
        val spoken = WeatherAssistant.formatSpokenForecast(forecast)
        assertFalse(spoken.contains("°"))
        assertFalse(spoken.contains("%"))
        assertTrue(spoken.contains("当前气温21度"))
        assertTrue(spoken.contains("全天零下2度到25度"))
        assertTrue(spoken.contains("降雨概率百分之80"))
    }

    @Test
    fun workspaceContextPrioritizesSourceSkipsNoiseAndClarifiesRepackProtocol() {
        val root = tempFolder.newFolder("site")
        File(root, "index.php").writeText("<?php echo 'ok';")
        File(root, "LICENSE.txt").writeText("MIT License ...")
        File(root, "vendor.min.js").writeText("var a=1;".repeat(200))
        File(root, "styles.css").writeText("body { color: #333; }")
        val bigFile = File(root, "big.php")
        bigFile.writeText("<?php\n" + "echo 'x';\n".repeat(5000)) // > 40,000 chars

        val relPaths = listOf("index.php", "LICENSE.txt", "vendor.min.js", "styles.css", "big.php")
        val summary = WorkspaceManager.buildAiContextFromProject(root, "site", relPaths, "proj1")

        // Core PHP appears before CSS; noisy files are excluded from context body
        val phpIdx = summary.indexOf("### index.php")
        val cssIdx = summary.indexOf("### styles.css")
        assertTrue(phpIdx >= 0 && cssIdx > phpIdx)
        assertFalse(summary.contains("### LICENSE.txt"))
        assertFalse(summary.contains("### vendor.min.js"))

        // Truncated file is called out explicitly and protocol explains App handles ZIP & tools locally
        assertTrue(summary.contains("big.php"))
        assertTrue(summary.contains("已截断"))
        assertTrue(summary.contains("<<<FILE:相对路径>>>"))
        assertTrue(summary.contains("<<<PATCH:相对路径>>>"))
        assertTrue(summary.contains("<<<READ_FILE:相对路径:起始行-结束行>>>"))
        assertTrue(summary.contains("不要编造其他工具名或声称自己没有权限/无法解压打包"))
    }

    @Test
    fun workspaceAgentParsesXmlAndCompactToolCallsAndSlices4000LineFile() {
        val xmlCalls = com.example.data.local.WorkspaceAgent.parseToolCalls(
            """
            让我先读取关键文件。
            <tool_call>
            <function=readCode>
            <parameter=path>
            core/bootstrap.php
            </parameter>
            </function>
            </tool_call>
            <tool_call>
            <function=readFile>
            <parameter=path>core/big.php</parameter>
            <parameter=start_line>3800</parameter>
            <parameter=end_line>4000</parameter>
            </function>
            </tool_call>
            """.trimIndent()
        )
        assertEquals(2, xmlCalls.size)
        assertEquals(
            com.example.data.local.WorkspaceToolCall.ReadFile("core/bootstrap.php", 1, null),
            xmlCalls[0]
        )
        assertEquals(
            com.example.data.local.WorkspaceToolCall.ReadFile("core/big.php", 3800, 4000),
            xmlCalls[1]
        )

        val compactCalls = com.example.data.local.WorkspaceAgent.parseToolCalls(
            "<<<READ_FILE:api/index.php:10-50>>> <<<SEARCH:api_localize_images>>> <<<LIST_FILES>>>"
        )
        assertEquals(3, compactCalls.size)

        val root = tempFolder.newFolder("agent_site")
        val coreDir = File(root, "core").apply { mkdirs() }
        val lines4000 = (1..4000).map { "// line $it: \$v$it = $it;" }
        File(coreDir, "big.php").writeText(lines4000.joinToString("\n"))

        val tailRes = com.example.data.local.WorkspaceAgent.executeToolCall(
            root,
            com.example.data.local.WorkspaceToolCall.ReadFile("core/big.php", 3995, 4000)
        )
        assertFalse(tailRes.isError)
        assertTrue(tailRes.output.contains("3995| // line 3995"))
        assertTrue(tailRes.output.contains("4000| // line 4000"))

        val slipRes = com.example.data.local.WorkspaceAgent.executeToolCall(
            root,
            com.example.data.local.WorkspaceToolCall.ReadFile("../secret.txt")
        )
        assertTrue(slipRes.isError)
    }

    @Test
    fun surgicalSearchReplacePatchUpdates4000LineFileAndRepacksIntactZip() {
        val src = tempFolder.newFolder("src_proj")
        val exports = tempFolder.newFolder("exports")
        val coreDir = File(src, "core").apply { mkdirs() }
        val lines = (1..4000).map { if (it == 2500) "\$safe = \$_GET['raw'];" else "// filler $it" }
        File(coreDir, "big.php").writeText(lines.joinToString("\n"))
        File(coreDir, "keep.php").writeText("<?php // untouched")

        val aiReply = """
            <<<PATCH:core/big.php>>>
            <<<SEARCH>>>
            ${'$'}safe = ${'$'}_GET['raw'];
            <<<REPLACE>>>
            ${'$'}safe = htmlspecialchars(${'$'}_GET['raw'] ?? '', ENT_QUOTES, 'UTF-8');
            <<<END_PATCH>>>
        """.trimIndent()
        val srPatches = WorkspaceManager.parseSearchReplacePatches(aiReply)
        assertEquals(1, srPatches.size)

        val result = WorkspaceManager.applyPatchesAndRepackToDirs(
            sourceProjectDir = src,
            exportsRoot = exports,
            projectId = "p1",
            projectName = "mysite",
            patches = emptyList(),
            searchReplacePatches = srPatches
        )
        assertTrue(result.isSuccess)
        val repacked = result.getOrThrow()
        assertEquals(listOf("core/big.php"), repacked.changedFiles)
        assertTrue(repacked.failedPatchPaths.isEmpty())

        // Verify repacked ZIP preserves all 4,000 lines and untouched files
        java.util.zip.ZipFile(repacked.zipPath).use { zf ->
            val bigContent = zf.getInputStream(zf.getEntry("core/big.php")).bufferedReader().readText()
            val outLines = bigContent.lines()
            assertEquals(4000, outLines.size)
            assertEquals("// filler 1", outLines[0])
            assertTrue(outLines[2499].contains("htmlspecialchars"))
            assertEquals("// filler 4000", outLines[3999])
            assertEquals("<?php // untouched", zf.getInputStream(zf.getEntry("core/keep.php")).bufferedReader().readText())
        }
    }

    @Test
    fun markdownParserWrapsFilePatchesAndToolCallsWithoutBackticks() {
        val md = """
            先读取文件：
            <tool_call>
            <function=readCode>
            <parameter=path>core/bootstrap.php</parameter>
            </function>
            </tool_call>
            修复如下：
            <<<FILE:core/fix.php>>>
            <?php
            echo "fixed";
            <<<END_FILE>>>
            <<<PATCH:core/big.php>>>
            <<<SEARCH>>>
            old();
            <<<REPLACE>>>
            new_fn();
            <<<END_PATCH>>>
        """.trimIndent()
        val blocks = com.example.ui.components.parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is com.example.ui.components.MdBlock.ToolStatus && it.label.contains("core/bootstrap.php") })
        assertTrue(blocks.any { it is com.example.ui.components.MdBlock.CodeBlock && it.language == "php" && it.title == "core/fix.php" })
        assertTrue(blocks.any { it is com.example.ui.components.MdBlock.CodeBlock && it.title.contains("core/big.php") })
    }

    @Test
    fun runawayLoopAndDegenerateSearchAreCaughtCleanly() {
        val spamQuery = "1" + "0".repeat(120)
        assertTrue(com.example.data.local.WorkspaceAgent.isDegenerateQuery(spamQuery))
        assertTrue(com.example.data.local.WorkspaceAgent.isDegenerateQuery("a".repeat(90)))
        assertFalse(com.example.data.local.WorkspaceAgent.isDegenerateQuery("api_localize_images"))
        assertFalse(com.example.data.local.WorkspaceAgent.isDegenerateQuery("core/bootstrap.php"))

        // Rejected straight during tool call parsing so it never loops
        val badCalls = com.example.data.local.WorkspaceAgent.parseToolCalls("<<<SEARCH:$spamQuery>>>")
        assertTrue(badCalls.isEmpty())

        // Runaway detector catches character spam and repeated phrases, ignores normal separators
        assertTrue(com.example.data.local.WorkspaceAgent.detectRunawayRepetition("让我搜索一下 " + spamQuery))
        val repeatedPhrase = "让我搜索一下项目中所有存在相同问题的地方，现在继续搜索。"
        assertTrue(com.example.data.local.WorkspaceAgent.detectRunawayRepetition(repeatedPhrase.repeat(5)))
        assertFalse(com.example.data.local.WorkspaceAgent.detectRunawayRepetition("echo 'hello world';\n" + "=".repeat(60) + "\nreturn true;"))
        assertFalse(com.example.data.local.WorkspaceAgent.detectRunawayRepetition("这段代码看起来没有语法错误，建议增加参数校验并开启预编译查询。"))
    }

    @Test
    fun conversationsMaintainIndependentStreamingState() {
        val streamA = com.example.ui.ActiveStreamState(
            conversationId = "conv-a",
            messageId = "msg-a",
            text = "正在分析项目代码...",
            reasoning = "思考中"
        )
        val viewingA = com.example.ui.MainUiState(
            currentConversationId = "conv-a",
            activeStreams = mapOf("conv-a" to streamA)
        )
        assertTrue(viewingA.isStreaming)
        assertEquals("msg-a", viewingA.streamingMessageId)
        assertEquals("正在分析项目代码...", viewingA.streamingText)
        assertEquals("思考中", viewingA.streamingReasoning)

        // Switching to a new/other conversation shows idle state so user can chat concurrently
        val viewingB = viewingA.copy(currentConversationId = "conv-b")
        assertFalse(viewingB.isStreaming)
        assertEquals(null, viewingB.streamingMessageId)
        assertEquals("", viewingB.streamingText)
        assertEquals("", viewingB.streamingReasoning)

        // Starting a new chat (null conversationId) is also completely unblocked
        val viewingNew = viewingA.copy(currentConversationId = null)
        assertFalse(viewingNew.isStreaming)
    }

    @Test
    fun excludesLiveModelsCools400ModelIdsAndFormatsForceFinalizePrompt() {
        // Real-time audio / live models must never be selected for ZIP coding tasks
        assertTrue(com.example.routing.AutoModelRouter.isNonChatModel("gemini-3.8-live"))
        assertTrue(com.example.routing.AutoModelRouter.isNonChatModel("gemini-2.5-flash-native-audio-preview"))
        assertFalse(com.example.routing.AutoModelRouter.isNonChatModel("gemini-2.5-pro"))
        assertFalse(com.example.routing.AutoModelRouter.isNonChatModel("Qwen/Qwen3-Coder-30B-A3B-Instruct"))

        // HTTP 400 invalid model-ID errors must be recorded & cooled down per model
        assertTrue(com.example.routing.ModelHealthManager.isNotFoundError("请求参数错误 (400): Model id: Qwen/Qwen3.5-27B"))
        assertTrue(com.example.routing.ModelHealthManager.shouldRecordFailure("请求参数错误 (400): Model id: Qwen/Qwen3.5-27B"))
        assertTrue(com.example.routing.ModelHealthManager.shouldRecordFailure("请求参数错误 (400): invalid model name"))
        assertFalse(com.example.routing.ModelHealthManager.shouldRecordFailure("请求参数错误 (400): invalid temperature value"))

        // Wrap-up finalize prompt instructs the model to stop calling tools and emit patches now
        val wrapped = com.example.data.local.WorkspaceAgent.formatResultsForNextTurn(
            results = listOf(
                com.example.data.local.WorkspaceToolResult(
                    call = com.example.data.local.WorkspaceToolCall.ReadFile("core/bootstrap.php", 1, 600),
                    output = "1| <?php"
                )
            ),
            forceFinalize = true
        )
        assertTrue(wrapped.contains("已停止继续读取工具"))
        assertTrue(wrapped.contains("<<<PATCH:相对路径>>>"))
    }
}
