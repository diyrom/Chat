package com.example.speech

/**
 * Pure-Kotlin post-processor for local offline & system Chinese/English ASR transcripts.
 * Restores standard English spelling for common tech terms, AI model names, protocols,
 * and file formats that offline models frequently output as Chinese homophones,
 * near-miss English typos, spaced letters, or awkward standalone guesses
 * (e.g. "查特gpt" -> "ChatGPT", "给塔布" -> "GitHub", "杰米奈" -> "Gemini",
 * standalone "杰米" -> "Gemini", "爱丝" -> "ICE", "z i p" -> "ZIP").
 *
 * Intentionally keeps established natural Chinese names (e.g. "安卓", "千问", "豆包")
 * and ordinary English dictionary words (e.g. "rain", "apple", "look", "good") intact.
 */
object SpeechTechNormalizer {

    private data class LiteralRule(val pattern: Regex, val replacement: String)

    @Volatile
    private var customStandaloneMap: Map<String, String> = emptyMap()
    @Volatile
    private var customRules: List<LiteralRule> = emptyList()

    /**
     * Installs user-configured custom hotwords (one per line).
     * Supported formats:
     *   - `Tailscale` (canonicalizes lowercase/spaced casing to exact spelling)
     *   - `Gemini=杰米,杰米奶` (maps aliases both standalone and inside sentences to `Gemini`)
     */
    fun setCustomHotwords(raw: String) {
        val standalone = linkedMapOf<String, String>()
        val rules = mutableListOf<LiteralRule>()
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .take(120)
            .forEach { line ->
                val parts = line.split('=', '＝', limit = 2)
                val canonical = parts[0].trim()
                if (canonical.isEmpty() || canonical.length > 48) return@forEach
                val aliases = if (parts.size == 2) {
                    parts[1].split(',', '，', '、', ';', '；')
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                } else emptyList()

                if (aliases.isNotEmpty()) {
                    aliases.forEach { a ->
                        standalone[a] = canonical
                        standalone[a.lowercase()] = canonical
                    }
                    val patternList = aliases.sortedByDescending { it.length }
                    val alternation = patternList.joinToString("|") { alias ->
                        if (alias.all { it.code < 128 }) {
                            """(?<![A-Za-z0-9_])${Regex.escape(alias)}(?![A-Za-z0-9_])"""
                        } else {
                            Regex.escape(alias)
                        }
                    }
                    rules.add(LiteralRule(Regex(alternation, RegexOption.IGNORE_CASE), canonical))
                }
                if (canonical.all { it.code < 128 && (it.isLetterOrDigit() || it in setOf('-', '_', '.', ' ')) }) {
                    val escaped = Regex.escape(canonical)
                    rules.add(LiteralRule(Regex("""(?<![A-Za-z0-9_])$escaped(?![A-Za-z0-9_])""", RegexOption.IGNORE_CASE), canonical))
                }
            }
        customStandaloneMap = standalone
        customRules = rules
    }

