package io.github.pastdaking.rmblr.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Translate
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.layout.offset
import io.github.pastdaking.rmblr.ai.CloudMemory
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.orb.FieldWatcherService
import io.github.pastdaking.rmblr.orb.WaveMark
import io.github.pastdaking.rmblr.ui.components.PrimaryAction
import io.github.pastdaking.rmblr.ui.components.QuietAction
import io.github.pastdaking.rmblr.ui.components.Space
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.AccentWash
import io.github.pastdaking.rmblr.ui.theme.Alert
import io.github.pastdaking.rmblr.ui.theme.Good
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.OnAccent
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.Surface
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextLow
import io.github.pastdaking.rmblr.ui.theme.TextMid
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Whether the operator has been through onboarding. */
class OnboardingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("rmblr_onboarding", Context.MODE_PRIVATE)
    var done: Boolean
        get() = prefs.getBoolean("done", false)
        set(value) = prefs.edit().putBoolean("done", value).apply()
}

/**
 * First run.
 *
 * Every page shows the real component doing the real thing rather than describing it: the
 * actual orb, the actual arc, the actual waveform. A screenshot of a gesture teaches
 * nothing; watching the thing move does.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(pageCount = { 4 })

    Column(modifier = Modifier.fillMaxSize().background(Ink)) {
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            when (page) {
                0 -> Page(
                    art = { SpeakItWritesArt() },
                    title = "看哪翻哪：看懂对方，回得地道",
                    body = "在聊天软件里点一下输入框，屏幕边上会出现悬浮球。点球先把对方发来的消息翻成中文、讲清关键词和潜台词，再给你 3 条地道英文回复，点一条直接填进输入框。"
                )
                1 -> Page(
                    art = { OrbArt() },
                    title = "点球先确认，不瞎翻",
                    body = "点一下悬浮球会先问「翻译哪段？」：选「屏幕上的消息」读当前聊天窗口（读到的是对方这一轮说的全部话，一直读到你的上一条为止），或选「剪贴板里的文字」读你刚复制的那句。气泡顶部能切换聊天对象，AI 才会按那个人的身份和语气回你。"
                )
                2 -> PermissionsPage()
                3 -> ApiKeyPage()
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.xl)
                .padding(bottom = Space.xxl, top = Space.lg)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.weight(1f)) {
                repeat(4) { index ->
                    Box(
                        modifier = Modifier
                            .size(width = if (index == pager.currentPage) 20.dp else 7.dp, height = 7.dp)
                            .clip(CutCornerShape(4.dp))
                            .background(if (index == pager.currentPage) Accent else Line)
                    )
                }
            }

            if (pager.currentPage < 3) {
                QuietAction("跳过", onClick = onDone)
                Spacer(Modifier.width(Space.sm))
                PrimaryAction("下一步", onClick = {
                    scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                })
            } else {
                PrimaryAction("开始使用", onClick = onDone)
            }
        }
    }
}

@Composable
private fun Page(art: @Composable () -> Unit, title: String, body: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Space.xl)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) { art() }

        Text(
            text = title,
            color = TextHigh,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(Space.md))
        Text(
            text = body,
            color = TextMid,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = Space.xxl)
        )
    }
}

/** The mark, alive: speech arriving as bars. */
@Composable
private fun WaveformArt() {
    val motion = rememberInfiniteTransition(label = "wave")
    val t by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
        label = "wave_t"
    )

    Canvas(modifier = Modifier.size(width = 220.dp, height = 120.dp)) {
        val bars = 9
        val gap = size.width / (bars * 2f)
        val barWidth = gap
        for (i in 0 until bars) {
            val centreBias = 1f - kotlin.math.abs(i - bars / 2f) / (bars / 2f)
            val wobble = kotlin.math.sin((t * 6.28f) + i).toFloat() * 0.25f + 0.75f
            val h = size.height * (0.18f + centreBias * 0.7f * wobble)
            val x = gap + i * (barWidth + gap)
            drawLine(
                color = if (i == bars / 2) Accent else Accent.copy(alpha = 0.55f),
                start = Offset(x, size.height / 2 - h / 2),
                end = Offset(x, size.height / 2 + h / 2),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

/** The orb sitting beside a text field, which is the whole promise of the app. */
@Composable
private fun OrbArt() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .width(180.dp)
                    .height(48.dp)
                    .clip(CutCornerShape(24.dp))
                    .background(Surface)
                    .border(1.dp, Line, CutCornerShape(24.dp))
                    .padding(horizontal = Space.lg)
            ) {
                Box(modifier = Modifier.size(width = 2.dp, height = 20.dp).background(Accent))
            }
            Spacer(Modifier.width(Space.md))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(52.dp).clip(CircleShape).background(Raised)
            ) {
                WaveMark(size = 24.dp, tint = TextHigh)
            }
        }
    }
}

