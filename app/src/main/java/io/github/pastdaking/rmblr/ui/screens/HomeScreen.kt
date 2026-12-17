package io.github.pastdaking.rmblr.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import io.github.pastdaking.rmblr.ai.CloudMemory
import io.github.pastdaking.rmblr.ai.Translator
import io.github.pastdaking.rmblr.ui.components.Radius
import androidx.compose.foundation.horizontalScroll
import io.github.pastdaking.rmblr.ui.components.ScreenHeader
import io.github.pastdaking.rmblr.ui.components.PanelTone
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import io.github.pastdaking.rmblr.ui.components.RmblrSheet
import io.github.pastdaking.rmblr.ui.components.LanguageEntry
import io.github.pastdaking.rmblr.data.SUGGESTED_LANGUAGES
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Language
import io.github.pastdaking.rmblr.ui.components.ValueRow
import io.github.pastdaking.rmblr.ui.components.SheetOption
import io.github.pastdaking.rmblr.ui.components.SheetOptions
import io.github.pastdaking.rmblr.ui.components.ChipEditor
import io.github.pastdaking.rmblr.ui.components.pressable
import io.github.pastdaking.rmblr.ui.theme.OnAccent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.pastdaking.rmblr.ai.DictationController
import io.github.pastdaking.rmblr.audio.AudioRecorderManager
import io.github.pastdaking.rmblr.data.CleanupPreset
import io.github.pastdaking.rmblr.data.DictionaryRepository
import io.github.pastdaking.rmblr.data.DictationHistoryItem
import io.github.pastdaking.rmblr.data.HistoryRepository
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.data.TranscriptionMode
import io.github.pastdaking.rmblr.orb.FieldWatcherService
import io.github.pastdaking.rmblr.orb.Orb
import io.github.pastdaking.rmblr.orb.OrbPhase
import io.github.pastdaking.rmblr.orb.OrbPrefs
import io.github.pastdaking.rmblr.orb.LiveStatusPanel
import io.github.pastdaking.rmblr.orb.LiveTranslateService
import io.github.pastdaking.rmblr.orb.OrbOverlayService
import io.github.pastdaking.rmblr.ui.components.Hairline
import io.github.pastdaking.rmblr.ui.components.LiveWaveformVisualizer
import io.github.pastdaking.rmblr.ui.components.MicButton
import io.github.pastdaking.rmblr.ui.components.Panel
import io.github.pastdaking.rmblr.ui.components.PrimaryAction
import io.github.pastdaking.rmblr.ui.components.QuietAction
import io.github.pastdaking.rmblr.ui.components.SectionLabel
import io.github.pastdaking.rmblr.ui.components.SettingRow
import io.github.pastdaking.rmblr.ui.components.Space
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.AccentWash
import io.github.pastdaking.rmblr.ui.theme.Alert
import io.github.pastdaking.rmblr.ui.theme.Good
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextLow
import io.github.pastdaking.rmblr.ui.theme.TextMid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether the operator has switched our accessibility service on in Android settings. */
private fun accessibilityEnabled(context: android.content.Context): Boolean {
    val expected = "${context.packageName}/${FieldWatcherService::class.java.name}"
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}

