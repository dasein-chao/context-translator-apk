package io.github.pastdaking.rmblr.orb

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 画面文字用的语种。
 *
 * 英文最多，所以拉丁排在最前面——拉丁那个模型最轻最快，覆盖英语、法语、
 * 德语、西班牙语、俄语等所有用拉丁字母写的语言。
 *
 * 日文、韩文、中文各有自己的模型：它们能认自己的文字，也能顺带认拉丁字母，
 * 但对英文的准确率不如专门的拉丁模型，所以认得出英文时优先用拉丁。
 */
enum class OcrScript(val label: String) {
    LATIN("英文等拉丁语言（英/法/德/西/俄…）"),
    JAPANESE("日文"),
    KOREAN("韩文"),
    CHINESE("中文"),
    AUTO("自动判断（推荐）")
}

/**
 * 本机离线 OCR（ML Kit 模型随 APK 打包，不走 Google Play 服务、不联网）。
 *
 * 图片只在本机转成文字，发给翻译模型的只有识别出来的文字本身。
 * 每行带它在屏幕上的位置（像素），浮层翻译直接盖回原位，不把画面挤走。
 */
object ScreenOcr {

    /** 一行识别结果 + 它在屏幕上的像素框。 */
    data class Line(val text: String, val rect: Rect)

    /**
     * 一块识别结果 + 它在屏幕上的像素框。
     *
     * 块比行粗：一段话、一个气泡通常是一块。以前按行拼，一句英文会被切成
     * "A lot of people my / age around / here stay / up late..." 这种碎片，
     * 拼回去给模型看就是一堆断句。现在按块给，一块就是一条完整的话。
     */
    data class Block(val text: String, val rect: Rect)