    // 0. Standalone short-utterance recovery: when a user speaks a single English word alone,
    //    SenseVoice auto-mode frequently truncates it to a 2-char Chinese homophone.
    private val STANDALONE_PHONETIC_MAP: Map<String, String> = mapOf(
        // Gemini
        "杰米" to "Gemini", "格米" to "Gemini", "吉米" to "Gemini",
        "洁米" to "Gemini", "加米" to "Gemini", "几米" to "Gemini",
        "这米" to "Gemini", "杰密" to "Gemini", "格密" to "Gemini",
        "杰美" to "Gemini", "泽米" to "Gemini", "贾米" to "Gemini",
        // GitHub
        "吉特" to "GitHub", "给特" to "GitHub", "吉哈" to "GitHub",
        "给哈" to "GitHub", "鸡哈" to "GitHub", "给塔" to "GitHub",
        "吉塔" to "GitHub", "盖特" to "GitHub",
        // ChatGPT
        "查特" to "ChatGPT", "恰特" to "ChatGPT", "拆特" to "ChatGPT",
        // ICE (often misheard alone in Chinese auto mode)
        "爱丝" to "ICE", "艾斯" to "ICE", "艾丝" to "ICE", "埃斯" to "ICE",
        "爱思" to "ICE", "哀思" to "ICE", "哎斯" to "ICE", "哎丝" to "ICE",
        "爱斯" to "ICE", "艾死" to "ICE",
        // DeepSeek / Claude / OpenAI / Grok
        "迪普" to "DeepSeek", "地普" to "DeepSeek",
        "克劳" to "Claude", "可劳" to "Claude", "克洛" to "Claude",
        "欧鹏" to "OpenAI", "欧奔" to "OpenAI",
        "格洛" to "Grok",
        // Protocols & formats spoken alone
        "维皮恩" to "VPN", "威皮恩" to "VPN", "微皮恩" to "VPN",
        "爱皮艾" to "API", "诶皮艾" to "API", "艾皮艾" to "API",
        "爱哀" to "AI", "艾爱" to "AI", "诶爱" to "AI",
        "诶皮凯" to "APK", "艾皮凯" to "APK", "爱皮凯" to "APK",
        "艾皮开" to "APK", "诶皮开" to "APK",
        "皮埃奇皮" to "PHP", "屁艾奇屁" to "PHP", "皮艾奇皮" to "PHP",
        "皮迪艾夫" to "PDF", "屁迪艾夫" to "PDF", "皮地艾夫" to "PDF",
        "齐艾皮" to "ZIP", "资艾皮" to "ZIP",
        "伊西姆" to "eSIM", "易西姆" to "eSIM", "一西姆" to "eSIM", "意西姆" to "eSIM",
        "爱欧艾斯" to "iOS", "艾欧艾斯" to "iOS", "爱哦艾斯" to "iOS", "哀欧艾斯" to "iOS",
        "索拉" to "Sora", "维奥" to "Veo", "威奥" to "Veo"
    )