@Composable
fun HomeScreen(
    prefsManager: PreferencesManager,
    historyRepo: HistoryRepository,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val recorder = remember { AudioRecorderManager(context) }
    val dictation = remember { DictationController(prefsManager, recorder, DictionaryRepository.getInstance(context), historyRepo) }
    val isRecording by recorder.isRecording.collectAsState()
    val amplitude by recorder.audioAmplitude.collectAsState()
    // Only ever non-empty on a streaming engine, which is the point: on Gemini Live you
    // watch the sentence appear as you say it.
    val heardSoFar by dictation.liveText.collectAsState()

    val currentMode by prefsManager.transcriptionModeFlow.collectAsState()
    val currentPreset by prefsManager.presetFlow.collectAsState()
    val orbEnabled by prefsManager.floatingEnabledFlow.collectAsState()

    val translateOn by prefsManager.translateEnabledFlow.collectAsState()
    val textProvider by prefsManager.textProviderFlow.collectAsState()
    val textKey by prefsManager.textKeyFlow.collectAsState()
    val translationProviderLabel = textProvider.provider.label
    val translationReady = remember(textProvider, textKey) {
        prefsManager.getProviderKey(textProvider.provider).isNotBlank()
    }
    val translateTarget by prefsManager.translateTargetFlow.collectAsState()
    val dictationLanguage by prefsManager.dictationLanguageFlow.collectAsState()
    var showWriteIn by remember { mutableStateOf(false) }
    var toTranslate by remember { mutableStateOf("") }
    var translated by remember { mutableStateOf<String?>(null) }
    var translating by remember { mutableStateOf(false) }

    var transcript by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    // These are toggled in Android's own settings, so re-check every time we come back.
    val orbPrefs = remember { OrbPrefs(context) }
    var arcLanguages by remember { mutableStateOf(orbPrefs.fanLanguages) }
    var showArcLanguages by remember { mutableStateOf(false) }
    var showShape by remember { mutableStateOf(false) }
    var showGestures by remember { mutableStateOf(false) }
    var showMode by remember { mutableStateOf(false) }
    var showStyle by remember { mutableStateOf(false) }
    var showPasteTranslate by remember { mutableStateOf(false) }
    var alwaysOn by remember { mutableStateOf(orbPrefs.alwaysVisible) }
    var gameOn by remember { mutableStateOf(orbPrefs.showInGame) }
    var orbSize by remember { mutableIntStateOf(orbPrefs.sizeDp) }
    var onLeft by remember { mutableStateOf(orbPrefs.onLeftEdge) }
    var bias by remember { mutableFloatStateOf(orbPrefs.verticalBias) }
    var orbOpacity by remember { mutableFloatStateOf(orbPrefs.opacity) }
    var idleFade by remember { mutableStateOf(orbPrefs.idleFade) }
    var idleAfter by remember { mutableIntStateOf(orbPrefs.idleAfterSeconds) }
    var idleOpacity by remember { mutableFloatStateOf(orbPrefs.idleOpacity) }
    var keyboardOnly by remember { mutableStateOf(orbPrefs.requireKeyboard) }
    var liveInterval by remember { mutableIntStateOf(prefsManager.getLiveIntervalIndex()) }
    var liveScript by remember { mutableStateOf(prefsManager.getLiveOcrScript()) }
    // 实时翻译服务是独立进程里的独立服务，这里只能记一个"我开的"状态。
    // 回 App 时问一下服务还在不在，不在就把按钮切回"开始"。
    var liveRunning by remember { mutableStateOf(false) }

    // 首页的"聊天对象"面板：新建对象用。
    var showNewPerson by remember { mutableStateOf(false) }
    var newPersonName by remember { mutableStateOf("") }
    var newPersonNotes by remember { mutableStateOf("") }
    var newPersonNotice by remember { mutableStateOf<String?>(null) }

    var canOverlay by remember { mutableStateOf(false) }
    var canWatch by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    Settings.canDrawOverlays(context)
                canWatch = accessibilityEnabled(context)
                liveRunning = LiveTranslateService.isRunning(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val ready = canOverlay && canWatch

    // One definition of what tapping the mic does, lifted out so the hero card stays
    // readable and there is no second copy to drift from this one.
    val micTap: () -> Unit = {
        if (isRecording) {
            working = true
            status = "正在转写…"
            scope.launch {
                // Verbatim means no rewriting call at all. Anything else
                // hands the tone's own prompt down, custom included.
                val instruction = when {
                    currentMode == TranscriptionMode.DIRECT_VERBATIM -> null
                    currentPreset == CleanupPreset.CUSTOM ->
                        prefsManager.getCustomPrompt().takeIf { it.isNotBlank() }
                    else -> currentPreset.systemPrompt
                }
                val result = withContext(Dispatchers.IO) { dictation.finish(instruction) }
                working = false
                result.onSuccess { (raw, cleaned) ->
                    transcript = cleaned
                    status = null
                    historyRepo.addHistoryItem(
                        DictationHistoryItem(
                            rawText = raw,
                            cleanedText = cleaned,
                            mode = currentMode,
                            preset = currentPreset
                        )
                    )
                }.onFailure { status = it.message ?: "这次没成功，再试一次。" }
            }
        } else {
            transcript = null
            status = null
            dictation.begin()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.xl)
            .padding(top = Space.xl, bottom = Space.navClear)
            .testTag("home_screen_content")
    ) {
        ScreenHeader(
            title = "看哪翻哪",
            subtitle = if (ready) "好了。去聊天 App 点输入框，点悬浮球选来源就能翻。"
                       else "还差两项权限，按下面顺序开。"
        )

        SectionLabel("准备")

        Panel {
            SettingRow(
                label = "悬浮窗权限",
                supporting = if (canOverlay) "已允许" else "让悬浮球能浮在聊天窗口上面",
                icon = if (canOverlay) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                iconTint = if (canOverlay) Good else TextLow,
                trailing = {
                    if (!canOverlay) {
                        PrimaryAction(
                            text = "去允许",
                            onClick = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        )
                    }
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            SettingRow(
                label = "无障碍权限",
                supporting = if (canWatch) {
                    "已开启。点输入框时出球，点候选直接填进输入框。"
                } else {
                    "到无障碍列表里打开「看哪翻哪悬浮球」"
                },
                icon = if (canWatch) Icons.Default.CheckCircle else Icons.Default.Accessibility,
                iconTint = if (canWatch) Good else TextLow,
                trailing = {
                    if (!canWatch) {
                        PrimaryAction(
                            text = "去打开",
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        )
                    }
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            SettingRow(
                label = "悬浮球",
                supporting = if (ready) {
                    if (alwaysOn) "一直挂在屏幕上" else "只在点到输入框时出现"
                } else "先把上面两项权限开好",
                icon = Icons.Default.Layers,
                trailing = {
                    Switch(
                        checked = orbEnabled && ready,
                        enabled = ready,
                        onCheckedChange = { on ->
                            prefsManager.setFloatingAssistantEnabled(on)
                            val intent = Intent(context, OrbOverlayService::class.java)
                            if (on) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    context.startForegroundService(intent)
                                } else {
                                    context.startService(intent)
                                }
                            } else {
                                context.stopService(intent)
                            }
                        },
                        colors = homeSwitchColours(),
                        modifier = Modifier.testTag("switch_orb")
                    )
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            SettingRow(
                label = "一直显示悬浮球",
                supporting = "不点输入框也挂在屏幕上",
                icon = Icons.Default.Visibility,
                trailing = {
                    Switch(
                        checked = alwaysOn,
                        onCheckedChange = { orbPrefs.alwaysVisible = it; alwaysOn = it },
                        colors = homeSwitchColours()
                    )
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            // 游戏里没有输入框也没有复制动作，默认在横屏画面/游戏里把球放出来，
            // 点球选「游戏 / 视频画面」即可截图翻译；不想看见可关。
            SettingRow(
                label = "游戏/视频里显示悬浮球",
                supporting = "横屏游戏、视频画面自动出现；点球 → 选「游戏 / 视频画面」截图翻中文",
                icon = Icons.Default.SportsEsports,
                trailing = {
                    Switch(
                        checked = gameOn,
                        onCheckedChange = { orbPrefs.showInGame = it; gameOn = it },
                        colors = homeSwitchColours()
                    )
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            // 聊天对象：这个应用最该被看见的一栏。对象决定了 AI 用什么身份、什么语气
            // 跟你说话——没有对象，翻译出来的回复就是一堆没温度的通用句。
            //
            // 以前对象只藏在「记忆」页里，新人打开应用根本不知道有这回事，悬浮球里
            // 换对象更是要绕到补充信息页才找得到。所以首页摆出来，一眼看见、能改。
            SectionLabel("聊天对象")

            Panel {
                var people by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
                var current by remember { mutableStateOf("") }
                var loading by remember { mutableStateOf(true) }

                LaunchedEffect(Unit) {
                    loading = true
                    val ctx = context.applicationContext
                    people = withContext(Dispatchers.IO) {
                        runCatching { CloudMemory.refresh(ctx, prefsManager) }
                        CloudMemory.peopleList(ctx)
                    }
                    current = withContext(Dispatchers.IO) { CloudMemory.currentName(ctx) }
                    loading = false
                }

                if (loading) {
                    Text("正在读对象…", color = TextMid, fontSize = 12.sp)
                } else if (people.isEmpty()) {
                    Text(
                        text = "还没有聊天对象。加一个吧——填个名字就行，AI 才知道该用" +
                            "什么身份和语气跟你说话。背景以后随时能补。",
                        color = TextMid,
                        fontSize = 12.sp
                    )
                    Box(Modifier.height(10.dp))
                    Button(
                        onClick = { showNewPerson = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("＋ 新建聊天对象") }
                } else {
                    Text(
                        text = "当前对象：" + (if (current.isBlank()) "（未设置）" else current),
                        color = TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "换个对象，AI 就会按那个人的关系和背景来说话。",
                        color = TextMid,
                        fontSize = 12.sp
                    )
                    Box(Modifier.height(10.dp))
                    people.forEach { (name, summary) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CutCornerShape(10.dp))
                                .clickable {
                                    scope.launch {
                                        runCatching { CloudMemory.setCurrent(context.applicationContext, prefsManager, name) }
                                        current = name
                                    }
                                }
                                .padding(vertical = 7.dp, horizontal = 4.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (name == current) "$name ✓" else name,
                                    color = if (name == current) Accent else TextHigh,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (summary.isNotBlank()) {
                                    Text(summary, color = TextMid, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    Box(Modifier.height(8.dp))
                    Text(
                        text = "＋ 新建对象",
                        color = Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CutCornerShape(8.dp))
                            .clickable { showNewPerson = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                // 新建对象：名字必填，其余都能留空。新人先有个对象能用起来最重要，
                // 资料随时能在「记忆」页补。
                if (showNewPerson) {
                    Box(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CutCornerShape(12.dp))
                            .background(Raised)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "新建聊天对象",
                            color = TextHigh,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        OutlinedTextField(
                            value = newPersonName,
                            onValueChange = { newPersonName = it; newPersonNotice = null },
                            placeholder = { Text("名字（必填），例：Angela / 学姐", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = CutCornerShape(10.dp)
                        )
                        OutlinedTextField(
                            value = newPersonNotes,
                            onValueChange = { newPersonNotes = it },
                            placeholder = { Text("背景 / 关系（可留空），例：网恋半年，她刚出国", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = CutCornerShape(10.dp),
                            maxLines = 3
                        )
                        if (newPersonNotice != null) {
                            Text(newPersonNotice!!, color = Alert, fontSize = 12.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val n = newPersonName.trim()
                                    if (n.isEmpty()) {
                                        newPersonNotice = "名字不能为空"
                                    } else if (people.any { it.first == n }) {
                                        newPersonNotice = "已经有叫「$n」的对象了"
                                    } else {
                                        scope.launch {
                                            val ok = CloudMemory.addPerson(
                                                context.applicationContext, prefsManager, n, "", newPersonNotes.trim()
                                            )
                                            if (ok) {
                                                newPersonName = ""
                                                newPersonNotes = ""
                                                showNewPerson = false
                                                current = n
                                                people = withContext(Dispatchers.IO) {
                                                    CloudMemory.peopleList(context.applicationContext)
                                                }
                                                status = "已添加对象：$n（已设为当前对象）"
                                            } else {
                                                newPersonNotice = "添加失败，稍后再试"
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("保存对象") }
                            TextButton(onClick = {
                                showNewPerson = false
                                newPersonName = ""
                                newPersonNotes = ""
                                newPersonNotice = null
                            }) { Text("取消") }
                        }
                    }
                }
            }

            Hairline(Modifier.padding(vertical = Space.md))

            // 实时翻译：不用复制、不用截图、不用离开当前画面。
            // 开了它就一直扫屏幕，新出现的文字立刻翻成中文贴在原文旁边。
            SectionLabel("实时翻译")

            Panel {
                LiveStatusPanel(
                    running = liveRunning,
                    intervalSeconds = LiveTranslateService.INTERVALS[liveInterval.coerceIn(0, 2)] / 1000,
                    lineCount = 0,
                    onStart = {
                        LiveTranslateService.start(context)
                        liveRunning = true
                    },
                    onStop = {
                        LiveTranslateService.stop(context)
                        liveRunning = false
                    }
                )

                Hairline(Modifier.padding(vertical = Space.md))

                SettingRow(
                    label = "扫描间隔",
                    supporting = LiveTranslateService.INTERVAL_LABELS[liveInterval.coerceIn(0, 2)] +
                        "。越快越跟手，也越费电。",
                    icon = Icons.Default.Speed,
                    trailing = {
                        Row {
                            LiveTranslateService.INTERVAL_LABELS.forEachIndexed { i, label ->
                                val short = label.substringBefore("（")
                                Text(
                                    text = short,
                                    color = if (liveInterval == i) Ink else TextMid,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(CutCornerShape(6.dp))
                                        .background(if (liveInterval == i) Accent else Raised)
                                        .clickable {
                                            liveInterval = i
                                            prefsManager.setLiveIntervalIndex(i)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                                if (i < LiveTranslateService.INTERVAL_LABELS.size - 1) {
                                    Spacer(Modifier.width(6.dp))
                                }
                            }
                        }
                    }
                )

                Hairline(Modifier.padding(vertical = Space.md))

                SettingRow(
                    label = "画面语言",
                    supporting = when (liveScript) {
                        "latin" -> "英文、法语、德语、西班牙语、俄语等所有拉丁字母语言"
                        "japanese" -> "日文（假名 + 汉字）"
                        "korean" -> "韩文"
                        "chinese" -> "中文"
                        else -> "自动：先认英文，认不出再试日/韩/中；认出来之后就一直用它"
                    },
                    icon = Icons.Default.Language,
                    trailing = {
                        Row {
                            listOf(
                                "auto" to "自动",
                                "latin" to "拉丁",
                                "japanese" to "日",
                                "korean" to "韩"
                            ).forEach { (key, short) ->
                                Text(
                                    text = short,
                                    color = if (liveScript == key) Ink else TextMid,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(CutCornerShape(6.dp))
                                        .background(if (liveScript == key) Accent else Raised)
                                        .clickable {
                                            liveScript = key
                                            prefsManager.setLiveOcrScript(key)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }
                )

                Spacer(Modifier.height(Space.md))

                Text(
                    text = "实时翻译会自己开一个浮层，译文贴在原文旁边，" +
                        "那层不接收触摸——游戏、视频照常操作。顶部会有一条窄条，用来暂停或关闭。",
                    color = TextMid,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Hairline(Modifier.padding(vertical = Space.md))

            // A narrower rule than "a field has the cursor": the keyboard has to be up
            // too. Off by default, and deliberately no effect while "Keep it on screen"
            // is on, because that switch means what it says.
            SettingRow(
                label = "只在键盘弹出时显示",
                supporting = when {
                    alwaysOn -> "“一直显示”开着时本项无效"
                    keyboardOnly -> "键盘弹出前不显示"
                    else -> "只在键盘真的弹出时显示（不只是输入框有光标）"
                },
                icon = Icons.Default.Keyboard,
                trailing = {
                    Switch(
                        checked = keyboardOnly,
                        enabled = !alwaysOn,
                        onCheckedChange = { orbPrefs.requireKeyboard = it; keyboardOnly = it },
                        colors = homeSwitchColours()
                    )
                }
            )

            Hairline(Modifier.padding(vertical = Space.md))

            // Translating is a headline feature, not a footnote — it belongs with the
            // switches that decide what the app does, not three screens further down.
            SettingRow(
                label = "聊天时点球出翻译和回复",
                supporting = if (translateOn) {
                    if (translationReady) "点悬浮球 → 选读屏幕还是剪贴板 → 翻译 + 解读 + 3 条候选"
                    else "$translationProviderLabel 还没填 Key"
                } else "点悬浮球 → 选读屏幕还是剪贴板 → 翻译 + 解读 + 3 条候选",
                icon = Icons.Default.Translate,
                trailing = {
                    Switch(
                        checked = translateOn,
                        onCheckedChange = { prefsManager.setTranslateEnabled(it) },
                        colors = homeSwitchColours()
                    )
                }
            )

            // Turning it on is the moment to say what it still needs, rather than
            // letting it fail silently the first time it is used.
            if (translateOn && !translationReady) {
                Spacer(Modifier.height(Space.md))
                Text(
                    text = "$translationProviderLabel 还没填 Key，点球翻译会失败。" +
                        "去底部「设置」→「模型和 Key」→「翻译引擎」里填一个。",
                    color = Alert,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(Space.md))
                QuietAction(text = "去填 Key", onClick = onNavigateToSettings)
            }
        }

        Spacer(Modifier.height(Space.xxl))

        SectionLabel("大小和位置")

        // The one thing worth hiding behind a sheet: sizing is a thing you do once,
        // with three fiddly controls, and it does not deserve permanent screen space.
        ValueRow(
            label = "大小和位置",
            value = "$orbSize dp",
            supporting = if (onLeft) "贴左边" else "贴右边",
            onClick = { showShape = true }
        )

        Spacer(Modifier.height(Space.xxl))

        SectionLabel("怎么用")

        Panel {
            Gesture("点一下", "先弹出「翻译哪段？」：选「屏幕上的消息」或「剪贴板里的文字」，确认后才开始翻译并出 3 条候选；点空白或取消不会动任何东西。")
            Spacer(Modifier.height(Space.md))
            Gesture("拖动", "拖到顺手的位置，松手自动贴边并记住。")
        }

        Spacer(Modifier.height(Space.xxl))

        SectionLabel("语音翻译（用不到可忽略）")

        Panel {
            Text(
                text = "双击悬浮球切到语音翻译，长按展开语言扇区，滑动选一个，说完就按那种语言写出来。看哪翻哪用不到这一块。",
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(Space.lg))

            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = arcLanguages.joinToString(" · ").ifBlank { "还没设置" },
                    color = TextHigh,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                QuietAction(text = "修改", onClick = { showArcLanguages = true })
            }
        }

        Spacer(Modifier.height(Space.xxl))

        SectionLabel("听写设置（用不到可忽略）")

        Panel {
            Text("模式", color = TextLow, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(Space.sm))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                modifier = Modifier.fillMaxWidth()
            ) {
                TranscriptionMode.values().forEach { mode ->
                    SideChoice(
                        label = mode.title,
                        active = currentMode == mode,
                        onClick = { prefsManager.setTranscriptionMode(mode) }
                    )
                }
            }

            Spacer(Modifier.height(Space.md))
            Text(
                text = currentMode.subtitle,
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )

            if (currentMode == TranscriptionMode.POST_PROCESS_CLEANUP) {
                Spacer(Modifier.height(Space.lg))
                Hairline()
                Spacer(Modifier.height(Space.lg))

                Text("风格", color = TextLow, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(Space.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    CleanupPreset.values().filter { it != CleanupPreset.CUSTOM }.forEach { preset ->
                        SideChoice(
                            label = preset.displayName,
                            active = currentPreset == preset,
                            onClick = { prefsManager.setCleanupPreset(preset) }
                        )
                    }
                }
                Spacer(Modifier.height(Space.md))
                Text(
                    text = currentPreset.description,
                    color = TextMid,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(Modifier.height(Space.lg))
            Hairline()
            Spacer(Modifier.height(Space.lg))

            Text("输出语言", color = TextLow, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(Space.sm))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = dictationLanguage.ifBlank { "按你说的原样" },
                    color = TextHigh,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                QuietAction(text = "修改", onClick = { showWriteIn = true })
            }
        }

        Spacer(Modifier.height(Space.xxl))

        SectionLabel("听写试音（用不到可忽略）")

        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MicButton(
                    isRecording = isRecording,
                    isProcessing = working,
                    amplitude = amplitude,
                    size = 48.dp,
                    prominent = true,
                    onClick = { micTap() }
                )

                Spacer(Modifier.width(Space.lg))

                Text(
                    text = when {
                        working -> "正在转写…"
                        isRecording && heardSoFar.isNotBlank() -> heardSoFar
                        isRecording -> "正在听，说完再点一下。"
                        transcript != null -> transcript!!
                        status != null -> status!!
                        else -> "点一下开始说。"
                    },
                    color = if (transcript != null || (isRecording && heardSoFar.isNotBlank())) TextHigh else TextMid,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )

                if (transcript != null) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(transcript ?: "")) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "复制",
                            tint = TextMid,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(Space.lg))
            Hairline()
            Spacer(Modifier.height(Space.lg))

            // Testing the translator belongs next to testing the microphone, not in a
            // section of its own halfway up the page. Both answer the same question.
            Text(
                text = "或者粘贴一段文字，翻译成 $translateTarget",
                color = TextLow,
                style = MaterialTheme.typography.labelSmall
            )
            Spacer(Modifier.height(Space.sm))

            OutlinedTextField(
                value = toTranslate,
                onValueChange = { toTranslate = it },
                modifier = Modifier.fillMaxWidth(),
                shape = CutCornerShape(Radius.control),
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = homeFieldColours(),
                placeholder = {
                    Text("粘贴要翻译的文字", color = TextLow, style = MaterialTheme.typography.bodyMedium)
                }
            )

            Spacer(Modifier.height(Space.md))
            PrimaryAction(
                text = if (translating) "正在翻译…" else "翻译",
                enabled = toTranslate.isNotBlank() && !translating,
                onClick = {
                    translating = true
                    translated = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            Translator.translate(toTranslate, prefsManager)
                        }
                        translating = false
                        translated = result.getOrElse { it.message ?: "这段没翻出来，检查网络或 Key。" }
                    }
                }
            )

            translated?.let { out ->
                Spacer(Modifier.height(Space.lg))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        text = out,
                        color = TextHigh,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(Space.md))
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(out)) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "复制", tint = TextMid, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    if (showShape) {
        RmblrSheet("大小和位置", { showShape = false }) {
            // Show the thing being sized, at the size being chosen. Reading "52" tells
            // you nothing about whether it is the right size for your thumb.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth().height(88.dp)
            ) {
                Orb(
                    phase = OrbPhase.IDLE,
                    amplitude = 0f,
                    size = orbSize.dp,
                    opacity = orbOpacity
                )
            }

            Spacer(Modifier.height(Space.sm))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("大小", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                Slider(
                    value = orbSize.toFloat(),
                    onValueChange = { orbSize = it.toInt(); orbPrefs.sizeDp = orbSize },
                    valueRange = 40f..80f,
                    steps = 7,
                    colors = sliderColours(),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(Space.md))
                Text("$orbSize", color = TextHigh, style = MaterialTheme.typography.labelLarge)
            }

            Spacer(Modifier.height(Space.md))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("上下位置", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                Slider(
                    value = bias,
                    onValueChange = { bias = it; orbPrefs.verticalBias = it },
                    valueRange = 0.05f..0.9f,
                    colors = sliderColours(),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(Space.md))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("贴边", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                SideChoice("左边", onLeft) { onLeft = true; orbPrefs.onLeftEdge = true }
                Spacer(Modifier.width(Space.sm))
                SideChoice("右边", !onLeft) { onLeft = false; orbPrefs.onLeftEdge = false }
            }

            Spacer(Modifier.height(Space.md))

            // See-through is a standing choice, not only something that happens after a
            // timeout. The preview above it moves with the slider, because a number
            // between 15 and 100 tells you nothing about whether you can still find it
            // on a photograph.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("不透明度", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                Slider(
                    value = orbOpacity,
                    onValueChange = { orbOpacity = it; orbPrefs.opacity = it },
                    valueRange = 0.15f..1f,
                    colors = sliderColours(),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(Space.md))
                Text(
                    "${(orbOpacity * 100).toInt()}%",
                    color = TextHigh,
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Spacer(Modifier.height(Space.lg))
            Hairline()
            Spacer(Modifier.height(Space.lg))

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("闲置时变淡", color = TextHigh, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "一段时间不碰就变暗变小，碰一下立刻恢复。",
                        color = TextLow,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.width(Space.md))
                Switch(
                    checked = idleFade,
                    onCheckedChange = { orbPrefs.idleFade = it; idleFade = it },
                    colors = homeSwitchColours()
                )
            }

            if (idleFade) {
                Spacer(Modifier.height(Space.md))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("多久后变淡", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                    Slider(
                        value = idleAfter.toFloat(),
                        onValueChange = { idleAfter = it.toInt(); orbPrefs.idleAfterSeconds = idleAfter },
                        valueRange = 2f..60f,
                        colors = sliderColours(),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(Space.md))
                    Text("${idleAfter}s", color = TextHigh, style = MaterialTheme.typography.labelLarge)
                }

                Spacer(Modifier.height(Space.md))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("变淡到", color = TextMid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                    Slider(
                        value = idleOpacity,
                        onValueChange = { idleOpacity = it; orbPrefs.idleOpacity = it },
                        valueRange = 0.15f..1f,
                        colors = sliderColours(),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(Space.md))
                    Text(
                        "${(idleOpacity * 100).toInt()}%",
                        color = TextHigh,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(Modifier.height(Space.lg))
            Text(
                text = "直接拖动悬浮球也可以调位置，松手后自动记住。",
                color = TextLow,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    if (showWriteIn) {
        RmblrSheet("听写输出语言", { showWriteIn = false }) {
            LanguageEntry(
                value = dictationLanguage,
                onValueChange = { prefsManager.setDictationLanguage(it) },
                suggestions = SUGGESTED_LANGUAGES,
                placeholder = "留空 = 你说什么语言就写什么语言"
            )
            Spacer(Modifier.height(Space.lg))
            Text(
                text = "用一种语言说，按另一种语言写出来。留空就不改，按你说的原样写。",
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    if (showArcLanguages) {
        RmblrSheet("扇形菜单里的语言", { showArcLanguages = false }) {
            Text(
                text = "最多 5 个，按顺序排在扇区上。双击悬浮球切到语音翻译，再长按选一个。",
                color = TextMid,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(Space.lg))
            ChipEditor(
                items = arcLanguages,
                onItemsChange = { orbPrefs.fanLanguages = it; arcLanguages = orbPrefs.fanLanguages },
                placeholder = "添加语言"
            )
        }
    }
}

@Composable
private fun sliderColours() = SliderDefaults.colors(
    thumbColor = Accent,
    activeTrackColor = Accent,
    inactiveTrackColor = Raised
)

@Composable
private fun Gesture(gesture: String, meaning: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.Start) {
        Text(
            text = gesture,
            color = Accent,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.width(84.dp)
        )
        Text(text = meaning, color = TextMid, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SideChoice(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .pressable(onClick = onClick)
            .clip(CutCornerShape(Radius.pill))
            .background(if (active) Accent else Raised)
            .padding(horizontal = Space.lg, vertical = Space.sm)
    ) {
        Text(
            text = label,
            color = if (active) OnAccent else TextMid,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
private fun homeSwitchColours() = SwitchDefaults.colors(
    checkedThumbColor = Ink,
    checkedTrackColor = Accent,
    checkedBorderColor = Accent,
    uncheckedThumbColor = TextLow,
    uncheckedTrackColor = Raised,
    uncheckedBorderColor = Line
)

@Composable
private fun homeFieldColours() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Accent,
    unfocusedBorderColor = Line,
    focusedTextColor = TextHigh,
    unfocusedTextColor = TextHigh,
    cursorColor = Accent,
    focusedContainerColor = Raised,
    unfocusedContainerColor = Raised
)
