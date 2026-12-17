package io.github.pastdaking.rmblr.orb

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 本机离线 OCR（ML Kit 拉丁字母模型，随 APK 打包，不走 Google Play 服务、不联网）。
 *
 * 只认英文/拉丁字母行——游戏画面、视频字幕、截图里的英文都能读；
 * 图片只在本机转成文字，发给翻译模型的只有识别出来的文字。
 * 每行带它在屏幕上的位置（像素），浮层翻译直接盖回原位，不把画面挤走。
 */
object ScreenOcr {

    /** 一行识别结果 + 它在屏幕上的像素框。 */
    data class Line(val text: String, val rect: Rect)

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** 识别 [bitmap] 里的文字，按行返回（可能包含数字行/重复行，由 GameText.clean 过滤）。 */
    suspend fun readLines(bitmap: Bitmap): Result<List<Line>> = suspendCancellableCoroutine { cont ->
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
