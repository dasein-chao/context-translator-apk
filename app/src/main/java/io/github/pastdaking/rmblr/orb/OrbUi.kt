package io.github.pastdaking.rmblr.orb

import android.graphics.Rect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pastdaking.rmblr.ai.Translator
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.Alert
import io.github.pastdaking.rmblr.ui.theme.Good
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.Scrim
import io.github.pastdaking.rmblr.ui.theme.OnAccent
import io.github.pastdaking.rmblr.ui.theme.Surface
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextMid

val ORB_SIZE: Dp = 52.dp

/**
 * The RMBLR mark: five bars rising to the middle, the shape of a spoken phrase.
 *
 * Used instead of a microphone glyph everywhere. A mic says "recording"; this says which
 * app you are looking at, and it is the same shape as the launcher icon.
 */
@Composable
fun WaveMark(
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    level: Float = 0f
) {
    Canvas(modifier = modifier.size(size)) {
        val bars = 5
        val gap = this.size.width / (bars * 2.2f)
        val barWidth = gap
        val heights = listOf(0.34f, 0.66f, 1f, 0.72f, 0.42f)
        for (i in 0 until bars) {
            val grow = 1f + level.coerceIn(0f, 1f) * (if (i == 2) 0.15f else 0.3f)
            val h = (this.size.height * heights[i] * grow).coerceAtMost(this.size.height)
            val x = gap * 0.6f + i * (barWidth + gap)
            drawLine(
                color = tint,
                start = Offset(x, this.size.height / 2 - h / 2),
                end = Offset(x, this.size.height / 2 + h / 2),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

/** How small the orb gets once it has been ignored for a while. */
private const val IDLE_SCALE = 0.72f

/**
 * The orb itself.
 *
 * Solid at every phase by default, because a control you cannot see is a control you
 * cannot hit — the half-transparent version was unusable on a light background, and that
 * is why [opacity] is a choice the owner makes rather than something the app decides.
 *
 * [faded] is the separate, temporary version of the same idea: it has been ignored for a
 * while, so it gets out of the way until it is touched. It only ever scales what is
 * drawn, never the window, so the thing stays exactly as easy to hit while it is small.
 */
@Composable
fun Orb(
    phase: OrbPhase,
    amplitude: Float,
    modifier: Modifier = Modifier,
    size: Dp = ORB_SIZE,
    /** Show the globe instead of the wave: a tap will translate, not dictate. */
    translate: Boolean = false,
    /** How solid it is at rest. 1f is the original, opaque orb. */
    opacity: Float = 1f,
    /** True once it has sat unused long enough to shrink back out of the way. */
    faded: Boolean = false,
    /** What it fades down to. Ignored unless [faded]. */
    idleOpacity: Float = 1f
) {
    val ring by animateFloatAsState(
        targetValue = if (phase == OrbPhase.RECORDING) 1f + amplitude.coerceIn(0f, 1f) * 0.35f else 1f,
        animationSpec = tween(90),
        label = "orb_ring"
    )

    // Slow out, quick back. Fading away should be something you half-notice; coming back
    // has to feel like it answered you, so it is over before you have finished tapping.
    val targetAlpha = (if (faded) minOf(opacity, idleOpacity) else opacity).coerceIn(0f, 1f)
    val orbAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(if (faded) 600 else 140),
        label = "orb_alpha"
    )
    val orbScale by animateFloatAsState(
        targetValue = if (faded) IDLE_SCALE else 1f,
        animationSpec = tween(if (faded) 600 else 140),
        label = "orb_scale"
    )

    val body = when (phase) {
        OrbPhase.RECORDING -> Alert
        OrbPhase.WORKING -> Accent
        OrbPhase.DONE -> Good
        OrbPhase.FAILED -> Alert
        else -> Surface
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                alpha = orbAlpha
                scaleX = orbScale
                scaleY = orbScale
            }
    ) {
        if (phase == OrbPhase.RECORDING) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(color = Alert.copy(alpha = 0.22f), radius = (this.size.minDimension / 2f) * ring)
            }
        }

        val orbShape = CutCornerShape(size * 0.2f)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size * 0.84f)
                .clip(orbShape)
                .background(body)
                .border(1.5.dp, if (phase == OrbPhase.IDLE) Accent else body, orbShape)
        ) {
            when (phase) {
                OrbPhase.WORKING -> WorkingRing(size)
                OrbPhase.RECORDING -> WaveMark(
                    size = size * 0.46f,
                    tint = OnAccent,
                    level = amplitude
                )
                else -> if (translate) {
                    // The 文A glyph, which is what every translate button on a phone
                    // looks like. A globe means "the internet", not "translate this".
                    Icon(
                        imageVector = Icons.Default.Translate,
                        contentDescription = "翻译你复制的/屏幕上的消息",
                        tint = if (phase == OrbPhase.DONE) OnAccent else if (phase == OrbPhase.IDLE) Accent else TextHigh,
                        modifier = Modifier.size(size * 0.5f)
                    )
                } else {
                    WaveMark(
                        size = size * 0.46f,
                        tint = if (phase == OrbPhase.DONE) OnAccent else TextHigh,
                        level = amplitude
                    )
                }
            }
        }
    }
}

