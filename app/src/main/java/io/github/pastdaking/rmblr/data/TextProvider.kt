package io.github.pastdaking.rmblr.data

/**
 * Where text work goes — translation today, anything text-shaped later.
 *
 * This is deliberately separate from [TranscriptionEngine]. When people on the launch
 * thread asked for Mistral and OpenRouter, the obvious reading was "more transcribers",
 * and that reading is wrong: those endpoints are overwhelmingly text-in, text-out, and
 * almost none of them take audio at all. What they are genuinely excellent at is
 * translation, which is what was actually being asked for.
 *
 * Everything except Gemini speaks the OpenAI chat-completions shape, so one client
 * covers Mistral, OpenRouter, Groq, OpenAI itself, a local llama.cpp server, and
 * whatever appears next. [CUSTOM] exists so a provider nobody has heard of yet does not
 * need an app update: paste a base URL and a model name and it works.
 */
enum class TextProvider(
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val blurb: String,
    /** Who this model belongs to, so the key is shared with dictation. */
    val provider: Provider = Provider.GEMINI
) {
    GEMINI(
        label = "Gemini",
        baseUrl = "",
        defaultModel = "gemini-3.5-flash-lite",
        blurb = "沿用你已有的 Gemini Key。",
        provider = Provider.GEMINI
    ),
    MISTRAL(
        label = "Mistral",
        baseUrl = "https://api.mistral.ai/v1",
        defaultModel = "mistral-small-latest",
        blurb = "欧洲语言又强又便宜。",
        provider = Provider.MISTRAL
    ),
    OPENROUTER(
        label = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "mistralai/mistral-small",
        blurb = "一个 Key 用几百个模型，模型名自己填。",
        provider = Provider.OPENROUTER
    ),
    GROQ_TEXT(
        label = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "llama-3.3-70b-versatile",
        blurb = "速度最快的一个。",
        provider = Provider.GROQ
    ),
    OPENAI(
        label = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        blurb = "已有 OpenAI 付费 Key 就用它。",
        provider = Provider.OPENAI
    ),
    CUSTOM(
        label = "兼容 OpenAI 的服务（自定义）",
        baseUrl = "",
        defaultModel = "",
        blurb = "自己填地址和模型，本机服务也能用。",
        provider = Provider.CUSTOM
    );

    val usesGeminiKey: Boolean get() = !provider.needsKey

    val editable: Boolean get() = provider.editableModel

    companion object {
        val DEFAULT = GEMINI

        fun from(name: String?): TextProvider =
            values().firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Languages worth translating INTO. Auto-detect is meaningless as a destination. */
val TARGET_LANGUAGES: List<SpokenLanguage> = SPOKEN_LANGUAGES.filter { it.code.isNotBlank() }