    // 1. Unambiguous Chinese phonetic / homophone forms (ordered longer-first to avoid partial matches)
    private val PHONETIC_RULES: List<LiteralRule> = listOf(
        // ChatGPT & GPT
        ruleAny(
            "ChatGPT",
            "查特吉皮提", "恰特吉皮提", "拆特吉皮提", "切特吉皮提",
            "茶特吉皮提", "差特吉皮提", "查特基皮提", "查特鸡皮提", "恰特鸡皮提",
            "查特鸡屁踢", "恰特鸡屁踢", "查特鸡皮梯", "恰特鸡皮梯",
            "查特gpt", "恰特gpt", "拆特gpt", "切特gpt", "洽特gpt", "卡特gpt",
            "查特gbt", "恰特gbt", "拆特gbt",
            "查得gpt", "恰的gpt", "差特gpt", "拆得gpt",
            "茶特gpt", "擦特gpt", "叉特gpt",
            "查特g p t", "恰特g p t", "拆特g p t", "切特g p t",
            "查特gp t", "恰特gp t"
        ),
        ruleAny("GPT", "吉皮提", "鸡皮提", "基皮提", "极皮提", "几皮提", "记皮提", "鸡屁踢"),

        // GitHub / GitLab
        ruleAny(
            "GitHub",
            "吉特哈布", "给特哈布", "及特哈布", "几特哈布", "集特哈布", "杰特哈布",
            "极特哈布", "计特哈布", "盖特哈布", "给它哈布", "吉他哈布",
            "吉特哈不", "给特哈不", "吉特哈勃", "给特哈勃", "吉特哈吧", "给特哈吧",
            "吉特黑布", "给塔布", "给它布", "吉他布", "吉塔布", "集塔布",
            "盖塔布", "歌塔布", "吉大布", "给大布", "给哈布", "吉哈布",
            "给哈勃", "吉哈勃", "给塔吧"
        ),
        ruleAny("GitLab", "吉特拉布", "给特拉布", "极特拉布"),

        // Gemini
        ruleAny(
            "Gemini",
            "杰米奈", "杰米尼", "杰米妮", "杰米内", "杰米奶",
            "格米尼", "格米奈", "吉米奈", "吉米尼", "几米奈", "几米尼",
            "洁米奈", "洁米尼", "泽米尼", "泽米奈", "杰姆奈", "杰姆尼",
            "加姆奈", "贾米奈", "贾米尼", "杰美奈", "杰美尼",
            "这米奈", "这米尼", "姐米奈", "解米奈",
            "杰密尼", "杰密奈", "格密尼", "格密奈",
            "加米尼", "加米奈", "哲米尼", "哲米奈", "遮米尼"
        ),

        // Other AI assistants / providers
        ruleAny(
            "DeepSeek",
            "迪普西克", "地普西克", "低普西克", "滴普西克", "蒂普西克",
            "迪普希克", "地普希克", "迪布西克", "迪普思克", "第普西克",
            "低普希克", "滴普希克"
        ),
        ruleAny("Claude", "克劳德", "克老德", "克劳的", "可劳德", "克洛德", "克罗德", "克拉德", "客劳德"),
        ruleAny("OpenAI", "欧鹏ai", "欧奔ai", "欧喷ai", "欧盆ai", "欧朋ai", "欧本ai", "欧鹏爱", "欧奔爱"),
        ruleAny("OpenRouter", "欧鹏路由", "欧奔路由"),
        ruleAny("Ollama", "欧拉玛", "奥拉马", "奥拉玛", "欧拉马", "哦拉玛"),
        ruleAny("Grok", "格洛克", "格罗克", "歌洛克"),
        ruleAny("Midjourney", "米德杰尼", "米德jour", "米杰尼"),
        ruleAny("Anthropic", "安索皮克", "安斯罗皮克"),
        ruleAny("Perplexity", "珀普莱克西蒂"),
        ruleAny("Whisper", "威斯珀", "维斯珀"),
        ruleAny("Cursor", "科瑟", "克瑟"),
        ruleAny("Sora", "索拉"),
        ruleAny("Veo", "维奥", "威奥"),

        // Languages, platforms, mobile & tools
        ruleAny("JavaScript", "贾瓦斯克里普特", "加瓦斯克里普特"),
        ruleAny("TypeScript", "泰普斯克里普特"),
        ruleAny("Kotlin", "考特林", "扣特林", "科特林", "卡特林", "考特琳", "克特林"),
        ruleAny("Python", "派森", "拍森", "派僧", "派孙", "排森", "帕森"),
        ruleAny("Android", "安德罗伊德", "安德洛伊德", "安德罗伊"),
        ruleAny("Linux", "利纳克斯", "林纳克斯", "力纳克斯", "利努克斯", "林努克斯"),
        ruleAny("Windows", "温都斯", "温豆斯", "温多斯", "文都斯"),
        ruleAny("Docker", "多克尔", "道克尔", "多科尔"),
        ruleAny("Nginx", "恩金克斯", "恩金斯"),
        ruleAny("Redis", "瑞迪斯"),
        ruleAny("Markdown", "马克当", "马克道", "马可当"),
        ruleAny("Prompt", "普朗普特", "普罗姆特"),
        ruleAny("Firebase", "法尔贝斯", "菲尔贝斯"),
        ruleAny("Flutter", "弗拉特"),
        ruleAny("React", "瑞艾克特"),
        ruleAny("Excel", "艾克塞尔", "埃克塞尔", "爱克塞尔"),
        ruleAny("iPhone", "爱疯", "艾疯", "哀疯"),
        ruleAny("iOS", "爱欧艾斯", "艾欧艾斯", "爱哦艾斯", "哀欧艾斯", "哎欧艾斯", "爱欧斯", "艾欧斯"),
        ruleAny("eSIM", "伊西姆", "易西姆", "一西姆", "意西姆"),
        ruleAny("VPN", "威皮恩", "维皮恩", "微皮恩", "微pn", "威pn"),
        ruleAny("API Key", "api基", "api鸡", "api奇"),
        ruleAny("API", "诶皮艾", "艾皮艾", "爱皮艾", "诶批艾"),
        ruleAny("APK", "诶皮凯", "艾皮凯", "爱皮凯", "艾皮开", "诶皮开"),
        ruleAny("PHP", "皮艾奇皮", "屁艾奇屁", "皮埃奇皮"),
        ruleAny("PDF", "皮迪艾夫", "屁迪艾夫", "皮地艾夫"),
        ruleAny("SSH", "艾斯艾斯艾奇", "爱思爱思爱奇"),
        ruleAny("DNS", "蒂恩艾斯", "迪恩艾斯"),
        ruleAny("Wi-Fi", "歪fai", "歪菲", "维菲")
    )