/**
 * The working indicator.
 *
 * It used to be a bare arc with no animation at all, which read as frozen at exactly the
 * moment you most need to know something is happening. It turns now, and the gap sweeps,
 * so a slow request looks slow rather than broken.
 */
@Composable
private fun WorkingRing(size: Dp = ORB_SIZE) {
    val spin = rememberInfiniteTransition(label = "orb_working")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_working_angle"
    )
    val sweep by spin.animateFloat(
        initialValue = 40f,
        targetValue = 260f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_working_sweep"
    )

    Canvas(modifier = Modifier.size(size * 0.46f)) {
        drawArc(
            color = OnAccent,
            startAngle = angle,
            sweepAngle = sweep,
            useCenter = false,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

/**
 * The action fan.
 *
 * The old layout put one chip in each compass direction, which breaks the moment the orb
 * is parked against an edge: the chip on that side runs off screen and the option becomes
 * unreachable. This opens as a half circle pointing INTO the screen, so every option is
 * on screen no matter which edge the orb lives on, and it scales past four without
 * running out of directions.
 *
 * Selection is by angle rather than by quadrant: slide toward the one you want.
 */
@Composable
fun OrbFan(
    centre: DpOffset,
    items: List<String>,
    highlighted: Int,
    openRight: Boolean,
    modifier: Modifier = Modifier
) {
    val radius = 116.dp
    val chipWidth = 128.dp
    val chipHeight = 34.dp
    val margin = 8.dp

    // Always a dark wash, whatever the theme — see [Scrim].
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Scrim.copy(alpha = 0.42f))) {
        val maxX = maxWidth - chipWidth - margin
        val maxY = maxHeight - chipHeight - margin

        items.forEachIndexed { index, preset ->
            val angle = fanAngleDegrees(index, items.size, openRight)
            val radians = Math.toRadians(angle.toDouble())
            val dx = (radius.value * kotlin.math.cos(radians)).dp
            val dy = (radius.value * kotlin.math.sin(radians)).dp

            // The arc points away from the parked edge, but a chip centred near the orb's own
            // x still hangs off the screen. Clamping keeps every label fully readable, which
            // matters more than the chip sitting exactly on the arc.
            val x = (centre.x + dx - chipWidth / 2).coerceIn(margin, maxOf(margin, maxX))
            val y = (centre.y + dy - chipHeight / 2).coerceIn(margin, maxOf(margin, maxY))

            ActionChip(
                label = preset,
                active = highlighted == index,
                modifier = Modifier
                    .width(chipWidth)
                    .height(chipHeight)
                    .offset(x = x, y = y)
            )
        }
    }
}

/**
 * Where item [index] sits on the arc, in degrees, 0 pointing right and growing clockwise
 * to match screen coordinates. The fan always points away from the edge the orb is on.
 */
fun fanAngleDegrees(index: Int, count: Int, openRight: Boolean): Float {
    val spread = 150f
    val step = if (count <= 1) 0f else spread / (count - 1)
    val offset = -spread / 2f + step * index
    return if (openRight) offset else 180f - offset
}