/**
 * The arc, laid out the way it really opens.
 *
 * Positioned from a single centre point with trigonometry rather than hand-tuned padding,
 * which is what made the first version collide with itself: every chip was nudged
 * independently and they piled up on the right.
 */
@Composable
private fun GestureArt(cycling: Boolean = false) {
    // The arc is the same arc either way, which is the point: a double tap swaps what is
    // on it. Showing tones only, as this page used to, taught half the gesture.
    var translating by remember { mutableStateOf(false) }
    if (cycling) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(2600)
                translating = !translating
            }
        }
    }

    val labels = if (translating) LANGUAGES_ON_ARC else listOf("Professional", "Clean up", "Casual", "Bullets", "Summary")
    val radius = 118f
    val chipWidth = 112.dp
    val chipHeight = 32.dp

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(width = 320.dp, height = 300.dp)) {
        labels.forEachIndexed { index, label ->
            val degrees = -72f + index * 36f
            val radians = Math.toRadians(degrees.toDouble())
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset(
                        x = (radius * kotlin.math.cos(radians)).dp,
                        y = (radius * kotlin.math.sin(radians)).dp
                    )
                    .width(chipWidth)
                    .height(chipHeight)
                    .clip(CutCornerShape(16.dp))
                    .background(if (index == 2) Accent else Surface)
                    .border(1.dp, if (index == 2) Accent else Line, CutCornerShape(16.dp))
            ) {
                Crossfade(targetState = label, label = "arc_chip") { shown ->
                    Text(
                        text = shown,
                        color = if (index == 2) OnAccent else TextMid,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            }
        }

        Crossfade(targetState = translating, label = "arc_centre") { translate ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(56.dp).clip(CircleShape).background(if (translate) Accent else Alert)
            ) {
                if (translate) {
                    Icon(
                        imageVector = Icons.Default.Translate,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(28.dp)
                    )
                } else {
                    WaveMark(size = 26.dp, tint = OnAccent)
                }
            }
        }
    }
}

/** Two apps, two tones: the profiles idea in one picture. */
@Composable
private fun ProfileArt() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        ProfileRow("Chat apps", "Casual", Accent)
        ProfileRow("Email", "Professional", Good)
        ProfileRow("Work chat", "Clean up", TextMid)
    }
}

/** The languages the arc and the first page cycle through. */
private val LANGUAGES_ON_ARC = listOf("Espa\u00f1ol", "\u65e5\u672c\u8a9e", "Fran\u00e7ais", "isiZulu", "\u4e2d\u6587")

/**
 * Speech going in, and the writing coming out in a language that keeps changing.
 *
 * The first page used to promise transcription and nothing else, which made translation
 * read as an afterthought bolted on at the end of onboarding. The same sentence rewriting
 * itself in six languages says the whole app in one glance, before a word of body copy.
 */
@Composable
private fun SpeakItWritesArt() {
    val written = listOf(
        "Good morning" to TextHigh,
        "Buenos d\u00edas" to Accent,
        "\u304a\u306f\u3088\u3046" to Accent,
        "Bonjour" to Accent,
        "Sawubona" to Accent,
        "\u65e9\u4e0a\u597d" to Accent
    )
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1700)
            index = (index + 1) % written.size
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        WaveformArt()
        Spacer(Modifier.height(Space.xl))
        Crossfade(targetState = index, label = "written") { i ->
            val (text, tint) = written[i]
            Text(
                text = text,
                color = tint,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(CutCornerShape(14.dp))
                    .background(Surface)
                    .border(1.dp, Line, CutCornerShape(14.dp))
                    .padding(horizontal = Space.xl, vertical = Space.md)
            )
        }
    }
}

/**
 * The orb between two languages.
 *
 * Drawn rather than described because the point of translate mode is that it is the same
 * orb doing a second job, and a picture of one orb with a language either side says that
 * faster than a paragraph can.
 */
