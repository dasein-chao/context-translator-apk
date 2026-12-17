package io.github.pastdaking.rmblr.data

/**
 * What actually turns your voice into words, and what each one costs you.
 *
 * There is no single best answer here, which is why this is a choice rather than a
 * constant. The trade is always the same three-way one: how fast the text lands, how
 * well it survives switching languages mid-sentence, and whether a tone can be applied
 * to it afterwards.
 *
 *  - [GEMINI_TRANSCRIBE_LIVE] is the default: a model built for this one job. Audio goes
 *    up the socket while you are still talking, and because it answers in text rather
 *    than speech there is no spoken reply to generate, wait for or pay for. It cannot
 *    rewrite text itself, so a tone is applied afterwards with one short text call.
 *  - [GEMINI_LITE] is the one to pick when you want a tone. It is genuinely good at
 *    plain transcription for a fraction of the price of the bigger models, but it only
 *    starts once you stop talking.
 *  - [GEMINI_LIVE] is the previous streaming model, kept so nobody's choice disappears
 *    under them. It is speech-to-speech: it generates a spoken answer for every
 *    dictation that is thrown away unheard and billed anyway.
 *  - [GROQ], [MISTRAL_VOXTRAL] and [OPENROUTER_STT] are here because people asked for
 *    them on the launch thread — the last of those pointing out, fairly, that Mistral
 *    and OpenRouter had been wired up for translation while dictation was still
 *    Gemini-only. All three speak the same OpenAI-shaped endpoint, so they share one
 *    client. Groq runs Whisper, which is the exact model that mangles code-switching —
 *    the reason this app exists — so it is offered honestly rather than recommended.
 */
enum class TranscriptionEngine(
    val id: String,
    val label: String,
    val blurb: String,
    /** Can a tone be applied on top? Live models get theirs from a follow-up text call. */
    val supportsTone: Boolean,
    /** Does audio go up while you are still speaking, rather than after you stop? */
    val streams: Boolean,
    /** Who this model belongs to. The key and the base URL live there, not here. */
    val provider: Provider = Provider.GEMINI
) {
    GEMINI_TRANSCRIBE_LIVE(
        id = "gemini-3.5-transcribe-live",
        label = "Gemini Transcribe Live — 最快",
        blurb = "专为听写而做，说话时文字就出现，不浪费额度。",
        supportsTone = true,
        streams = true
    ),
    GEMINI_LITE(
        id = "gemini-3.5-flash-lite",
        label = "Gemini Flash Lite",
        blurb = "便宜、准，中英混说也行；语气在同一次调用里处理。",
        supportsTone = true,
        streams = false
    ),
    GEMINI_LIVE(
        id = "gemini-3.1-flash-live-preview",
        label = "Gemini Live — 旧版快速模式",
        blurb = "上一代流式模型，还能用，但会多生成一段语音回复（计费但用不上），建议换 Transcribe Live。",
        supportsTone = true,
        streams = true
    ),
    GROQ(
        id = "whisper-large-v3-turbo",
        label = "Groq Whisper",
        blurb = "快、起步免费，但 Whisper 英语强，中途换语言会弱一些。",
        supportsTone = true,
        streams = false,
    ),
    GROQ_WHISPER_LARGE(
        id = "whisper-large-v3",
        label = "Whisper Large v3",
        blurb = "完整版 Whisper，比 turbo 慢一点、稳一点。",
        supportsTone = true,
        streams = false,
        provider = Provider.GROQ
    ),
    GROQ_DISTIL(
        id = "distil-whisper-large-v3-en",
        label = "Distil-Whisper（仅英语）",
        blurb = "最快的一个，但只支持英语。",
        supportsTone = true,
        streams = false,
        provider = Provider.GROQ
    ),
    MISTRAL_VOXTRAL(
        id = "voxtral-mini-latest",
        label = "Mistral Voxtral",
        blurb = "Mistral 自家转写，欧洲语言强，价格适合常用。",
        supportsTone = true,
        streams = false,
        provider = Provider.MISTRAL,
    ),
    OPENAI_MINI_TRANSCRIBE(
        id = "gpt-4o-mini-transcribe",
        label = "GPT-4o Mini Transcribe",
        blurb = "OpenAI 便宜档转写，快，清晰英语效果好。",
        supportsTone = true,
        streams = false,
        provider = Provider.OPENAI
    ),
    OPENAI_TRANSCRIBE(
        id = "gpt-4o-transcribe",
        label = "GPT-4o Transcribe",
        blurb = "大一号的版本，口音和噪音下更好，价格也更贵。",
        supportsTone = true,
        streams = false,
        provider = Provider.OPENAI
    ),
    OPENAI_WHISPER(
        id = "whisper-1",
        label = "Whisper",
        blurb = "OpenAI 初代 Whisper，依然稳，三档里最便宜。",
        supportsTone = true,
        streams = false,
        provider = Provider.OPENAI
    ),
    CUSTOM_STT(
        id = "",
        label = "兼容 OpenAI 的服务（自定义）",
        blurb = "自己填地址和模型，自建 Whisper、公司网关都行。",
        supportsTone = true,
        streams = false,
        provider = Provider.CUSTOM
    ),
    OPENROUTER_STT(
        id = "openai/gpt-4o-mini-transcribe",
        label = "OpenRouter",
        blurb = "填 OpenRouter 上有的转写模型名：Voxtral、GPT-4o Transcribe、Whisper 都行。",
        supportsTone = true,
        streams = false,
        provider = Provider.OPENROUTER,
    );

    /**
     * True for the models that answer in text rather than speech.
     *
     * The distinction is not cosmetic: a speech-to-speech model generates a spoken reply
     * for every dictation, which nobody hears and everybody pays for. A transcribe model
     * refuses AUDIO outright and returns nothing but the transcript.
     */
    val textOnly: Boolean get() = this == GEMINI_TRANSCRIBE_LIVE

    /** Everything that is not Gemini goes out over the shared OpenAI-shaped client. */
    val needsGroqKey: Boolean get() = provider.needsKey

    val baseUrl: String get() = provider.baseUrl

    val editableModel: Boolean get() = provider.editableModel

    companion object {
        val DEFAULT = GEMINI_TRANSCRIBE_LIVE

        /**
         * Model ids move on. Anything stored by an older version is mapped forward here
         * rather than silently falling back to the default and losing someone's choice.
         */
        private val RENAMED = mapOf(
            "gemini-3.1-flash-lite" to GEMINI_LITE,
            "gemini-3.5-flash" to GEMINI_LITE,
            "gemini-3.1-flash-live-preview" to GEMINI_LIVE
        )

        fun from(name: String?): TranscriptionEngine =
            values().firstOrNull { it.name == name }
                ?: values().firstOrNull { it.id == name }
                ?: RENAMED[name]
                ?: DEFAULT
    }
}