    private val latin: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val japanese: TextRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }
    private val korean: TextRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }
    private val chinese: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private fun recognizerFor(script: OcrScript): TextRecognizer = when (script) {
        OcrScript.LATIN, OcrScript.AUTO -> latin
        OcrScript.JAPANESE -> japanese
        OcrScript.KOREAN -> korean
        OcrScript.CHINESE -> chinese
    }

    /** 识别 [bitmap] 里的文字，按行返回（可能包含数字行/重复行，由 GameText.clean 过滤）。 */
    suspend fun readLines(bitmap: Bitmap): Result<List<Line>> = readLines(bitmap, OcrScript.AUTO)

    /** 用指定语种识别。 */
    suspend fun readLines(bitmap: Bitmap, script: OcrScript): Result<List<Line>> {
        val recognizer = recognizerFor(script)
        return suspendCancellableCoroutine { cont ->
            val image = try {
                InputImage.fromBitmap(bitmap, 0)
            } catch (e: Throwable) {
                if (cont.isActive) cont.resume(Result.failure(e))
                return@suspendCancellableCoroutine
            }
            runCatching { recognizer.process(image) }
                .onSuccess { task ->
                    task.addOnSuccessListener { text ->
                        val lines = ArrayList<Line>()
                        for (block in text.textBlocks) {
                            for (line in block.lines) {
                                val r = line.boundingBox ?: Rect()
                                lines.add(Line(line.text, r))
                            }
                        }
                        if (cont.isActive) cont.resume(Result.success(lines))
                    }
                    task.addOnFailureListener { e ->
                        if (cont.isActive) cont.resume(Result.failure(e))
                    }
                }
                .onFailure { e ->
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
        }
    }

    /**
     * 按"块"识别：一块 = 一段完整的话。
     *
     * 聊天界面上一条消息通常就是一块。给用户挑的时候，一块就是一条，不用把断成碎片的
     * 句子再拼回去——以前按行拼，一句英文会被切成
     * "A lot of people my / age around / here stay / up late..." 这种碎片。
     */
    suspend fun readBlocks(bitmap: Bitmap, script: OcrScript): Result<List<Block>> {
        val recognizer = recognizerFor(script)
        return suspendCancellableCoroutine { cont ->
            val image = try {
                InputImage.fromBitmap(bitmap, 0)
            } catch (e: Throwable) {
                if (cont.isActive) cont.resume(Result.failure(e))
                return@suspendCancellableCoroutine
            }
            runCatching { recognizer.process(image) }
                .onSuccess { task ->
                    task.addOnSuccessListener { text ->
                        val blocks = ArrayList<Block>()
                        for (block in text.textBlocks) {
                            val t = block.text.trim()
                            if (t.isEmpty()) continue
                            // 块的框取它所有行的并集。
                            var l = Int.MAX_VALUE
                            var t0 = Int.MAX_VALUE
                            var r = Int.MIN_VALUE
                            var b = Int.MIN_VALUE
                            for (line in block.lines) {
                                val br = line.boundingBox ?: continue
                                if (br.left < l) l = br.left
                                if (br.top < t0) t0 = br.top
                                if (br.right > r) r = br.right
                                if (br.bottom > b) b = br.bottom
                            }
                            if (l == Int.MAX_VALUE) continue
                            blocks.add(Block(t, Rect(l, t0, r, b)))
                        }
                        if (cont.isActive) cont.resume(Result.success(blocks))
                    }
                    task.addOnFailureListener { e ->
                        if (cont.isActive) cont.resume(Result.failure(e))
                    }
                }
                .onFailure { e ->
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
        }
    }

    /**
     * 自动判断：先试拉丁（英文游戏最常见、最快），认不出东西再试日/韩/中。
     *
     * 认出来之后记住用的哪个语种，下次直接用它，不再一帧跑四遍。
     * 记错了也不要紧：下一帧如果这个语种认不出东西，会自动回退到其它语种。
     */
    class AutoDetector {

        /** 上一次成功用上的语种。AUTO 模式下优先试它。 */
        @Volatile
        var locked: OcrScript? = null

        private val lock = Any()

        suspend fun read(bitmap: Bitmap): Result<List<Line>> {
            val preferred = locked
            if (preferred != null && preferred != OcrScript.AUTO) {
                val first = readLines(bitmap, preferred)
                val lines = first.getOrNull()
                if (!lines.isNullOrEmpty() && hasRealText(lines)) {
                    return Result.success(lines)
                }
                // 这个语种认不出来了，换回自动找。
                synchronized(lock) { locked = null }
            }

            // 拉丁优先：英文最多，而且这个模型最快。
            val latinResult = readLines(bitmap, OcrScript.LATIN)
            val latinLines = latinResult.getOrNull()
            if (!latinLines.isNullOrEmpty() && hasRealText(latinLines)) {
                synchronized(lock) { locked = OcrScript.LATIN }
                return Result.success(latinLines)
            }

            for (script in listOf(OcrScript.JAPANESE, OcrScript.KOREAN, OcrScript.CHINESE)) {
                val r = readLines(bitmap, script)
                val lines = r.getOrNull()
                if (!lines.isNullOrEmpty() && hasRealText(lines)) {
                    synchronized(lock) { locked = script }
                    return Result.success(lines)
                }
            }

            // 什么都没认出来：把拉丁的结果交出去（可能只有数字，也算一次有效扫描）。
            return latinResult
        }

        /**
         * 按块读，语种判断跟 [read] 一样（记住上次成功用的语种）。
         */
        suspend fun readBlocks(bitmap: Bitmap): Result<List<Block>> {
            val preferred = locked
            if (preferred != null && preferred != OcrScript.AUTO) {
                val first = readBlocks(bitmap, preferred)
                val blocks = first.getOrNull()
                if (!blocks.isNullOrEmpty() && hasRealText(blocks.map { Line(it.text, it.rect) })) {
                    return Result.success(blocks)
                }
                synchronized(lock) { locked = null }
            }

            val latinResult = readBlocks(bitmap, OcrScript.LATIN)
            val latinBlocks = latinResult.getOrNull()
            if (!latinBlocks.isNullOrEmpty() && hasRealText(latinBlocks.map { Line(it.text, it.rect) })) {
                synchronized(lock) { locked = OcrScript.LATIN }
                return Result.success(latinBlocks)
            }

            for (script in listOf(OcrScript.JAPANESE, OcrScript.KOREAN, OcrScript.CHINESE)) {
                val r = readBlocks(bitmap, script)
                val blocks = r.getOrNull()
                if (!blocks.isNullOrEmpty() && hasRealText(blocks.map { Line(it.text, it.rect) })) {
                    synchronized(lock) { locked = script }
                    return Result.success(blocks)
                }
            }
            return latinResult
        }

        fun reset() {
            synchronized(lock) { locked = null }
        }
    }

    /** 判断这些行里有没有"值得翻译"的文字（不是纯数字/符号）。 */
    private fun hasRealText(lines: List<Line>): Boolean {
        for (l in lines) {
            val t = l.text.trim()
            if (t.length < 2) continue
            if (t.count { it.isLetter() } >= 2) return true
        }
        return false
    }
}
