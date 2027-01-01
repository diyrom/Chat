package com.example

import com.example.weather.WanyangIdentity
import com.example.weather.WeatherAssistant
import com.example.weather.WeatherForecast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WeatherAndIdentityTest {

    @Test
    fun detectsWeatherIntentWithOptionalPlaceAndDate() {
        val today = LocalDate.of(2026, 12, 26)

        val current = WeatherAssistant.detectWeatherIntent("天气预报", today)
        assertNotNull(current)
        assertNull(current!!.placeName)
        assertEquals(today, current.targetDate)

        val beijingTomorrow = WeatherAssistant.detectWeatherIntent("北京明天天气预报", today)
        assertNotNull(beijingTomorrow)
        assertEquals("北京", beijingTomorrow!!.placeName)
        assertEquals(today.plusDays(1), beijingTomorrow.targetDate)

        val shanghaiDayAfter = WeatherAssistant.detectWeatherIntent("帮我查一下上海后天天气怎么样", today)
        assertNotNull(shanghaiDayAfter)
        assertEquals("上海", shanghaiDayAfter!!.placeName)
        assertEquals(today.plusDays(2), shanghaiDayAfter.targetDate)

        val explicitDate = WeatherAssistant.detectWeatherIntent("播报12月28日深圳天气", today)
        assertNotNull(explicitDate)
        assertEquals("深圳", explicitDate!!.placeName)
        assertEquals(LocalDate.of(2026, 12, 28), explicitDate.targetDate)
        assertTrue(explicitDate.wantsSpeechBroadcast)

        // Coding question must NOT trigger weather query
        assertNull(WeatherAssistant.detectWeatherIntent("帮我写一个天气预报 APP 的代码", today))
    }

    @Test
    fun careTipsIncludeTyphoonRainAndColdWarnings() {
        val typhoonTips = WeatherAssistant.buildCareTips(
            code = 65,
            minTempC = 22.0,
            maxTempC = 26.0,
            precipProb = 95,
            windKmh = 75.0
        ).joinToString(" ")
        assertTrue(typhoonTips.contains("台风") || typhoonTips.contains("不要外出"))
        assertTrue(typhoonTips.contains("伞"))

        val coldTips = WeatherAssistant.buildCareTips(
            code = 0,
            minTempC = -2.0,
            maxTempC = 4.0,
            precipProb = 5,
            windKmh = 10.0
        ).joinToString(" ")
        assertTrue(coldTips.contains("保暖") && coldTips.contains("多穿衣服"))
    }

    @Test
    fun wanyangIdentityMatchesNameQuestions() {
        assertTrue(WanyangIdentity.isIdentityQuestion("你叫什么名字？"))
        assertTrue(WanyangIdentity.isIdentityQuestion("请问你是谁"))
        assertTrue(WanyangIdentity.isIdentityQuestion("who are you"))
        assertFalse(WanyangIdentity.isIdentityQuestion("帮我总结这份报告"))
        assertTrue(WanyangIdentity.buildReply().startsWith("你好，我叫万阳，很高兴认识你！"))
    }

    @Test
    fun chineseCountyAndTownVariantsAndExtraction() {
        val today = LocalDate.of(2026, 12, 26)

        val county = WeatherAssistant.detectWeatherIntent("阳朔县天气", today)
        assertNotNull(county)
        assertEquals("阳朔县", county!!.placeName)
        val countyVariants = WeatherAssistant.buildPlaceQueryVariants("阳朔县")
        assertTrue(countyVariants.contains("阳朔县"))
        assertTrue(countyVariants.contains("阳朔"))

        val town = WeatherAssistant.detectWeatherIntent("帮我查一下横店镇明天天气预报", today)
        assertNotNull(town)
        assertEquals("横店镇", town!!.placeName)
        assertEquals(today.plusDays(1), town.targetDate)
        val townVariants = WeatherAssistant.buildPlaceQueryVariants("横店镇")
        assertTrue(townVariants.contains("横店镇"))
        assertTrue(townVariants.contains("横店"))

        val hierarchical = WeatherAssistant.detectWeatherIntent("湖南省湘西州凤凰县后天天气怎么样", today)
        assertNotNull(hierarchical)
        assertEquals("湖南省湘西州凤凰县", hierarchical!!.placeName)
        assertEquals(today.plusDays(2), hierarchical.targetDate)
        val hVariants = WeatherAssistant.buildPlaceQueryVariants("湖南省湘西州凤凰县")
        assertTrue(hVariants.contains("湖南省湘西州凤凰县"))
        assertTrue(hVariants.contains("凤凰县"))
        assertTrue(hVariants.contains("凤凰"))
    }

    @Test
    fun localWeatherPhrasesTriggerAutoLocation() {
        val today = LocalDate.of(2026, 12, 26)
        val localPrompts = listOf(
            "今天天气怎么样",
            "今天天气怎么样？",
            "今天会下雨吗",
            "今天会不会下雨",
            "今天需要带伞吗",
            "今天有没有雨",
            "今天有雨吗",
            "我这边天气好不好",
            "这儿冷不冷",
            "外面下雨了吗",
            "帮我看看今天会不会下雨，要不要带伞",
            "天气咋样"
        )
        for (p in localPrompts) {
            val intent = WeatherAssistant.detectWeatherIntent(p, today)
            assertNotNull("Expected weather intent for: $p", intent)
            assertNull("Expected auto current location (null place) for: $p but got '${intent!!.placeName}'", intent.placeName)
        }
    }

    @Test
    fun formatSpokenForecastIsConciseAndIncludesRainAndTemp() {
        val sample = WeatherForecast(
            locationName = "深圳",
            locationSource = "GPS",
            date = LocalDate.of(2026, 12, 28),
            dateLabel = "今天",
            conditionText = "小雨",
            weatherCode = 61,
            currentTempC = 19.2,
            maxTempC = 22.0,
            minTempC = 16.0,
            precipProbabilityMax = 80,
            maxWindKmh = 18.0,
            humidityPercent = 82,
            careTips = listOf("今天降水概率较高，出门记得带伞")
        )
        val spoken = WeatherAssistant.formatSpokenForecast(sample)
        assertTrue(spoken.contains("深圳"))
        assertTrue(spoken.contains("小雨"))
        assertTrue(spoken.contains("百分之80"))
        assertFalse(spoken.contains("%"))
        assertFalse(spoken.contains("°"))
        assertTrue(spoken.contains("16"))
        assertTrue(spoken.contains("22"))
        assertFalse(spoken.contains("**"))
    }

    @Test
    fun ignoresHealthIndoorAndHardwarePromptsAndDetectsMultiTopic() {
        val today = LocalDate.of(2027, 1, 1)

        // Exact screenshot message about facial flushing & room temperature must NOT trigger weather
        val healthMsg = "没有没有那个胸闷啊或者是其他问题就是无缘故的会脸通红通红的无缘故的脸会发烫当然这确实是有跟室温温度有点差异有时候呃稍微反环境有一点点热其实体感可能不是那么明显但是脸部就特别明显"
        assertNull(WeatherAssistant.detectWeatherIntent(healthMsg, today))

        // Short health / indoor / hardware / fashion mentions of ambiguous keywords must NOT hijack
        assertNull(WeatherAssistant.detectWeatherIntent("发烧体温温度38度怎么办", today))
        assertNull(WeatherAssistant.detectWeatherIntent("电脑CPU温度太高怎么办", today))
        assertNull(WeatherAssistant.detectWeatherIntent("室内湿度太低用加湿器好吗", today))
        assertNull(WeatherAssistant.detectWeatherIntent("面试穿什么衣服比较好", today))

        // Multi-topic prompts are detected so the app does NOT stop after answering only the weather part
        assertTrue(WeatherAssistant.hasAdditionalTopic("今天广州天气怎么样，另外推荐今晚好看的电影"))
        assertTrue(WeatherAssistant.hasAdditionalTopic("广州今天天气怎么样？今晚有什么好看的电影？"))
        assertFalse(WeatherAssistant.hasAdditionalTopic("帮我看看今天会不会下雨，要不要带伞"))
        assertFalse(WeatherAssistant.hasAdditionalTopic("今天天气怎么样？"))
    }
}
