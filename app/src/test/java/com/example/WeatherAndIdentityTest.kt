package com.example

import com.example.weather.WanyangIdentity
import com.example.weather.WeatherAssistant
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
}
