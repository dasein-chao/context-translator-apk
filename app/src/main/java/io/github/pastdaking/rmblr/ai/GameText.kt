package io.github.pastdaking.rmblr.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * 游戏/视频画面翻译：OCR 文本清洗 + 请求拼装 + 模型返回解析。
 *
 * 纯逻辑，不碰 Android API，方便用 JVM 单测盯住边界（模型返回格式跑偏、行数不一致、
 * 模型直接吐数组或纯文本等）。
 */
object GameText {

    private val SPACES = Regex("\\s+")
    private val LATIN = Regex("[A-Za-z]")

    /** 每次最多翻多少行：游戏 HUD + 字幕 + 菜单，40 行足够，太多反而拖慢、Token 爆掉。 */
    const val MAX_LINES = 40

    /**
     * 从 OCR 原始行里筛出值得翻的英文行：去掉纯数字/符号、单字符、重复行，
     * 合并多余空白，限制长度与行数。
     */
    fun clean(raw: List<String>): List<String> {
        val out = ArrayList<String>()
        for (r in raw) {
            val t = r.replace(SPACES, " ").trim()
            if (t.length < 2) continue
            if (!LATIN.containsMatchIn(t)) continue
            if (t.count { it.isLetter() } < 2) continue
            if (t.length > 160) continue
            if (out.any { it.equals(t, ignoreCase = true) }) continue
            out.add(t)
            if (out.size >= MAX_LINES) break
        }
        return out
    }

    /** 给模型的用户消息：每行带编号，保证顺序可对照；不用猜哪行对哪行。 */
    fun requestText(lines: List<String>): String =
        lines.mapIndexed { i, s -> "[${i + 1}] $s" }.joinToString("\n")

    /**
     * 解析模型返回的译文。优先认 JSON（{"lines":[...]} 或直接数组），
     * 退而求其次认「原文 → 译文 / 原文\t译文」的纯文本行。
     * 原文以屏幕 OCR 的 [origin] 为准（模型抄原文可能略改），译文空的行丢弃。
     */
    fun parse(raw: String, origin: List<String>): List<Translator.LinePair> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()

        // 1) {"lines":[...]}
        val objStart = text.indexOf('{')
        val objEnd = text.lastIndexOf('}')
        if (objStart >= 0 && objEnd > objStart) {
            val arr = runCatching { JSONObject(text.substring(objStart, objEnd + 1)).optJSONArray("lines") }.getOrNull()
            if (arr != null) {
                val parsed = fromArray(arr, origin)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 2) 直接是 JSON 数组
        val arrStart = text.indexOf('[')
        val arrEnd = text.lastIndexOf(']')
        if (arrStart >= 0 && arrEnd > arrStart) {
            val arr = runCatching { JSONArray(text.substring(arrStart, arrEnd + 1)) }.getOrNull()
            if (arr != null) {
                val parsed = fromArray(arr, origin)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 3) 纯文本行：原文 → 译文 / 原文 -> 译文 / 原文\t译文
        val plain = ArrayList<Translator.LinePair>()
        for (line in text.lines()) {
            val l = line.trim()
            if (l.isEmpty()) continue
            val sep: String = when {
                l.contains("→") -> "→"
                l.contains("->") -> "->"
                l.contains("\t") -> "\t"
                else -> continue
            }
            val zh = l.substringAfter(sep, "").trim().trim('"', ',', '，')
            if (zh.isBlank()) continue
            val src = l.substringBefore(sep).trim().trim('-', '*', ' ', '"')
            plain.add(Translator.LinePair(src, zh))
        }
        if (plain.isNotEmpty()) return align(plain, origin)
        return emptyList()
    }

    private fun fromArray(arr: JSONArray, origin: List<String>): List<Translator.LinePair> {
        val out = ArrayList<Translator.LinePair>()
        for (i in 0 until arr.length()) {
            when (val item = arr.opt(i)) {
                is JSONObject -> {
                    val zh = item.optString("zh", "").trim()
                        .ifBlank { item.optString("translation", "").trim() }
                        .ifBlank { item.optString("cn", "").trim() }
                    val src = item.optString("src", "").trim()
                        .ifBlank { item.optString("original", "").trim() }
                    if (zh.isBlank()) continue
                    out.add(Translator.LinePair(src, zh))
                }
                is String -> {
                    val zh = item.trim()
                    if (zh.isNotBlank()) out.add(Translator.LinePair("", zh))
                }
            }
        }
        return align(out, origin)
    }

    /** 行数与输入一致时原文一律用屏幕上的 OCR 结果；不一致时保留模型给的原文，缺失的按位置补齐。 */
    private fun align(items: List<Translator.LinePair>, origin: List<String>): List<Translator.LinePair> {
        val sameSize = items.size == origin.size
        val out = ArrayList<Translator.LinePair>(items.size)
        items.forEachIndexed { i, p ->
            val src = if (sameSize) origin[i] else p.src.ifBlank { origin.getOrNull(i).orEmpty() }
            if (p.zh.isNotBlank()) out.add(Translator.LinePair(src, p.zh))
        }
        return out
    }
}