@Composable
private fun ActionChip(label: String, active: Boolean, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(CutCornerShape(17.dp))
            .background(if (active) Accent else Surface)
    ) {
        Text(
            text = label,
            color = if (active) OnAccent else TextMid,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}

/** A one line note that fades in beside the orb: what it did, or why it could not. */
@Composable
fun OrbToast(text: String, tint: Color = TextHigh, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CutCornerShape(10.dp))
            .background(Surface)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(text = text, color = tint, fontSize = 12.sp, maxLines = 2)
    }
}

/**
 * The translation bubble.
 *
 * Deliberately a card floating over a scrim: it has to sit still, be scrollable, and
 * let you take the text with you. Tapping outside does NOT dismiss it — the scrim only
 * swallows the touch, because one stray tap used to throw away everything and force
 * the whole read-and-generate flow to start over. Closing is the explicit "关闭" button.
 */
@Composable
fun TranslationBubble(
    text: String?,
    replies: List<Translator.Reply>,
    notice: String?,
    error: String?,
    working: Boolean,
    onPick: (Translator.Reply) -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
    intentText: String = "",
    personName: String = "",
    hasExtra: Boolean = false,
    readText: String = "",
    translation: String = "",
    breakdown: List<Translator.Gloss> = emptyList(),
    source: String = "",
    /** 来源标题。留空就用默认那套（剪贴板/读屏）；用户自己在选择器里挑过就写明"你选的内容"。 */
    sourceLabel: String = "",
    fromScreen: Boolean = true,
    fromOcr: Boolean = false,
    people: List<Pair<String, String>> = emptyList(),
    showPersonPicker: Boolean = false,
    onOpenPersonPicker: () -> Unit = {},
    onPickPerson: (String) -> Unit = {},
    onNewPerson: () -> Unit = {},
    onClosePersonPicker: () -> Unit = {},
    favs: List<String> = emptyList(),
    drafts: List<Triple<String, String, Long>> = emptyList(),
    onFav: (Translator.Reply) -> Unit = {},
    onDraft: (Translator.Reply) -> Unit = {},
    onPickDraft: (Int) -> Unit = {},
    onRemoveDraft: (Int) -> Unit = {},
    /** 重新挑内容：回到选择器面板。 */
    onRepick: () -> Unit = {},
    /** 读屏幕上的消息：回到选择器，并顺手把屏幕上的内容读进来。 */
    onReadScreen: () -> Unit = {},
    onEditIntent: () -> Unit = {},
    onRegenerate: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showDrafts by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Scrim.copy(alpha = 0.58f))
            // 空白处只吞掉触摸，绝不关闭：手一滑就退出去、要重新来的代价太大
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = {}
            )
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                // 卡片不能高过屏幕的 86%：内容再多也得留在屏幕里。
                // 以前没有这个限制，回复卡一多就把底下的操作条顶到屏幕外面——
                // 「关闭」够不着，等于把人关在气泡里出不来，只能去关无障碍权限。
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.86f).dp)
                .clip(CutCornerShape(18.dp))
                .background(Surface)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}   // swallow taps on the card itself
                )
                .padding(16.dp)
        ) {
            // 顶部一行：左边是对象条，右边是永远在的关闭按钮。
            // 关闭按钮必须常驻——它是"出不去"的最后一道保险。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                PersonBar(
                    current = personName,
                    onClick = onOpenPersonPicker,
                    modifier = Modifier.weight(1f)
                )
                Box(modifier = Modifier.width(8.dp))
                BubbleCloseButton(onDismiss)
            }
            Box(modifier = Modifier.height(8.dp))

            // 标题行：读屏失败时要说清现在是"什么都没读到"，不能还显示"地道回复"。
            val screenFailed = source.isBlank() && notice != null && error == null && !working
            Text(
                text = when {
                    error != null -> "没连上"
                    screenFailed -> "没读到屏幕上的消息"
                    replies.isNotEmpty() -> "点一条，直接填进输入框" + (if (personName.isNotBlank()) " · 语境：$personName" else "")
                    // 加载提示正文区已经有一处了，标题栏不再重复一遍。
                    working -> "正在处理…"
                    else -> "地道回复"
                },
                color = if (error != null || screenFailed) Alert else TextMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )

            // 中间这一大块自己会滚。内容（来源、译文、回复卡、草稿）可能很长，
            // 让它滚动、让底下的操作条固定在卡片底部，"关闭"才永远够得着。
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
            if (source.isNotBlank() && error == null) {
                Box(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        // 来源必须写清楚：读屏来的还是剪贴板来的、还是用户自己勾的。
                        // 用户上次看到"对方：…"却不知道那是剪贴板里的旧内容，
                        // 这就是"识屏是个幌子"的由来。
                        Text(
                            text = if (sourceLabel.isNotBlank()) sourceLabel else when {
                                !fromScreen -> "对方（剪贴板）："
                                // 图像识别来的也说清楚：用户要知道这文字是怎么来的。
                                fromOcr -> "对方（读屏·看图识别）："
                                else -> "对方（读屏）："
                            },
                            color = TextMid,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = source.replace("\n", " / "),
                            color = TextMid,
                            fontSize = 11.sp,
                            maxLines = 4
                        )
                    }
                    Box(modifier = Modifier.width(8.dp))
                    Text(
                        text = "重新选内容",
                        color = Accent,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(CutCornerShape(8.dp))
                            .clickable { onRepick() }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            // 没读到内容时，明确给出「重新选内容」——由用户点，不自动换来源。
            if (screenFailed) {
                Box(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "重新选内容",
                        color = Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CutCornerShape(10.dp))
                            .clickable { onRepick() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    Text(
                        text = "读屏幕上的消息",
                        color = TextMid,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(CutCornerShape(10.dp))
                            .clickable { onReadScreen() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            Box(modifier = Modifier.height(8.dp))

            if (error == null && (working || replies.isNotEmpty())) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CutCornerShape(10.dp))
                        .background(Raised)
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = when {
                            intentText.isBlank() && !hasExtra -> "＋ 我想表达的意思 / 补充上下文（点此填写）"
                            intentText.isBlank() -> "已补充上下文/草稿（点此修改）"
                            else -> "意图：$intentText" + (if (hasExtra) " · 已补充" else "")
                        },
                        color = if (intentText.isBlank() && !hasExtra) TextMid else TextHigh,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CutCornerShape(8.dp))
                            .clickable { onEditIntent() }
                            .padding(vertical = 8.dp)
                    )
                    Text(
                        text = "按此重生成",
                        color = Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CutCornerShape(8.dp))
                            .clickable { onRegenerate() }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                }
                Box(modifier = Modifier.height(8.dp))
            }

            when {
                showDrafts -> Column(
                    // 滚动由外层统一管：两层竖向滚动套在一起会互相抢手势。
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("草稿箱（${drafts.size}）", color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(
                            "返回回复",
                            color = Accent,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(CutCornerShape(8.dp))
                                .clickable { showDrafts = false }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    if (drafts.isEmpty()) {
                        Box(modifier = Modifier.height(8.dp))
                        Text("草稿箱是空的。在回复卡上点「＋ 草稿」攒起来，下次直接点「填入输入框」。", color = TextMid, fontSize = 12.sp)
                    }
                    drafts.forEachIndexed { i, d ->
                        Box(modifier = Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CutCornerShape(10.dp))
                                .background(Raised)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text("${i + 1}. ${d.first}", color = TextHigh, fontSize = 14.sp)
                            if (d.second.isNotBlank()) Text(d.second, color = TextMid, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "填入输入框",
                                    color = Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(CutCornerShape(8.dp))
                                        .clickable { onPickDraft(i) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                                Box(modifier = Modifier.width(6.dp))
                                Text(
                                    "删除",
                                    color = Alert,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(CutCornerShape(8.dp))
                                        .clickable { onRemoveDraft(i) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                working -> Text("正在翻译并理解…", color = TextMid, fontSize = 15.sp)
                error != null -> Text(error, color = TextHigh, fontSize = 15.sp)
                replies.isNotEmpty() || translation.isNotBlank() || breakdown.isNotEmpty() -> Column(
                    // 滚动交给外层统一管：这里再套一层竖向滚动，两层会互相抢手势。
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (translation.isNotBlank()) {
                        Text("翻译", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Box(modifier = Modifier.height(3.dp))
                        Text(translation, color = TextHigh, fontSize = 15.sp)
                        Box(modifier = Modifier.height(8.dp))
                    }
                    if (breakdown.isNotEmpty()) {
                        Text("重点词句解读", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Box(modifier = Modifier.height(3.dp))
                        breakdown.forEach { g ->
                            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                                Text(
                                    "· " + listOf(g.phrase, g.meaning).filter { it.isNotBlank() }.joinToString("："),
                                    color = TextHigh,
                                    fontSize = 13.sp
                                )
                                if (g.note.isNotBlank()) Text("  ${g.note}", color = TextMid, fontSize = 12.sp)
                            }
                        }
                        Box(modifier = Modifier.height(4.dp))
                    }
                    if (readText.isNotBlank()) {
                        Text("潜台词：$readText", color = TextMid, fontSize = 12.sp)
                        if (replies.isNotEmpty()) Box(modifier = Modifier.height(8.dp))
                    }
                    replies.forEachIndexed { i, r ->
                        if (i > 0) Box(modifier = Modifier.height(10.dp))
                        ReplyCard(
                            r, onPick, onFav, onDraft,
                            faved = favs.contains(r.en.trim()),
                            drafted = drafts.any { it.first == r.en.trim() }
                        )
                    }
                }
                else -> Text(
                    text = text.orEmpty(),
                    color = TextHigh,
                    fontSize = 16.sp
                )
            }
            }   // 可滚动内容区到此结束

            if (!working && notice != null) {
                Box(modifier = Modifier.height(8.dp))
                Text(notice, color = Good, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }

            if (!working && error == null) {
                Box(modifier = Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BubbleAction(if (showDrafts) "返回回复" else "草稿箱 (${drafts.size})") {
                        showDrafts = !showDrafts
                    }
                    Box(modifier = Modifier.weight(1f))
                    if (!text.isNullOrBlank() || replies.isNotEmpty()) {
                        BubbleAction("复制全文", onCopy)
                        Box(modifier = Modifier.width(4.dp))
                    }
                    BubbleAction("关闭", onDismiss)
                }
            }
        }

        // 对象选择层盖在气泡上面：切对象是常用的即时操作，不该把人带去别的页面。
        if (showPersonPicker) {
            PersonPicker(
                people = people,
                current = personName,
                onPick = onPickPerson,
                onNew = onNewPerson,
                onClose = onClosePersonPicker
            )
        }
    }
}

/**
 * 选内容面板：把读到的东西摆出来，用户勾哪几条就翻哪几条。
 *
 * 为什么不让应用自己挑：对方一次经常发好几条，而"哪几条是这一轮该翻的"只有用户
 * 知道。以前应用自作主张地挑，挑错的时候用户看到的是完全对不上的译文（引用块里的
 * 旧话、自己刚发的那条、标题栏全混在一起），还不如把原文摆出来让他点。
 *
 * 两组来源：
 * - 剪贴板：微信里长按多选复制，剪贴板里会躺着好几条。以前只取最近那一条，
 *   对方说了三句就只翻一句。
 * - 屏幕上的消息：认出来的是什么就是什么，标清楚是谁说的，勾不勾由用户定。
 *
 * 勾选状态按文本记（不是按序号）：候选列表会随着"再读一次屏"增删，序号会漂。
 */
@Composable
fun ContentPickerPanel(
    candidates: List<Candidate>,
    checked: Set<String>,
    notice: String?,
    loading: Boolean,
    onToggle: (String) -> Unit,
    onSetAll: (Boolean) -> Unit,
    onAddScreen: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onGame: () -> Unit = {},
    onLive: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val clip = candidates.filter { it.tag == ContentPicker.TAG_CLIPBOARD }
    val screen = candidates.filter { it.tag != ContentPicker.TAG_CLIPBOARD }

    // 面板贴在屏幕**下半部分**，上面留出聊天窗口。
    //
    // 以前是居中大卡片 + 全屏黑幕：用户要判断"屏幕上那几条是要翻的"，却什么也看不见，
    // 只能凭面板里那几行字猜。挑内容这件事，看一眼原对话是基本功。
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxSize()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = {}
            )
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .fillMaxWidth()
                // 卡片最多占屏幕 72%，剩下 28% 留给聊天窗口。
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp)
                .clip(CutCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Surface)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
                .padding(16.dp)
        ) {
            // 顶部：标题 + 永远在的关闭按钮。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "选要翻译的内容",
                        color = TextHigh,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "对方一次可能发好几条，勾上要翻的那几条",
                        color = TextMid,
                        fontSize = 12.sp
                    )
                }
                Box(modifier = Modifier.width(8.dp))
                BubbleCloseButton(onDismiss)
            }
            // 字幕/实时翻译是另外两种模式，挂在标题下面当小链接，不抢主按钮的位置。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "译画面字幕：",
                    color = TextMid,
                    fontSize = 11.sp
                )
                PickerSmallAction("游戏 / 视频", onGame)
                PickerSmallAction("实时", onLive)
            }
            Box(modifier = Modifier.height(6.dp))

            // 中间：可滚动的候选清单。
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                if (loading) {
                    Text("正在读…", color = TextMid, fontSize = 13.sp)
                    Box(modifier = Modifier.height(8.dp))
                }
                if (notice != null && notice.isNotBlank()) {
                    Text(notice, color = Good, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Box(modifier = Modifier.height(8.dp))
                }
                if (clip.isNotEmpty()) {
                    PickerSectionTitle("剪贴板里的（最上面是刚复制的，往下都是以前复制过的）")
                    clip.forEach { c -> CandidateRow(c, c.text in checked) { onToggle(c.text) } }
                    Box(modifier = Modifier.height(8.dp))
                }
                if (screen.isNotEmpty()) {
                    PickerSectionTitle("屏幕上的")
                    screen.forEach { c -> CandidateRow(c, c.text in checked) { onToggle(c.text) } }
                    Box(modifier = Modifier.height(8.dp))
                }
                if (clip.isEmpty() && screen.isEmpty() && !loading) {
                    Text(
                        text = "没读到内容。先在聊天里长按复制对方的话，再点悬浮球；" +
                            "或者点下面的「读屏幕上的消息」。",
                        color = TextMid,
                        fontSize = 13.sp
                    )
                    Box(modifier = Modifier.height(8.dp))
                }
            }

            Box(modifier = Modifier.height(10.dp))

            // 快捷操作一行：全选 / 清空 / 读屏幕，都做成有底的胶囊，点击区不低于 40dp。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                PickerSmallAction("全选") { onSetAll(true) }
                Box(modifier = Modifier.width(8.dp))
                PickerSmallAction("清空") { onSetAll(false) }
                Box(modifier = Modifier.width(8.dp))
                PickerSmallAction("读屏幕上的消息", onAddScreen)
            }
            Box(modifier = Modifier.height(10.dp))

            // 主按钮占满整行：不用瞄着点，按下去就是翻译。
            val mainLabel = when {
                checked.isEmpty() -> "先勾要翻的内容"
                checked.size == 1 -> "翻译这条"
                else -> "翻译选中的 ${checked.size} 条"
            }
            Text(
                text = mainLabel,
                color = if (checked.isEmpty()) TextMid else Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(CutCornerShape(12.dp))
                    .background(if (checked.isEmpty()) Raised else Accent)
                    .clickable(enabled = checked.isNotEmpty()) { onConfirm() }
                    .padding(horizontal = 16.dp, vertical = 15.dp)
            )
        }
    }
}

