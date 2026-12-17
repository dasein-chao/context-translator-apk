package io.github.pastdaking.rmblr.data

/**
 * Who you have an account with, as opposed to which of their models you picked.
 *
 * These were the same thing for a while, and it showed. "Gemini Transcribe Live",
 * "Gemini Flash Lite" and "Gemini Live" sat in one flat list next to "Mistral" and
 * "OpenRouter", so three entries were models and three were companies, and the page had
 * no way to say that they all share one Gemini key. Worse, dictation and translation
 * each kept their own copy of every key, so pasting a Mistral key in one place did
 * nothing for the other.
 *
 * Splitting them fixes both. A key belongs to a PROVIDER and is entered once. A model
 * belongs to a provider and is chosen per job — one model does the dictation, another
 * does the translating, and they can be from different companies without anything being
 * typed twice.
 */
enum class Provider(
    val label: String,
    /** OpenAI-shaped base URL. Blank for Gemini, which has its own protocol. */
    val baseUrl: String,
    /** Gemini's key already exists in the app; the rest bring their own. */
    val needsKey: Boolean,
    val keyHint: String,
    val note: String,
    /** Providers that front many models, where the model name is yours to type. */
    val editableModel: Boolean = false
) {
    GEMINI(
        label = "Gemini",
        baseUrl = "",
        needsKey = false,
        keyHint = "AIzaSy...",
        note = "到 Google AI Studio 免费领 Key。Key 只存在这台手机上，直接连 Google。"
    ),
    GROQ(
        label = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        needsKey = true,
        keyHint = "gsk_...",
        note = "到 console.groq.com 免费领 Key。Groq 跑 Whisper：单语种又快又准，中途换语言容易乱。",
        editableModel = true
    ),
    MISTRAL(
        label = "Mistral",
        baseUrl = "https://api.mistral.ai/v1",
        needsKey = true,
        keyHint = "Mistral API key",
        note = "到 console.mistral.ai 领 Key。Voxtral 是 Mistral 自家的语音转写，欧洲语言较强。",
        editableModel = true
    ),
    OPENROUTER(
        label = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        needsKey = true,
        keyHint = "sk-or-...",
        note = "到 openrouter.ai 领 Key。一个 Key 能用 Voxtral、GPT-4o Transcribe、Whisper 和几百个文本模型，模型名自己填。",
        editableModel = true
    ),
    OPENAI(
        label = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        needsKey = true,
        keyHint = "sk-...",
        note = "已有 OpenAI 付费 Key 就直接用。",
        editableModel = true
    ),
    CUSTOM(
        label = "兼容 OpenAI 的服务（自定义）",
        baseUrl = "",
        needsKey = true,
        keyHint = "API Key",
        note = "自己填接口地址和模型名，本机搭的服务也可以（地址写到 /v1 为止）。",
        editableModel = true
    );

    companion object {
        fun from(name: String?): Provider = values().firstOrNull { it.name == name } ?: GEMINI
    }
}
