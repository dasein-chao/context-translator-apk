package io.github.pastdaking.rmblr.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 读屏取消息的判断逻辑。
 *
 * 这些规则全是从真实聊天窗口里踩出来的：气泡在左边还是右边、界面噪音长什么样、
 * 对方的连续消息要不要都收。规则错了不会有任何报错，只会让模型收到一堆乱七八糟的
 * 东西然后说出莫名其妙的话——所以钉在这里。
 */
class ScreenTextTest {

    /** 常见的手机屏幕宽高（像素）。左右分界用宽度中点，标题区用高度。 */
    private val width = 1080
    private val mid = width / 2
    private val height = 2400

    /** 消息区起点：顶部 12% 是标题栏。 */
    private val bodyTop = 400

    private fun opponent(text: String, top: Int = bodyTop, left: Int = 40) =
        ScreenText.Line(text, left, top, left + 500)

    private fun mine(text: String, top: Int = bodyTop, left: Int = 700) =
        ScreenText.Line(text, left, top, left + 300)

    @Test
    fun `靠右的是我说的靠左的是对方说的`() {
        assertTrue(ScreenText.isMine(mine("想我设?"), width))
        assertFalse(ScreenText.isMine(opponent("I was busy"), width))
    }

    @Test
    fun `没有坐标时保守当作对方的话`() {
        // 分不清就不该丢掉——丢掉就等于把对方的消息漏了。
        assertFalse(ScreenText.isMine(ScreenText.Line("不知道谁说的", -1, 0), width))
    }

