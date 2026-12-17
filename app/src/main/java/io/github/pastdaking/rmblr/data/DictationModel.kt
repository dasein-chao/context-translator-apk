package io.github.pastdaking.rmblr.data

enum class TranscriptionMode(val title: String, val subtitle: String, val iconName: String) {
    POST_PROCESS_CLEANUP(
        title = "AI 智能润色",
        subtitle = "去掉口头禅、改语法，再用 Gemini 调整语气",
        iconName = "AutoFixHigh"
    ),
    DIRECT_VERBATIM(
        title = "原样转写",
        subtitle = "听什么写什么，一字不改",
        iconName = "RecordVoiceOver"
    )
}

enum class CleanupPreset(val displayName: String, val systemPrompt: String, val description: String) {
    SMART_CLEAN(
        displayName = "干净顺口",
        systemPrompt = "Clean up this spoken speech transcript. Remove filler words (um, uh, like, you know, sort of, repeated words, false starts, stutters), fix punctuation and grammar, but preserve the exact meaning and natural tone. Output ONLY the cleaned text with no introductory or meta comments.",
        description = "去掉重复、口头禅和卡顿。"
    ),
    FORMAL_EMAIL(
        displayName = "正式邮件",
        systemPrompt = "Convert this voice dictation into a clear, professional, well-structured business email or message. Use polite, concise, corporate tone. Output ONLY the formatted text with no quotes or meta remarks.",
        description = "把口语整理成礼貌、简洁的正式文字。"
    ),
    CASUAL_CHAT(
        displayName = "随意聊天",
        systemPrompt = "Transform this spoken transcript into a natural, friendly chat message for messaging apps. Keep it expressive and relaxed. Output ONLY the message text.",
        description = "适合 WhatsApp、iMessage 这类日常聊天。"
    ),
    BULLET_POINTS(
        displayName = "分条要点",
        systemPrompt = "Format this spoken dictation into clear, concise, well-organized bullet points highlighting key ideas, action items, or discussion notes. Output ONLY the bulleted text.",
        description = "把想到哪说到哪整理成分条要点。"
    ),
    FIX_GRAMMAR(
        displayName = "只改语法标点",
        systemPrompt = "Fix all spelling, capitalization, punctuation, and grammatical mistakes in this transcript without altering vocabulary or tone. Output ONLY the corrected text.",
        description = "少改动，只修语法和标点。"
    ),
    CONCISE_SUMMARY(
        displayName = "提炼总结",
        systemPrompt = "Summarize the key points and essential takeaway from this voice note in 1 to 2 crisp, high-impact sentences. Output ONLY the summary.",
        description = "把长段话压缩成一两句重点。"
    ),
    CUSTOM(
        displayName = "自定义提示词",
        systemPrompt = "",
        description = "使用你在设置里写的自定义要求。"
    )
}

data class DictationHistoryItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val rawText: String,
    val cleanedText: String,
    val mode: TranscriptionMode,
    val preset: CleanupPreset,
    val durationSeconds: Int = 0
)

data class SnippetItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val shortcut: String
)
