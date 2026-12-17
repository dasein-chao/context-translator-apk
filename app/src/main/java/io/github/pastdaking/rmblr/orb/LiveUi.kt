package io.github.pastdaking.rmblr.orb

import android.graphics.Rect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.Good
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.Surface
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextMid

/**
 * 一条实时翻译结果：屏幕原文 + 中文译文 + 它在屏幕上的像素框。
 *
 * 实时模式下 [rect] 一定有——译文要盖回原文所在的位置，不能只堆在屏幕角落。
 */
data class LiveLine(
    val src: String,
    val zh: String,
    val rect: Rect?,
    /** 这一刻还没翻出来，先占位，等模型回话再补。 */
    val pending: Boolean = false
)

/**
 * 实时翻译浮层。
 *
 * 三件事必须同时成立：
 * 1. **不挡操作**：这个窗口带 FLAG_NOT_TOUCHABLE，触摸直接穿到底下的游戏/视频，
 *    所以这里画的东西只是"贴"上去的，不参与任何点击分发。
 * 2. **不遮原文**：译文画在原文行的下面或旁边，位置跟着原文的像素框走，
 *    看不懂的地方还能对照英文。
 * 3. **不刷屏**：同一句话只翻一次，重复出现的行直接用缓存，不重复请求模型。
 */