    @Test
    fun `取到上一条我的消息为止`() {
        // 场景：对方连着说了两句，我刚回过一条（我的在最下面）。
        // 这一轮对方说的全部内容 = 我那条消息上面的两句。
        val lines = listOf(
            opponent("很久以前的话", top = bodyTop),
            opponent("I was busy watching something last night", top = bodyTop + 100),
            mine("想我设?", top = bodyTop + 200),
            opponent("hahaha why would I miss you?", top = bodyTop + 300),
            opponent("focus on your school first", top = bodyTop + 400),
            mine("你也不早点睡", top = bodyTop + 500)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertEquals(
            listOf("hahaha why would I miss you?", "focus on your school first"),
            picked
        )
    }

    @Test
    fun `我还没回话时取对方连着说的全部`() {
        // 最新的消息是对方说的，我还没回——往上一直到我的上一条为止。
        val lines = listOf(
            mine("在吗", top = bodyTop),
            opponent("第一条", top = bodyTop + 100),
            opponent("第二条", top = bodyTop + 200),
            opponent("第三条", top = bodyTop + 300)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertEquals(listOf("第一条", "第二条", "第三条"), picked)
    }

    @Test
    fun `整屏没有我的消息就全收对方的话`() {
        val lines = listOf(
            opponent("对方说了一堆", top = bodyTop),
            opponent("还没轮到我说话", top = bodyTop + 100)
        )
        assertEquals(listOf("对方说了一堆", "还没轮到我说话"), ScreenText.pickOpponentLines(lines, width, height))
    }

    @Test
    fun `自己的话混在对方话中间要剔掉`() {
        val lines = listOf(
            opponent("对方说的", top = bodyTop),
            mine("我回的", top = bodyTop + 100),
            opponent("对方又说的", top = bodyTop + 200)
        )
        assertEquals(listOf("对方又说的"), ScreenText.pickOpponentLines(lines, width, height))
    }

    @Test
    fun `顶部的标题栏不算消息`() {
        // 对方昵称和"最近在线"在屏幕最上面，它们不是对方说的话。
        val lines = listOf(
            ScreenText.Line("xuxuxi- Angela Ate", 40, 60, 500),
            ScreenText.Line("最近在线: 19分钟前", 40, 120, 400),
            opponent("I was busy watching something last night", top = bodyTop)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertEquals(listOf("I was busy watching something last night"), picked)
    }

    @Test
    fun `真正在正文区的消息不受标题区影响`() {
        val lines = listOf(
            ScreenText.Line("xuxuxi- Angela Ate", 40, 60, 500),
            opponent("hahaha why would I miss you?", top = bodyTop)
        )
        assertEquals(
            listOf("hahaha why would I miss you?"),
            ScreenText.pickOpponentLines(lines, width, height)
        )
    }

    @Test
    fun `一个字的中文也是消息不能当噪音丢掉`() {
        // "嗯""好""在"在聊天里太常见了。滤掉它们，划界就找不到我那条消息，
        // 对方这一轮说的话会连带上一轮的一起被收进来。
        assertFalse(ScreenText.isNoise("嗯"))
        assertFalse(ScreenText.isNoise("好"))
        assertFalse(ScreenText.isNoise("在"))
        // 纯符号还是噪音。
        assertTrue(ScreenText.isNoise("。"))
        assertTrue(ScreenText.isNoise("!"))
    }

    @Test
    fun `我的单字消息也能当划界的界`() {
        // "在吗"→我回"在"→"想你了"。我那条"在"只有一个字，
        // 但它必须被认出来是"我的"，否则界就断在错的地方。
        val lines = listOf(
            opponent("在吗", top = bodyTop),
            mine("在", top = bodyTop + 100),
            opponent("想你了", top = bodyTop + 200)
        )
        assertEquals(listOf("想你了"), ScreenText.pickOpponentLines(lines, width, height))
    }

    @Test
    fun `对方连着发的单字消息都要收到`() {
        val lines = listOf(
            opponent("嗯", top = bodyTop),
            opponent("好", top = bodyTop + 50),
            opponent("在", top = bodyTop + 100)
        )
        assertEquals(listOf("嗯", "好", "在"), ScreenText.pickOpponentLines(lines, width, height))
    }

    @Test
    fun `输入框的提示语不是消息`() {
        // 输入框的提示语贴在屏幕最下面。要是把它当成对方刚说的话，划界就在它那里
        // 断了，对方这一轮的内容一条都收不到。
        assertTrue(ScreenText.isNoise("请输入..."))
        assertTrue(ScreenText.isNoise("说点什么…"))
        assertTrue(ScreenText.isNoise("在这里输入内容..."))
        assertTrue(ScreenText.isNoise("Type a message"))
        assertTrue(ScreenText.isNoise("输入内容..."))
        assertTrue(ScreenText.isNoise("点击输入..."))
    }

    @Test
    fun `长得像输入提示的真消息不能被误伤`() {
        assertFalse(ScreenText.isNoise("输入法坏了"))
        assertFalse(ScreenText.isNoise("我输入过了"))
        assertFalse(ScreenText.isNoise("发消息给我"))
        assertFalse(ScreenText.isNoise("我想发消息给你"))
        assertFalse(ScreenText.isNoise("点这里说点什么"))
        // 带省略号也一样：提示语只看"前缀后面是不是只剩标点"。
        assertFalse(ScreenText.isNoise("输入法坏了..."))
        assertFalse(ScreenText.isNoise("发消息给我..."))
        assertFalse(ScreenText.isNoise("我想发消息给你..."))
    }

    @Test
    fun `输入框提示语不会把对方的消息一起吞掉`() {
        val lines = listOf(
            opponent("对方说的第一句", top = bodyTop),
            opponent("对方说的第二句", top = bodyTop + 100),
            mine("我回的", top = bodyTop + 200),
            ScreenText.Line("请输入...", 30, height - 150, 300)
        )
        assertEquals(
            listOf("对方说的第一句", "对方说的第二句"),
            ScreenText.pickOpponentLines(lines, width, height)
        )
    }

    @Test
    fun `界面标题状态和时间戳不算消息`() {
        assertTrue(ScreenText.isNoise("最近在线: 19分钟前"))
        assertTrue(ScreenText.isNoise("20:22"))
        assertTrue(ScreenText.isNoise("翻译"))
        assertTrue(ScreenText.isNoise("请输入..."))
        assertTrue(ScreenText.isNoise("😂"))
        assertTrue(ScreenText.isNoise("3分钟前"))
    }

    @Test
    fun `谁说的标记留着当边界不当噪音`() {
        // 这两个标签是"哪条气泡是谁发的"的依据，滤掉就分不出我方了。
        assertFalse(ScreenText.isNoise("我"))
        assertFalse(ScreenText.isNoise("你"))
        assertTrue(ScreenText.isSpeakerLabel("我"))
        assertTrue(ScreenText.isSpeakerLabel("你"))
    }

    @Test
    fun `标记本身不会当成对方的话送进模型`() {
        val lines = listOf(
            opponent("你", top = bodyTop, left = 40),      // 引用里的"你"标签
            opponent("想我设?", top = bodyTop + 50, left = 40),
            mine("hahaha", top = bodyTop + 100)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertTrue(picked.none { it == "你" })
        assertEquals(listOf("想我设?"), picked)
    }

    @Test
    fun `写着我的标签就是我的`() {
        val lines = listOf(
            opponent("对方说的", top = bodyTop, left = 40),
            opponent("我", top = bodyTop + 100, left = 40),   // 标签在左边，但内容是"我"
            opponent("对方又说的", top = bodyTop + 200, left = 40)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertEquals(listOf("对方又说的"), picked)
    }

    @Test
    fun `真正的消息不会被误杀`() {
        assertFalse(ScreenText.isNoise("I was busy watching something last night"))
        assertFalse(ScreenText.isNoise("姐，你怎么那么晚还没…"))
        assertFalse(ScreenText.isNoise("想我设?"))
        assertFalse(ScreenText.isNoise("hahaha why would I miss you? focus on your school first"))
    }

    @Test
    fun `标题栏那种带前缀的也被滤掉`() {
        assertTrue(ScreenText.isNoise("最近在线: 19分钟前"))
        assertTrue(ScreenText.isNoise("Last seen 19 minutes ago"))
    }

    @Test
    fun `相邻重复的同一句只留一条`() {
        // 引用块和它引用的原消息在屏幕上挨着，内容一样。
        val lines = listOf(
            opponent("同一句话", top = bodyTop),
            opponent("同一句话", top = bodyTop + 40),
            opponent("另一句", top = bodyTop + 80)
        )
        val picked = ScreenText.pickOpponentLines(lines, width, height)
        assertEquals(listOf("同一句话", "另一句"), picked)
    }

    @Test
    fun `条数太多时砍掉最旧的`() {
        val lines = (0 until 20).map { opponent("第${it}条", top = bodyTop + it * 100) }
        val picked = ScreenText.pickOpponentLines(lines, width, height, maxLines = 12)
        assertEquals(12, picked.size)
        // 留下的是最近的。
        assertEquals("第8条", picked.first())
        assertEquals("第19条", picked.last())
    }

    @Test
    fun `空屏幕返回空`() {
        assertTrue(ScreenText.pickOpponentLines(emptyList(), width, height).isEmpty())
        assertTrue(ScreenText.pickOpponentLines(listOf(opponent("翻译")), width, height).isEmpty())
    }

    @Test
    fun `多条消息用换行连起来交给模型`() {
        val joined = ScreenText.joinForModel(listOf("第一条", "第二条"))
        assertEquals("第一条\n第二条", joined)
    }

    @Test
    fun `正文很长时截断但不越界`() {
        val long = "a".repeat(5000)
        val out = ScreenText.joinForModel(listOf(long))
        assertTrue(out.length <= 1200)
    }
}
