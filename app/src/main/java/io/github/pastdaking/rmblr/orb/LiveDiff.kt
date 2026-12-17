package io.github.pastdaking.rmblr.orb

/**
 * 实时翻译的增量状态机。
 *
 * 实时翻译和"点一下翻一屏"的根本差别在这里：
 *
 * - 点一下翻一屏：每次把全部文字发给模型，模型回什么显示什么。
 * - 实时翻译：屏幕上大部分文字**一直不变**（游戏 HUD、菜单、已翻过的字幕）。
 *   每 1.5 秒重发一遍既慢又烧钱，而且模型会把同一句话翻出好几个不同版本，
 *   译文在原地跳来跳去。
 *
 * 所以这里做三件事：
 * 1. **认行**：把这一帧的每一行文字变成稳定的身份（归一化后的文字）。
 * 2. **判新旧**：跟上一帧比，只有**新出现**或**内容变了**的行才送去翻译。
 * 3. **保缓存**：同一句话的译文一直留着，下次再出现直接用，不重复请求。
 *
 * 纯逻辑，不碰 Android API，方便用 JVM 单测盯住边界。
 */
class LiveDiff {

    /** 一行被识别出来的画面文字。 */
    data class Row(
        val text: String,
        /** 归一化后的键，用于跨帧认同一行。 */
        val key: String,
        /**
         * 这行在屏幕上的像素框。
         *
         * 单测里没有真屏幕，传 null 即可——增量判断只认文字，
         * 位置只是用来把译文贴回原位。
         */
        val rect: android.graphics.Rect?
    )

    /** 已经翻过的行：键 → 译文。 */
    private val translations = HashMap<String, String>()

    /** 上一帧出现的行的键，用来判断"这行是不是新的"。 */
    private var previousKeys: Set<String> = emptySet()

    /** 上一帧的行，键 → 行。用来在原文轻微抖动（OCR 差一个字符）时仍能对上号。 */
    private var previousRows: HashMap<String, Row> = HashMap()

    /** 本轮已经送去翻译、正在等模型回话的键，避免同一轮重复请求。 */
    private val inFlight = HashSet<String>()

    /** 翻失败的行：下一帧允许重试，不然它会永远卡在屏幕上、再也不翻。 */
    private val failedKeys = HashSet<String>()

    /** 每个键已经重试过几次，防止模型一直失败时疯狂发请求。 */
    private val retryCount = HashMap<String, Int>()

    /**
     * 给这一帧的每一行找一个"跨帧稳定"的身份。
     *
     * OCR 两次认出同一句话，结果经常差一两个字符（"Quest" / "Quest."，
     * 或者字母 o 认成 0）。如果每次都当成新内容，同一句话就会被翻第二次，
     * 画面上冒出两条译文。这里用编辑距离把它认回上一帧那一行。
     */
    fun canonicalKeys(rows: List<Row>): List<Row> {
        val out = ArrayList<Row>(rows.size)
        val used = HashSet<String>()
        for (r in rows) {
            if (r.key.isEmpty()) continue
            var key = r.key
            // 在上一帧里找一个几乎一样的行，认成它。
            for ((prevKey, prev) in previousRows) {
                if (used.contains(prevKey)) continue
                if (prevKey == r.key) {
                    key = prevKey
                    break
                }
                if (nearEqual(r.key, prevKey)) {
                    key = prevKey
                    break
                }
            }
            used.add(key)
            out.add(r.copy(key = key))
        }
        return out
    }

    /**
     * 这一帧里，值得送去翻译的新行。
     *
     * @param rows 本帧识别出的所有行（已用 [canonicalKeys] 归一）
     * @return 需要翻译的行；空列表表示这一帧没有新内容
     */
    fun newRows(rows: List<Row>): List<Row> {
        val out = ArrayList<Row>()
        for (r in rows) {
            if (r.key.isEmpty()) continue
            // 已经翻过的不再翻——这是省钱和防止译文抖动的地方。
            if (translations.containsKey(r.key)) continue
            // 正在等回话的也不重复发。
            if (inFlight.contains(r.key)) continue
            // 上一帧就有、而且没翻失败的，不算新内容（OCR 抖动不重发）。
            // 翻失败的那行要放行，不然它会永远卡在屏幕上、再也不翻第二次。
            if (previousKeys.contains(r.key) && !failedKeys.contains(r.key)) continue
            // 失败重试最多三次，免得模型一直失败时每 1 秒多就发一次请求。
            if (failedKeys.contains(r.key) && retryCount.getOrDefault(r.key, 0) >= MAX_RETRY) continue
            out.add(r)
        }
        return out
    }

