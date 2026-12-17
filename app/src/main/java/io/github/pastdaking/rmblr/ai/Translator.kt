package io.github.pastdaking.rmblr.ai

import io.github.pastdaking.rmblr.data.CleanupPreset
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.data.TextProvider
import org.json.JSONObject

/**
 * 语境翻译内核。
 *
 * 复制对方消息 → 点悬浮球 → 不是逐字翻译，而是给 3 条不同分寸的地道英文回复建议，
 * 每条带中文回译和地道点拨。Prompt 与已上线的网页版一致。
 */
object Translator {

    /** 一条候选回复。 */
    data class Reply(
        val style: String,
        val en: String,
        val zh: String,
        val tip: String,
        val recommended: Boolean
    )

    /** 一次翻译的结果：结构化候选 + 供复制/兜底显示的整段文本。 */
    data class ReplySet(val replies: List<Reply>, val raw: String, val read: String = "")

    private val systemPrompt = """你是一名「社交语境地道翻译助手」，专为跨语言聊天设计。目标不是逐字翻译，而是让母语者读起来自然、得体、符合当前关系分寸。

工作流程：
0. 先分清谁说的话：【对方消息（用户复制的剪贴板内容）】是对方发来的原话，是要回应的话，可能为空；【我想表达的意思】是用户自己要说的内容，不是对方说的，不能当成对方消息解析潜台词，也不能改写成"他说…"。允许中英混写（如"should 我还要考试我好累"里的 should 是用户想用的英文词，整句都是用户想表达的意思）；【我的英文草稿】只用于纠错润色。
1. 解析对方潜台词：只针对【对方消息】。剪贴板里没有对方消息时，read 留空字符串 ""，绝不能拿【我想表达的意思】凑数。
2. 自己判断关系分寸：从对方消息的用词和语气判断是暧昧拉扯/普通朋友/同学同事/家人哪种，决定语气。判断不准时按偏保守的分寸处理。
3. 决定回复内容（优先级固定）：用户给了【我想表达的意思】→ 3 条回复都忠实表达这个意思，可以润色语气，不能改掉原意，也不能把它当成对方说的话去回应；用户没给 → 才基于对方消息推测最可能想表达的回应。
4. 生成 3 条不同分寸的回复：俏皮/温柔/简短三类，标出最推荐的一条。每条附中文回译 + 地道点拨。

关系分寸参考（你自己判断）：
【暧昧拉扯】俏皮、可调情、敢用 😉 和 miss me；称呼用 Ate/Kuya/Didi；别正式客套。
【普通朋友】热情自然、带点幽默、不越界。
【同学/同事】体贴、简短、鼓励为主、不打扰；用 let you get back to... / hang in there / you got this。

中式直译陷阱（命中必须替换）：
- 不打扰你了 → 不说 I won't disturb you，说 I'll let you get back to it
- 加油 → 不说 add oil，说 you got this / hang in there
- 不要太想我 → 不说 don't think about me，说 don't miss me too much
- 比昨天冷多了 → 不说 more freezing，说 way colder

严格输出 JSON，不要任何 JSON 以外的文字：
{
  "read": "仅当有对方消息时：对方潜台词 + 我该用的分寸（一句中文，≤40字）；没有对方消息就填空字符串，绝不能把【我想表达的意思】当对方消息写进来",
  "replies": [
    {"style":"风格标签","recommended":true,"en":"英文回复","zh":"中文回译","tip":"地道点拨"},
    ... 共 3 条，恰好一条 recommended 为 true ...
  ]
}"""

    /** 把共用记忆（对象背景+最近对话）和用户补充的信息拼进系统提示；都没有就原样返回。 */
    private fun buildPrompt(memoryBlock: String, intent: String, context: String = "", draft: String = ""): String {
        if (memoryBlock.isBlank() && intent.isBlank() && context.isBlank() && draft.isBlank()) return systemPrompt
        val sb = StringBuilder(systemPrompt)
        if (memoryBlock.isNotBlank()) sb.append("\n\n").append(memoryBlock)
        if (context.isNotBlank()) sb.append("\n\n【补充上下文（对方前面说了什么 / 背景，参考用）】\n").append(context)
        if (draft.isNotBlank()) sb.append("\n\n【我的英文草稿，请纠错】（只用于纠错润色）\n").append(draft)
        if (intent.isNotBlank()) sb.append("\n\n【我想表达的意思】（我要说的话，不是对方说的；3 条回复必须忠实表达它，绝不能当成对方消息，read 里也不许写成\"他说…\"）\n").append(intent)
        sb.append("\n\n再次确认：用户消息里的原文才是对方消息，read 只解析它；【我想表达的意思】是用户自己要说的内容。\n仍然只输出上面要求的 JSON，不要输出任何别的文字。")
        return sb.toString()
    }

