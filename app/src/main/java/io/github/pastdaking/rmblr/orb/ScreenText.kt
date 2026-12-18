package io.github.pastdaking.rmblr.orb

/**
 * 把读屏拿到的屏幕文字，重组成「对方这次说的完整内容」。
 *
 * 这一层是纯函数，不碰任何 Android API，所以能单测。读屏本身（FieldWatcherService）
 * 只负责把节点树摊平成一行行的文本和它们的左右位置，剩下的判断全在这里。
 *
 * 要解决的问题有三个，都是实际踩过的：
 *
 * 1. 聊天窗口里对方说的话往往连续好几条，不能只取最后一句。取到「我上一条消息」为止，
 *    才是这一轮对方真正说的全部内容。
 * 2. 界面上还混着标题栏、状态、时间戳、输入框提示、工具栏按钮——这些不能送进模型，
 *    否则模型会去翻译"最近在线: 19分钟前"。
 * 3. 自己说的话混在里面会让模型以为在给自己回话。
 *
 * 怎么认出"我说的"？聊天软件有个几乎通用的规律：自己的气泡靠右，对方的靠左。
 * 所以按每行文字的水平位置判断：靠右的是我的，靠左的是对方的。横坐标在屏幕中间
 * 偏右的都算我的。
 */
object ScreenText {

    /**
     * 一行屏幕文字，以及它左边缘在屏幕上的横坐标（像素）。
     *
     * 横坐标用来分辨左右：自己的气泡靠右。
     */
    data class Line(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int = left
    )

    /**
     * 界面上那些不是消息的东西。看图说话时噪音比想象中多。
     *
     * 这些词单独成行时是按钮、标签、状态；出现在句子里则是正常内容，所以只做整行精确匹配。
     */
    private val NOISE_EXACT = setOf(
        "send", "cancel", "reply", "translate", "more", "online", "typing", "voice", "photo",
        "camera", "emoji", "sticker", "gift", "back", "settings", "copy", "paste", "select all",
        "search", "follow", "message", "call", "video call", "profile", "home", "chat", "chats",
        "发送", "取消", "回复", "翻译", "更多", "在线", "正在输入", "语音", "语音消息", "照片",
        "相机", "表情", "贴纸", "礼物", "返回", "设置", "复制", "粘贴", "全选", "搜索", "关注",
        "发消息", "通话", "视频通话", "主页", "聊天", "消息", "今天", "昨天", "刚刚", "上午", "下午",
        "晚上", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日", "进入", "确定",
        "关闭", "我", "自己", "对方", "输入", "说点什么", "请输入", "请输入…", "请输入...",
        "message", "type a message", "type here", "say something"
    )

    /**
     * 聊天窗口顶部那几行：对方昵称、"最近在线: xx"、群名之类。
     *
     * 这些没有固定长相——昵称可以叫任何东西，"在线状态"各家写法还不一样，所以只能靠
     * 位置认：它们在屏幕最上面，而且下面紧跟着的是消息区。
     *
     * 认法：把最上面那一小段（屏幕高度的 12%）当作标题区，里面的行不算消息。
     * 12% 是按常见手机的状态栏+标题栏高度取的——这个数宁可大一点：漏掉一条真实消息
     * 比多收一个昵称更糟，但多收的昵称会被后面的"取到我的消息为止"规则自然淘汰掉。
     */
    private const val HEADER_ZONE_RATIO = 0.12f

    /** 顶部那条一排的按钮（多个短词拼在一起），整行都不像消息。 */
    private val TOOLBAR_HINT = setOf(
        "翻译 复制 粘贴", "copy paste translate", "translate copy paste"
    )

    /** 聊天窗口顶部的标题行。 */
    private val HEADER_HINT = listOf(
        "最近在线", "last seen", "online now", "最后上线", "在线"
    )

    /**
     * 聊天输入框的提示语。
     *
     * 这些词的样子千变万化——"请输入…"、"Type a message"、"说点什么"、"发消息"……
     * 只做整行精确匹配太窄，漏掉一个就出事：漏掉的提示语会被当成对方刚说的话，
     * 从下往上划界时就在它那里断了，对方这一轮的内容一条都收不到。
     *
     * 认法：去掉结尾的省略号/句点后，整行正好等于某个词干。这样"输入法坏了"这种
     * 真消息不会被误伤——它不等于任何一个词干。
     */
    private val INPUT_HINT_STEMS = setOf(
        "请输入", "请输入消息", "请输入内容", "输入", "输入消息", "输入内容",
        "在此输入", "在这里输入", "在这里输入内容", "说点什么", "写点什么",
        "发消息", "发一条消息", "有什么想说的", "输入点啥",
        "type a message", "type here", "type something", "type your message",
        "enter a message", "enter message", "tap to type", "write a message",
        "say something", "message"
    )

    /** 行尾的省略号、句点。 */
    private val HINT_TAIL = Regex("[\\s.。…·•]+$")

