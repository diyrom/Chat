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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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
    // Strong, unambiguous outdoor-weather terms
    private val STRONG_WEATHER_KEYWORDS = listOf(
        "天气预报", "天气", "气温", "多少度", "下雨", "下雪", "台风",
        "雷阵雨", "晴天", "阴天", "多云", "转晴", "阴晴", "冷不冷", "热不热",
        "刮风", "风大不大", "风力", "带伞", "有雨", "有没有雨", "雨吗",
        "降水", "降雨", "阵雨", "小雨", "中雨", "大雨", "暴雨", "雷雨",
        "毛毛雨", "雨夹雪", "降雪", "降温", "升温", "雾霾", "空气质量",
        "pm2.5", "最高温", "最低温", "weather", "forecast"
    )

    // Ambiguous terms that commonly appear in medical, indoor, hardware, or casual chat
    private val AMBIGUOUS_WEATHER_KEYWORDS = listOf(
        "温度", "体感温度", "冷吗", "热吗", "大风", "风大", "风速",
        "湿度", "紫外线", "能见度", "穿什么", "rain"
    )

    private val OUTDOOR_WEATHER_CONTEXT_CUES = listOf(
        "今天", "今日", "明天", "明日", "后天", "大后天", "今晚", "明早",
        "这周", "本周", "周末", "下周", "外面", "室外", "户外", "出门",
        "这里", "这边", "这儿", "当地", "当前", "本地", "城市", "预报",
        "市", "县", "区", "镇", "查一下", "查查", "播报", "会下", "要不要"
    )

    private val NON_WEATHER_CONTEXT_GUARDS = listOf(
        // Coding / tech
        "代码", "函数", "接口", "写一个", "写个", "开发", "报错", "bug", "api", "app", "组件",
        // Health / body symptoms
        "胸闷", "脸红", "脸通红", "发烫", "发烧", "体温", "头晕", "头痛", "咳嗽", "感冒",
        "喉咙", "胃痛", "肚子", "皮肤", "过敏", "症状", "医生", "医院", "吃药", "检查",
        "身体", "脸色", "心跳", "血压", "血糖", "出汗", "潮热", "红血丝", "面颊", "脸颊",
        "脸部", "面部", "体感", "发炎", "疼痛", "发冷", "怕冷", "燥热", "发麻",
        // Indoor / appliances / cooking / hardware
        "室温", "室内", "空调", "暖气", "地暖", "冰箱", "烤箱", "水温", "油温",
        "cpu", "gpu", "显卡", "主板", "电池", "色温", "湿度计", "加湿器", "除湿",
        "烘干", "煮", "烤", "发酵", "保温", "洗澡", "泡脚",
        // Non-weather fashion / occasion
        "面试", "婚礼", "相亲", "约会", "年会", "上班穿"
    )

    private val MULTI_TOPIC_MARKERS = listOf(
        "另外", "顺便", "还有个问题", "还有一个问题", "再问一下", "再问个",
        "第二个问题", "第二个", "除此之外", "以及", "顺带", "对了", "话说",
        "1.", "2.", "1、", "2、", "①", "②"
    )

    private val BROADCAST_KEYWORDS = listOf("播报", "读一下", "念一下", "语音", "告诉我")

    private val FILLER_PREFIXES = listOf(
        "帮我查一下", "帮我查询", "帮我看看", "帮我问下", "帮我播报", "帮我查", "帮我看",
        "请你查一下", "请查一下", "请播报", "请告诉我", "请问一下", "请问", "查询一下",
        "查一下", "看一下", "查查", "看看", "搜索", "播报一下", "播报", "告诉我", "查",
        "我想知道", "想知道", "你帮我看看", "我这边", "我这里", "我这儿", "我们这", "咱们这",
        "当前位置", "我所在", "所在位置", "目前", "现在", "当地", "当前", "这里", "这边",
        "这儿", "本地", "外面", "今天", "今日", "明天", "明日", "后天", "大后天", "昨天", "附近"
    )

    private val FILLER_SUFFIXES = listOf(
        "的天气预报", "天气预报", "的天气情况", "天气情况", "天气怎么样", "天气咋样",
        "天气好不好", "天气好吗", "的天气如何", "天气如何", "的天气", "天气",
        "会不会下雨", "会不会下雪", "会不会刮风", "会下雨吗", "会下雨嘛", "会下雨不",
        "下雨了吗", "有雨吗", "有没有雨", "下雨吗", "下雨嘛", "下雨不",
        "会下雪吗", "下雪吗", "有台风吗", "刮风吗", "风大不大", "风大吗",
        "要带伞吗", "需要带伞吗", "带伞吗", "穿什么衣服", "穿什么",
        "怎么样", "咋样", "好不好", "好吗", "如何", "情况", "预报", "气温", "多少度",
        "冷不冷", "热不热", "冷吗", "热吗", "未来几天", "这几天", "最近",
        "吗", "嘛", "呢", "啊", "吧", "呀", "啦", "不"
    )

    private val ADMIN_SUFFIXES = listOf(
        "特别行政区", "自治县", "自治区", "自治州", "风景区", "开发区",
        "街道", "新区", "古城", "古镇", "地区", "镇", "乡", "县", "区", "市", "旗", "盟", "村"
    )

    private val weatherHttpClient: OkHttpClient by lazy {
        AiApiClient.httpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val geocodeCache = ConcurrentHashMap<String, ResolvedLocation>()

    /**
     * Returns true when the user's message likely asks additional non-weather questions
     * alongside a weather request (e.g. "今天广州天气怎么样，另外推荐今晚好看的电影").
     */
    fun hasAdditionalTopic(rawPrompt: String): Boolean {
        val trimmed = rawPrompt.trim()
        val lower = trimmed.lowercase()
        if (MULTI_TOPIC_MARKERS.any { lower.contains(it) }) return true
        // Split into clauses and check if any substantial clause has zero weather cues
        val clauses = trimmed.split(Regex("[？?！!；;。\n]+"))
            .map { it.trim() }
            .filter { it.length >= 4 }
        if (clauses.size >= 2) {
            val allWeatherTerms = STRONG_WEATHER_KEYWORDS + AMBIGUOUS_WEATHER_KEYWORDS + listOf("伞", "穿", "雨", "雪", "风", "冷", "热", "温")
            val nonWeatherClauseCount = clauses.count { clause ->
                val cl = clause.lowercase()
                allWeatherTerms.none { cl.contains(it) }
            }
            if (nonWeatherClauseCount >= 1) return true
        }
        return false
    }

    fun detectWeatherIntent(
        rawPrompt: String,
        today: LocalDate = LocalDate.now()
    ): WeatherIntent? {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return null
        val lower = trimmed.lowercase()

        // Avoid hijacking coding, medical/symptom, indoor/appliance, hardware, or fashion chats
        if (NON_WEATHER_CONTEXT_GUARDS.any { lower.contains(it) }) return null

        val hasStrongCue = STRONG_WEATHER_KEYWORDS.any { lower.contains(it) }
        val hasAmbiguousCue = AMBIGUOUS_WEATHER_KEYWORDS.any { lower.contains(it) }
        if (!hasStrongCue && !hasAmbiguousCue) return null

        // Ambiguous words like "温度"/"湿度"/"穿什么"/"热吗" must be short and anchored in outdoor weather context
        if (!hasStrongCue) {
            if (trimmed.length > 28) return null
            val hasOutdoorContext = OUTDOOR_WEATHER_CONTEXT_CUES.any { lower.contains(it) }
            if (!hasOutdoorContext) return null
        }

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

        // Remove leftover inline filler phrases
        s = s.replace("查一下", "")
            .replace("天气预报", "")
            .replace("天气", "")
            .replace("会不会", "")
            .replace("有没有", "")
            .replace("下雨", "")
            .replace("下雪", "")
            .replace("刮风", "")
            .replace("带伞", "")
            .replace("穿什么", "")
            .replace("外面", "")
            .replace("的", "")
            .replace("当地", "")
            .replace("当前", "")
            .replace("本地", "")
            .replace("我这边", "")
            .replace("我这里", "")
            .replace("我这儿", "")
            .replace("这边", "")
            .replace("这里", "")
            .replace("这儿", "")
            .replace("附近", "")
            .replace("我这", "")
            .replace("要不要", "")
            .replace("播报", "")
            .replace("一下", "")
            .replace("请问", "")
            .replace("今天", "")
            .replace("明天", "")
            .replace("后天", "")
            .replace("现在", "")
            .trim()

        if (s.isBlank() || s.length > 24) return null
        val invalidOnly = setOf(
            "今天", "明天", "后天", "现在", "什么", "怎样", "咋样", "怎么样", "好不好",
            "哪里", "我", "你", "他", "它", "会", "不会", "有", "没有", "要", "不要", "要不要",
            "冷", "热", "雨", "雪", "风", "阴", "晴", "冷不冷", "热不热", "风大", "湿"
        )
        if (s in invalidOnly) return null
        if (s.length == 1 && !s.endsWith("县") && !s.endsWith("市")) return null
        return s
    }

    /**
     * Generates prioritized search query variants for Chinese provinces, cities, counties (县),
     * districts (区), towns (镇), and townships (乡) so geocoders match small places reliably.
     */
    fun buildPlaceQueryVariants(rawPlace: String): List<String> {
        val cleaned = rawPlace
            .replace(Regex("[·•,\\s]+"), " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()

        val variants = linkedSetOf<String>()
        variants.add(cleaned)

        val compact = cleaned.replace(" ", "")
        variants.add(compact)

        // Progressive tail extraction for hierarchical names like "湖南省湘西州凤凰县" or "浙江东阳横店镇"
        val splitTokens = cleaned.split(" ").filter { it.isNotBlank() }
        if (splitTokens.size >= 2) {
            variants.add(splitTokens.last())
            variants.add(splitTokens.takeLast(2).joinToString(""))
        }

        // Split after administrative level delimiters inside compact string
        val delimRegex = Regex("(?:特别行政区|自治区|自治州|省|市|州|盟|地区|县|区)")
        val matches = delimRegex.findAll(compact).toList()
        if (matches.isNotEmpty()) {
            for (m in matches) {
                val tail = compact.substring(m.range.last + 1).trim()
                if (tail.length >= 2) {
                    variants.add(tail)
                }
            }
            // Also include the last complete segment ending with a delimiter (e.g., "湘西州凤凰县" -> "凤凰县")
            if (matches.size >= 2) {
                val prevEnd = matches[matches.size - 2].range.last + 1
                val lastFullUnit = compact.substring(prevEnd).trim()
                if (lastFullUnit.length >= 2) {
                    variants.add(lastFullUnit)
                }
            }
        }

        // Strip trailing administrative suffixes ("阳朔县" -> "阳朔", "横店镇" -> "横店")
        val snapshot = variants.toList()
        for (v in snapshot) {
            for (suffix in ADMIN_SUFFIXES) {
                if (v.endsWith(suffix)) {
                    val base = v.removeSuffix(suffix).trim()
                    if (base.length >= 2) {
                        variants.add(base)
                    }
                }
            }
        }

        return variants.filter { it.length >= 2 }.take(8)
    }

    private fun containsCjk(text: String): Boolean =
        text.any { ch -> Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN }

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
            geocodePlace(context, intent.placeName)
                ?: return@withContext WeatherResult.Error(
                    "未找到「${intent.placeName}」对应的位置。如果是乡镇或小县城，可以加上省/市前缀再试（例如：广西阳朔县、浙江东阳横店镇、湖南凤凰县）。"
                )
        } else {
            val deviceLoc = if (hasLocationPermission(context)) getDeviceLocation(context) else null
            deviceLoc
                ?: getIpLocation()
                ?: return@withContext WeatherResult.Error(
                    "无法获取您当前的位置（定位未授权/未开启，且 IP 定位也失败），暂时无法查询天气情况。您可以允许定位权限，或直接发送「城市/县镇名 + 天气预报」指定地名。"
                )
        }

        val forecast = fetchOpenMeteoForecast(resolvedLoc, intent, dayDiff == 0L)
            ?: return@withContext WeatherResult.Error("天气服务暂时无法连接，请检查手机网络后重试。")

        WeatherResult.Success(
            forecast = forecast,
            formattedMessage = formatForecastMessage(forecast)
        )
    }

    /**
     * Multi-tier geocoding engineered for Chinese counties (县城), districts (区), and towns (镇):
     * 1) In-memory cache
     * 2) Open-Meteo Geocoding API (CN-priority scoring across query variants)
     * 3) OpenStreetMap Nominatim (comprehensive coverage of Chinese counties, towns, and villages)
     * 4) Android built-in Geocoder (strong mainland China OEM/system coverage)
     * 5) Photon (Komoot OSM geocoder backup)
     */
    private fun geocodePlace(context: Context, placeName: String): ResolvedLocation? {
        val raw = placeName.trim()
        geocodeCache[raw]?.let { return it }

        val variants = buildPlaceQueryVariants(raw)
        val isCjk = containsCjk(raw)

        // Tier 1: Open-Meteo Geocoding (try exact variants first, CN-biased scoring)
        for (variant in variants) {
            val hit = geocodeViaOpenMeteo(variant, raw, isCjk)
            if (hit != null) {
                cacheGeocode(raw, hit)
                return hit
            }
        }

        // Tier 2: OpenStreetMap Nominatim (excellent for Chinese 县城 / 镇 / 乡 / 古镇)
        for (variant in variants.take(4)) {
            val hit = geocodeViaNominatim(variant, isCjk)
            if (hit != null) {
                cacheGeocode(raw, hit)
                return hit
            }
        }

        // Tier 3: Device system Geocoder (works great on real phones in China)
        for (variant in variants.take(4)) {
            val hit = geocodeViaAndroid(context, variant, raw)
            if (hit != null) {
                cacheGeocode(raw, hit)
                return hit
            }
        }

        // Tier 4: Photon (OSM backup if Nominatim is throttled or unavailable)
        for (variant in variants.take(3)) {
            val hit = geocodeViaPhoton(variant, raw, isCjk)
            if (hit != null) {
                cacheGeocode(raw, hit)
                return hit
            }
        }

        return null
    }

    private fun cacheGeocode(key: String, location: ResolvedLocation) {
        if (geocodeCache.size > 64) geocodeCache.clear()
        geocodeCache[key] = location
    }

    private fun geocodeViaOpenMeteo(
        query: String,
        originalRaw: String,
        preferChina: Boolean
    ): ResolvedLocation? = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=8&language=zh&format=json"
        val req = Request.Builder().url(url).get().build()
        weatherHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val results = JSONObject(body).optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            var bestObj: JSONObject? = null
            var bestScore = Int.MIN_VALUE
            val coreHint = originalRaw.replace(Regex("[省市县区镇乡州\\s]"), "")

            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val lat = obj.optDouble("latitude", Double.NaN)
                val lon = obj.optDouble("longitude", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                val name = obj.optString("name")
                val admin1 = obj.optString("admin1")
                val admin2 = obj.optString("admin2")
                val countryCode = obj.optString("country_code")

                var score = 0
                if (preferChina && countryCode.equals("CN", ignoreCase = true)) score += 60
                if (name == query || name == originalRaw) score += 40
                else if (name.contains(query) || query.contains(name)) score += 20
                if (admin1.isNotBlank() && originalRaw.contains(admin1.removeSuffix("省").removeSuffix("市"))) score += 30
                if (admin2.isNotBlank() && originalRaw.contains(admin2.removeSuffix("市").removeSuffix("州"))) score += 25
                if (coreHint.isNotBlank() && (name.contains(coreHint) || coreHint.contains(name))) score += 15
                // Prefer populated places slightly over obscure tiny duplicates
                val pop = obj.optLong("population", 0L)
                if (pop > 50_000) score += 8
                else if (pop > 5_000) score += 4

                // If query is CJK, skip completely unrelated non-China hits with weak match
                if (preferChina && !countryCode.equals("CN", ignoreCase = true) && score < 25) {
                    continue
                }

                if (score > bestScore) {
                    bestScore = score
                    bestObj = obj
                }
            }

            val chosen = bestObj ?: return null
            val lat = chosen.optDouble("latitude", Double.NaN)
            val lon = chosen.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return null
            val name = chosen.optString("name").ifBlank { originalRaw }
            val admin1 = chosen.optString("admin1")
            val admin2 = chosen.optString("admin2")
            val display = listOf(admin1, admin2, name)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")
                .ifBlank { name }
            ResolvedLocation(lat, lon, display, "指定地名（Open-Meteo）")
        }
    }.getOrNull()

    private fun geocodeViaNominatim(query: String, preferChina: Boolean): ResolvedLocation? = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val countryParam = if (preferChina) "&countrycodes=cn" else ""
        val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&addressdetails=1&accept-language=zh-CN&limit=5$countryParam"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "OmniChat-Android/1.0 (WeatherLookup)")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .get()
            .build()
        weatherHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string().orEmpty())
            if (arr.length() == 0) return null
            val first = arr.optJSONObject(0) ?: return null
            val lat = first.optString("lat").toDoubleOrNull() ?: return null
            val lon = first.optString("lon").toDoubleOrNull() ?: return null

            val addr = first.optJSONObject("address")
            val display = if (addr != null) {
                val state = addr.optString("state").ifBlank { addr.optString("province") }
                val city = addr.optString("city").ifBlank { addr.optString("prefecture") }
                val county = addr.optString("county").ifBlank { addr.optString("city_district") }
                val town = addr.optString("town")
                    .ifBlank { addr.optString("suburb") }
                    .ifBlank { addr.optString("village") }
                listOf(state, city, county, town)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .takeLast(3)
                    .joinToString(" · ")
            } else ""

            val fallbackName = first.optString("name")
                .ifBlank { first.optString("display_name").substringBefore(",").trim() }
                .ifBlank { query }
            ResolvedLocation(
                latitude = lat,
                longitude = lon,
                displayName = display.ifBlank { fallbackName },
                sourceLabel = "指定地名（OSM 地图）"
            )
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun geocodeViaAndroid(
        context: Context,
        query: String,
        originalRaw: String
    ): ResolvedLocation? = runCatching {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.SIMPLIFIED_CHINESE)
        val addresses = geocoder.getFromLocationName(query, 3) ?: return null
        val addr = addresses.firstOrNull() ?: return null
        val lat = addr.latitude
        val lon = addr.longitude
        if (lat == 0.0 && lon == 0.0) return null
        val display = listOfNotNull(
            addr.adminArea?.takeIf { it.isNotBlank() },
            addr.locality?.takeIf { it.isNotBlank() },
            addr.subLocality?.takeIf { it.isNotBlank() } ?: addr.subAdminArea?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(" · ").ifBlank { originalRaw }
        ResolvedLocation(lat, lon, display, "指定地名（系统地理编码）")
    }.getOrNull()

    private fun geocodeViaPhoton(
        query: String,
        originalRaw: String,
        preferChina: Boolean
    ): ResolvedLocation? = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=5"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "OmniChat-Android/1.0 (WeatherLookup)")
            .get()
            .build()
        weatherHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val features = JSONObject(resp.body?.string().orEmpty()).optJSONArray("features") ?: return null
            var chosen: JSONObject? = null
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val props = f.optJSONObject("properties") ?: continue
                val countryCode = props.optString("countrycode")
                if (!preferChina || countryCode.equals("CN", ignoreCase = true)) {
                    chosen = f
                    break
                }
            }
            val target = chosen ?: if (!preferChina) features.optJSONObject(0) else null
            if (target == null) return null
            val coords = target.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
            if (coords.length() < 2) return null
            val lon = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return null
            val props = target.optJSONObject("properties")
            val display = listOf(
                props?.optString("state").orEmpty(),
                props?.optString("city").orEmpty().ifBlank { props?.optString("county").orEmpty() },
                props?.optString("name").orEmpty()
            ).filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { originalRaw }
            ResolvedLocation(lat, lon, display, "指定地名（Photon）")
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
        // 1) ipwho.is (HTTPS, Chinese city names, zero key)
        runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/?lang=zh-CN")
                .header("User-Agent", "OmniChat-Android/1.0")
                .get()
                .build()
            weatherHttpClient.newCall(req).execute().use { resp ->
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
        // 2) geojs.io (HTTPS, zero key)
        runCatching {
            val req = Request.Builder()
                .url("https://get.geojs.io/v1/ip/geo.json")
                .header("User-Agent", "OmniChat-Android/1.0")
                .get()
                .build()
            weatherHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val lat = json.optString("latitude").toDoubleOrNull()
                    val lon = json.optString("longitude").toDoubleOrNull()
                    if (lat != null && lon != null) {
                        val city = json.optString("city")
                        val region = json.optString("region")
                        val label = listOf(region, city).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                            .ifBlank { "IP 定位地区" }
                        return ResolvedLocation(lat, lon, label, "IP 自动定位")
                    }
                }
            }
        }
        // 3) api.ip.sb/geoip (HTTPS, fast in Asia/mainland China, zero key)
        runCatching {
            val req = Request.Builder()
                .url("https://api.ip.sb/geoip")
                .header("User-Agent", "OmniChat-Android/1.0")
                .get()
                .build()
            weatherHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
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
        // 4) ipapi.co (HTTPS, zero key)
        return runCatching {
            val req = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("User-Agent", "OmniChat-Android/1.0")
                .get()
                .build()
            weatherHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                val lat = json.optDouble("latitude", Double.NaN)
                val lon = json.optDouble("longitude", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) return null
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
        weatherHttpClient.newCall(req).execute().use { resp ->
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

    fun formatSpokenForecast(f: WeatherForecast): String = buildString {
        fun spokenTemp(c: Double): String {
            val rounded = c.roundToInt()
            return if (rounded < 0) "零下${-rounded}度" else "${rounded}度"
        }
        append("${f.locationName}${f.dateLabel}${f.conditionText}，")
        if (f.currentTempC != null) {
            append("当前气温${spokenTemp(f.currentTempC)}，")
        }
        append("全天${spokenTemp(f.minTempC)}到${spokenTemp(f.maxTempC)}，")
        append("降雨概率百分之${f.precipProbabilityMax}。")
        f.careTips.firstOrNull()?.let { append(it) }
    }
}