@Composable
private fun TranslateArt() {
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            index = (index + 1) % LANGUAGES_ON_ARC.size
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        LanguageChip("English", TextMid, Surface)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(64.dp).clip(CircleShape).background(Accent)
        ) {
            Icon(
                imageVector = Icons.Default.Translate,
                contentDescription = null,
                tint = OnAccent,
                modifier = Modifier.size(30.dp)
            )
        }
        Crossfade(targetState = index, label = "target_language") { i ->
            LanguageChip(LANGUAGES_ON_ARC[i], OnAccent, Accent)
        }
    }
}

@Composable
private fun LanguageChip(label: String, tint: androidx.compose.ui.graphics.Color, fill: androidx.compose.ui.graphics.Color) {
    Text(
        text = label,
        color = tint,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(CutCornerShape(12.dp))
            .background(fill)
            .border(1.dp, if (fill == Surface) Line else fill, CutCornerShape(12.dp))
            .padding(horizontal = Space.lg, vertical = Space.sm)
    )
}

@Composable
private fun ProfileRow(app: String, tone: String, tint: androidx.compose.ui.graphics.Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .width(260.dp)
            .clip(CutCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, Line, CutCornerShape(14.dp))
            .padding(Space.lg)
    ) {
        Text(app, color = TextHigh, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            text = tone,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .clip(CutCornerShape(8.dp))
                .background(AccentWash)
                .padding(horizontal = Space.sm, vertical = 4.dp)
        )
    }
}