    /**
     * 输入框提示语的起头。
     *
     * 单独用前缀会误伤真消息（"发消息给我"是句话，"输入法坏了"也是句话），所以前缀
     * 后面只允许跟标点：输入框的提示是"在这里输入…"这样，而"输入法坏了…"不是。
     */
    private val INPUT_HINT_PREFIXES = listOf(
        "请输入", "在这里输入", "在此输入", "点击输入", "输入",
        "type a message", "type here", "type something", "type your message",
        "enter a message", "enter message", "tap to type", "write a message",
        "say something", "message"
    )

    /** 行尾带省略号或句点的。 */
    private val ENDS_WITH_ELLIPSIS = Regex("[.。…·•]+\\s*$")

    /** 只由标点和空白组成的（提示语前缀后面剩下的那截）。 */
    private val PUNCT_ONLY = Regex("^[\\s.。…·•!?！？:：]*$")

    private val TIME_ONLY = Regex("^[\\d\\s:：./\\-+,，。!！?？~～*_]+$")
    private val DATE_PREFIX = Regex("^\\d{1,4}[年/-]\\d{1,2}([月/-]\\d{1,2}日?)?.*$")
    private val HAS_WORD = Regex("[A-Za-z\\u4e00-\\u9fff]")
    private val URL_ONLY = Regex("^https?://\\S+$")
    private val AGO = Regex(
        // 中文："3分钟前" "19分钟前" "刚刚"；英文："19 minutes ago"
        "(\\d+\\s*(秒|分钟|分|小时|天|周|个月|月|年)\\s*前|" +
            "\\d+\\s*(second|minute|min|hour|day|week|month|year)s?\\s+ago|" +
            "刚刚|刚才|不久前)",
        RegexOption.IGNORE_CASE
    )

    /**
     * 一眼看出是界面噪音/时间戳，不是聊天正文。
     *
     * "我"和"你"这两个标签是例外：它们不是消息，但它们标出了哪条气泡是谁发的，
     * 是判断"这一轮对方说了什么"的边界依据，所以要留着。
     */
    fun isNoise(raw: String): Boolean {
        val t = raw.replace(Regex("\\s+"), " ").trim().trim('"').trim()
        // 这两个是"谁说的"标记，单独留给 isMine 判断，不当噪音丢掉。
        // 必须在长度判断之前——"我"和"你"都只有一个字。
        if (t == "我" || t == "你" || t.equals("me", ignoreCase = true)) return false
        val lower = t.lowercase()
        // 一个字的中文是正经消息——"嗯""好""在"在聊天里太常见了，滤掉就丢内容。
        // 只有纯符号、纯空白才算噪音。
        if (t.length < 2) return !t.any { it.isLetterOrDigit() }
        if (lower in NOISE_EXACT) return true
        if (lower in TOOLBAR_HINT) return true
        if (isInputHint(t)) return true
        if (HEADER_HINT.any { lower.startsWith(it) }) return true
        if (TIME_ONLY.matches(t)) return true
        if (DATE_PREFIX.matches(t)) return true
        if (AGO.matches(t)) return true
        // 必须有字母或汉字，纯 emoji / 纯符号不要
        if (!HAS_WORD.containsMatchIn(t)) return true
        if (URL_ONLY.matches(t)) return true
        return false
    }

    /**
     * 这一行是我说的吗？
     *
     * 聊天软件里自己的气泡靠右。用横坐标判断：超过屏幕中线就算我的。
     *
     * 两个兜底：
     * - 没有坐标信息时（left 为负）保守当作对方的——宁可多收，也不要把我的话当成
     *   对方的话送进模型。
     * - 明确写着"我"的小标签（有些 App 会在自己的气泡上标"我"）也算我的。
     *
     * 只靠位置会出错的一种情况：引用块。引用别人消息时，引用内容在左边，但它属于
     * 引用者的那条消息。这类引用块的横坐标通常和气泡容器一致，所以位置判断依然成立；
     * 真正需要注意的是引用块本身不该被当成一条独立消息——那种情况由相邻去重兜住。
     */
    fun isMine(line: Line, screenWidth: Int): Boolean {
        val text = normalize(line.text)
        if (text == "我" || text == "Me" || text.equals("me", ignoreCase = true)) return true
        if (screenWidth <= 0 || line.left < 0) return false
        return line.left >= screenWidth / 2
    }

    /**
     * 从屏幕文字里挑出「对方这次说的内容」。
     *
     * 规则：从最后一行往上走，连续的对方消息都收；一遇到我自己的消息就停——
     * 那就是这一轮的边界。再往上就是上一轮的内容了，不该混进来。
     *
     * 如果整屏都没找到我的消息（比如对方连发了好几条还没轮到我说话），那就全收，
     * 但仍然受 [maxLines] 限制。
     *
     * @param lines 读屏摊平出来的所有行，按屏幕上的上下顺序排列
     * @param screenWidth 屏幕宽度，用来分辨左右
     * @param maxLines 最多收多少条对方的话（防止一次读太多把模型撑爆）
     */
    fun pickOpponentLines(
        lines: List<Line>,
        screenWidth: Int,
        screenHeight: Int = 0,
        maxLines: Int = 12
    ): List<String> {
        // 顶部标题区（对方昵称、"最近在线"那几行）不算消息。
        val headerBottom = if (screenHeight > 0) (screenHeight * HEADER_ZONE_RATIO).toInt() else Int.MAX_VALUE

        // 先摊平成"这一行是什么、算不算噪音"，索引跟着走，后面去重要靠它。
        val items = ArrayList<Item>(lines.size)
        for (i in lines.indices) {
            val text = normalize(lines[i].text)
            if (text.isEmpty() || isNoise(text)) continue
            if (lines[i].top in 0 until headerBottom) continue
            items.add(Item(text, lines[i], i))
        }
        if (items.isEmpty()) return emptyList()

        val opponent = opponentItems(items, screenWidth)

        return finalize(opponent, maxLines)
    }

