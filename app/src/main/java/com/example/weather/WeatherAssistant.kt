package com.example.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.example.data.remote.AiApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class WeatherIntent(
    val placeName: String?,
    val targetDate: LocalDate,
    val dateLabel: String,
    val wantsSpeechBroadcast: Boolean
)

data class ResolvedLocation(
    val latitude: Double,
    val longitude: Double,
    val displayName: String,
    val sourceLabel: String
)

data class WeatherForecast(
    val locationName: String,
    val locationSource: String,
    val date: LocalDate,
    val dateLabel: String,
    val conditionText: String,
    val weatherCode: Int,
    val currentTempC: Double?,
    val maxTempC: Double,
    val minTempC: Double,
    val precipProbabilityMax: Int,
    val maxWindKmh: Double,
    val humidityPercent: Int?,
    val careTips: List<String>
)

sealed class WeatherResult {
    data class Success(val forecast: WeatherForecast, val formattedMessage: String) : WeatherResult()
    data class Error(val message: String) : WeatherResult()
}

object WanyangIdentity {
    const val NAME = "万阳"
    const val GREETING = "你好，我叫万阳，很高兴认识你！"

    private val IDENTITY_PATTERNS = listOf(
        "你叫什么名字", "你叫啥", "你的名字", "你是谁", "请问你是",
        "介绍一下你自己", "自我介绍", "智能路由叫什么", "你叫什么",
        "what is your name", "what's your name", "who are you"
    )

    fun isIdentityQuestion(rawPrompt: String): Boolean {
        val text = rawPrompt.trim().lowercase().replace(Regex("[？?！!。,.，\\s]+"), " ")
        if (text.length > 48) return false
        return IDENTITY_PATTERNS.any { text.contains(it) }
    }

    fun buildReply(): String =
        "$GREETING 我是 OmniChat 内置的「万阳」全自动智能路由助手，可以帮你自动挑选最优 AI 模型、查询实时天气与关怀提醒、分析图片与 ZIP 代码项目，还支持自然语音播报。"
}

object WeatherAssistant {
    private val WEATHER_KEYWORDS = listOf(
        "天气预报", "天气", "气温", "温度", "多少度", "下雨", "下雪", "台风",
        "雷阵雨", "晴天", "冷不冷", "热不热", "带伞", "weather", "forecast"
    )

    private val BROADCAST_KEYWORDS = listOf("播报", "读一下", "念一下", "语音", "告诉我")

    private val FILLER_PREFIXES = listOf(
        "帮我查一下", "帮我查询", "帮我看看", "帮我问下", "帮我播报", "帮我查", "帮我看",
        "请你查一下", "请查一下", "请播报", "请告诉我", "请问一下", "请问", "查询一下",
        "查一下", "看一下", "查查", "看看", "搜索", "播报一下", "播报", "告诉我", "查",
        "现在", "目前", "当地", "当前位置", "当前", "这里", "本地", "今天", "今日",
        "明天", "明日", "后天", "大后天", "昨天"
    )

    private val FILLER_SUFFIXES = listOf(
        "的天气预报", "天气预报", "的天气情况", "天气情况", "天气怎么样", "的天气如何",
        "的天气", "天气", "怎么样", "如何", "情况", "预报", "气温", "多少度",
        "冷不冷", "热不热", "下雨吗", "会下雨吗", "下雪吗", "有台风吗",
        "吗", "呢", "啊", "吧", "呀", "啦"
    )

    fun detectWeatherIntent(
        rawPrompt: String,
        today: LocalDate = LocalDate.now()
    ): WeatherIntent? {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || trimmed.length > 60) return null
        val lower = trimmed.lowercase()

        // Avoid hijacking pure coding/writing prompts about weather apps
        val codingGuards = listOf("代码", "函数", "接口", "写一个", "写个", "开发", "报错", "bug", "api", "app", "组件")
        if (codingGuards.any { lower.contains(it) }) return null

        val isWeather = WEATHER_KEYWORDS.any { lower.contains(it) }
        if (!isWeather) return null

        val (targetDate, dateLabel, textWithoutDate) = extractDate(trimmed, today)
        val place = extractPlaceName(textWithoutDate)
        val wantsBroadcast = BROADCAST_KEYWORDS.any { lower.contains(it) }