/** The last page does the setup rather than telling you to go and find it. */
@Composable
private fun PermissionsPage() {
    val context = LocalContext.current
    var canOverlay by remember { mutableStateOf(false) }
    var canWatch by remember { mutableStateOf(false) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
                canWatch = accessibilityOn(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().padding(horizontal = Space.xl)
    ) {
        Spacer(Modifier.height(Space.xxl))
        Text("还差两项权限", color = TextHigh, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(Space.md))
        Text(
            text = "安卓规定：没有这两项权限，任何 App 都不能知道你在输入框里、也不能把候选回复填进别的 App 的输入框。不打开就用不了。",
            color = TextMid,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(Space.xxl))

        PermissionCard(
            title = "悬浮窗权限（显示在其他应用上层）",
            body = "让悬浮球能浮在聊天软件上面，不被挡住。",
            granted = canOverlay,
            onOpen = {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            }
        )

        Spacer(Modifier.height(Space.md))

        PermissionCard(
            title = "无障碍权限：看哪翻哪悬浮球",
            body = "在「已下载的应用 / 已安装的服务」里找到它并打开：用来读当前输入框和把选中的回复填进去。",
            granted = canWatch,
            onOpen = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        )
    }
}

@Composable
private fun PermissionCard(title: String, body: String, granted: Boolean, onOpen: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(CutCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, Line, CutCornerShape(14.dp))
            .clickable(enabled = !granted) { onOpen() }
            .padding(Space.lg)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextHigh, style = MaterialTheme.typography.titleMedium)
            Text(body, color = TextMid, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(Space.md))
        if (granted) {
            Icon(Icons.Default.CheckCircle, contentDescription = "已开启", tint = Good, modifier = Modifier.size(24.dp))
        } else {
            Text("去开启", color = Accent, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun accessibilityOn(context: Context): Boolean {
    val expected = "${context.packageName}/${FieldWatcherService::class.java.name}"
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}

/**
 * The last thing, because nothing works without it.
 *
 * The app talks to Gemini directly on your own key rather than through a server of ours,
 * which means no account, no subscription and no one else holding your dictation. It also
 * means we have to actually ask for the key instead of hoping it is already there.
 */
@Composable
private fun ApiKeyPage() {
    val context = LocalContext.current
    val prefs = remember { PreferencesManager.getInstance(context) }
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(prefs.getUserApiKey()) }
    var saved by remember { mutableStateOf(false) }
    // 第一个聊天对象：填 Key 是最后一步了，顺手把人建好，应用才算真的能用。
    var personName by remember { mutableStateOf("") }
    var personNotes by remember { mutableStateOf("") }
    var personNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.xl)
    ) {
        Spacer(Modifier.height(Space.xxl))

        WaveMark(size = 48.dp, tint = Accent)

        Spacer(Modifier.height(Space.xl))

        Text("最后一步：填 Key", color = TextHigh, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(Space.md))
        Text(
            text = "看哪翻哪直接用你自己的模型 Key，不经过我们的服务器，也不需要注册账号。这里可以先填 Gemini Key（给语音听写用，不填也可以）；看哪翻哪的 Key 进 App 后在「设置 → 模型和 Key → 翻译引擎」里选服务并填好。",
            color = TextMid,
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(Modifier.height(Space.xl))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CutCornerShape(14.dp))
                .background(Surface)
                .border(1.dp, Line, CutCornerShape(14.dp))
                .padding(Space.lg)
        ) {
            Text("Gemini Key 去哪里领", color = TextHigh, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Space.sm))
            Text(
                text = "打开 Google AI Studio，登录后点 Get API key，免费，大约一分钟。",
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(Space.md))
            PrimaryAction(
                text = "打开 AI Studio",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
        }

        Spacer(Modifier.height(Space.lg))

        OutlinedTextField(
            value = key,
            onValueChange = {
                key = it.trim()
                prefs.setUserApiKey(key)
                saved = key.isNotBlank()
            },
            modifier = Modifier.fillMaxWidth(),
            shape = CutCornerShape(10.dp),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent,
                unfocusedBorderColor = Line,
                focusedTextColor = TextHigh,
                unfocusedTextColor = TextHigh,
                cursorColor = Accent,
                focusedContainerColor = Raised,
                unfocusedContainerColor = Raised
            ),
            placeholder = { Text("粘贴 Gemini Key（可跳过）", color = TextLow, style = MaterialTheme.typography.bodyMedium) }
        )

        Spacer(Modifier.height(Space.sm))
        Text(
            text = if (saved) "已保存，之后随时可以在设置里改。" else "可以先跳过，之后在设置里补；不填只影响语音听写，不影响看哪翻哪。",
            color = if (saved) Good else TextLow,
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(Modifier.height(Space.xl))

        // 顺手把第一个对象建好。对象决定 AI 用什么身份和语气回话——没有对象的回复
        // 就是没温度的通用句。这一页做完，应用才算真的能用。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CutCornerShape(14.dp))
                .background(Surface)
                .border(1.dp, Line, CutCornerShape(14.dp))
                .padding(Space.lg)
        ) {
            Text("最后：建一个聊天对象", color = TextHigh, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Space.sm))
            Text(
                text = "对象就是你在跟谁聊天。填个名字就行，背景以后随时能补；有了它，AI 才知道该用什么身份和语气。",
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(Space.md))
            OutlinedTextField(
                value = personName,
                onValueChange = { personName = it },
                modifier = Modifier.fillMaxWidth(),
                shape = CutCornerShape(10.dp),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = Line,
                    focusedTextColor = TextHigh,
                    unfocusedTextColor = TextHigh,
                    cursorColor = Accent,
                    focusedContainerColor = Raised,
                    unfocusedContainerColor = Raised
                ),
                placeholder = { Text("名字，例：Angela / 学姐", color = TextLow, style = MaterialTheme.typography.bodyMedium) }
            )
            Spacer(Modifier.height(Space.sm))
            OutlinedTextField(
                value = personNotes,
                onValueChange = { personNotes = it },
                modifier = Modifier.fillMaxWidth(),
                shape = CutCornerShape(10.dp),
                maxLines = 3,
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = Line,
                    focusedTextColor = TextHigh,
                    unfocusedTextColor = TextHigh,
                    cursorColor = Accent,
                    focusedContainerColor = Raised,
                    unfocusedContainerColor = Raised
                ),
                placeholder = { Text("背景（可留空），例：网恋半年，她刚出国", color = TextLow, style = MaterialTheme.typography.bodyMedium) }
            )
            Spacer(Modifier.height(Space.sm))
            Text(
                text = personNotice
                    ?: if (personName.isBlank()) "留空也没关系，之后在「记忆」页随时能建。" else "填好了就走，别担心填得不够。",
                color = if (personNotice != null) Alert else TextLow,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(Space.md))
            PrimaryAction(
                text = "保存这个对象",
                onClick = {
                    val n = personName.trim()
                    if (n.isEmpty()) {
                        personNotice = "名字不能为空"
                    } else {
                        scope.launch {
                            val ok = runCatching {
                                CloudMemory.addPerson(context.applicationContext, prefs, n, "", personNotes.trim())
                            }.getOrDefault(false)
                            personNotice = if (ok) "已建好：$n" else "没保存上，稍后去「记忆」页补。"
                            if (ok) {
                                personName = ""
                                personNotes = ""
                            }
                        }
                    }
                }
            )
        }

        Spacer(Modifier.height(Space.xxl))
    }
}