    /** 记下这一帧，等下一帧来比。 */
    fun commitFrame(rows: List<Row>) {
        previousKeys = rows.map { it.key }.toSet()
        previousRows = HashMap()
        for (r in rows) previousRows[r.key] = r
    }

    /** 标记这些行正在翻译中。 */
    fun markInFlight(rows: List<Row>) {
        for (r in rows) inFlight.add(r.key)
    }

    /** 翻译回来了，记进缓存。 */
    fun putTranslation(row: Row, zh: String) {
        inFlight.remove(row.key)
        if (zh.isNotBlank()) {
            failedKeys.remove(row.key)
            translations[row.key] = zh
        } else {
            // 模型什么都没回，等于没翻成：放回重试队列，下一帧再试一次。
            markFailed(row)
        }
    }

    /** 翻译失败也要把 inFlight 清掉，否则这行再也不会翻。 */
    fun failInFlight(row: Row) {
        inFlight.remove(row.key)
        markFailed(row)
    }

    /** 记一次失败。 */
    private fun markFailed(row: Row) {
        failedKeys.add(row.key)
        retryCount[row.key] = retryCount.getOrDefault(row.key, 0) + 1
    }

    /** 这行的译文（没有就空串）。 */
    fun translationOf(row: Row): String = translations[row.key].orEmpty()

    /** 这一行是不是正在等回话。 */
    fun isInFlight(row: Row): Boolean = inFlight.contains(row.key)

    /**
     * 这一帧里，所有"曾经翻过"的行对应的译文。
     *
     * 实时浮层上显示的每一行都走这里——包括老行。老行的译文直接用缓存，
     * 所以画面上静止的 HUD 不会消失，也不会重新翻。
     */
    fun translationsFor(rows: List<Row>): Map<String, String> {
        val out = HashMap<String, String>()
        for (r in rows) {
            translations[r.key]?.let { out[r.key] = it }
        }
        return out
    }

    /** 清空缓存——切换目标语言或重新开始时用。 */
    fun reset() {
        translations.clear()
        previousKeys = emptySet()
        previousRows.clear()
        inFlight.clear()
        failedKeys.clear()
        retryCount.clear()
    }

    companion object {
        /** 一行最多重试几次。 */
        private const val MAX_RETRY = 3
        /**
         * 归一化：OCR 出来的同一句话，不同帧可能大小写不同、空白不同、
         * 标点不同。全都抹平了再比，才能认出"这是同一行"。
         */
        fun normalize(raw: String): String {
            val sb = StringBuilder(raw.length)
            var lastSpace = true
            for (ch in raw.trim()) {
                val c = ch.lowercaseChar()
                when {
                    c.isWhitespace() -> {
                        if (!lastSpace) {
                            sb.append(' ')
                            lastSpace = true
                        }
                    }
                    // 结尾的句号问号感叹号在字幕里经常忽有忽无，抹掉。
                    c == '.' || c == ',' || c == '!' || c == '?' || c == '…' -> Unit
                    else -> {
                        sb.append(c)
                        lastSpace = false
                    }
                }
            }
            return sb.toString()
        }

        /**
         * 两段文字是不是几乎一样。
         *
         * 用的是词级比较：先按空格切成词，逐个词比。
         * 字幕里多识别出一个词、或者单词末尾多一个标点，都不该算新内容。
         */
        fun nearEqual(a: String, b: String): Boolean {
            if (a == b) return true
            if (a.length < 3 || b.length < 3) return false
            // 一个是另一个的前缀，且已经足够长（>= 6 个字符），当成同一句。
            if (a.length >= 6 && b.length >= 6 && (a.startsWith(b) || b.startsWith(a))) return true
            if (kotlin.math.abs(a.length - b.length) > 12) return false
            return editDistance(a, b) <= 2
        }

        /** 标准编辑距离，带上限提前退出。 */
        private fun editDistance(a: String, b: String): Int {
            val n = a.length
            val m = b.length
            var prev = IntArray(m + 1) { it }
            var cur = IntArray(m + 1)
            for (i in 1..n) {
                cur[0] = i
                for (j in 1..m) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                }
                val tmp = prev
                prev = cur
                cur = tmp
            }
            return prev[m]
        }
    }
}