    /** 从模型输出里取潜台词/分寸提示；没有就是空串。 */
    private fun parseRead(raw: String): String = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return@runCatching ""
        org.json.JSONObject(raw.substring(start, end + 1)).optString("read", "").trim()
    }.getOrDefault("")

    /** 把模型返回的 JSON 格式化成气泡里可读的文本。 */
    private fun format(raw: String): String = try {
        val arr = JSONObject(raw).optJSONArray("replies") ?: return raw
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val star = if (o.optBoolean("recommended", false)) "★ " else ""
            val style = o.optString("style", "回复")
            sb.append(star).append(style).append("\n")
            sb.append(o.optString("en", "")).append("\n")
            val zh = o.optString("zh", "")
            if (zh.isNotBlank()) sb.append("  ").append(zh).append("\n")
            val tip = o.optString("tip", "")
            if (tip.isNotBlank()) sb.append("  · ").append(tip).append("\n")
            if (i < arr.length() - 1) sb.append("\n")
        }
        sb.toString().trim()
    } catch (e: Exception) {
        raw // 解析失败就原样显示，不吞掉内容
    }

    /**
     * 解析模型输出的 JSON。模型偶尔会包一层 ```json 代码块或前后加闲话，
     * 所以先截取第一个 { 到最后一个 } 再解析；还解析不了就返回空列表走原文兜底。
     */
    private fun parseReplies(raw: String): List<Reply> = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val arr = JSONObject(raw.substring(start, end + 1)).optJSONArray("replies") ?: return emptyList()
        val list = ArrayList<Reply>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val en = o.optString("en", "")
            if (en.isBlank()) continue
            list.add(
                Reply(
                    style = o.optString("style", "回复"),
                    en = en,
                    zh = o.optString("zh", ""),
                    tip = o.optString("tip", ""),
                    recommended = o.optBoolean("recommended", false)
                )
            )
        }
        list
    }.getOrDefault(emptyList())

    suspend fun translateReplies(
        text: String,
        prefs: PreferencesManager,
        memoryBlock: String = "",
        intent: String = "",
        context: String = "",
        draft: String = ""
    ): Result<ReplySet> {
        val source = text.trim()
        if (source.isEmpty()) return Result.failure(IllegalStateException("Nothing to translate. Copy some text first."))
        val prompt = buildPrompt(memoryBlock, intent, context, draft)

        val call: suspend (String) -> Result<String> = { p ->
            if (prefs.getTextProvider() == TextProvider.GEMINI) {
                GeminiApiClient.postProcessText(
                    inputText = source,
                    apiKey = prefs.getEffectiveApiKey(),
                    preset = CleanupPreset.CUSTOM,
                    customPrompt = p
                )
            } else {
                OpenAiCompatibleClient.complete(
                    baseUrl = prefs.getTextBaseUrl(),
                    apiKey = prefs.getTextApiKey(),
                    model = prefs.getTextModel(),
                    systemPrompt = p,
                    userText = source
                )
            }
        }
        return call(prompt).mapCatching { raw ->
            val replies = parseReplies(raw)
            ReplySet(replies = replies, raw = if (replies.isNotEmpty()) format(raw) else raw, read = parseRead(raw))
        }
    }

    suspend fun translate(text: String, prefs: PreferencesManager, into: String? = null): Result<String> {
        val source = text.trim()
        if (source.isEmpty()) return Result.failure(IllegalStateException("Nothing to translate. Copy some text first."))

        val call: suspend (String) -> Result<String> = { prompt ->
            if (prefs.getTextProvider() == TextProvider.GEMINI) {
                GeminiApiClient.postProcessText(
                    inputText = source,
                    apiKey = prefs.getEffectiveApiKey(),
                    preset = CleanupPreset.CUSTOM,
                    customPrompt = prompt
                )
            } else {
                OpenAiCompatibleClient.complete(
                    baseUrl = prefs.getTextBaseUrl(),
                    apiKey = prefs.getTextApiKey(),
                    model = prefs.getTextModel(),
                    systemPrompt = prompt,
                    userText = source
                )
            }
        }
        return call(systemPrompt).mapCatching { format(it) }
    }
}