    // 2. Spaced letters, near-miss English spellings & multi-word Latin compounds
    private val COMPOUND_AND_SPACED_RULES: List<LiteralRule> = listOf(
        // ChatGPT near-misses & spaced forms
        latin("ChatGPT", """c\s*h\s*a\s*t\s*[-_\s]*g\s*p\s*t"""),
        latin("ChatGPT", """c\s*h\s*a\s*t\s*[-_\s]*g\s*b\s*t"""),
        latin("ChatGPT", """c\s*h\s*a\s*t\s*[-_\s]*g\s*t\s*p"""),
        latin("ChatGPT", """c\s*h\s*a\s*d\s*[-_\s]*g\s*p\s*t"""),
        latin("ChatGPT", """c\s*h\s*a\s*r\s*t\s*[-_\s]*g\s*p\s*t"""),
        latin("ChatGPT", """c\s*a\s*t\s*[-_\s]*g\s*p\s*t"""),
        // GitHub / GitLab near-misses
        latin("GitHub", """g\s*i\s*t\s*[-_\s]*h\s*u\s*b"""),
        latin("GitHub", """g\s*e\s*t\s*[-_\s]*h\s*u\s*b"""),
        latin("GitHub", """g\s*i\s*t\s*[-_\s]*h\s*a\s*b"""),
        latin("GitHub", """g\s*i\s*t\s*[-_\s]*h\s*u\s*p"""),
        latin("GitHub", """k\s*i\s*d\s*[-_\s]*h\s*u\s*b"""),
        latin("GitHub", """k\s*i\s*t\s*[-_\s]*h\s*u\s*b"""),
        latin("GitHub", """gitub|githb"""),
        latin("GitLab", """g\s*i\s*t\s*[-_\s]*l\s*a\s*b"""),
        // Gemini near-misses
        latin("Gemini", """g\s*e\s*m\s*i\s*n\s*i"""),
        latin("Gemini", """geminy|gemeni|gemni|geminii|geminai|gemanai|gminai|jiminai|jimini|jamini|jemini|jeminai"""),
        // DeepSeek / Claude / OpenAI near-misses
        latin("DeepSeek", """d\s*e\s*e\s*p\s*[-_\s]*s\s*e\s*e\s*k"""),
        latin("DeepSeek", """deep\s*sick|dip\s*seek|dep\s*seek|deap\s*seek|deep\s*seak"""),
        latin("Claude", """claud|cloude|claudee"""),
        latin("OpenAI", """o\s*p\s*e\s*n\s*[-_\s]*a\s*i"""),
        latin("OpenRouter", """o\s*p\s*e\s*n\s*[-_\s]*r\s*o\s*u\s*t\s*e\s*r"""),
        latin("SiliconFlow", """s\s*i\s*l\s*i\s*c\s*o\s*n\s*[-_\s]*f\s*l\s*o\s*w"""),
        latin("Sherpa-ONNX", """s\s*h\s*e\s*r\s*p\s*a\s*[-_\s]*o\s*n\s*n\s*x"""),
        latin("SenseVoice", """s\s*e\s*n\s*s\s*e\s*[-_\s]*v\s*o\s*i\s*c\s*e"""),
        latin("ComfyUI", """c\s*o\s*m\s*f\s*y\s*[-_\s]*u\s*i"""),
        latin("HarmonyOS", """h\s*a\s*r\s*m\s*o\s*n\s*y\s*[-_\s]*o\s*s"""),
        latin("VS Code", """v\s*s\s*[-_\s]*c\s*o\s*d\s*e"""),
        latin("API Key", """a\s*p\s*i\s*[-_\s]+k\s*e\s*y"""),
        latin("API Key", """a\s*p\s*i\s*[-_\s]+k\b"""),
        latin("Node.js", """n\s*o\s*d\s*e\s*(?:\.|\s+dot\s*|\s*)j\s*s"""),
        latin("JavaScript", """j\s*a\s*v\s*a\s*[-_\s]*s\s*c\s*r\s*i\s*p\s*t"""),
        latin("TypeScript", """t\s*y\s*p\s*e\s*[-_\s]*s\s*c\s*r\s*i\s*p\s*t"""),
        latin("PostgreSQL", """p\s*o\s*s\s*t\s*g\s*r\s*e\s*[-_\s]*s\s*q\s*l"""),
        latin("MySQL", """m\s*y\s*[-_\s]*s\s*q\s*l"""),
        latin("SQLite", """s\s*q\s*l\s*i\s*t\s*e"""),
        latin("Wi-Fi", """w\s*i\s*[-\s]+f\s*i"""),
        latin("Wi-Fi", """wifi"""),
        latin("macOS", """m\s*a\s*c\s*[-_\s]*o\s*s"""),
        latin("iOS", """i\s+o\s+s"""),
        latin("iOS", """ios"""),
        latin("eSIM", """e\s*[-\s]+s\s*i\s*m"""),
        latin("IMEI", """i\s+m\s+e\s+i"""),
        latin("ICE", """i\s*[.\s]\s*c\s*[.\s]\s*e"""),
        latin("ICE", """aice|icee"""),

        // Spaced-letter acronyms (require whitespace between letters so normal words are untouched)
        latin("HTTPS", """h\s+t\s+t\s+p\s+s"""),
        latin("HTTP", """h\s+t\s+t\s+p"""),
        latin("HTML", """h\s+t\s+m\s+l"""),
        latin("JSON", """j\s+s\s+o\s+n"""),
        latin("YAML", """y\s+a\s+m\s+l"""),
        latin("TOML", """t\s+o\s+m\s+l"""),
        latin("BIOS", """b\s+i\s+o\s+s"""),
        latin("HDMI", """h\s+d\s+m\s+i"""),
        latin("GPT", """g\s+p\s+t"""),
        latin("API", """a\s+p\s+i"""),
        latin("VPN", """v\s+p\s+(?:e\s+)?n"""),
        latin("ZIP", """z\s+i\s+p"""),
        latin("APK", """a\s+p\s+k"""),
        latin("AAB", """a\s+a\s+b"""),
        latin("PDF", """p\s+d\s+f"""),
        latin("PHP", """p\s+h\s+p"""),
        latin("SQL", """s\s+q\s+l"""),
        latin("CSS", """c\s+s\s+s"""),
        latin("XML", """x\s+m\s+l"""),
        latin("URL", """u\s+r\s+l"""),
        latin("TTS", """t\s+t\s+s"""),
        latin("STT", """s\s+t\s+t"""),
        latin("ASR", """a\s+s\s+r"""),
        latin("OCR", """o\s+c\s+r"""),
        latin("LLM", """l\s+l\s+m"""),
        latin("VLM", """v\s+l\s+m"""),
        latin("NLP", """n\s+l\s+p"""),
        latin("MCP", """m\s+c\s+p"""),
        latin("RAG", """r\s+a\s+g"""),
        latin("APP", """a\s+p\s+p"""),
        latin("USB", """u\s+s\s+b"""),
        latin("GPS", """g\s+p\s+s"""),
        latin("CPU", """c\s+p\s+u"""),
        latin("GPU", """g\s+p\s+u"""),
        latin("NPU", """n\s+p\s+u"""),
        latin("RAM", """r\s+a\s+m"""),
        latin("ROM", """r\s+o\s+m"""),
        latin("SSD", """s\s+s\s+d"""),
        latin("SDK", """s\s+d\s+k"""),
        latin("CLI", """c\s+l\s+i"""),
        latin("GUI", """g\s+u\s+i"""),
        latin("IDE", """i\s+d\s+e"""),
        latin("SSH", """s\s+s\s+h"""),
        latin("DNS", """d\s+n\s+s"""),
        latin("CDN", """c\s+d\s+n"""),
        latin("SSL", """s\s+s\s+l"""),
        latin("TLS", """t\s+l\s+s"""),
        latin("TCP", """t\s+c\s+p"""),
        latin("UDP", """u\s+d\s+p"""),
        latin("SVG", """s\s+v\s+g"""),
        latin("PNG", """p\s+n\s+g"""),
        latin("JPG", """j\s+p\s+g"""),
        latin("GIF", """g\s+i\s+f"""),
        latin("NPM", """n\s+p\s+m"""),
        latin("AI", """a\s+i"""),
        latin("UI", """u\s+i"""),
        latin("UX", """u\s+x"""),
        latin("JS", """j\s+s"""),
        latin("TS", """t\s+s"""),
        latin("OK", """o\s+k""")
    )

