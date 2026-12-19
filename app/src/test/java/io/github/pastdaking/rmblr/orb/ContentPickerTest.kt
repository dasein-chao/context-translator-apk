package io.github.pastdaking.rmblr.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 待翻译内容的候选清单。
 *
 * 这些规则全是踩出来的坑：
 *
 * 1. 剪贴板里躺着好几条时只取最近那一条 → 翻出来的是半句话。
 * 2. 靠左边缘判断左右 → 对方那条长消息横跨大半屏，左边缘早就在中线左边，
 *    结果用户自己刚发的那条被当成对方的话翻了出去。
 * 3. 两组候选各自从 0 编号 → 拼在一起撞号，勾了 A 结果勾上的是 B。
 *
 * 规则错了不会有任何报错，只会让模型收到一堆对不上的东西——所以钉在这里。
 */
class ContentPickerTest {

    /** 常见的手机屏幕宽高（像素）。 */
    private val width = 1080
    private val height = 2400

    /** 消息区起点：顶部 12%（288px）是标题栏。 */
    private val bodyTop = 400

    private fun block(text: String, left: Int, top: Int, right: Int) =
        ContentPicker.ScreenBlock(text, left, top, right)

    // ---------------------------------------------------------------- 剪贴板

    @Test
    fun `剪贴板里一条就是一个候选`() {
        val c = ContentPicker.fromClipboard(listOf("I was busy"))
        assertEquals(1, c.size)
        assertEquals("I was busy", c[0].text)
        assertEquals(ContentPicker.TAG_CLIPBOARD, c[0].tag)
    }

    @Test
    fun `剪贴板里的多行拆成多条`() {
        // 对方一次发好几条，长按多选复制 → 剪贴板里躺着好几行。
        // 以前只取第一行就开翻，翻出来的是半句话。
        val c = ContentPicker.fromClipboard(listOf("first line\nsecond line\nthird line"))
        assertEquals(3, c.size)
        assertEquals(listOf("first line", "second line", "third line"), c.map { it.text })
    }

    @Test
    fun `剪贴板里多个条目都读出来`() {
        val c = ContentPicker.fromClipboard(listOf("one", "two"))
        assertEquals(2, c.size)
        assertEquals(listOf("one", "two"), c.map { it.text })
    }

    @Test
    fun `剪贴板里的重复和空行被丢掉`() {
        val c = ContentPicker.fromClipboard(listOf("same\n\n  \nsame", "same"))
        assertEquals(1, c.size)
        assertEquals("same", c[0].text)
    }

    @Test
    fun `剪贴板条目里的空白被压平`() {
        val c = ContentPicker.fromClipboard(listOf("  a   b  "))
        assertEquals("a b", c[0].text)
    }

    // ---------------------------------------------------------------- 默认勾选

    @Test
    fun `刚复制的那条默认勾好历史的不勾`() {
        // 账本顺序：新→旧。刚复制的是第一条，其余是以前复制过的。
        val c = ContentPicker.fromClipboard(listOf("hello there", "old one", "older two"))
        val checked = ContentPicker.defaultChecked(c, listOf("hello there"))
        assertEquals(setOf("hello there"), checked)
    }

    @Test
    fun `多选一起复制的好几条全默认勾上`() {
        // 长按多选复制两条 → 剪贴板里两条都算这次刚复制的。
        val c = ContentPicker.fromClipboard(listOf("first msg", "second msg", "old msg"))
        val checked = ContentPicker.defaultChecked(c, listOf("first msg", "second msg"))
        assertEquals(setOf("first msg", "second msg"), checked)
    }

    @Test
    fun `一条里带换行拆出的每行都默认勾上`() {
        val c = ContentPicker.fromClipboard(listOf("line one\nline two", "old"))
        val checked = ContentPicker.defaultChecked(c, listOf("line one\nline two"))
        assertEquals(setOf("line one", "line two"), checked)
    }

    @Test
    fun `刚复制的内容带多余空白也认得出来`() {
        val c = ContentPicker.fromClipboard(listOf("hello   world"))
        val checked = ContentPicker.defaultChecked(c, listOf("  hello \t world  "))
        assertEquals(setOf("hello world"), checked)
    }

    @Test
    fun `这次没读到内容就一条也不默认勾`() {
        val c = ContentPicker.fromClipboard(listOf("old one", "old two"))
        assertTrue(ContentPicker.defaultChecked(c, emptyList()).isEmpty())
    }

    @Test
    fun `对不上任何候选就不默认勾`() {
        val c = ContentPicker.fromClipboard(listOf("a", "b"))
        assertTrue(ContentPicker.defaultChecked(c, listOf("not in list")).isEmpty())
    }

    // ---------------------------------------------------------------- 屏幕

    @Test
    fun `屏幕上的气泡按上下顺序摆出来`() {
        val c = ContentPicker.fromScreen(
            listOf(
                block("second", 40, bodyTop + 100, 500),
                block("first", 40, bodyTop, 500)
            ),
            width,
            height
        )
        assertEquals(listOf("first", "second"), c.map { it.text })
    }