        return WeatherIntent(
            placeName = place,
            targetDate = targetDate,
            dateLabel = dateLabel,
            wantsSpeechBroadcast = wantsBroadcast
        )
    }

    private fun extractDate(
        raw: String,
        today: LocalDate
    ): Triple<LocalDate, String, String> {
        var text = raw

        // Explicit YYYY-MM-DD
        Regex("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})日?").find(text)?.let { m ->
            val y = m.groupValues[1].toIntOrNull()
            val mo = m.groupValues[2].toIntOrNull()
            val d = m.groupValues[3].toIntOrNull()
            if (y != null && mo != null && d != null) {
                val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull()
                if (parsed != null) {
                    val label = "${mo}月${d}日"
                    return Triple(parsed, label, text.replace(m.value, " "))
                }
            }
        }

        // Explicit M月D日 / M月D号
        Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?").find(text)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull()
            val d = m.groupValues[2].toIntOrNull()
            if (mo != null && d != null && mo in 1..12 && d in 1..31) {
                val candidate = runCatching {
                    val thisYear = LocalDate.of(today.year, mo, d)
                    if (thisYear.isBefore(today.minusDays(1))) thisYear.plusYears(1) else thisYear
                }.getOrNull()
                if (candidate != null) {
                    val label = "${mo}月${d}日"
                    return Triple(candidate, label, text.replace(m.value, " "))
                }
            }
        }

        return when {
            text.contains("大后天") -> Triple(today.plusDays(3), "大后天（${shortDate(today.plusDays(3))}）", text.replace("大后天", " "))
            text.contains("后天") -> Triple(today.plusDays(2), "后天（${shortDate(today.plusDays(2))}）", text.replace("后天", " "))
            text.contains("明天") || text.contains("明日") -> {
                text = text.replace("明天", " ").replace("明日", " ")
                Triple(today.plusDays(1), "明天（${shortDate(today.plusDays(1))}）", text)
            }
            text.contains("今天") || text.contains("今日") -> {
                text = text.replace("今天", " ").replace("今日", " ")
                Triple(today, "今天（${shortDate(today)}）", text)
            }
            else -> {
                val weekMatch = Regex("(?:下)?(?:周|星期)([一二三四五六日天])").find(text)
                if (weekMatch != null) {
                    val isNextWeek = weekMatch.value.startsWith("下")
                    val targetDow = when (weekMatch.groupValues[1]) {
                        "一" -> DayOfWeek.MONDAY
                        "二" -> DayOfWeek.TUESDAY
                        "三" -> DayOfWeek.WEDNESDAY
                        "四" -> DayOfWeek.THURSDAY
                        "五" -> DayOfWeek.FRIDAY
                        "六" -> DayOfWeek.SATURDAY
                        else -> DayOfWeek.SUNDAY
                    }
                    var diff = (targetDow.value - today.dayOfWeek.value + 7) % 7
                    if (isNextWeek) diff += 7
                    val resolved = today.plusDays(diff.toLong())
                    Triple(resolved, "${weekMatch.value}（${shortDate(resolved)}）", text.replace(weekMatch.value, " "))
                } else {
                    Triple(today, "今天（${shortDate(today)}）", text)
                }
            }
        }
    }

    private fun extractPlaceName(input: String): String? {
        var s = input
            .replace(Regex("[，,。！？!?、：:；;\"'“”‘’()（）]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Remove common weather request phrases iteratively from both ends
        var changed = true
        while (changed && s.isNotEmpty()) {
            changed = false
            for (prefix in FILLER_PREFIXES) {
                if (s.startsWith(prefix)) {
                    s = s.removePrefix(prefix).trim()
                    changed = true
                    break
                }
            }
            if (changed) continue
            for (suffix in FILLER_SUFFIXES) {
                if (s.endsWith(suffix)) {
                    s = s.removeSuffix(suffix).trim()
                    changed = true
                    break
                }
            }
        }

        // Remove leftover inline filler words
        s = s.replace("查一下", "")
            .replace("天气预报", "")
            .replace("天气", "")
            .replace("的", "")
            .replace("当地", "")
            .replace("当前", "")
            .replace("本地", "")
            .replace("这里", "")
            .replace("我这", "")
            .replace("播报", "")
            .replace("一下", "")
            .replace("请问", "")
            .trim()

        if (s.isBlank() || s.length > 20) return null
        val invalidOnly = setOf("今天", "明天", "后天", "现在", "什么", "怎样", "哪里", "我", "你", "他", "它")
        if (s in invalidOnly) return null
        return s
    }

    private fun shortDate(date: LocalDate): String =
        "${date.monthValue}月${date.dayOfMonth}日"

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    suspend fun queryWeather(
        context: Context,
        intent: WeatherIntent,
        today: LocalDate = LocalDate.now()
    ): WeatherResult = withContext(Dispatchers.IO) {
        val dayDiff = java.time.temporal.ChronoUnit.DAYS.between(today, intent.targetDate)
        if (dayDiff < 0) {
            return@withContext WeatherResult.Error("暂仅支持查询今天及未来 16 天内的天气预报。")
        }
        if (dayDiff > 15) {
            return@withContext WeatherResult.Error("免费天气预报仅支持未来 16 天（至 ${shortDate(today.plusDays(15))}），请换一个更近的日期。")
        }

        val resolvedLoc = if (!intent.placeName.isNullOrBlank()) {
            geocodePlace(intent.placeName)
                ?: return@withContext WeatherResult.Error("未找到「${intent.placeName}」对应的位置，请检查地名是否准确（例如：北京、上海、广州市、东京）。")
        } else {
            val deviceLoc = if (hasLocationPermission(context)) getDeviceLocation(context) else null
            deviceLoc
                ?: getIpLocation()
                ?: return@withContext WeatherResult.Error(
                    "无法获取您当前的位置（定位未授权/未开启，且 IP 定位也失败），暂时无法查询天气情况。您可以允许定位权限，或直接发送「城市名 + 天气预报」指定地名。"
                )
        }

        val forecast = fetchOpenMeteoForecast(resolvedLoc, intent, dayDiff == 0L)
            ?: return@withContext WeatherResult.Error("天气服务暂时无法连接，请检查手机网络后重试。")

        WeatherResult.Success(
            forecast = forecast,
            formattedMessage = formatForecastMessage(forecast)
        )
    }

    private fun geocodePlace(placeName: String): ResolvedLocation? = runCatching {
        val encoded = URLEncoder.encode(placeName.trim(), "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=zh&format=json"
        val req = Request.Builder().url(url).get().build()
        AiApiClient.httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val results = JSONObject(body).optJSONArray("results") ?: return null
            if (results.length() == 0) return null
            val first = results.getJSONObject(0)
            val lat = first.optDouble("latitude", Double.NaN)
            val lon = first.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return null
            val name = first.optString("name").ifBlank { placeName }
            val admin1 = first.optString("admin1")
            val display = if (admin1.isNotBlank() && !name.contains(admin1) && admin1 != name) {
                "$admin1 · $name"
            } else name
            ResolvedLocation(lat, lon, display, "指定地名")
        }
    }.getOrNull()

    @SuppressLint("MissingPermission")
    private suspend fun getDeviceLocation(context: Context): ResolvedLocation? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        var bestLoc: Location? = null
        val now = System.currentTimeMillis()
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            val isFresh = (now - loc.time) < 30 * 60_000L
            if (isFresh && (bestLoc == null || loc.accuracy < bestLoc.accuracy)) {
                bestLoc = loc
            }
        }

        if (bestLoc == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProvider = providers.firstOrNull {
                runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
            }
            if (activeProvider != null) {
                bestLoc = withTimeoutOrNull(5000L) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching {
                            lm.getCurrentLocation(
                                activeProvider,
                                signal,
                                context.mainExecutor
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
        }

        val finalLoc = bestLoc ?: return null
        val placeLabel = reverseGeocodeName(context, finalLoc.latitude, finalLoc.longitude) ?: "当前位置"
        return ResolvedLocation(
            latitude = finalLoc.latitude,
            longitude = finalLoc.longitude,
            displayName = placeLabel,
            sourceLabel = "GPS/网络定位"
        )
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeName(context: Context, lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.SIMPLIFIED_CHINESE)
        val addresses = geocoder.getFromLocation(lat, lon, 1)
        val addr = addresses?.firstOrNull() ?: return null
        val city = addr.locality ?: addr.subAdminArea ?: addr.adminArea
        val district = addr.subLocality
        when {
            !city.isNullOrBlank() && !district.isNullOrBlank() && city != district -> "$city$district"
            !city.isNullOrBlank() -> city
            else -> addr.featureName
        }
    }.getOrNull()

    private fun getIpLocation(): ResolvedLocation? {
        // Primary: ipwho.is (HTTPS, Chinese city names, zero key)
        runCatching {
            val req = Request.Builder().url("https://ipwho.is/?lang=zh-CN").get().build()
            AiApiClient.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    if (json.optBoolean("success", false)) {
                        val lat = json.optDouble("latitude", Double.NaN)
                        val lon = json.optDouble("longitude", Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            val city = json.optString("city")
                            val region = json.optString("region")
                            val label = listOf(region, city).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                                .ifBlank { "IP 定位地区" }
                            return ResolvedLocation(lat, lon, label, "IP 自动定位")
                        }
                    }
                }
            }
        }
        // Fallback: geojs.io (HTTPS, zero key)
        return runCatching {
            val req = Request.Builder().url("https://get.geojs.io/v1/ip/geo.json").get().build()
            AiApiClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                val lat = json.optString("latitude").toDoubleOrNull() ?: return null
                val lon = json.optString("longitude").toDoubleOrNull() ?: return null
                val city = json.optString("city")
                val region = json.optString("region")
                val label = listOf(region, city).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    .ifBlank { "IP 定位地区" }
                ResolvedLocation(lat, lon, label, "IP 自动定位")
            }
        }.getOrNull()
    }

    private fun fetchOpenMeteoForecast(
        loc: ResolvedLocation,
        intent: WeatherIntent,
        isToday: Boolean
    ): WeatherForecast? = runCatching {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${loc.latitude}&longitude=${loc.longitude}" +
            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max" +
            "&timezone=auto&forecast_days=16"
        val req = Request.Builder().url(url).get().build()
        AiApiClient.httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val json = JSONObject(resp.body?.string().orEmpty())
            val daily = json.getJSONObject("daily")
            val times = daily.getJSONArray("time")
            val targetIso = intent.targetDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            var idx = -1
            for (i in 0 until times.length()) {
                if (times.optString(i) == targetIso) {
                    idx = i
                    break
                }
            }
            if (idx < 0) return null

            val maxTemp = daily.getJSONArray("temperature_2m_max").optDouble(idx, 0.0)
            val minTemp = daily.getJSONArray("temperature_2m_min").optDouble(idx, 0.0)
            val code = daily.getJSONArray("weather_code").optInt(idx, 0)
            val precipProb = daily.getJSONArray("precipitation_probability_max").optInt(idx, 0)
            val maxWind = daily.getJSONArray("wind_speed_10m_max").optDouble(idx, 0.0)

            val current = json.optJSONObject("current")
            val currentTemp = if (isToday && current != null) current.optDouble("temperature_2m", Double.NaN).takeIf { !it.isNaN() } else null
            val humidity = if (isToday && current != null) current.optInt("relative_humidity_2m", -1).takeIf { it >= 0 } else null
            val displayCode = if (isToday && current != null) current.optInt("weather_code", code) else code
            val effectiveWind = if (isToday && current != null) {
                maxOf(maxWind, current.optDouble("wind_speed_10m", 0.0))
            } else maxWind

            val condition = weatherCodeToLabel(displayCode)
            val careTips = buildCareTips(
                code = displayCode,
                minTempC = minTemp,
                maxTempC = maxTemp,
                precipProb = precipProb,
                windKmh = effectiveWind
            )
            WeatherForecast(
                locationName = loc.displayName,
                locationSource = loc.sourceLabel,
                date = intent.targetDate,
                dateLabel = intent.dateLabel,
                conditionText = condition,
                weatherCode = displayCode,
                currentTempC = currentTemp,
                maxTempC = maxTemp,
                minTempC = minTemp,
                precipProbabilityMax = precipProb,
                maxWindKmh = effectiveWind,
                humidityPercent = humidity,
                careTips = careTips
            )
        }
    }.getOrNull()

    fun weatherCodeToLabel(code: Int): String = when (code) {
        0 -> "晴朗"
        1 -> "大部晴朗"
        2 -> "局部多云"
        3 -> "阴天"
        45, 48 -> "雾 / 霜雾"
        51, 53, 55 -> "毛毛雨"
        56, 57 -> "冻毛毛雨"
        61 -> "小雨"
        63 -> "中雨"
        65 -> "大雨 / 暴雨"
        66, 67 -> "冻雨"
        71 -> "小雪"
        73 -> "中雪"
        75 -> "大雪"
        77 -> "雪粒"
        80 -> "零星阵雨"
        81 -> "阵雨"
        82 -> "强阵雨"
        85, 86 -> "阵雪"
        95 -> "雷阵雨"
        96, 99 -> "雷暴伴冰雹"
        else -> "多云"
    }

    /**
     * Generates warm, safety-focused human care tips based on live temperature, rain, snow, and wind.
     */
    fun buildCareTips(
        code: Int,
        minTempC: Double,
        maxTempC: Double,
        precipProb: Int,
        windKmh: Double
    ): List<String> {
        val tips = mutableListOf<String>()

        if (windKmh >= 62.0) {
            tips.add("风力非常强劲（接近台风/8级以上大风），请尽量不要外出，关好门窗，远离广告牌和大树，务必注意安全。")
        } else if (windKmh >= 39.0) {
            tips.add("风力较大，出门注意防风，骑行或步行时留意高空坠物。")
        }

        when {
            code in setOf(95, 96, 99) -> {
                tips.add("有雷雨或强对流天气，尽量避免待在空旷地带或大树下，出门注意安全并备好雨具。")
            }
            code in setOf(65, 82) || (code in setOf(63, 81) && precipProb >= 75) -> {
                tips.add("雨势较大，出门记得带伞，路面湿滑，步行和驾车请注意交通安全。")
            }
            code in setOf(51, 53, 55, 56, 57, 61, 63, 66, 67, 80, 81) || precipProb >= 40 -> {
                tips.add("有降雨可能，出门记得带伞，小心淋雨着凉。")
            }
        }

        if (code in setOf(71, 73, 75, 77, 85, 86)) {
            tips.add("有降雪天气，路面可能结冰湿滑，出行请放慢脚步，注意保暖防滑。")
        }

        when {
            minTempC <= 5.0 || maxTempC <= 10.0 -> {
                tips.add("天气很冷，注意保暖，多穿衣服，出门可以戴上围巾或帽子防止受凉。")
            }
            maxTempC >= 34.0 -> {
                tips.add("天气炎热，注意防晒和多补充水分，尽量避开正午高温暴晒，谨防中暑。")
            }
            (maxTempC - minTempC) >= 10.0 -> {
                tips.add("早晚温差较大，建议分层穿衣，早晚出门记得添件外套。")
            }
        }

        if (tips.isEmpty()) {
            tips.add("天气舒适宜人，很适合外出散步或开窗通风，祝你今天心情愉快。")
        }
        return tips
    }

    fun formatForecastMessage(f: WeatherForecast): String = buildString {
        append("### ${f.locationName} · ${f.dateLabel}天气预报\n\n")
        append("- **天气状况**：${f.conditionText}\n")
        if (f.currentTempC != null) {
            append("- **当前气温**：${f.currentTempC.roundToInt()}°C\n")
        }
        append("- **全天气温**：${f.minTempC.roundToInt()}°C ~ ${f.maxTempC.roundToInt()}°C\n")
        append("- **降水概率**：${f.precipProbabilityMax}%\n")
        append("- **最大风速**：${f.maxWindKmh.roundToInt()} km/h\n")
        if (f.humidityPercent != null) {
            append("- **当前湿度**：${f.humidityPercent}%\n")
        }
        append("- **定位来源**：${f.locationSource}\n\n")
        append("**万阳贴心提醒**：\n")
        f.careTips.forEach { tip ->
            append("- $tip\n")
        }
    }.trim()
}