    // 3. Single-token canonical casing map (exact ASCII token match, case-insensitive)
    private val CANONICAL_TOKENS: Map<String, String> = mapOf(
        "chatgpt" to "ChatGPT",
        "gpt" to "GPT",
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "git" to "Git",
        "gemini" to "Gemini",
        "deepseek" to "DeepSeek",
        "claude" to "Claude",
        "anthropic" to "Anthropic",
        "openai" to "OpenAI",
        "openrouter" to "OpenRouter",
        "siliconflow" to "SiliconFlow",
        "qwen" to "Qwen",
        "ollama" to "Ollama",
        "grok" to "Grok",
        "groq" to "Groq",
        "sora" to "Sora",
        "veo" to "Veo",
        "cursor" to "Cursor",
        "copilot" to "Copilot",
        "codex" to "Codex",
        "windsurf" to "Windsurf",
        "perplexity" to "Perplexity",
        "mistral" to "Mistral",
        "llama" to "Llama",
        "whisper" to "Whisper",
        "midjourney" to "Midjourney",
        "firebase" to "Firebase",
        "android" to "Android",
        "kotlin" to "Kotlin",
        "python" to "Python",
        "java" to "Java",
        "javascript" to "JavaScript",
        "typescript" to "TypeScript",
        "swift" to "Swift",
        "flutter" to "Flutter",
        "react" to "React",
        "vue" to "Vue",
        "docker" to "Docker",
        "nginx" to "Nginx",
        "redis" to "Redis",
        "linux" to "Linux",
        "ubuntu" to "Ubuntu",
        "debian" to "Debian",
        "windows" to "Windows",
        "macos" to "macOS",
        "ios" to "iOS",
        "iphone" to "iPhone",
        "esim" to "eSIM",
        "imei" to "IMEI",
        "sim" to "SIM",
        "ice" to "ICE",
        "chrome" to "Chrome",
        "google" to "Google",
        "youtube" to "YouTube",
        "telegram" to "Telegram",
        "discord" to "Discord",
        "spotify" to "Spotify",
        "netflix" to "Netflix",
        "wechat" to "WeChat",
        "alipay" to "Alipay",
        "excel" to "Excel",
        "markdown" to "Markdown",
        "omnichat" to "OmniChat",
        "https" to "HTTPS",
        "http" to "HTTP",
        "html" to "HTML",
        "json" to "JSON",
        "yaml" to "YAML",
        "toml" to "TOML",
        "jpeg" to "JPEG",
        "api" to "API",
        "vpn" to "VPN",
        "zip" to "ZIP",
        "rar" to "RAR",
        "apk" to "APK",
        "aab" to "AAB",
        "pdf" to "PDF",
        "php" to "PHP",
        "sql" to "SQL",
        "css" to "CSS",
        "xml" to "XML",
        "url" to "URL",
        "uri" to "URI",
        "tts" to "TTS",
        "stt" to "STT",
        "asr" to "ASR",
        "ocr" to "OCR",
        "llm" to "LLM",
        "vlm" to "VLM",
        "nlp" to "NLP",
        "mcp" to "MCP",
        "rag" to "RAG",
        "app" to "App",
        "usb" to "USB",
        "hdmi" to "HDMI",
        "bios" to "BIOS",
        "gps" to "GPS",
        "cpu" to "CPU",
        "gpu" to "GPU",
        "npu" to "NPU",
        "ram" to "RAM",
        "rom" to "ROM",
        "ssd" to "SSD",
        "sdk" to "SDK",
        "cli" to "CLI",
        "gui" to "GUI",
        "ide" to "IDE",
        "ssh" to "SSH",
        "dns" to "DNS",
        "cdn" to "CDN",
        "ssl" to "SSL",
        "tls" to "TLS",
        "tcp" to "TCP",
        "udp" to "UDP",
        "ip" to "IP",
        "lan" to "LAN",
        "wan" to "WAN",
        "nat" to "NAT",
        "svg" to "SVG",
        "png" to "PNG",
        "jpg" to "JPG",
        "gif" to "GIF",
        "mp3" to "MP3",
        "mp4" to "MP4",
        "wav" to "WAV",
        "npm" to "npm",
        "pnpm" to "pnpm",
        "ui" to "UI",
        "ux" to "UX",
        "ai" to "AI",
        "ok" to "OK",
        "qr" to "QR",
        "faq" to "FAQ"
    )

