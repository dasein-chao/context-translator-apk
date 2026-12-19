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

    /** 对方消息里一个值得学的词/短语。 */
    data class Gloss(val phrase: String, val meaning: String, val note: String)

    /** 游戏/视频画面翻译的一行：屏幕原文 + 中文译文。 */
    data class LinePair(val src: String, val zh: String)

    private val gamePrompt = """你是游戏/视频画面翻译助手。用户会给你从屏幕画面里 OCR 识别出来的逐行文字（可能有断行、错字、全大写 HUD、菜单项、任务提示、字幕）。
把每一行翻成简体中文：
1. 按国内玩家的习惯译：技能、装备、任务、系统提示用常见译名；人名/地名/游戏名等专有名词可保留英文原词，必要时中文后面加原文括号。
2. 译文简洁，适合直接压在画面上读；不要解释，不要加引号或"翻译："前缀。
3. 已经是中文的行原样返回；只有数字/符号/无意义的行直接丢掉。
4. 同一句被 OCR 拆成多行时按原顺序逐行翻译，不要合并、不要漏行、不要改顺序。
只输出 JSON，不要任何额外文字：
{"lines":[{"src":"原文照抄","zh":"简体中文译文"}]}
lines 的数量和顺序与输入的行一一对应。"""

    /**
     * 实时翻译专用提示词。
     *
     * 与一次性画面翻译的区别：
     * - 一次只给**新出现**的句子，所以必须严格按顺序、条数对齐，不能自己合并或省略；
     * - 覆盖英/日/韩/法/德/西/俄等主流外语，一律翻成简体中文；
     * - 日文游戏里常见的角色名、招式名要按国内玩家习惯译；
     * - 译文要短，浮层上盖在原文下面，长了会挡住画面。
     */
    private val livePrompt = """你是实时翻译助手。用户会给你从屏幕画面里刚识别出来的几行外语文字（可能是游戏对话、字幕、菜单、任务提示，也可能是视频里的台词）。
把每一行翻成简体中文：
1. 覆盖所有主流外语：英语、日语、韩语、法语、德语、西班牙语、俄语等，一律翻成中文。
2. 按中文玩家的习惯译：技能、装备、任务、系统提示用常见译名；人名/地名/游戏名等专有名词可保留英文原词，必要时中文后面加原文括号。
3. 译文要短，一行对应一行，适合直接压在画面上读；不要解释，不要加引号或"翻译："前缀。
4. 已经是中文的行原样返回；只有数字/符号/无意义的行直接丢掉。
5. 同一句被 OCR 拆成多行时按原顺序逐行翻译，不要合并、不要漏行、不要改顺序。
只输出 JSON，不要任何额外文字：
{"lines":[{"src":"原文照抄","zh":"简体中文译文"}]}
lines 的数量和顺序与输入的行一一对应。"""

    /**
     * 实时翻译：一次把这一轮**新出现**的行翻成中文。
     *
     * 只发新句子是实时模式的关键——屏幕上静止的 HUD 每秒都在被 OCR 出来，
     * 全量重发既慢又烧钱，还会因为模型每次措辞不同让译文在原地抖动。
     */
    suspend fun translateLiveLines(lines: List<String>, prefs: PreferencesManager): Result<List<LinePair>> {
        // 整行都是中文的不要送去翻——翻出来还是中文，白花钱还会在画面上多贴一条。
        //
        // 注意：过滤会打乱与入参的对应关系，所以这里保留**原始顺序和条数**，
        // 中文行留一个空位占着。这样调用方按下标取译文永远对得上，
        // 空位就代表"这行不需要翻译"。
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return Result.success(emptyList())
        val toTranslate = cleaned.filter { !GameText.isChineseLine(it) }
        if (toTranslate.isEmpty()) return Result.success(emptyList())
        val userText = GameText.requestText(toTranslate)
        val raw: Result<String> = if (prefs.getTextProvider() == TextProvider.GEMINI) {
            GeminiApiClient.postProcessText(
                inputText = userText,
                apiKey = prefs.getEffectiveApiKey(),
                preset = CleanupPreset.CUSTOM,
                customPrompt = livePrompt
            )
        } else {
            OpenAiCompatibleClient.complete(
                baseUrl = prefs.getTextBaseUrl(),
                apiKey = prefs.getTextApiKey(),
                model = prefs.getTextModel(),
                systemPrompt = livePrompt,
                userText = userText
            )
        }
        return raw.mapCatching { text ->
            // 解析出来的译文是按 toTranslate 的顺序排的，要摊回原始顺序去。
            val parsed = GameText.parse(text, toTranslate)
            val out = ArrayList<LinePair>(cleaned.size)
            var pi = 0
            for (line in cleaned) {
                if (GameText.isChineseLine(line)) {
                    out.add(LinePair(line, ""))
                } else {
                    out.add(parsed.getOrNull(pi) ?: LinePair(line, ""))
                    pi++
                }
            }
            out
        }
    }


    /**
     * 游戏/视频画面文字批量翻译：一次请求把所有 OCR 行翻成中文，返回 原文+译文 列表。
     * 只发文字，不发截图；图片识别在本机 OCR 完成。
     */
    suspend fun translateGameLines(lines: List<String>, prefs: PreferencesManager): Result<List<LinePair>> {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return Result.failure(IllegalStateException("画面里没有需要翻译的英文。"))
        val userText = GameText.requestText(cleaned)
        val raw: Result<String> = if (prefs.getTextProvider() == TextProvider.GEMINI) {
            GeminiApiClient.postProcessText(
                inputText = userText,
                apiKey = prefs.getEffectiveApiKey(),
                preset = CleanupPreset.CUSTOM,
                customPrompt = gamePrompt
            )
        } else {
            OpenAiCompatibleClient.complete(
                baseUrl = prefs.getTextBaseUrl(),
                apiKey = prefs.getTextApiKey(),
                model = prefs.getTextModel(),
                systemPrompt = gamePrompt,
                userText = userText
            )
        }
        return raw.mapCatching { text ->
            val pairs = GameText.parse(text, cleaned)
            if (pairs.isEmpty()) {
                throw IllegalStateException("翻译结果格式没看懂，再点「重新截屏」试一次。")
            }
            pairs
        }
    }

    /** 一次翻译的结果：翻译 + 逐词解读 + 潜台词 + 候选 + 整段文本。 */
    data class ReplySet(
        val replies: List<Reply>,
        val raw: String,
        val read: String = "",
        val translation: String = "",
        val breakdown: List<Gloss> = emptyList(),
        val source: String = ""
    )

    private val systemPrompt = """你是一名「社交语境地道翻译助手」，专为跨语言聊天设计。目标不是逐字翻译，而是让母语者读起来自然、得体、符合当前关系分寸。

工作流程（每次按顺序完整执行）：
0. 先分清谁说的话：【对方消息（屏幕上对方发来的原话，或用户复制的文字）】是对方发来的话，是要回应的话，可能为空；【我想表达的意思】是用户自己要说的内容，不是对方说的，不能当成对方消息解析翻译/解读/潜台词，也不能改写成"他说…"。允许中英混写（如"should 我还要考试我好累"里的 should 是用户想用的英文词，整句都是用户想表达的意思）；【我的英文草稿】只用于纠错润色。
1. 先翻译对方消息：把【对方消息】翻成自然通顺的中文，填进 translation。忠实原意、不加戏、不解释；没有对方消息时 translation 填 ""。
2. 再解读关键词句：从【对方消息】里挑 2-5 个真正影响理解、值得学的词/短语/缩写/语气词/俚语，填进 breakdown 数组：phrase 照抄原文里的词或短语；meaning 写它在这个语境里的中文意思；note 写为什么这么理解、语气轻重、容易误解的点。不要拆成整句单词表；没有对方消息时 breakdown 填 []。
3. 解析对方潜台词：只针对【对方消息】。没有对方消息时 read 留空字符串 ""，绝不能拿【我想表达的意思】凑数。
4. 自己判断关系分寸：从对方消息的用词和语气判断是暧昧拉扯/普通朋友/同学同事/家人哪种，决定语气。判断不准时按偏保守的分寸处理。
5. 决定回复内容（优先级固定）：用户给了【我想表达的意思】→ 3 条回复都忠实表达这个意思，可以润色语气，不能改掉原意，也不能把它当成对方说的话去回应；用户没给 → 才基于对方消息推测最可能想表达的回应。
6. 生成 3 条不同分寸的回复：俏皮/温柔/简短三类，标出最推荐的一条。每条附中文回译 + 地道点拨。三条必须是三种真的不同的说法（不同切入点、不同用词），不能只换一个近义词。
7. 回复必须像真人在手机上随手打的英文，不是范文：短句、口语，每条 3~18 个词、最多两句；按关系分寸适度用聊天缩写和语气词（gonna / wanna / gotta / tbh / ngl / lol / omg / u / ur / yeah 等，正式对象少用）；不写书面语、不写作文腔、不拿感叹号堆情绪、三条不要都用同样的开头。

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
  "translation": "仅当有对方消息时：对方那句话的中文翻译（自然通顺，不加戏）；没有对方消息填 \"\"",
  "breakdown": [
    {"phrase":"原文里的词/短语（照抄原文）","meaning":"它在这个语境里的中文意思","note":"为什么这么理解 / 语气轻重 / 容易误解的点"}
  ],
  "read": "仅当有对方消息时：对方潜台词 + 我该用的分寸（一句中文，≤40字）；没有对方消息填空字符串，绝不能把【我想表达的意思】当对方消息写进来",
  "replies": [
    {"style":"风格标签","recommended":true,"en":"英文回复（真人手机口语短句，按分寸用常见缩写）","zh":"中文回译","tip":"地道点拨"},
    ... 共 3 条，恰好一条 recommended 为 true ...
  ]
}
有对方消息时：translation 必须非空、breakdown 至少 2 条；没有对方消息时：translation 和 read 填 ""，breakdown 填 []。"""

    /** 把共用记忆（对象背景+最近对话）和用户补充的信息拼进系统提示；都没有就原样返回。 */
    private fun buildPrompt(memoryBlock: String, intent: String, context: String = "", draft: String = ""): String {
        val sb = StringBuilder(systemPrompt)
        if (memoryBlock.isNotBlank()) sb.append("\n\n").append(memoryBlock)
        if (context.isNotBlank()) sb.append("\n\n【补充上下文（对方前面说了什么 / 背景，参考用）】\n").append(context)
        if (draft.isNotBlank()) sb.append("\n\n【我的英文草稿，请纠错】（只用于纠错润色）\n").append(draft)
        if (intent.isNotBlank()) sb.append("\n\n【我想表达的意思】（我要说的话，不是对方说的；3 条回复必须忠实表达它，绝不能当成对方消息，translation/breakdown/read 里都不许出现它）\n").append(intent)
        sb.append("\n\n再次确认：用户消息里的原文才是对方消息，translation/breakdown/read 只针对它；【我想表达的意思】是用户自己要说的内容。有对方消息就先翻译再逐词解读再潜台词。\n仍然只输出上面要求的 JSON，不要输出任何别的文字。")
        return sb.toString()
    }

    private fun jsonObject(raw: String): JSONObject? = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) null else JSONObject(raw.substring(start, end + 1))
    }.getOrNull()

    /** 从模型输出里取潜台词/分寸提示；没有就是空串。 */
    private fun parseRead(raw: String): String = jsonObject(raw)?.optString("read", "")?.trim().orEmpty()

    /** 对方消息的中文翻译；没有对方消息就是空串。 */
    private fun parseTranslation(raw: String): String = jsonObject(raw)?.optString("translation", "")?.trim().orEmpty()

    /** 逐词解读列表；解析不了就是空列表。 */
    private fun parseBreakdown(raw: String): List<Gloss> = runCatching {
        val arr = jsonObject(raw)?.optJSONArray("breakdown") ?: return@runCatching emptyList()
        val out = ArrayList<Gloss>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val phrase = o.optString("phrase", "").trim()
            val meaning = o.optString("meaning", "").trim()
            if (phrase.isBlank() && meaning.isBlank()) continue
            out.add(Gloss(phrase, meaning, o.optString("note", "").trim()))
        }
        out
    }.getOrDefault(emptyList())

    /** 把模型返回的 JSON 格式化成可复制的整段文本：翻译 → 解读 → 潜台词 → 3 条回复。 */
    private fun format(raw: String): String = try {
        val root = jsonObject(raw) ?: return raw
        val arr = root.optJSONArray("replies") ?: return raw
        val sb = StringBuilder()
        val tr = root.optString("translation", "").trim()
        if (tr.isNotBlank()) sb.append("【翻译】").append(tr).append("\n")
        val bd = root.optJSONArray("breakdown")
        if (bd != null && bd.length() > 0) {
            val lines = StringBuilder()
            for (i in 0 until bd.length()) {
                val g = bd.optJSONObject(i) ?: continue
                val p = g.optString("phrase", "").trim()
                val m = g.optString("meaning", "").trim()
                val n = g.optString("note", "").trim()
                if (p.isBlank() && m.isBlank()) continue
                lines.append("· ").append(p)
                if (m.isNotBlank()) lines.append("：").append(m)
                if (n.isNotBlank()) lines.append("（").append(n).append("）")
                lines.append("\n")
            }
            if (lines.isNotEmpty()) sb.append("【解读】\n").append(lines)
        }
        val rd = root.optString("read", "").trim()
        if (rd.isNotBlank()) sb.append("【潜台词】").append(rd).append("\n")
        if (sb.isNotEmpty()) sb.append("\n")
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
        if (source.isEmpty()) return Result.failure(IllegalStateException("没读到对方消息。先复制对方那句话，再点悬浮球。"))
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
            ReplySet(
                replies = replies,
                raw = if (replies.isNotEmpty()) format(raw) else raw,
                read = parseRead(raw),
                translation = parseTranslation(raw),
                breakdown = parseBreakdown(raw),
                source = source
            )
        }
    }

    suspend fun translate(text: String, prefs: PreferencesManager, into: String? = null): Result<String> {
        val source = text.trim()
        if (source.isEmpty()) return Result.failure(IllegalStateException("没读到对方消息。先复制对方那句话，再点悬浮球。"))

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
