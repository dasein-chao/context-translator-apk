package io.github.pastdaking.rmblr.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实时翻译的增量逻辑。
 *
 * 这是整个实时模式里最容易出错、也最难在真机上看出来的地方：
 * 同一句话被当成新句子会重复请求模型、译文原地抖动；
 * 漏判新句子会让画面上的字永远翻不出来。
 * 所以在这里把边界都钉死。
 */
class LiveDiffTest {

    // 单测里没有真屏幕：位置传 null 就行，增量判断只认文字。
    private fun row(text: String) =
        LiveDiff.Row(text, LiveDiff.normalize(text), null)

    @Test
    fun `同一帧的同一句话只算一行`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello"), row("hello")))
        assertEquals(2, rows.size)
    }

    @Test
    fun `第一帧的所有行都是新的`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello world"), row("Quest started")))
        val fresh = d.newRows(rows)
        assertEquals(2, fresh.size)
    }

    @Test
    fun `第二帧内容没变就不再算新的`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello world"), row("Quest started")))
        d.commitFrame(rows)

        val again = d.canonicalKeys(listOf(row("Hello world"), row("Quest started")))
        assertTrue(d.newRows(again).isEmpty())
    }

    @Test
    fun `OCR 差一个标点还算同一行`() {
        val d = LiveDiff()
        d.commitFrame(d.canonicalKeys(listOf(row("Quest started"))))

        // 第二帧认成了 "Quest started." ——同一个意思，不该重新翻。
        val again = d.canonicalKeys(listOf(row("Quest started.")))
        assertTrue(d.newRows(again).isEmpty())
    }

    @Test
    fun `OCR 差一个字母还算同一行`() {
        val d = LiveDiff()
        d.commitFrame(d.canonicalKeys(listOf(row("Attack power"))))

        val again = d.canonicalKeys(listOf(row("Attack powar")))
        assertTrue("差一个字母不该重新翻", d.newRows(again).isEmpty())
    }

    @Test
    fun `真正换了内容算新行`() {
        val d = LiveDiff()
        d.commitFrame(d.canonicalKeys(listOf(row("Attack power"))))

        val again = d.canonicalKeys(listOf(row("Defence power")))
        assertEquals(1, d.newRows(again).size)
    }

    @Test
    fun `新增一行时只报新增的那行`() {
        val d = LiveDiff()
        d.commitFrame(d.canonicalKeys(listOf(row("HP 100/120"))))

        val again = d.canonicalKeys(listOf(row("HP 100/120"), row("New quest available")))
        val fresh = d.newRows(again)
        assertEquals(1, fresh.size)
        assertEquals("New quest available", fresh[0].text)
    }

    @Test
    fun `翻过的句子再次出现直接用缓存`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        d.putTranslation(rows[0], "你好")

        val again = d.canonicalKeys(listOf(row("Hello")))
        assertTrue("已经翻过的不该再发一次请求", d.newRows(again).isEmpty())
        assertEquals("你好", d.translationOf(again[0]))
    }

    @Test
    fun `正在翻译中的句子不重复发`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        d.markInFlight(rows)

        assertTrue(d.newRows(rows).isEmpty())
        assertTrue(d.isInFlight(rows[0]))
    }

    @Test
    fun `翻译失败后这行还能再翻`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        d.markInFlight(rows)
        d.failInFlight(rows[0])

        assertFalse(d.isInFlight(rows[0]))
        assertEquals(1, d.newRows(rows).size)
    }

    @Test
    fun `空译文不会写进缓存`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        d.putTranslation(rows[0], "")

        assertEquals("", d.translationOf(rows[0]))
    }

    @Test
    fun `连续失败三次之后不再重试`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        repeat(3) {
            d.markInFlight(rows)
            d.failInFlight(rows[0])
        }
        assertTrue("重试够多次就不该再发了", d.newRows(rows).isEmpty())
    }

    @Test
    fun `归一化抹掉空白大小写和结尾标点`() {
        assertEquals("hello world", LiveDiff.normalize("  Hello   World  "))
        assertEquals("hello world", LiveDiff.normalize("hello world."))
        assertEquals("hello world", LiveDiff.normalize("Hello World!"))
    }

    @Test
    fun `相近判断对长短句都稳`() {
        assertTrue(LiveDiff.nearEqual("hello world", "hello world"))
        assertTrue(LiveDiff.nearEqual("quest started", "quest started."))
        assertFalse(LiveDiff.nearEqual("attack power", "defence power"))
    }

    @Test
    fun `重置后缓存清空`() {
        val d = LiveDiff()
        val rows = d.canonicalKeys(listOf(row("Hello")))
        d.commitFrame(rows)
        d.putTranslation(rows[0], "你好")
        d.reset()

        assertNull(d.translationOf(rows[0]))
        assertEquals(1, d.newRows(rows).size)
    }
}