@Composable
private fun PickerSectionTitle(text: String) {
    Text(text, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Box(modifier = Modifier.height(4.dp))
}

@Composable
private fun CandidateRow(c: Candidate, on: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(CutCornerShape(10.dp))
            .background(if (on) Accent.copy(alpha = 0.16f) else Raised)
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CutCornerShape(7.dp))
                .background(if (on) Accent else Color.Transparent)
                .border(1.5.dp, if (on) Accent else Line, CutCornerShape(7.dp))
        ) {
            if (on) Text("✓", color = Color.White, fontSize = 15.sp)
        }
        Box(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = c.tag,
                color = if (c.mine) TextMid else Accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = c.text,
                color = TextHigh,
                fontSize = 14.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PickerSmallAction(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(CutCornerShape(10.dp))
            .background(Raised)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

/**
 * 气泡右上角的关闭按钮。
 *
 * 为什么单独做一个常驻在顶部的：内容一多，气泡就会变高，底部那排操作条会被顶出
 * 屏幕——「关闭」看不见也够不着，人就被关在里面了，只能去设置里关掉无障碍权限。
 * 顶部这个按钮永远在，一眼能看见，一按就出去。
 */
@Composable
private fun BubbleCloseButton(onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(CutCornerShape(10.dp))
            .background(Raised)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = "✕ 关闭",
            color = TextHigh,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 一条可点的回复候选：点下去把英文填进正在输入的框里。 */
/**
 * 气泡顶部的"当前对象"条。
 *
 * 对象（也就是跟谁聊天）以前只能绕到「补充信息」页才能换——那是个没人会去找的地方，
 * 结果就是明明导入了两个对象，悬浮球里却没法切。所以这条直接摆在气泡最上面，
 * 点一下就列出全部对象，还能当场新建。
 *
 * 新人第一次用还没有对象：这里显示"选对象"，点进去可以新建一个先填名字，
 * 背景资料以后再补——先把路走通，不要求一次填全。
 */
@Composable
fun PersonBar(
    current: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(CutCornerShape(10.dp))
            .background(Raised)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = "对象",
            color = TextMid,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Box(modifier = Modifier.width(8.dp))
        Text(
            text = if (current.isBlank()) "选对象（点这里选或新建）" else current,
            color = if (current.isBlank()) Accent else TextHigh,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text("切换 ▾", color = Accent, fontSize = 12.sp)
    }
}

/**
 * 对象选择弹层：列出全部对象 + 新建入口。
 *
 * 新建只需要一个名字就能先用起来——"先有对象，之后再添加信息"，这是新人第一���
 * 最容易卡住的地方，所以这里不设门槛。
 */
@Composable
fun PersonPicker(
    people: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Scrim.copy(alpha = 0.6f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClose
            )
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .clip(CutCornerShape(16.dp))
                .background(Surface)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
                .padding(16.dp)
        ) {
            Text(
                text = "选择聊天对象",
                color = TextHigh,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Box(modifier = Modifier.height(4.dp))
            Text(
                text = "换个对象，AI 就会按那个人的关系和背景来说话。",
                color = TextMid,
                fontSize = 12.sp
            )
            Box(modifier = Modifier.height(10.dp))

            if (people.isEmpty()) {
                Text(
                    text = "还没有对象。点下面「新建对象」填个名字就能用，背景资料以后再补。",
                    color = TextMid,
                    fontSize = 12.sp
                )
                Box(modifier = Modifier.height(10.dp))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    people.forEach { (name, summary) ->
                        val on = name == current
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CutCornerShape(10.dp))
                                .background(if (on) Accent.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { onPick(name) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (on) "$name ✓" else name,
                                    color = if (on) Accent else TextHigh,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (summary.isNotBlank()) {
                                    Text(summary, color = TextMid, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                Box(modifier = Modifier.height(10.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "＋ 新建对象",
                    color = Accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(CutCornerShape(10.dp))
                        .background(Raised)
                        .clickable { onNew() }
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                )
                Text(
                    text = "关闭",
                    color = TextMid,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(CutCornerShape(10.dp))
                        .background(Raised)
                        .clickable { onClose() }
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun ReplyCard(
    r: Translator.Reply,
    onPick: (Translator.Reply) -> Unit,
    onFav: (Translator.Reply) -> Unit = {},
    onDraft: (Translator.Reply) -> Unit = {},
    faved: Boolean = false,
    drafted: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CutCornerShape(12.dp))
            .background(Raised)
            .border(
                width = if (r.recommended) 1.5.dp else 1.dp,
                color = if (r.recommended) Accent else Line,
                shape = CutCornerShape(12.dp)
            )
            .clickable { onPick(r) }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = if (r.recommended) "★ ${r.style} · 最推荐" else r.style,
            color = if (r.recommended) Accent else TextMid,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Box(modifier = Modifier.height(4.dp))
        Text(r.en, color = TextHigh, fontSize = 16.sp)
        if (r.zh.isNotBlank()) {
            Box(modifier = Modifier.height(2.dp))
            Text(r.zh, color = TextMid, fontSize = 13.sp)
        }
        if (r.tip.isNotBlank()) {
            Box(modifier = Modifier.height(2.dp))
            Text("· ${r.tip}", color = TextMid, fontSize = 12.sp)
        }
        Box(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (faved) "★ 已收藏" else "☆ 收藏",
                color = if (faved) Accent else TextMid,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(CutCornerShape(8.dp))
                    .clickable { onFav(r) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            Box(modifier = Modifier.width(4.dp))
            Text(
                text = if (drafted) "✓ 已存草稿" else "＋ 草稿",
                color = if (drafted) Accent else TextMid,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(CutCornerShape(8.dp))
                    .clickable { onDraft(r) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun BubbleAction(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Accent,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clip(CutCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

/** 一条画面翻译结果：屏幕原文 + 中文译文 + 它在屏幕上的像素框（null 表示没定位到）。 */
data class GameItem(val src: String, val zh: String, val rect: Rect?)

/**
 * 游戏 / 视频画面翻译浮层。
 *
 * 直接在原画面上把识别到的英文位置盖成中文标签（不铺大黑幕、不弹居中大卡片），
 * 游戏画面本身保持可见；标签可点（复制中文）；底部一条小控制条负责「重新截屏 / 关闭」。
 * 处理中或出错时只在屏幕中央浮一小块提示，不遮住整个画面。
 */
@Composable
fun GameOverlay(
    working: Boolean,
    stage: String,
    error: String?,
    items: List<GameItem>,
    notice: String?,
    density: Float,
    screenW: Int,
    screenH: Int,
    onCopyItem: (Int) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val labelShape = CutCornerShape(topStart = 4.dp, bottomEnd = 4.dp)
    Box(modifier = modifier.fillMaxSize()) {
        // 原位译文标签
        items.forEachIndexed { i, it ->
            val r = it.rect
            if (r != null && r.width() > 0 && r.height() > 0 && it.zh.isNotBlank()) {
                val sw = screenW / density
                val maxW = ((r.width() / density) * 1.9f + 20f).coerceIn(92f, (sw - 16f).coerceAtLeast(92f))
                val x = (r.left / density).coerceIn(4f, (sw - maxW - 4f).coerceAtLeast(4f))
                val y = (r.top / density).coerceAtLeast(4f)
                val font = ((r.height() / density) * 0.74f).coerceIn(11f, 17f)
                Text(
                    text = it.zh,
                    color = Color.White,
                    fontSize = font.sp,
                    lineHeight = (font * 1.2f).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .offset(x = x.dp, y = y.dp)
                        .widthIn(max = maxW.dp)
                        .clip(labelShape)
                        .background(Color(0xE6131417))
                        .border(1.dp, Accent.copy(alpha = 0.85f), labelShape)
                        .clickable { onCopyItem(i) }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }

        if (working) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(labelShape)
                        .background(Color(0xF0131417))
                        .border(1.dp, Accent, labelShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(14.dp)
                            .background(Accent)
                    )
                    Box(modifier = Modifier.width(8.dp))
                    Text(
                        text = stage.ifBlank { "正在处理…" },
                        color = TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        if (!working && error != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .clip(labelShape)
                    .background(Surface)
                    .border(1.dp, Accent, labelShape)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {}
                    )
                    .padding(16.dp)
            ) {
                Text("没翻出来", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Box(modifier = Modifier.height(6.dp))
                Text(error, color = TextHigh, fontSize = 14.sp)
            }
        }

        // 底部：复制提示 + 控制条
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
        ) {
            if (!working && notice != null) {
                Text(
                    text = notice,
                    color = TextHigh,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(labelShape)
                        .background(Color(0xE6131417))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
                Box(modifier = Modifier.height(8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!working) {
                    Text(
                        text = "重新截屏",
                        color = OnAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(labelShape)
                            .background(Accent)
                            .clickable { onRetry() }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                    Box(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = "关闭",
                    color = TextHigh,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(labelShape)
                        .background(Color(0xE6131417))
                        .border(1.dp, Line, labelShape)
                        .clickable { onClose() }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}
