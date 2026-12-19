package io.github.pastdaking.rmblr.orb

/**
 * 待翻译内容的候选清单。
 *
 * 以前应用自己猜「对方这一轮说了什么」，猜错的时候用户看到的是完全对不上的译文：
 * 把用户自己刚发的那条、引用块里的旧话、界面上的时间戳一起翻了出来。
 * 猜错的代价太高，而用户一眼就能看出哪条该翻——所以现在把读到的内容摆出来，
 * 用户勾哪几条就翻哪几条。
 *
 * 这一层是纯函数（不碰任何 Android API），所以能单测。
 */

/** 一条候选内容。 */
data class Candidate(
    val id: Int,
    val text: String,
    /** 给用户看的来源标签：「剪贴板」/「对方」/「我」/「屏幕」。 */
    val tag: String,
    /** 是不是用户自己说的（只有屏幕来源才有这个分别，剪贴板一律 false）。 */
    val mine: Boolean
)

object ContentPicker {

    /**
     * 屏幕上的一块文字（一个气泡）及其位置。
     *
     * 放在 object 里：外面按 `ContentPicker.ScreenBlock` 引用，编译才不会找不到。
     */
    data class ScreenBlock(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int
    )

    const val TAG_CLIPBOARD = "剪贴板"
    const val TAG_OPPONENT = "对方"
    const val TAG_MINE = "我"
    const val TAG_SCREEN = "屏幕"

    /** 屏幕宽度对半分时，这块文字更贴近哪一边。 */
    enum class Side { MINE, OPPONENT, UNKNOWN }

    /**
     * 剪贴板内容拆成一条条候选。
     *
     * 对方一次经常发好几条。用户长按复制时，剪贴板里可能躺着好几条消息，而应用
     * 以前只取第一条（最近那条）就开翻，翻出来的是对方上一句或半句话。
     * 现在按行拆开摆出来，让用户勾。
     *
     * 聊天软件复制出来的内容，一条消息就是一行。消息内部自己敲的换行很少见；
     * 真碰到了，用户也看得出那是两行，勾需要的那条即可。
     */
    fun fromClipboard(items: List<String>): List<Candidate> {
        val out = ArrayList<Candidate>()
        val seen = HashSet<String>()
        for (item in items) {
            for (line in item.split('\n')) {
                val t = line.replace(Regex("[ \\t\\u00a0]+"), " ").trim()
                if (t.isEmpty()) continue
                if (!seen.add(t)) continue
                out.add(Candidate(out.size, t, TAG_CLIPBOARD, false))
            }
        }
        return out
    }

    /**
     * 点开面板时默认勾好哪几条。
     *
     * 用户刚复制了什么，要翻的就是什么——让他打开面板后再从一堆历史里找出来重新点一遍，
     * 是把最常做的事变成两步。所以「这次从系统剪贴板刚读到的那几条」默认勾上；
     * 历史账本里的旧条目只摆在下面，不替他勾（勾旧的是替用户猜）。
     * 这次读到的为空（或一条都对不上）就不勾，让用户自己点。
     */
    fun defaultChecked(candidates: List<Candidate>, fresh: List<String>): Set<String> {
        val want = fresh
            .flatMap { it.split('\n') }
            .map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        if (want.isEmpty()) return emptySet()
        return candidates
            .filter { it.tag == TAG_CLIPBOARD && it.text in want }
            .map { it.text }
            .toSet()
    }

    /**
     * 屏幕上的气泡块 → 候选，带「对方 / 我」的标记。
     *
     * 不替用户做过滤：界面上有的东西都摆出来，标清楚是谁说的，勾不勾由用户决定。
     * 只有明显不是内容的（标题栏、时间戳、输入框提示语）才拿掉——那些留着只会
     * 让列表变成噪音。
     */
    fun fromScreen(
        blocks: List<ScreenBlock>,
        screenWidth: Int,
        screenHeight: Int
    ): List<Candidate> {
        // 顶部 12% 是标题栏（对方昵称、"最近在线"那几行）。
        val headerBottom =
            if (screenHeight > 0) (screenHeight * 0.12f).toInt() else Int.MAX_VALUE
        val out = ArrayList<Candidate>()
        val seen = HashSet<String>()
        for (b in blocks.sortedBy { it.top }) {
            val t = b.text.replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty()) continue
            if (ScreenText.isNoise(t)) continue
            if (b.top in 0 until headerBottom) continue
            if (!seen.add(t)) continue
            val side = sideOf(b.left, b.right, screenWidth)
            val tag = when (side) {
                Side.MINE -> TAG_MINE
                Side.OPPONENT -> TAG_OPPONENT
                Side.UNKNOWN -> TAG_SCREEN
            }
            out.add(Candidate(out.size, t, tag, side == Side.MINE))
        }
        return out
    }

    /**
     * 把几组候选合成一份清单：去重 + 重新编号。
     *
     * 编号必须全局唯一——界面上的勾选状态就是靠 id 记的，剪贴板和屏幕上的候选
     * 各自从 0 开始编号，直接拼起来会撞号，勾了 A 结果勾上的是 B。
     *
     * 顺序照旧（先到先得）：同一个意思的文本只留第一次出现的那份。
     */
    fun merge(groups: List<List<Candidate>>): List<Candidate> {
        val out = ArrayList<Candidate>()
        val seen = HashSet<String>()
        for (g in groups) {
            for (c in g) {
                val t = c.text.trim()
                if (t.isEmpty()) continue
                if (!seen.add(t)) continue
                out.add(Candidate(out.size, t, c.tag, c.mine))
            }
        }
        return out
    }

    /** 勾中的候选拼成一段交给模型。多条用换行连着，模型能看出这是几句话。 */
    fun join(selected: List<Candidate>): String =
        selected.map { it.text }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .take(1200)

    /**
     * 判断这块文字是我说的还是对方说的。
     *
     * 靠左的是对方、靠右的是我——但**不能只看左边缘**。微信里对方那条很长的话
     * （"A lot of people my age around here stay up late..."）气泡横跨大半屏，
     * 左边缘早就在屏幕中线左边了，只看左边会把我自己那条长消息也当成对方的话。
     *
     * 改看两侧留白：自己的气泡贴右边缘（右边留白很小），对方的贴左边缘（左边留白
     * 很小）。哪边留白明显小就是哪边。左右差不多（横跨整屏的那种）就标"屏幕"，
     * 不猜。
     */
    fun sideOf(left: Int, right: Int, screenWidth: Int): Side {
        if (screenWidth <= 0 || left < 0 || right <= 0) return Side.UNKNOWN
        val dl = left
        val dr = screenWidth - right
        if (dl < 0 || dr < 0) return Side.UNKNOWN
        // 左边留白比右边大 1.5 倍以上 → 贴右边缘 → 我说的。
        if (dl * 2 > dr * 3) return Side.MINE
        // 反过来 → 贴左边缘 → 对方说的。
        if (dl * 3 < dr * 2) return Side.OPPONENT
        return Side.UNKNOWN
    }
}
