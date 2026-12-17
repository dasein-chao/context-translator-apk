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

    /** 汉字/假名/谚文：中日韩的正文。 */
    private val CJK = Regex("[\\u3040-\\u30FF\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uAC00-\\uD7AF\\uF900-\\uFAFF]")

    /** 每次最多翻多少行：游戏 HUD + 字幕 + 菜单，40 行足够，太多反而拖慢、Token 爆掉。 */
    const val MAX_LINES = 40

    /**
     * 从 OCR 原始行里筛出值得翻的行：去掉纯数字/符号、单字符、重复行，
     * 合并多余空白，限制长度与行数。
     *
     * 支持所有主流语种：拉丁（英/法/德/西/俄…）、日文假名汉字、韩文谚文、汉字。
     * 判据是"至少有两个字母"，而不是"必须是拉丁字母"——不然日文和韩文会被整片丢掉。
     */
    fun clean(raw: List<String>): List<String> {
        val out = ArrayList<String>()
        for (r in raw) {
            val t = r.replace(SPACES, " ").trim()
            if (t.length < 2) continue
            if (t.count { it.isLetter() } < 2) continue
            if (t.length > 160) continue
            if (out.any { it.equals(t, ignoreCase = true) }) continue
            out.add(t)
            if (out.size >= MAX_LINES) break
        }
        return out
    }

    /**
     * 这行是不是已经是中文了。
     *
     * 中文原文不需要翻成中文——模型回了原文就当没翻，浮层上也不该重复显示一遍。
     * 但中英混排（"HP 生命值"）要翻，所以只有"整行都是汉字"才算原文。
     */
    fun isChineseLine(text: String): Boolean {
        val t = text.replace(SPACES, " ").trim()
        if (t.isEmpty()) return false
        val letters = t.count { it.isLetter() }
        if (letters == 0) return false
        val cjk = t.count { CJK.containsMatchIn(it.toString()) }
        // 有假名或谚文就不是中文（那是日文/韩文，要翻）。
        val kanaOrHangul = t.count { ch ->
            val u = ch.code
            (u in 0x3040..0x30FF) || (u in 0xAC00..0xD7AF)
        }
        if (kanaOrHangul > 0) return false
        return cjk >= letters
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

    /**
     * 把模型的返回对齐回屏幕上的原文。
     *
     * 两种情况：
     * - 条数一样：直接按位置对，原文一律用屏幕上认出来的那句（模型可能改写了原文，
     *   但我们显示的位置是按屏幕原文算的，对不上就错位了）。
     * - 条数不一样（模型漏了行）：按**原文内容**去匹配，模型自己写的原文大多是从
     *   我们发过去的句子里抄的，normalize 之后能对上。对不上的那些按位置兜底。
     *
     * 实时翻译特别依赖这个：漏一行如果按位置硬对齐，后面所有句子全部错位，
     * 画面上就会出现一句译文贴到另一句原文下面。
     */
    private fun align(items: List<Translator.LinePair>, origin: List<String>): List<Translator.LinePair> {
        if (items.isEmpty()) return emptyList()
        val sameSize = items.size == origin.size
        val out = ArrayList<Translator.LinePair>(items.size)
        if (sameSize) {
            items.forEachIndexed { i, p ->
                val src = origin[i]
                if (p.zh.isNotBlank()) out.add(Translator.LinePair(src, p.zh))
            }
            return out
        }

        // 条数对不上：先按归一化原文找位置。
        val originByKey = HashMap<String, Int>()
        origin.forEachIndexed { i, line ->
            val k = normalizeKey(line)
            if (k.isNotEmpty() && !originByKey.containsKey(k)) originByKey[k] = i
        }
        val used = HashSet<Int>()
        for (p in items) {
            if (p.zh.isBlank()) continue
            val k = normalizeKey(p.src)
            val idx = originByKey[k]
            if (idx != null && !used.contains(idx)) {
                used.add(idx)
                out.add(Translator.LinePair(origin[idx], p.zh))
            }
        }
        // 模型抄不出原文的那些：按出现顺序补到还没用过的位置上。
        var cursor = 0
        for (p in items) {
            if (p.zh.isBlank()) continue
            val k = normalizeKey(p.src)
            if (originByKey.containsKey(k)) continue
            while (cursor < origin.size && used.contains(cursor)) cursor++
            if (cursor >= origin.size) break
            used.add(cursor)
            out.add(Translator.LinePair(origin[cursor], p.zh))
            cursor++
        }
        return out
    }

    /** 归一化原文，用于跨句匹配：抹掉空白、大小写、结尾标点。 */
    private fun normalizeKey(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.trim()) {
            val c = ch.lowercaseChar()
            if (c.isWhitespace()) continue
            if (c == '.' || c == ',' || c == '!' || c == '?') continue
            sb.append(c)
        }
        return sb.toString()
    }
}