    @Test
    fun `标题栏里的字不算消息`() {
        val c = ContentPicker.fromScreen(
            listOf(
                block("Alex", 40, 100, 200),
                block("last seen 19 min", 40, 180, 400),
                block("hello there", 40, bodyTop, 500)
            ),
            width,
            height
        )
        assertEquals(listOf("hello there"), c.map { it.text })
    }

    @Test
    fun `界面噪音不算消息`() {
        val c = ContentPicker.fromScreen(
            listOf(
                block("发送", 40, bodyTop, 200),
                block("hello there", 40, bodyTop + 100, 500)
            ),
            width,
            height
        )
        assertEquals(listOf("hello there"), c.map { it.text })
    }

    @Test
    fun `屏幕上的重复内容只留一份`() {
        val c = ContentPicker.fromScreen(
            listOf(
                block("hello", 40, bodyTop, 500),
                block("hello", 40, bodyTop + 100, 500)
            ),
            width,
            height
        )
        assertEquals(1, c.size)
    }

    // ---------------------------------------------------------------- 左右

    @Test
    fun `贴左边缘是对方说的`() {
        assertEquals(ContentPicker.Side.OPPONENT, ContentPicker.sideOf(40, 500, width))
    }

    @Test
    fun `贴右边缘是我说的`() {
        assertEquals(ContentPicker.Side.MINE, ContentPicker.sideOf(800, 1040, width))
    }

    @Test
    fun `用户自己那条长消息不会被当成对方说的`() {
        // 这就是「识屏完全不对」的根因：只看左边缘的话，用户自己这条长消息
        // （左边缘 380，早就在屏幕中线 540 左边了）会被当成对方的话翻出去。
        val side = ContentPicker.sideOf(380, 1040, width)
        assertEquals(ContentPicker.Side.MINE, side)
    }

    @Test
    fun `横跨整屏的分不出来就不猜`() {
        assertEquals(ContentPicker.Side.UNKNOWN, ContentPicker.sideOf(300, 780, width))
    }

    @Test
    fun `没有坐标时不分左右`() {
        assertEquals(ContentPicker.Side.UNKNOWN, ContentPicker.sideOf(-1, 500, width))
        assertEquals(ContentPicker.Side.UNKNOWN, ContentPicker.sideOf(40, 500, 0))
    }

    @Test
    fun `长消息按左右留白判对是谁说的`() {
        val c = ContentPicker.fromScreen(
            listOf(
                // 对方那条长消息：左边缘 40，右边缘 1040，但气泡贴着左边（对方）。
                // 用户自己那条同样长：左 40 右 1040？不可能——自己那条贴右边。
                block("A lot of people my age around here stay up late", 40, bodyTop, 700),
                block("I am watching a drama right now", 380, bodyTop + 200, 1040)
            ),
            width,
            height
        )
        assertEquals(ContentPicker.TAG_OPPONENT, c[0].tag)
        assertFalse(c[0].mine)
        assertEquals(ContentPicker.TAG_MINE, c[1].tag)
        assertTrue(c[1].mine)
    }

    // ---------------------------------------------------------------- 合并

    @Test
    fun `合并后编号是连续的不会撞号`() {
        // 两组各自从 0 编号，直接拼起来会撞号——勾了 A 结果勾上的是 B。
        val clip = ContentPicker.fromClipboard(listOf("a", "b"))
        val screen = ContentPicker.fromScreen(
            listOf(block("c", 40, bodyTop, 500)),
            width,
            height
        )
        val merged = ContentPicker.merge(listOf(clip, screen))
        assertEquals(listOf(0, 1, 2), merged.map { it.id })
        assertEquals(listOf("a", "b", "c"), merged.map { it.text })
    }

    @Test
    fun `合并时跨组去重`() {
        val clip = ContentPicker.fromClipboard(listOf("same"))
        val screen = ContentPicker.fromScreen(
            listOf(block("same", 40, bodyTop, 500)),
            width,
            height
        )
        val merged = ContentPicker.merge(listOf(clip, screen))
        assertEquals(1, merged.size)
    }

    @Test
    fun `合并时空白项被丢掉`() {
        val merged = ContentPicker.merge(listOf(emptyList(), emptyList()))
        assertTrue(merged.isEmpty())
    }

    // ---------------------------------------------------------------- 拼接

    @Test
    fun `勾中的多条用换行连起来`() {
        // 模型能看出这是几句话，而不是互不相干的片段。
        val c = ContentPicker.fromClipboard(listOf("one\ntwo\nthree"))
        val text = ContentPicker.join(c)
        assertEquals("one\ntwo\nthree", text)
    }

    @Test
    fun `只勾其中一条就只翻那一条`() {
        val c = ContentPicker.fromClipboard(listOf("one\ntwo"))
        val picked = c.filter { it.text == "two" }
        assertEquals("two", ContentPicker.join(picked))
    }

    @Test
    fun `太长的内容被截断`() {
        val long = "x".repeat(5000)
        val c = ContentPicker.fromClipboard(listOf(long))
        assertEquals(1200, ContentPicker.join(c).length)
    }
}