    // 4. High-precision fuzzy match targets for long brand tokens only (edit distance <= 1 for 6-7 chars, <= 2 for >= 8 chars)
    private val FUZZY_BRAND_TARGETS: List<Pair<String, String>> = listOf(
        "gemini" to "Gemini",
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "chatgpt" to "ChatGPT",
        "deepseek" to "DeepSeek",
        "anthropic" to "Anthropic",
        "perplexity" to "Perplexity",
        "midjourney" to "Midjourney",
        "openrouter" to "OpenRouter",
        "siliconflow" to "SiliconFlow",
        "firebase" to "Firebase",
        "sherpaonnx" to "Sherpa-ONNX",
        "sensevoice" to "SenseVoice",
        "omnichat" to "OmniChat"
    )

    private val TOKEN_REGEX = Regex("""(?<![A-Za-z0-9_])([A-Za-z][A-Za-z0-9]{1,20})(?![A-Za-z0-9_])""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val EDGE_PUNCT_REGEX = Regex("""^[，。！？,.!?\s]+|[，。！？,.!?\s]+$""")

    // Handle "a p p" -> "App" (override spaced acronym uppercase)
    private val SPACED_APP_NORMALIZE = Regex("""(?<![A-Za-z0-9_])APP(?![A-Za-z0-9_])""")

    fun normalize(input: String): String {
        if (input.isBlank()) return input
        var s = input

        // 0. Custom user hotwords win first (standalone and inline)
        val bare = s.replace(EDGE_PUNCT_REGEX, "")
        customStandaloneMap[bare]?.let { return it }
        customStandaloneMap[bare.lowercase()]?.let { return it }

        // 0b. Check if entire short utterance is a standalone Chinese homophone for an English term
        STANDALONE_PHONETIC_MAP[bare]?.let { return it }

        // 0c. Apply user's inline custom hotword rules
        val userRules = customRules
        if (userRules.isNotEmpty()) {
            for (rule in userRules) {
                s = rule.pattern.replace(s, rule.replacement)
            }
        }

        // 1. Replace Chinese phonetic corruptions first
        for (rule in PHONETIC_RULES) {
            s = rule.pattern.replace(s, rule.replacement)
        }

        // 2. Replace spaced-letter, near-miss, and multi-word Latin forms
        for (rule in COMPOUND_AND_SPACED_RULES) {
            s = rule.pattern.replace(s, rule.replacement)
        }

        // 3. Canonicalize single English tech tokens + conservative fuzzy recovery for mangled long AI brand names
        s = TOKEN_REGEX.replace(s) { m ->
            val raw = m.groupValues[1]
            val lower = raw.lowercase()
            CANONICAL_TOKENS[lower] ?: fuzzyMatchBrand(lower) ?: raw
        }

        // Keep "App" natural title case rather than "APP" when user meant mobile app
        s = SPACED_APP_NORMALIZE.replace(s, "App")

        return s.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun fuzzyMatchBrand(lower: String): String? {
        if (lower.length < 6) return null
        var best: Pair<String, Int>? = null
        for ((target, canonical) in FUZZY_BRAND_TARGETS) {
            if (kotlin.math.abs(lower.length - target.length) > 2) continue
            val maxAllowed = if (target.length >= 8) 2 else 1
            val dist = levenshtein(lower, target)
            if (dist in 1..maxAllowed && (best == null || dist < best.second)) {
                // Guard against common real English word collisions
                if (lower == "germany") continue
                best = canonical to dist
            }
        }
        return best?.first
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, curr.size)
        }
        return prev[b.length]
    }

    private fun ruleAny(replacement: String, vararg variants: String): LiteralRule {
        val alternation = variants
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        return LiteralRule(
            pattern = Regex(alternation, RegexOption.IGNORE_CASE),
            replacement = replacement
        )
    }

    private fun latin(replacement: String, bodyRegex: String): LiteralRule = LiteralRule(
        pattern = Regex("""(?<![A-Za-z0-9_])(?:$bodyRegex)(?![A-Za-z0-9_])""", RegexOption.IGNORE_CASE),
        replacement = replacement
    )
}
