package com.example.speech

/**
 * Pure-Kotlin post-processor for local offline & system Chinese/English ASR transcripts.
 * Restores standard English spelling for common tech terms, AI model names, protocols,
 * and file formats that offline models frequently output as Chinese homophones,
 * spaced letters, or awkward lowercase splits (e.g. "查特gpt" -> "ChatGPT",
 * "给塔布" -> "GitHub", "杰米奈" -> "Gemini", "z i p" -> "ZIP").
 *
 * Intentionally keeps established natural Chinese names intact (e.g. "安卓", "千问", "豆包", "深度求索").
 */
object SpeechTechNormalizer {

    private data class LiteralRule(val pattern: Regex, val replacement: String)

    // 1. Unambiguous Chinese phonetic / homophone forms (ordered longer-first to avoid partial matches)
    private val PHONETIC_RULES: List<LiteralRule> = listOf(
        // ChatGPT & GPT
        ruleAny(
            "ChatGPT",
            "查特吉皮提", "恰特吉皮提", "拆特吉皮提", "切特吉皮提",
            "查特基皮提", "查特鸡皮提", "恰特鸡皮提",
            "查特gpt", "恰特gpt", "拆特gpt", "切特gpt",
            "查得gpt", "恰的gpt", "差特gpt", "拆得gpt",
            "茶特gpt", "擦特gpt", "叉特gpt",
            "查特g p t", "恰特g p t", "拆特g p t", "切特g p t",
            "查特gp t", "恰特gp t"
        ),
        ruleAny("GPT", "吉皮提", "鸡皮提", "基皮提", "极皮提", "几皮提", "记皮提"),

        // GitHub / GitLab
        ruleAny(
            "GitHub",
            "吉特哈布", "给特哈布", "及特哈布", "几特哈布", "集特哈布", "杰特哈布",
            "吉特哈勃", "给特哈勃", "吉特哈吧", "给特哈吧",
            "给塔布", "给它布", "吉他布", "吉塔布", "给哈布", "吉哈布", "给哈勃", "给塔吧"
        ),
        ruleAny("GitLab", "吉特拉布", "给特拉布"),

        // Gemini
        ruleAny(
            "Gemini",
            "杰米奈", "杰米尼", "杰米妮", "格米尼", "格米奈",
            "吉米奈", "吉米尼", "几米奈", "几米尼",
            "姐米奈", "解米奈", "杰密尼", "杰密奈", "格密尼", "格密奈",
            "杰米内", "加米尼", "加米奈", "哲米尼", "哲米奈", "遮米尼"
        ),

        // Other AI assistants / providers
        ruleAny(
            "DeepSeek",
            "迪普西克", "地普西克", "低普西克", "滴普西克", "蒂普西克",
            "迪普希克", "地普希克", "迪布西克", "迪普思克", "第普西克"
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

        // Languages, platforms & tools
        ruleAny("JavaScript", "贾瓦斯克里普特", "加瓦斯克里普特"),
        ruleAny("TypeScript", "泰普斯克里普特"),
        ruleAny("Kotlin", "考特林", "扣特林", "科特林", "卡特林", "考特琳", "克特林"),
        ruleAny("Python", "派森", "拍森", "派僧", "派孙", "排森", "帕森"),
        ruleAny("Android", "安德罗伊德", "安德洛伊德", "安德罗伊"),
        ruleAny("Linux", "利纳克斯", "林纳克斯", "力纳克斯", "利努克斯", "林努克斯"),
        ruleAny("Windows", "温都斯", "温豆斯", "温多斯", "文都斯"),
        ruleAny("Docker", "多克尔", "道克尔", "多科尔"),
        ruleAny("Markdown", "马克当", "马克道", "马可当"),
        ruleAny("Prompt", "普朗普特", "普罗姆特"),
        ruleAny("Firebase", "法尔贝斯", "菲尔贝斯"),
        ruleAny("Flutter", "弗拉特"),
        ruleAny("YouTube", "油管?"), // handled below without regex quirk
        ruleAny("Wi-Fi", "歪fai", "歪菲", "维菲"),
        ruleAny("API Key", "api基", "api鸡", "api奇")
    ).filterNot { it.replacement == "YouTube" }

    // 2. Spaced letters & multi-word Latin compounds (ASCII-boundary guarded)
    private val COMPOUND_AND_SPACED_RULES: List<LiteralRule> = listOf(
        // Multi-word / spaced brands & tools
        latin("ChatGPT", """c\s*h\s*a\s*t\s*[-_\s]*g\s*p\s*t"""),
        latin("GitHub", """g\s*i\s*t\s*[-_\s]*h\s*u\s*b"""),
        latin("GitLab", """g\s*i\s*t\s*[-_\s]*l\s*a\s*b"""),
        latin("Gemini", """g\s*e\s*m\s*i\s*n\s*i"""),
        latin("DeepSeek", """d\s*e\s*e\s*p\s*[-_\s]*s\s*e\s*e\s*k"""),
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

        // Spaced-letter acronyms (require whitespace between letters so normal words are untouched)
        latin("HTTPS", """h\s+t\s+t\s+p\s+s"""),
        latin("HTTP", """h\s+t\s+t\s+p"""),
        latin("HTML", """h\s+t\s+m\s+l"""),
        latin("JSON", """j\s+s\s+o\s+n"""),
        latin("YAML", """y\s+a\s+m\s+l"""),
        latin("TOML", """t\s+o\s+m\s+l"""),
        latin("BIOS", """b\s+i\s+o\s+s"""),
        latin("GPT", """g\s+p\s+t"""),
        latin("API", """a\s+p\s+i"""),
        latin("VPN", """v\s+p\s+n"""),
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
        "chrome" to "Chrome",
        "google" to "Google",
        "youtube" to "YouTube",
        "telegram" to "Telegram",
        "discord" to "Discord",
        "spotify" to "Spotify",
        "netflix" to "Netflix",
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

    private val TOKEN_REGEX = Regex("""(?<![A-Za-z0-9_])([A-Za-z][A-Za-z0-9]{1,20})(?![A-Za-z0-9_])""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    // Handle "a p p" -> "App" (override spaced acronym uppercase)
    private val SPACED_APP_NORMALIZE = Regex("""(?<![A-Za-z0-9_])APP(?![A-Za-z0-9_])""")

    fun normalize(input: String): String {
        if (input.isBlank()) return input
        var s = input

        // 1. Replace Chinese phonetic corruptions first
        for (rule in PHONETIC_RULES) {
            s = rule.pattern.replace(s, rule.replacement)
        }

        // 2. Replace spaced-letter and multi-word Latin forms
        for (rule in COMPOUND_AND_SPACED_RULES) {
            s = rule.pattern.replace(s, rule.replacement)
        }

        // 3. Canonicalize single English tech tokens without touching normal words
        s = TOKEN_REGEX.replace(s) { m ->
            val raw = m.groupValues[1]
            // Preserve already-uppercase acronyms like "API" or skip ambiguous lowercase?
            // Wait: ASR often outputs all-lowercase ("gemini", "github", "api", "vpn", "zip", "ok").
            CANONICAL_TOKENS[raw.lowercase()] ?: raw
        }

        // Keep "App" natural title case rather than "APP" when user meant mobile app
        s = SPACED_APP_NORMALIZE.replace(s, "App")

        return s.replace(MULTI_SPACE_REGEX, " ").trim()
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
        pattern = Regex("""(?<![A-Za-z0-9_])$bodyRegex(?![A-Za-z0-9_])""", RegexOption.IGNORE_CASE),
        replacement = replacement
    )
}
