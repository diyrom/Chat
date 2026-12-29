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

        // Truncated file is called out explicitly and protocol explains App handles ZIP locally
        assertTrue(summary.contains("big.php"))
        assertTrue(summary.contains("被截断"))
        assertTrue(summary.contains("<<<FILE:相对路径>>>"))
        assertTrue(summary.contains("不要拒绝说无法解压/打包"))
    }
}
