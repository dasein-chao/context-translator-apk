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
        "关闭", "你", "我", "自己", "对方", "输入", "说点什么", "请输入", "请输入…", "请输入...",
        "message", "type a message", "type here", "say something"
    )

    /** 顶部那条一排的按钮（多个短词拼在一起），整行都不像消息。 */
    private val TOOLBAR_HINT = setOf(
        "翻译 复制 粘贴", "copy paste translate", "translate copy paste"
    )

    /** 聊天窗口顶部的标题行。 */
    private val HEADER_HINT = listOf(
        "最近在线", "last seen", "online now", "最后上线", "在线"
    )

    private val TIME_ONLY = Regex("^[\\d\\s:：./\\-+,，。!！?？~～*_]+$")
    private val DATE_PREFIX = Regex("^\\d{1,4}[年/-]\\d{1,2}([月/-]\\d{1,2}日?)?.*$")
    private val HAS_WORD = Regex("[A-Za-z\\u4e00-\\u9fff]")
    private val URL_ONLY = Regex("^https?://\\S+$")
    private val AGO = Regex(
        "^(\\d+\\s*(秒|分钟|分|小时|天|周|个月|月|年前|前)|" +
            "\\d+\\s*(second|minute|min|hour|day|week|month|year)s?\\s+ago|" +
            "刚刚|刚才|不久前)$",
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
        if (t.length < 2) return true
        val lower = t.lowercase()
        // 这两个是"谁说的"标记，单独留给 isMine 判断，不当噪音丢掉。
        if (t == "我" || t == "你" || lower == "me") return false
        if (lower in NOISE_EXACT) return true
        if (lower in TOOLBAR_HINT) return true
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
     * 这行是我说的吗？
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
        maxLines: Int = 12
    ): List<String> {
        // 先摊平成"这一行是什么、算不算噪音"，索引跟着走，后面去重要靠它。
        val items = ArrayList<Item>(lines.size)
        for (i in lines.indices) {
            val text = normalize(lines[i].text)
            if (text.isEmpty() || isNoise(text)) continue
            items.add(Item(text, lines[i], i))
        }
        if (items.isEmpty()) return emptyList()

        // 从后往前找第一行"我说的"；那行本身不要，它往下的都是对方这一轮说的话。
        val lastMineIdx = items.indexOfLast { isMine(it.line, screenWidth) }
        val opponentPart = if (lastMineIdx >= 0) {
            items.subList(lastMineIdx + 1, items.size)
        } else {
            items
        }

        // 对方这部分的行里可能还混着我自己的（连续的对话里交替出现），逐条过滤。
        val opponent = opponentPart.filter { !isMine(it.line, screenWidth) }

        // 保持屏幕上从上到下的顺序，并去掉相邻重复。
        // 相邻重复是这么来的：引用块和它引用的原消息在屏幕上挨着，内容一模一样，
        // 留着两份模型会以为对方说了两遍。用屏幕顺序上的相邻来判，而不是内容全等——
        // 对方隔了很久又说同一句，那是两句话，不该被合并。
        val result = ArrayList<String>()
        var lastKeptIdx = -1
        for (item in opponent) {
            // "我""你"这类标签只当边界用，不当成对方说的话送进模型。
            if (isSpeakerLabel(item.text)) continue
            if (lastKeptIdx >= 0 &&
                item.originIndex == lastKeptIdx + 1 &&
                result.isNotEmpty() &&
                result.last() == item.text
            ) {
                continue
            }
            result.add(item.text)
            lastKeptIdx = item.originIndex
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
