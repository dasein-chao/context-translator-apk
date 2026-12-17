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

    /** 常见的手机屏幕宽度（像素）。左右分界用它的中点。 */
    private val width = 1080
    private val mid = width / 2

    private fun opponent(text: String, top: Int = 0, left: Int = 40) =
        ScreenText.Line(text, left, top, left + 500)

    private fun mine(text: String, top: Int = 0, left: Int = 700) =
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
        val lines = listOf(
            opponent("很久以前的话", top = 0),
            opponent("I was busy watching something last night", top = 100),
            mine("想我设?", top = 200),
            opponent("hahaha why would I miss you?", top = 300),
            opponent("focus on your school first", top = 400)
        )
        val picked = ScreenText.pickOpponentLines(lines, width)
        assertEquals(
            listOf("hahaha why would I miss you?", "focus on your school first"),
            picked
        )
    }

    @Test
    fun `对方连着发的消息全都收`() {
        val lines = listOf(
            mine("在吗", top = 0),
            opponent("第一条", top = 100),
            opponent("第二条", top = 200),
            opponent("第三条", top = 300)
        )
        val picked = ScreenText.pickOpponentLines(lines, width)
        assertEquals(listOf("第一条", "第二条", "第三条"), picked)
    }

    @Test
    fun `整屏没有我的消息就全收对方的话`() {
        val lines = listOf(
            opponent("对方说了一堆", top = 0),
            opponent("还没轮到我说话", top = 100)
        )
        assertEquals(listOf("对方说了一堆", "还没轮到我说话"), ScreenText.pickOpponentLines(lines, width))
    }

    @Test
    fun `自己的话混在对方话中间要剔掉`() {
        val lines = listOf(
            opponent("对方说的", top = 0),
            mine("我回的", top = 100),
            opponent("对方又说的", top = 200)
        )
        assertEquals(listOf("对方又说的"), ScreenText.pickOpponentLines(lines, width))
    }

    @Test
    fun `界面标题状态和时间戳不算消息`() {
        assertTrue(ScreenText.isNoise("最近在线: 19分钟前"))
        assertTrue(ScreenText.isNoise("xuxuxi- Angela Ate"))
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
            opponent("你", top = 0, left = 40),      // 引用里的"你"标签
            opponent("想我设?", top = 50, left = 40),
            mine("hahaha", top = 100)
        )
        val picked = ScreenText.pickOpponentLines(lines, width)
        assertTrue(picked.none { it == "你" })
    }

    @Test
    fun `写着我的标签就是我的`() {
        val lines = listOf(
            opponent("对方说的", top = 0, left = 40),
            opponent("我", top = 100, left = 40),   // 标签在左边，但内容是"我"
            opponent("对方又说的", top = 200, left = 40)
        )
        val picked = ScreenText.pickOpponentLines(lines, width)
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
            opponent("同一句话", top = 0),
            opponent("同一句话", top = 40),
            opponent("另一句", top = 80)
        )
        val picked = ScreenText.pickOpponentLines(lines, width)
        assertEquals(listOf("同一句话", "另一句"), picked)
    }

    @Test
    fun `条数太多时砍掉最旧的`() {
        val lines = (0 until 20).map { opponent("第${it}条", top = it * 100) }
        val picked = ScreenText.pickOpponentLines(lines, width, maxLines = 12)
        assertEquals(12, picked.size)
        // 留下的是最近的。
        assertEquals("第8条", picked.first())
        assertEquals("第19条", picked.last())
    }

    @Test
    fun `空屏幕返回空`() {
        assertTrue(ScreenText.pickOpponentLines(emptyList(), width).isEmpty())
        assertTrue(ScreenText.pickOpponentLines(listOf(opponent("翻译")), width).isEmpty())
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