@Composable
fun LiveOverlay(
    working: Boolean,
    stage: String,
    lines: List<LiveLine>,
    error: String?,
    notice: String?,
    density: Float,
    screenW: Int,
    screenH: Int,
    /** 译文条最大宽度占比，太长会盖住半个屏幕。 */
    maxWidthRatio: Float = 0.62f,
    onCopyLine: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val labelShape = CutCornerShape(topStart = 5.dp, bottomEnd = 5.dp)
    val dp2px = density

    Box(modifier = modifier.fillMaxSize()) {
        lines.forEachIndexed { i, item ->
            val r = item.rect
            if (r != null && r.width() > 0 && r.height() > 0) {
                val sw = screenW / dp2px
                val sh = screenH / dp2px
                // 译文条按原文框的宽度铺，但不超过屏幕的 maxWidthRatio。
                val originW = r.width() / dp2px
                val maxW = (originW * 1.25f).coerceAtMost(sw * maxWidthRatio).coerceAtLeast(64f)
                // 放在原文正下方；下面放不下就翻到上面去，绝不盖住原文本身。
                val below = r.bottom / dp2px
                val estimatedH = 20f
                val y = if (below + estimatedH < sh - 4f) below + 1f else (r.top / dp2px - estimatedH).coerceAtLeast(2f)
                val x = (r.left / dp2px).coerceIn(2f, (sw - maxW - 2f).coerceAtLeast(2f))
                val font = ((r.height() / dp2px) * 0.78f).coerceIn(12f, 20f)

                Column(
                    modifier = Modifier
                        .offset(x = x.dp, y = y.dp)
                        .widthIn(max = maxW.dp)
                        .clip(labelShape)
                        .background(Color(0xE60E0E10))
                        .border(1.dp, if (item.pending) Line else Accent.copy(alpha = 0.9f), labelShape)
                        .clickable { onCopyLine(i) }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    if (item.zh.isBlank()) {
                        Text(
                            text = "翻译中…",
                            color = TextMid,
                            fontSize = font.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Text(
                            text = item.zh,
                            color = Color.White,
                            fontSize = font.sp,
                            lineHeight = (font * 1.25f).sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 处理中 / 出错 / 提示：只在屏幕中央浮一小块，不遮画面。
        if (working || error != null || notice != null) {
            val pulse = rememberInfiniteTransition(label = "live_pulse")
            val a by pulse.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                label = "live_alpha"
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp)
                    .clip(labelShape)
                    .background(Color(0xF00E0E10))
                    .border(1.dp, Accent, labelShape)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {}
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (working) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(13.dp)
                                .background(Accent.copy(alpha = a))
                        )
                        Box(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = when {
                            working -> stage.ifBlank { "实时翻译中…" }
                            error != null -> error
                            else -> notice.orEmpty()
                        },
                        color = if (error != null) Good else TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

/**
 * 实时翻译的控制条：只有「暂停/继续」和「关闭」两个按钮，贴在屏幕顶部，
 * 永远可点（这是唯一一个能接收触摸的实时翻译部件），其余部分全部穿透。
 */
@Composable
fun LiveControlBar(
    running: Boolean,
    lineCount: Int,
    onToggle: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(shape)
            .background(Color(0xE60E0E10))
            .border(1.dp, Accent.copy(alpha = 0.75f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(12.dp)
                .background(if (running) Accent else TextMid)
        )
        Box(modifier = Modifier.width(8.dp))
        Text(
            text = if (running) "实时中 · $lineCount 行" else "已暂停 · $lineCount 行",
            color = TextHigh,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Box(modifier = Modifier.width(12.dp))
        Text(
            text = if (running) "暂停" else "继续",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(CutCornerShape(6.dp))
                .clickable { onToggle() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
        Box(modifier = Modifier.width(6.dp))
        Text(
            text = "关闭",
            color = TextMid,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(CutCornerShape(6.dp))
                .clickable { onClose() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * 开始实时翻译前的确认页：告诉用户接下来会发生什么、需要多久、怎么停。
 *
 * 实时翻译会持续占用无障碍截屏能力，所以必须说清楚：
 * - 点开始后先缓冲几秒（等画面稳定）
 * - 之后每 ~1.5 秒扫一次，只翻新出现的文字
 * - 译文贴在原文下面，点一下复制
 * - 浮层不接收触摸，游戏照常操作
 */
@Composable
fun LiveStartSheet(
    intervalSeconds: Int,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xC0000000))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss
            )
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .clip(CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp))
                .background(Surface)
                .border(1.dp, Accent, CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
                .padding(18.dp)
        ) {
            Text(
                text = "实时翻译",
                color = TextHigh,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Box(modifier = Modifier.height(6.dp))
            Text(
                text = "开始后先等 3 秒缓冲，然后每 $intervalSeconds 秒扫一次屏幕，" +
                    "只把新出现的文字翻成中文，译文贴在原文下面。",
                color = TextMid,
                fontSize = 12.sp
            )
            Box(modifier = Modifier.height(10.dp))
            Text(
                text = "· 译文浮层不接收触摸，游戏和视频照常操作\n" +
                    "· 点译文可以复制中文\n" +
                    "· 顶部小条可以随时暂停或关闭\n" +
                    "· 图片只在本机识别，只把文字发给翻译模型",
                color = TextMid,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Box(modifier = Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "取消",
                    color = TextMid,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(CutCornerShape(8.dp))
                        .clickable { onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                )
                Box(modifier = Modifier.weight(1f))
                Text(
                    text = "开始",
                    color = Color(0xFF0E0E10),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CutCornerShape(8.dp))
                        .background(Accent)
                        .clickable { onStart() }
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                )
            }
        }
    }
}

/**
 * 实时翻译面板（首页用）：选间隔、开/关、当前状态。
 */
@Composable
fun LiveStatusPanel(
    running: Boolean,
    intervalSeconds: Int,
    lineCount: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp))
            .background(Raised)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (running) "实时翻译进行中" else "实时翻译",
                color = TextHigh,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (running) "关闭" else "开始",
                color = if (running) TextMid else Color(0xFF0E0E10),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(CutCornerShape(6.dp))
                    .background(if (running) Raised else Accent)
                    .clickable { if (running) onStop() else onStart() }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        Box(modifier = Modifier.height(6.dp))
        Text(
            text = if (running) {
                "已译 $lineCount 行 · 每 $intervalSeconds 秒扫一次 · 浮层不挡操作"
            } else {
                "每 $intervalSeconds 秒扫一次屏幕，只翻新出现的文字；译文贴在原文下面，不挡你操作。"
            },
            color = TextMid,
            fontSize = 12.sp
        )
    }
}