/**
 * A language you can pin the transcriber to.
 *
 * Two people on the launch thread asked variations of "what languages does this
 * support?", and the honest answer — whatever Gemini can hear, which is far more than
 * the documented list — is not something a user can act on. So this list exists to be
 * acted on: leave it on Auto and nothing changes, or name your language and every
 * engine gets told about it.
 *
 * [code] is ISO 639-1 for Groq, which wants a code; [label] is what Gemini gets, which
 * reads a plain sentence better than it reads an abbreviation.
 */
data class SpokenLanguage(val code: String, val label: String)

val SPOKEN_LANGUAGES: List<SpokenLanguage> = listOf(
    SpokenLanguage("", "自动识别"),
    SpokenLanguage("en", "英语 English"),
    SpokenLanguage("zu", "祖鲁语 isiZulu"),
    SpokenLanguage("xh", "科萨语 isiXhosa"),
    SpokenLanguage("af", "南非荷兰语 Afrikaans"),
    SpokenLanguage("st", "塞索托语 Sesotho"),
    SpokenLanguage("tn", "茨瓦纳语 Setswana"),
    SpokenLanguage("es", "西班牙语 Spanish"),
    SpokenLanguage("pt", "葡萄牙语 Portuguese"),
    SpokenLanguage("fr", "法语 French"),
    SpokenLanguage("de", "德语 German"),
    SpokenLanguage("it", "意大利语 Italian"),
    SpokenLanguage("nl", "荷兰语 Dutch"),
    SpokenLanguage("pl", "波兰语 Polish"),
    SpokenLanguage("tr", "土耳其语 Turkish"),
    SpokenLanguage("ar", "阿拉伯语 Arabic"),
    SpokenLanguage("hi", "印地语 Hindi"),
    SpokenLanguage("ur", "乌尔都语 Urdu"),
    SpokenLanguage("sw", "斯瓦希里语 Swahili"),
    SpokenLanguage("id", "印尼语 Indonesian"),
    SpokenLanguage("ru", "俄语 Russian"),
    SpokenLanguage("uk", "乌克兰语 Ukrainian"),
    SpokenLanguage("ja", "日语 Japanese"),
    SpokenLanguage("ko", "韩语 Korean"),
    SpokenLanguage("zh", "中文 Chinese")
)

fun languageFor(code: String?): SpokenLanguage =
    SPOKEN_LANGUAGES.firstOrNull { it.code == (code ?: "") } ?: SPOKEN_LANGUAGES.first()

/**
 * The ISO code for a typed language name, or blank if we do not recognise it.
 *
 * Blank is a perfectly good answer. The name still goes to the model as context; it
 * simply does not also become a `language` form field on the providers that take one.
 */
fun languageCodeFor(name: String?): String {
    val cleaned = name?.trim().orEmpty()
    if (cleaned.isEmpty()) return ""
    return SPOKEN_LANGUAGES.firstOrNull { it.label.equals(cleaned, ignoreCase = true) }?.code
        ?: SPOKEN_LANGUAGES.firstOrNull { it.label.contains(cleaned, ignoreCase = true) && cleaned.length >= 2 }?.code
        ?: SPOKEN_LANGUAGES.firstOrNull { it.code.equals(cleaned, ignoreCase = true) }?.code
        ?: ""
}

/** The handful worth offering as one-tap shortcuts under the text field. */
val SUGGESTED_LANGUAGES: List<String> = listOf(
    "英语 English", "中文 Chinese", "西班牙语 Spanish", "法语 French",
    "德语 German", "葡萄牙语 Portuguese", "阿拉伯语 Arabic", "日语 Japanese",
    "韩语 Korean", "俄语 Russian"
)
