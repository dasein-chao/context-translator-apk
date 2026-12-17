package io.github.pastdaking.rmblr.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 画面文字的清洗与解析。
 *
 * 这次改动把支持语种从"只有拉丁字母"扩到"所有主流外语"，
 * 所以重点盯两件事：日文韩文不会被误丢掉，中文原文不会被重复翻译。
 */
class GameTextTest {

    @Test
    fun `拉丁字母行保留`() {
        val out = GameText.clean(listOf("Hello world", "Attack!"))
        assertEquals(listOf("Hello world", "Attack!"), out)
    }

    @Test
    fun `日文行保留`() {
        val out = GameText.clean(listOf("クエスト開始", "レベルアップ"))
        assertEquals(2, out.size)
    }

    @Test
    fun `韩文行保留`() {
        val out = GameText.clean(listOf("퀘스트 시작"))
        assertEquals(1, out.size)
    }

    @Test
    fun `中文行也保留在清洗结果里`() {
        // 清洗只管"是不是文字"，要不要翻是另一回事。
        val out = GameText.clean(listOf("生命值"))
        assertEquals(1, out.size)
    }

    @Test
    fun `纯数字和符号被丢掉`() {
        assertTrue(GameText.clean(listOf("100", "20", "★", "!!")).isEmpty())
    }

    @Test
    fun `两个字母的缩写要保留`() {
        // "HP" 这种游戏里常见的缩写要留着，它是能翻的内容。
        assertEquals(listOf("HP"), GameText.clean(listOf("HP")))
    }

    @Test
    fun `重复行只留一条`() {
        val out = GameText.clean(listOf("Hello", "hello"))
        assertEquals(1, out.size)
    }

    @Test
    fun `整行中文判为不需要翻译`() {
        assertTrue(GameText.isChineseLine("生命值"))
        assertTrue(GameText.isChineseLine("任务完成"))
    }

    @Test
    fun `日文不算中文`() {
        assertFalse(GameText.isChineseLine("クエスト開始"))
    }

    @Test
    fun `韩文不算中文`() {
        assertFalse(GameText.isChineseLine("퀘스트 시작"))
    }

    @Test
    fun `英文不算中文`() {
        assertFalse(GameText.isChineseLine("Hello world"))
    }

    @Test
    fun `中英混排要翻`() {
        assertFalse(GameText.isChineseLine("HP 生命值"))
    }

    @Test
    fun `解析 JSON 数组`() {
        val raw = """{"lines":[{"src":"Hello","zh":"你好"},{"src":"Bye","zh":"再见"}]}"""
        val pairs = GameText.parse(raw, listOf("Hello", "Bye"))
        assertEquals(2, pairs.size)
        assertEquals("你好", pairs[0].zh)
        assertEquals("再见", pairs[1].zh)
    }

    @Test
    fun `条数一致时原文用屏幕上的`() {
        val raw = """{"lines":[{"src":"Hullo","zh":"你好"}]}"""
        val pairs = GameText.parse(raw, listOf("Hello"))
        assertEquals("Hello", pairs[0].src)
    }

    @Test
    fun `模型漏行时按原文内容对齐而不是按位置`() {
        // 模型只回了第二句——如果按位置硬对齐，"再见"会贴到 "Hello" 下面。
        val raw = """{"lines":[{"src":"Quest started","zh":"任务开始"}]}"""
        val pairs = GameText.parse(raw, listOf("Hello", "Quest started"))
        assertEquals(1, pairs.size)
        assertEquals("Quest started", pairs[0].src)
        assertEquals("任务开始", pairs[0].zh)
    }

    @Test
    fun `解析纯文本箭头格式`() {
        val raw = "Hello → 你好"
        val pairs = GameText.parse(raw, listOf("Hello"))
        assertEquals(1, pairs.size)
        assertEquals("你好", pairs[0].zh)
    }

    @Test
    fun `看不懂的返回空`() {
        assertTrue(GameText.parse("完全不是我要的格式", listOf("Hello")).isEmpty())
    }
}