    /**
     * 划出「对方这一轮说了什么」。
     *
     * 从最底下往上扫：连续的对方消息都收，一碰到我的消息就停——那是这一轮的边界，
     * 再往上是上一轮的话，不该混进来。
     *
     * 最底下那条如果是我自己刚发的（我回完言了），先跳过它，继续往上找对方的。
     * 我连着发了两条（"在" + "怎么啦"）就跳过两条。
     */
    private fun opponentItems(items: List<Item>, screenWidth: Int): List<Item> {
        val opponentPart = ArrayList<Item>()
        var idx = items.size - 1
        // 跳过最下面的连续"我的"消息。
        while (idx >= 0 && isMine(items[idx].line, screenWidth)) idx--
        // 从这里往上收对方的，碰到我的就停。
        while (idx >= 0 && !isMine(items[idx].line, screenWidth)) {
            opponentPart.add(0, items[idx])
            idx--
        }
        // 对方这部分的行里可能还混着我自己的（连续的对话里交替出现），逐条过滤。
        return opponentPart.filter { !isMine(it.line, screenWidth) }
    }

    /**
     * 去掉相邻重复的，再砍掉超出上限的旧消息。
     *
     * 相邻重复是这么来的：引用块和它引用的原消息在屏幕上挨着，内容一模一样，
     * 留着两份模型会以为对方说了两遍。用屏幕顺序上的相邻来判，而不是内容全等——
     * 对方隔了很久又说同一句，那是两句话，不该被合并。
     */
    private fun finalize(opponent: List<Item>, maxLines: Int): List<String> {
        val result = ArrayList<String>()
        var prevIdx = -1          // 上一行处理到哪了（标签行也要推进，否则"相邻"会错位）
        var lastKeptText: String? = null
        for (item in opponent) {
            // "我""你"这类标签只当边界用，不当成对方说的话送进模型。
            // 但它算"屏幕上的上一行"，所以 prevIdx 照样要推进。
            if (isSpeakerLabel(item.text)) {
                prevIdx = item.originIndex
                continue
            }
            if (prevIdx >= 0 &&
                item.originIndex == prevIdx + 1 &&
                lastKeptText != null &&
                lastKeptText == item.text
            ) {
                prevIdx = item.originIndex
                continue
            }
            result.add(item.text)
            lastKeptText = item.text
            prevIdx = item.originIndex
        }

        // 太多就砍掉最旧的——最近说的才是当下的重点。
        return if (result.size > maxLines) result.subList(result.size - maxLines, result.size) else result
    }

    /** 一行字连同它在原始列表里的位置：去重时要知道两行是不是屏幕上挨着的。 */
    private data class Item(val text: String, val line: Line, val originIndex: Int)

    /** "我""你"这类"谁说的"标记，只作边界，不是消息内容。 */
    fun isSpeakerLabel(text: String): Boolean {
        val t = normalize(text)
        return t == "我" || t == "你" || t.equals("me", ignoreCase = true)
    }

    /**
     * 这是聊天输入框的提示语吗？
     *
     * 判断依据只有一条：去掉结尾的省略号/句点之后，整行正好等于某个输入框词干。
     * 所以"输入法坏了"、"我输入过了"这种真消息不会被误伤。
     */
    fun isInputHint(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        if (lower in INPUT_HINT_STEMS) return true
        // 词干 + 行尾省略号：把行尾的省略号去掉后，整行正好是输入框的词干。
        val stripped = t.replace(HINT_TAIL, "")
        if (stripped.isNotEmpty() && stripped.lowercase() in INPUT_HINT_STEMS) return true
        // 前缀 + 行尾省略号：行尾带省略号，行首是输入框那套词，剩下的是标点。
        if (ENDS_WITH_ELLIPSIS.containsMatchIn(t)) {
            for (p in INPUT_HINT_PREFIXES) {
                if (!lower.startsWith(p)) continue
                val rest = t.substring(p.length).trim()
                if (rest.isEmpty() || PUNCT_ONLY.matches(rest)) return true
            }
        }
        return false
    }

    fun normalize(s: String): String =
        s.replace(Regex("\\s+"), " ").trim().trim('"').trim()

    /**
     * 拼成送给模型的正文。
     *
     * 对方的连续消息用换行连着，模型能看出这是同一轮里的几句话，而不是互不相干的片段。
     */
    fun joinForModel(lines: List<String>): String =
        lines.joinToString("\n").take(1200)
}
