package io.github.pastdaking.rmblr.orb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.pastdaking.rmblr.MainActivity
import io.github.pastdaking.rmblr.R
import io.github.pastdaking.rmblr.ai.CloudMemory
import io.github.pastdaking.rmblr.ai.DictationController
import io.github.pastdaking.rmblr.ai.GameText
import io.github.pastdaking.rmblr.ai.Translator
import io.github.pastdaking.rmblr.audio.AudioRecorderManager
import io.github.pastdaking.rmblr.data.CleanupPreset
import io.github.pastdaking.rmblr.data.DictationHistoryItem
import io.github.pastdaking.rmblr.data.HistoryRepository
import io.github.pastdaking.rmblr.data.DictionaryRepository
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.update.UpdateRepository
import io.github.pastdaking.rmblr.data.TranscriptionMode
import io.github.pastdaking.rmblr.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

/** 一次生成要带回来的东西：当前对象、草稿箱、对象列表，以及模型的结果。 */
private data class GenerateResult(
    val person: String,
    val drafts: List<Triple<String, String, Long>>,
    val people: List<Pair<String, String>>,
    val result: Result<Translator.ReplySet>
)

/**
 * The orb.
 *
 * Rules it exists to enforce: it is only on screen when you are actually in a text
 * field, a tap dictates, a hold offers the four actions, a flick fires one of them
 * straight away, and whatever comes back is written into the field for you rather
 * than left on the clipboard for you to paste.
 */
class OrbOverlayService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var prefs: PreferencesManager
    private lateinit var orbPrefs: OrbPrefs
    private lateinit var profiles: AppProfileStore
    private lateinit var tones: ToneStore
    private lateinit var history: HistoryRepository
    private lateinit var recorder: AudioRecorderManager
    private lateinit var dictation: DictationController
    private var vibrator: Vibrator? = null

    private var windowManager: WindowManager? = null
    private var rootView: ComposeView? = null
    private lateinit var params: WindowManager.LayoutParams

    // Where the orb sits, in window pixels. Kept separately from [params] because the
    // window itself goes full screen while the menu is open.
    private var orbX = 0
    private var orbY = 0
    private var appliedSize = -1
    private var orbSize by mutableStateOf(52.dp)

    // How see-through the orb is, and whether it has been ignored long enough to get out
    // of the way. Read from prefs in the visibility loop rather than at start-up, for the
    // same reason size is: the home screen writes straight to prefs and nobody should
    // have to restart the orb to see a slider take effect.
    private var orbOpacity by mutableStateOf(1f)
    private var orbIdleOpacity by mutableStateOf(1f)
    private var orbFaded by mutableStateOf(false)

    /** When the orb was last touched, or last had something to do. */
    private var lastActivityAt = System.currentTimeMillis()

    // Compose state, so the overlay redraws itself when the gesture handler changes
    // them; there is no other observer to push an update through.
    private var menuOpen by mutableStateOf(false)
    private var highlighted by mutableStateOf(-1)
    private var orbOffset by mutableStateOf(IntOffset(0, 0))
    private var fanItems by mutableStateOf<List<String>>(emptyList())
    /** What each arc chip does, parallel to [fanItems]. */
    private var fanTones = emptyList<Tone>()
    private var fanLanguages = emptyList<String>()
    private var fanOpensRight by mutableStateOf(false)
    private var dragging = false
    /** Set when a hold cancelled a recording, so the matching ACTION_UP does nothing. */
    private var cancelledByHold = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var downAtMs = 0L
    private var startX = 0
    private var startY = 0
    private var longPress: Runnable? = null
    private var activeTone: Tone? = null
    private var activeTranslateTo: String? = null
    private var recordingStartedAt = 0L

    // Translation. The orb wears a globe when there is no text field to dictate into but
    // translating whatever is on the clipboard is still useful.
    private var translateMode by mutableStateOf(false)
    private var bubbleOpen by mutableStateOf(false)
    /** 补充信息页在前台时把悬浮球整层收起来（否则它会盖在编辑页上，朝点不到也看不全）。 */
    @Volatile
    private var promptOpen = false
    private var bubbleWorking by mutableStateOf(false)
    private var bubbleText by mutableStateOf<String?>(null)
    private var bubbleReplies by mutableStateOf<List<Translator.Reply>>(emptyList())
    private var bubbleNotice by mutableStateOf<String?>(null)
    private var bubbleError by mutableStateOf<String?>(null)
    private var bubbleIntent by mutableStateOf("")
    private var bubbleContext by mutableStateOf("")
    private var bubbleDraft by mutableStateOf("")
    private var bubbleRead by mutableStateOf("")
    private var bubbleTranslation by mutableStateOf("")
    private var bubbleBreakdown by mutableStateOf<List<Translator.Gloss>>(emptyList())
    private var bubbleFavs by mutableStateOf<List<String>>(emptyList())
    private var bubbleDrafts by mutableStateOf<List<Triple<String, String, Long>>>(emptyList())
    private var bubbleSource by mutableStateOf("")
    /** 这次气泡里的对方消息是从屏幕上读的（true）还是从剪贴板读的（false）。 */
    private var bubbleFromScreen by mutableStateOf(false)

    /**
     * 这次的内容是用户自己在选择器里勾出来的（不是应用替用户挑的）。
     *
     * 勾出来的来源可能是剪贴板、屏幕、或者两边都有，所以气泡里的来源标题要跟着变，
     * 不能还写成"对方（读屏）"——那等于又回到了"来源不明、用户不知道翻的是啥"。
     */
    /** 气泡顶部的来源标题。空 = 用默认那套（剪贴板 / 读屏）。 */
    private var bubbleSourceLabel by mutableStateOf("")

    /** 这段文字是截屏 + 本机 OCR 认出来的，不是从无障碍节点树读的。 */
    private var bubbleFromOcr by mutableStateOf(false)

    /** 离线 OCR 认字器：记住上次用成功的语种，下一次不用从头试。 */
    private val ocrDetector = ScreenOcr.AutoDetector()
    private var bubblePerson by mutableStateOf("")
    /** 记忆里的全部聊天对象（名字 → 背景摘要），供气泡顶部的切换条用。 */
    private var bubblePeople by mutableStateOf<List<Pair<String, String>>>(emptyList())
    /** 对象选择弹层是否打开。 */
    private var bubblePersonPicker by mutableStateOf(false)

    /**
     * 选内容面板：点悬浮球就自动打开，把读到的东西摆出来让人勾。
     *
     * 以前这一步是"应用自己挑出对方这一轮说了什么"，挑错的时候用户看到的是完全对不上的
     * 译文。猜错的代价太高，而用户一眼就能看出哪条该翻——所以改成摆出来让他点。
     */
    private var pickerOpen by mutableStateOf(false)
    /** 剪贴板里的候选。单独放一份：读剪贴板要等焦点（160ms），读屏是同步的，
     *  两者回填的先后顺序不固定——写进同一个变量会互相覆盖。 */
    private var pickerClip by mutableStateOf<List<Candidate>>(emptyList())
    /** 屏幕上的候选（无障碍节点树或截屏 OCR）。 */
    private var pickerScreen by mutableStateOf<List<Candidate>>(emptyList())
    /** 勾中的内容。用文本记，不用 id——候选列表会随"再读一次屏"重排，id 会漂。 */
    private var pickerChecked by mutableStateOf<Set<String>>(emptySet())
    /**
     * 用户这次打开面板后有没有亲手动过勾选。
     *
     * 默认勾好刚复制的几条之后，历史账本还要几百毫秒才读回来。账本回来时若用户
     * 已经自己点过了，就不能再用默认值把他的勾选冲掉。
     */
    private var pickerTouched = false
    /** 正在读剪贴板（要等焦点，160ms 左右）。 */
    private var pickerClipLoading by mutableStateOf(false)
    /** 正在读屏幕（截屏 OCR 可能要一两秒）。 */
    private var pickerScreenLoading by mutableStateOf(false)
    private var pickerNotice by mutableStateOf<String?>(null)

    /** 面板上那个「正在读…」：两边都在读才算在读。 */
    private val pickerLoading: Boolean
        get() = pickerClipLoading || pickerScreenLoading

    /** 面板里显示的完整清单：剪贴板在前、屏幕在后，跨组去重并重新编号。 */
    private val pickerCandidates: List<Candidate>
        get() = ContentPicker.merge(listOf(pickerClip, pickerScreen))

    // 游戏 / 视频画面翻译：截屏 → 本机 OCR → 翻译成中文，逐行浮在画面上。
    private var gameOpen by mutableStateOf(false)
    private var gameWorking by mutableStateOf(false)
    private var gameStage by mutableStateOf("")
    private var gameError by mutableStateOf<String?>(null)
    private var gameNotice by mutableStateOf<String?>(null)
    private var gameItems by mutableStateOf<List<GameItem>>(emptyList())
    private var gameJob: Job? = null
    /** 截屏那一下把整个悬浮层藏掉，否则截到的是自己的卡片而不是游戏画面。 */
    @Volatile
    private var capturing = false
    /** 当前前台包是不是游戏（FLAG_IS_GAME），按包名缓存，不每帧查。 */
    private var gamePkgChecked: String? = null
    private var gamePkgIsGame = false

    /**
     * The clipboard's own change notification. This is the signal that puts the orb on
     * screen, and the reason it is no longer sitting there permanently: no copy, no orb.
     * It only says THAT something changed, never what — reading the text still waits for
     * a deliberate tap.
     */
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        // Ignore our own writes. Pasting a dictation and copying a translation both go
        // through the clipboard, and neither should make the orb offer to translate the
        // thing it just produced. The label is readable in the background; the text is
        // not, which is exactly the split we want.
        val ours = runCatching {
            clipboard?.primaryClipDescription?.label?.toString()?.startsWith("RMBLR") == true
        }.getOrDefault(false)
        if (ours) {
            cachedClip = emptyList()
        } else {
            if (prefs.isTranslateEnabled()) OrbState.markCopied()
            // 顺手把内容存一份：Android 10+ 后台读剪贴板要靠抢焦点，那会让聊天窗口
            // 失去焦点、键盘当场收起。刚复制完的话，内容其实此刻就在手上。
            cachedClip = runCatching { readClipItemsNow() }.getOrDefault(emptyList())
            cachedClipAt = System.currentTimeMillis()
        }
    }
    private var clipboard: ClipboardManager? = null

    /**
     * 刚复制进来的内容（全部条目）。
     *
     * 抢焦点读剪贴板这招有个副作用：微信的输入框会失去焦点，键盘当场收起。
     * 用户是"复制完对方的话 → 点悬浮球"，这时候把键盘收走很别扭。
     * 所以复制那一刻就顺手存一份，点悬浮球时直接用存好的。
     */
    private var cachedClip by mutableStateOf<List<String>>(emptyList())
    private var cachedClipAt by mutableStateOf(0L)




    companion object {
        private const val TAG = "RmblrOrb"

        /**
         * How quickly the second tap has to land to count as a double tap.
         *
         * A single tap starts recording immediately — that responsiveness is the whole
         * feel of the orb and is not worth delaying to wait and see whether a second tap
         * is coming. So the second tap instead CANCELS the recording the first one
         * started, and switches mode. Nothing is lost: you cannot say anything
         * meaningful in a third of a second.
         */
        private const val DOUBLE_TAP_MS = 320L

        /** How long after a copy the orb stays offered before it gets out of the way. */
        private const val ARM_WINDOW_MS = 60_000L

        /** 复制时存下的剪贴板内容多久之内算数。 */
        private const val CLIP_CACHE_MS = 120_000L



    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        prefs = PreferencesManager.getInstance(this)
        orbPrefs = OrbPrefs(this)
        profiles = AppProfileStore(this)
        tones = ToneStore(this)
        history = HistoryRepository.getInstance(this)
        recorder = AudioRecorderManager(this)
        dictation = DictationController(prefs, recorder, DictionaryRepository.getInstance(this), history)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

        clipboard = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.also {
            runCatching { it.addPrimaryClipChangedListener(clipListener) }
        }

        OrbState.setMode(orbPrefs.mode)

        startForegroundNotification()
        addOverlay()
        watchVisibility()

        // The daily update check, from the one part of RMBLR that is reliably running.
        // The orb is a foreground service most people leave on all day, so this catches
        // the person who never opens the app itself — which, once it is set up, is the
        // point of the app. Throttled to once a day inside the repository, so starting
        // the service repeatedly costs nothing.
        scope.launch { runCatching { UpdateRepository.getInstance(this@OrbOverlayService).checkAndNotify() } }
    }

    override fun onDestroy() {
        runCatching { clipboard?.removePrimaryClipChangedListener(clipListener) }
        handler.removeCallbacksAndMessages(null)
        runCatching { rootView?.let { windowManager?.removeView(it) } }
        rootView = null
        OrbState.setPhase(OrbPhase.IDLE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- overlay

    private fun addOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        applyPlacementFromPrefs()

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = orbX
            y = orbY
        }

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@OrbOverlayService)
            setViewTreeViewModelStoreOwner(this@OrbOverlayService)
            setViewTreeSavedStateRegistryOwner(this@OrbOverlayService)
            visibility = View.GONE

            setContent { OrbContent() }
        }

        // While the bubble is up its own buttons need the touches, so the gesture layer
        // stands down. It consumes everything the rest of the time, which is why the fan
        // is driven from here rather than from Compose clickables.
        view.setOnTouchListener { _, event -> if (bubbleOpen || pickerOpen || gameOpen) false else onTouch(event) }

        rootView = view
        runCatching { windowManager?.addView(view, params) }
    }

    /** Puts the orb where the home screen says it should be, at the size it says. */
    private fun applyPlacementFromPrefs() {
        val diameter = dp(orbPrefs.sizeDp)
        orbX = if (orbPrefs.onLeftEdge) dp(8) else screenWidth() - diameter - dp(8)
        orbY = (screenHeight() * orbPrefs.verticalBias).toInt().coerceIn(dp(32), screenHeight() - diameter - dp(120))
    }

    /** Show it only while a field has the cursor, or while it is mid job. */
    private fun watchVisibility() {
        scope.launch {
            while (true) {
                // Only and only if something was just copied. An orb that is always on
                // screen is in the way; one that appears the moment you copy something,
                // and leaves a minute later, is a feature.
                val justCopied = prefs.isTranslateEnabled() && OrbState.copiedRecently(ARM_WINDOW_MS)

                // Anything that counts as the orb being IN USE — mid job, tone arc open,
                // bubble up. Computed before `show` because it has to override the
                // keyboard rule: holding the orb hides the keyboard, and issue #4 was
                // that doing so yanked the orb out from under the gesture that opened
                // the arc. You cannot pick a tone from a menu that vanishes.
                val busy = OrbState.phase.value != OrbPhase.IDLE || menuOpen || bubbleOpen || pickerOpen || gameOpen || gameWorking

                // 球只在“正在跟人聊天（输入框聚焦/键盘在）”或“刚复制过东西”或“自己开了常驻”或“在游戏/视频里”时出现。
                // 游戏/视频：横屏画面或 FLAG_IS_GAME 的应用，用同一个球点出「游戏画面翻译」。
                // 不再因为开了翻译+无障碍就永久浮在屏幕上——那会在任何页面挡住内容、随手一碰就触发。
                // "Keep it on screen" is an instruction, not a preference to be
                // second-guessed, so it wins over the keyboard rule rather than being
                // filtered by it.
                val inGame = orbPrefs.showInGame && (isLandscapeNow() || isGameApp())
                val show = !promptOpen && !capturing &&
                    (OrbState.shouldBeVisible(orbPrefs.requireKeyboard) ||
                        busy || justCopied || orbPrefs.alwaysVisible || inGame) &&
                    prefs.isFloatingAssistantEnabled()

                translateMode = prefs.isTranslateEnabled() && show

                // The home screen writes size and placement straight to prefs, so pick
                // up any change here rather than making the operator restart the orb.
                val wantSize = orbPrefs.sizeDp
                if (wantSize != appliedSize) {
                    appliedSize = wantSize
                    orbSize = wantSize.dp
                    applyPlacementFromPrefs()
                    applyOrbPosition()
                }
                orbOpacity = orbPrefs.opacity
                orbIdleOpacity = orbPrefs.idleOpacity

                // Being in use also keeps it awake without needing a touch.
                if (busy) lastActivityAt = System.currentTimeMillis()

                val v = rootView
                if (v != null) {
                    val want = if (show) View.VISIBLE else View.GONE
                    if (v.visibility != want) {
                        // Appearing counts as activity: an orb that arrives already
                        // faded is one you never see arrive.
                        if (want == View.VISIBLE) lastActivityAt = System.currentTimeMillis()
                        v.visibility = want
                    }
                }

                orbFaded = orbPrefs.idleFade && !busy &&
                    System.currentTimeMillis() - lastActivityAt >= orbPrefs.idleAfterSeconds * 1000L

                delay(150)
            }
        }
    }

    // ---------------------------------------------------------------- gestures

    private fun onTouch(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                // Touched, so it is awake — before anything else decides what the touch
                // meant, because coming back to full has to look instant.
                lastActivityAt = System.currentTimeMillis()
                orbFaded = false

                downRawX = event.rawX
                downRawY = event.rawY
                downAtMs = System.currentTimeMillis()
                startX = orbX
                startY = orbY
                dragging = false
                highlighted = -1

                longPress = Runnable {
                    if (!dragging) {
                        if (OrbState.phase.value == OrbPhase.RECORDING) {
                            // Issue #3: tapped it by accident and noticed too late for the
                            // double tap. Tapping again would FINISH and paste the silence.
                            // Hold is free here — the tone arc is meaningless once a
                            // recording is already running — so hold means throw it away.
                            haptic(28)
                            dictation.cancel()
                            OrbState.setPhase(OrbPhase.IDLE)
                            cancelledByHold = true
                        } else {
                            // 看哪翻哪：长按不再弹英文扇区菜单（用不到，误触只会困惑）。
                            haptic(10)
                        }
                    }
                }
                handler.postDelayed(longPress!!, 300)
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val travel = hypot(dx, dy)

                if (menuOpen) {
                    val next = if (travel > dp(46)) nearestFanItem(dx, dy) else -1
                    if (next != highlighted) {
                        highlighted = next
                        if (next >= 0) haptic(10)
                    }
                } else {
                    if (!dragging && travel > dp(12)) {
                        handler.removeCallbacks(longPress ?: Runnable {})
                        dragging = true
                    }
                    if (dragging) {
                        orbX = (startX + dx).toInt()
                        orbY = (startY + dy).toInt()
                        params.x = orbX
                        params.y = orbY
                        runCatching { windowManager?.updateViewLayout(rootView, params) }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress ?: Runnable {})
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val travel = hypot(dx, dy)
                val elapsed = System.currentTimeMillis() - downAtMs

                if (menuOpen) {
                    val chosen = highlighted
                    closeMenu()
                    if (chosen >= 0) {
                        if (OrbState.mode.value == OrbMode.TRANSLATE) {
                            fanLanguages.getOrNull(chosen)?.let { beginTranslation(it) }
                        } else {
                            fanTones.getOrNull(chosen)?.let { beginDictation(it) }
                        }
                    }
                } else if (dragging) {
                    if (elapsed < 300 && travel > dp(90)) {
                        // A flick, not a move: put the orb back and run that direction.
                        orbX = startX
                        orbY = startY
                        applyOrbPosition()
                        if (OrbState.mode.value == OrbMode.TRANSLATE) {
                            val slot = when (directionOf(dx, dy)) {
                                OrbDirection.UP -> 0
                                OrbDirection.LEFT -> 1
                                OrbDirection.RIGHT -> 3
                                OrbDirection.DOWN -> 4
                            }
                            val langs = orbPrefs.fanLanguages
                            beginTranslation(langs.getOrNull(slot) ?: langs.firstOrNull().orEmpty())
                        } else {
                            beginDictation(tones.byId(directionSlot(directionOf(dx, dy))))
                        }
                    } else {
                        snapToEdge()
                    }
                } else if (cancelledByHold) {
                    // The hold already threw the recording away; the finger coming back
                    // up must not be read as a fresh tap.
                    cancelledByHold = false
                } else {
                    val recording = OrbState.phase.value == OrbPhase.RECORDING
                    val quickSecondTap = recording &&
                        System.currentTimeMillis() - recordingStartedAt < DOUBLE_TAP_MS

                    when {
                        // Double tap: throw away the recording the first tap started and
                        // swap between dictating and translating.
                        quickSecondTap -> {
                            dictation.cancel()
                            val next = OrbState.toggleMode()
                            orbPrefs.mode = next
                            OrbState.setPhase(OrbPhase.IDLE)
                            haptic(28)
                        }
                        recording -> { haptic(12); finishDictation() }
                        else -> {
                            // 单击：自动打开「选内容」面板——把读到的东西摆出来让用户勾，
                            // 不再由应用自己猜「对方这一轮说了什么」（猜错过，代价太大）。
                            haptic(12)
                            openPicker()
                        }
                    }
                }
                dragging = false
            }
        }
        return true
    }

    /** The profile covering whatever app is in front right now. */
    private fun activeProfile(): AppProfile = profiles.profileFor(OrbState.currentPackage.value)

    private fun directionSlot(direction: OrbDirection): String {
        val p = activeProfile()
        return when (direction) {
            OrbDirection.UP -> p.up
            OrbDirection.DOWN -> p.down
            OrbDirection.LEFT -> p.left
            OrbDirection.RIGHT -> p.right
        }
    }

    private fun directionOf(dx: Float, dy: Float): OrbDirection = when {
        abs(dx) > abs(dy) -> if (dx < 0) OrbDirection.LEFT else OrbDirection.RIGHT
        else -> if (dy < 0) OrbDirection.UP else OrbDirection.DOWN
    }

    /**
     * Which chip on the arc the finger is pointing at.
     *
     * Compared by angle, so the exact distance does not matter once you are clear of the
     * orb: aim in the direction of the one you want and let go.
     */
    private fun nearestFanItem(dx: Float, dy: Float): Int {
        if (fanItems.isEmpty()) return -1
        val pointing = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        var best = -1
        var bestDelta = Float.MAX_VALUE
        for (i in fanItems.indices) {
            val target = fanAngleDegrees(i, fanItems.size, fanOpensRight)
            // Smallest angle between the two directions, 0 when they line up exactly.
            val delta = kotlin.math.abs(((pointing - target + 540f) % 360f) - 180f)
            if (delta < bestDelta) { bestDelta = delta; best = i }
        }
        // Anything pointing behind the fan is not a choice.
        return if (bestDelta <= 55f) best else -1
    }

    private fun openMenu() {
        orbOffset = IntOffset(orbX, orbY)

        // Open into the screen, away from whichever edge the orb is parked on, so no
        // option can end up off screen.
        fanOpensRight = orbX + dp(orbPrefs.sizeDp) / 2 < screenWidth() / 2

        // Exactly what this profile is for, nothing else. Seven chips on an arc was
        // clutter, and every extra one shrinks the angle you have to aim at.
        if (OrbState.mode.value == OrbMode.TRANSLATE) {
            fanLanguages = orbPrefs.fanLanguages
            fanTones = emptyList()
            fanItems = fanLanguages
        } else {
            val profile = activeProfile()
            fanTones = listOf(profile.up, profile.left, profile.tap, profile.right, profile.down)
                .distinct()
                .take(5)
                .map { tones.byId(it) }
            fanLanguages = emptyList()
            fanItems = fanTones.map { it.name }
        }

        menuOpen = true
        expandWindow()
    }

    /** Take the whole screen, so a fan or a bubble has somewhere to be drawn. */
    private fun expandWindow() {
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = WindowManager.LayoutParams.MATCH_PARENT
        params.x = 0
        params.y = 0
        runCatching { windowManager?.updateViewLayout(rootView, params) }
    }

    private fun closeMenu() {
        menuOpen = false
        highlighted = -1
        collapseWindow()
    }

    private fun collapseWindow() {
        params.width = WindowManager.LayoutParams.WRAP_CONTENT
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        applyOrbPosition()
    }

    private fun applyOrbPosition() {
        params.x = orbX
        params.y = orbY
        runCatching { windowManager?.updateViewLayout(rootView, params) }
    }

    private fun snapToEdge() {
        val diameter = dp(orbPrefs.sizeDp)
        orbPrefs.onLeftEdge = orbX + diameter / 2 < screenWidth() / 2
        orbPrefs.verticalBias = (orbY.toFloat() / screenHeight()).coerceIn(0.05f, 0.9f)
        applyPlacementFromPrefs()
        applyOrbPosition()
    }

    @Composable
    private fun OrbContent() {
        MyApplicationTheme {
            val phase by OrbState.phase.collectAsState()
            val amplitude by recorder.audioAmplitude.collectAsState()
            val density = resources.displayMetrics.density

            if (gameOpen) {
                GameOverlay(
                    working = gameWorking,
                    stage = gameStage,
                    error = gameError,
                    items = gameItems,
                    notice = gameNotice,
                    density = density,
                    screenW = screenWidth(),
                    screenH = screenHeight(),
                    onCopyItem = { copyGameLine(it) },
                    onRetry = { startGameTranslate() },
                    onClose = { closeGame() }
                )
            } else if (bubbleOpen) {
                TranslationBubble(
                    text = bubbleText,
                    replies = bubbleReplies,
                    notice = bubbleNotice,
                    error = bubbleError,
                    working = bubbleWorking,
                    onPick = { pickReply(it) },
                    onCopy = { copyBubble() },
                    onDismiss = { dismissBubble() },
                    intentText = bubbleIntent,
                    personName = bubblePerson,
                    hasExtra = bubbleContext.isNotBlank() || bubbleDraft.isNotBlank(),
                    readText = bubbleRead,
                    translation = bubbleTranslation,
                    breakdown = bubbleBreakdown,
                    source = bubbleSource,
                    sourceLabel = bubbleSourceLabel,
                    fromScreen = bubbleFromScreen,
                    fromOcr = bubbleFromOcr,
                    people = bubblePeople,
                    showPersonPicker = bubblePersonPicker,
                    onOpenPersonPicker = { openPersonPicker() },
                    onPickPerson = { pickPerson(it) },
                    onNewPerson = { newPerson() },
                    onClosePersonPicker = { bubblePersonPicker = false },
                    favs = bubbleFavs,
                    drafts = bubbleDrafts,
                    onFav = { favReply(it) },
                    onDraft = { draftReply(it) },
                    onPickDraft = { pickDraft(it) },
                    onRemoveDraft = { removeDraft(it) },
                    onRepick = { openPicker() },
                    onReadScreen = { openPickerThenReadScreen() },
                    onEditIntent = { editIntent() },
                    onRegenerate = { regenerate() }
                )
            } else if (pickerOpen) {
                ContentPickerPanel(
                    candidates = pickerCandidates,
                    checked = pickerChecked,
                    notice = pickerNotice,
                    loading = pickerLoading,
                    onToggle = { togglePick(it) },
                    onSetAll = { setAllPicks(it) },
                    onAddScreen = { readScreenIntoPicker() },
                    onConfirm = { confirmPicks() },
                    onDismiss = { dismissPicker() },
                    onGame = { startGameTranslate() },
                    onLive = { startLiveTranslate() }
                )
            } else if (menuOpen) {
                Box(modifier = Modifier.fillMaxSize()) {
                    OrbFan(
                        centre = DpOffset(
                            x = (orbOffset.x / density).dp + orbSize / 2,
                            y = (orbOffset.y / density).dp + orbSize / 2
                        ),
                        items = fanItems,
                        highlighted = highlighted,
                        openRight = fanOpensRight
                    )
                    Orb(
                        phase = phase,
                        amplitude = amplitude,
                        size = orbSize,
                        opacity = orbOpacity,
                        modifier = Modifier.offset(
                            x = (orbOffset.x / density).dp,
                            y = (orbOffset.y / density).dp
                        )
                    )
                }
            } else {
                val mode by OrbState.mode.collectAsState()
                Orb(
                    phase = phase,
                    amplitude = amplitude,
                    size = orbSize,
                    translate = translateMode || mode == OrbMode.TRANSLATE,
                    opacity = orbOpacity,
                    faded = orbFaded,
                    idleOpacity = orbIdleOpacity
                )
            }
        }
    }

    // ---------------------------------------------------------------- translation

    /**
     * 点悬浮球 → 自动打开选择器：把读到的东西摆出来，让用户勾哪几条翻哪几条。
     *
     * 不再由应用自己猜「对方这一轮说了什么」。猜错的代价太高——用户看到的是完全对不上的
     * 译文（自己的话、引用块里的旧话一起被翻了出来）。而用户一眼就能看出哪条该翻，
     * 所以把选择权交回去。
     */
    private fun openPicker() {
        if (pickerOpen || menuOpen || gameOpen) return
        // 从气泡里点「重新选内容」进来：先把气泡收掉，否则两个面板会抢同一个窗口。
        if (bubbleOpen) {
            bubbleOpen = false
            resetBubbleState()
        }
        haptic(12)
        pickerOpen = true
        pickerClip = emptyList()
        pickerScreen = emptyList()
        pickerChecked = emptySet()
        pickerTouched = false
        pickerNotice = null
        pickerClipLoading = true
        pickerScreenLoading = false
        expandWindow()

        // 读剪贴板：当前条目 + 自己攒的「复制账本」（历次复制过的内容）一起摆出来让用户勾。
        // Android 10+ 只给当前那一条，系统没有读剪贴板历史的接口，所以账本只能
        // 自己攒：每读一次记一次，用几次之后历次复制的都在这里。
        // 后台读剪贴板要靠焦点，得等一小会儿，所以是异步的。
        //
        // 面板一开就要能用：先用这次刚读到的那几条立刻铺上去并默认勾好（点一下主按钮
        // 就翻），账本在后台读，回来后再把历次条目补在下面。
        readClipboardItems { items ->
            val fresh = ContentPicker.fromClipboard(items)
            if (pickerOpen && fresh.isNotEmpty()) {
                pickerClip = fresh
                pickerChecked = ContentPicker.defaultChecked(fresh, items)
                pickerClipLoading = false
            }
            val ctx = applicationContext
            scope.launch {
                val ledger = withContext(Dispatchers.IO) {
                    runCatching { CloudMemory.rememberClips(ctx, prefs, items) }.getOrDefault(items)
                }
                if (!pickerOpen) return@launch
                val cands = ContentPicker.fromClipboard(ledger.take(20))
                pickerClip = cands
                // 用户在账本回来前已经自己点过勾选 → 保留他的，不拿默认值覆盖。
                if (!pickerTouched) pickerChecked = ContentPicker.defaultChecked(cands, items)
                pickerClipLoading = false
                if (cands.isEmpty()) {
                    pickerNotice = "剪贴板里没有内容。先在聊天里长按复制对方的话" +
                        "（可以多选，一次复制好几条），再点悬浮球；" +
                        "或者点下面的「读屏幕上的消息」。"
                }
            }
        }
    }

    /** 屏幕上读到的对话（对方+我）顺手记进当前对象的时间线，下次生成带着上下文。 */
    private fun rememberScreen(cands: List<Candidate>) {
        val entries = cands.mapNotNull { c ->
            val t = c.text.trim()
            if (t.isEmpty()) null
            else when {
                c.mine || c.tag == ContentPicker.TAG_MINE -> "me" to t
                c.tag == ContentPicker.TAG_OPPONENT -> "them" to t
                else -> "screen" to t
            }
        }
        if (entries.isEmpty()) return
        val ctx = applicationContext
        scope.launch { runCatching { CloudMemory.appendLog(ctx, prefs, entries) } }
    }

    /**
     * 打开选择器，顺手把屏幕上的消息也读进来。
     *
     * 气泡里那个「读屏幕上的消息」按钮走这条：用户明确说了要看屏幕，那就一次把两边
     * 都摆出来，不用先开面板再点一次「读屏幕上的消息」。
     */
    private fun openPickerThenReadScreen() {
        openPicker()
        readScreenIntoPicker()
    }

    /** 读剪贴板里的**全部**条目，不只是最近那一条。 */
    private fun readClipboardItems(then: (List<String>) -> Unit) {
        // 复制那一刻存下来的内容：直接用，不用抢焦点，也就不会把聊天窗口的键盘收走。
        val cached = cachedClip
        if (cached.isNotEmpty() && System.currentTimeMillis() - cachedClipAt < CLIP_CACHE_MS) {
            then(cached)
            return
        }

        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        runCatching { windowManager?.updateViewLayout(rootView, params) }

        // 窗口管理器需要一拍才真的把焦点交过来；同一帧读回来必定是 null。
        handler.postDelayed({
            val items = runCatching { readClipItemsNow() }.getOrDefault(emptyList())

            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { windowManager?.updateViewLayout(rootView, params) }
            then(items)
        }, 160)
    }

    /**
     * 直接读剪贴板里的全部条目。
     *
     * 多个 item 一起读：微信长按多选复制时，剪贴板里会躺着好几条消息。应用以前只取
     * `getItemAt(0)`（最近复制的那一条），对方说了三句就只翻一句。
     */
    private fun readClipItemsNow(): List<String> {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return emptyList()
        val clip = cm.primaryClip ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { i ->
            runCatching { clip.getItemAt(i).coerceToText(this).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
    }

    /** 勾一条 / 取消勾一条。勾选状态按文本记：候选列表会随「再读一次屏」重排，序号会漂。 */
    private fun togglePick(text: String) {
        pickerTouched = true
        pickerChecked = if (text in pickerChecked) pickerChecked - text else pickerChecked + text
    }

    /** 全选 / 清空。 */
    private fun setAllPicks(on: Boolean) {
        pickerTouched = true
        pickerChecked = if (on) pickerCandidates.map { it.text }.toSet() else emptySet()
    }

    /**
     * 再读一次屏幕上的消息，追加进候选清单（不清掉已有的剪贴板候选）。
     *
     * 无障碍节点树读不到时（微信不把消息正文交给系统），最后一张牌是截屏 + 本机离线
     * OCR。截屏前必须把自己的面板藏起来——面板盖在聊天上，截进来就是我们自己的字。
     */
    private fun readScreenIntoPicker() {
        if (pickerScreenLoading) return
        pickerScreenLoading = true
        pickerNotice = null
        haptic(12)

        // 先试节点树：便宜、准，而且不会惊动用户。
        val svc = FieldWatcherService.instance
        if (svc == null) {
            pickerScreenLoading = false
            pickerNotice = "无障碍服务没在运行。到 设置 → 无障碍 → 看哪翻哪 打开它，再点一次。"
            return
        }
        val dm = resources.displayMetrics
        val blocks = runCatching { svc.screenBlocks() }.getOrDefault(emptyList())
        val acc = ContentPicker.fromScreen(blocks, dm.widthPixels, dm.heightPixels)
        if (acc.isNotEmpty()) {
            pickerScreen = ContentPicker.merge(listOf(pickerScreen, acc))
            pickerScreenLoading = false
            rememberScreen(acc)
            return
        }

        scope.launch {
            val wasVisible = rootView?.visibility == View.VISIBLE
            if (wasVisible) {
                rootView?.visibility = View.INVISIBLE
                // 等一帧，让窗口真的从屏幕上消失，不然截进来还有我们自己的界面。
                delay(220)
            }
            val shot = svc.captureScreen()
            if (wasVisible) rootView?.visibility = View.VISIBLE
            val bmp = shot.getOrNull()
            if (bmp == null) {
                pickerScreenLoading = false
                pickerNotice = shot.exceptionOrNull()?.message
                    ?: runCatching { svc.readScreenHint() }.getOrNull()
                    ?: "没读到屏幕上的消息。再点一次「读屏幕上的消息」试试。"
                return@launch
            }
            val w = bmp.width
            val h = bmp.height
            val ocrBlocks = ocrDetector.readBlocks(bmp).getOrNull().orEmpty()
            runCatching { bmp.recycle() }
            val cands = ContentPicker.fromScreen(
                ocrBlocks.map {
                    ContentPicker.ScreenBlock(it.text, it.rect.left, it.rect.top, it.rect.right)
                },
                w,
                h
            )
            pickerScreen = ContentPicker.merge(listOf(pickerScreen, cands))
            pickerScreenLoading = false
            rememberScreen(cands)
            if (cands.isEmpty()) {
                pickerNotice = runCatching { svc.readScreenHint() }.getOrNull()
                    ?: "没从画面上认出文字。往上滚一点让对方的话露出来，再点一次。"
            }
        }
    }

    /** 确认：把勾中的那几条拼成一段，交给模型。 */
    private fun confirmPicks() {
        val selected = pickerCandidates.filter { it.text in pickerChecked }
        if (selected.isEmpty()) {
            pickerNotice = "先勾要翻的那几条。"
            return
        }
        val text = ContentPicker.join(selected)
        // 你勾选的内容记进这个对象的时间线（已经记过的不重复记）；下次生成能接上上下文。
        val ctx = applicationContext
        scope.launch {
            runCatching {
                CloudMemory.appendLog(ctx, prefs, selected.map {
                    (if (it.mine) "me" else "them") to it.text
                })
            }
        }
        pickerOpen = false
        pickerClip = emptyList()
        pickerScreen = emptyList()
        pickerChecked = emptySet()
        pickerTouched = false
        pickerNotice = null
        pickerClipLoading = false
        pickerScreenLoading = false

        resetBubbleState()
        bubbleSource = text
        bubbleSourceLabel = pickedLabel(selected)
        bubbleFromScreen = selected.any { it.tag != ContentPicker.TAG_CLIPBOARD }
        bubbleOpen = true
        expandWindow()
        haptic(14)
        generate(text)
    }

    /** 勾的内容来自哪儿，气泡里就写清楚——来源不明用户就没法判断译文对不对。 */
    private fun pickedLabel(selected: List<Candidate>): String {
        val clip = selected.count { it.tag == ContentPicker.TAG_CLIPBOARD }
        val scr = selected.size - clip
        return when {
            clip > 0 && scr > 0 -> "你选的（剪贴板 $clip 条 + 屏幕 $scr 条）："
            clip > 0 -> "你选的（剪贴板 $clip 条）："
            scr > 0 -> "你选的（屏幕 $scr 条）："
            else -> "你选的内容："
        }
    }

    private fun dismissPicker() {
        if (!pickerOpen) return
        pickerOpen = false
        pickerClip = emptyList()
        pickerScreen = emptyList()
        pickerChecked = emptySet()
        pickerTouched = false
        pickerNotice = null
        pickerClipLoading = false
        pickerScreenLoading = false
        collapseWindow()
    }

    /**
     * 新建对象落地：写进共用记忆、刷新对象列表、按新对象重新生成。
     *
     * 加对象失败（同名等）要明说，不然用户以为建好了，结果生成还是按旧对象来。
     */
    private fun finishNewPerson(name: String, background: String) {
        val ctx = applicationContext
        if (bubbleSource.isNotBlank()) {
            bubbleOpen = true
            expandWindow()
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                // 云端慢不该把人卡住：本地已经写好了，等不上就当成功。
                val r = withTimeoutOrNull(6_000) {
                    runCatching { CloudMemory.addPerson(ctx, prefs, name, "", background) }.getOrDefault(false)
                }
                r ?: true
            }
            val list = withContext(Dispatchers.IO) { CloudMemory.peopleList(ctx) }
            bubblePeople = list
            if (ok) {
                bubblePerson = name
                bubbleNotice = "已新建对象：$name"
            } else {
                bubbleNotice = "没能新建对象「$name」，可能已经有同名的了。"
            }
            if (bubbleSource.isNotBlank()) generate(bubbleSource)
        }
    }

    /**
     * 拉一次共用记忆，但不等它。
     *
     * 拉记忆是网络活，可能慢、可能没信号。用户点悬浮球是想要回复，不是想看进度条，
     * 所以这里的规矩是：先用本机缓存开干，记忆在后台慢慢拉，拉到了下次生成自然带上。
     */
    private fun refreshMemoryAsync(ctx: android.content.Context) {
        scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(6_000) { runCatching { CloudMemory.refresh(ctx, prefs) } }
        }
    }

    /** 打开对象选择弹层，顺手把最新的对象列表拉下来。 */
    private fun openPersonPicker() {
        haptic(12)
        bubblePersonPicker = true
        // 先把本机缓存里的对象摆出来，不等网络。
        bubblePeople = runCatching { CloudMemory.peopleList(applicationContext) }.getOrDefault(emptyList())
        scope.launch {
            val ctx = applicationContext
            val list = withContext(Dispatchers.IO) {
                withTimeoutOrNull(6_000) { runCatching { CloudMemory.refresh(ctx, prefs) } }
                CloudMemory.peopleList(ctx)
            }
            bubblePeople = list
        }
    }

    /**
     * 切换到某个对象：写回共用记忆（网页版那边也跟着变），然后按新对象重新生成。
     *
     * 不重新生成的话，候选回复还是按旧对象的关系来的，等于没换。
     */
    private fun pickPerson(name: String) {
        if (name.isBlank()) return
        haptic(12)
        bubblePersonPicker = false
        bubblePerson = name
        val ctx = applicationContext
        scope.launch {
            // 先把"当前对象"写回本机缓存（generate 会读它），再生成。
            // 顺序反了的话，这次生成还是按旧对象来的，等于没换。
            // 写回本身是网络活，最多等几秒：本地早就生效了，云端慢就让它慢慢传。
            withTimeoutOrNull(5_000) {
                runCatching { CloudMemory.setCurrent(ctx, prefs, name) }
            }
            val list = withContext(Dispatchers.IO) { CloudMemory.peopleList(ctx) }
            bubblePeople = list
            if (bubbleSource.isNotBlank()) generate(bubbleSource)
        }
    }

    /**
     * 新建对象。
     *
     * 新人往往一个对象都没有，卡在"必须有对象才能用"。这里只要一个名字就能先用起来，
     * 背景资料以后在记忆页补——先把路走通，不要求一次填全。
     */
    private fun newPerson() {
        haptic(12)
        bubblePersonPicker = false
        editIntent(bubblePeople, isNewPerson = true)
    }

    private fun resetBubbleState() {
        bubbleText = null
        bubbleReplies = emptyList()
        bubbleNotice = null
        bubbleError = null
        bubbleRead = ""
        bubbleTranslation = ""
        bubbleBreakdown = emptyList()
        bubbleFavs = emptyList()
        bubbleSource = ""
        bubbleSourceLabel = ""
        bubbleFromScreen = false
        bubbleFromOcr = false
        bubblePerson = ""
        bubbleIntent = ""
        bubbleContext = ""
        bubbleDraft = ""
    }

    /** 用 source 生成 3 条候选：先拉一次和网页共用的记忆，再把语境 + 意图拼进 prompt。 */
    private fun generate(source: String) {
        val intentNow = bubbleIntent
        val contextNow = bubbleContext
        val draftNow = bubbleDraft
        bubbleWorking = true
        bubbleNotice = null
        bubbleError = null
        bubbleRead = ""
        bubbleTranslation = ""
        bubbleBreakdown = emptyList()
        bubbleReplies = emptyList()
        bubbleText = null
        val ctx = applicationContext
        // 拉记忆放到后台：慢网时先拿缓存里的记忆开干，用户不用干等。
        refreshMemoryAsync(ctx)
        scope.launch {
            val (name, drafts, ppl, result) = withContext(Dispatchers.IO) {
                val person = CloudMemory.currentName(ctx)
                val mem = CloudMemory.memoryBlock(ctx)
                val ds = CloudMemory.draftsOf(ctx)
                val pl = CloudMemory.peopleList(ctx)
                GenerateResult(person, ds, pl, Translator.translateReplies(source, prefs, mem, intentNow, contextNow, draftNow))
            }
            bubblePerson = name
            bubbleDrafts = drafts
            bubblePeople = ppl
            bubbleWorking = false
            result
                .onSuccess {
                    bubbleReplies = it.replies
                    bubbleRead = it.read
                    bubbleTranslation = it.translation
                    bubbleBreakdown = it.breakdown
                    bubbleFavs = CloudMemory.favsOf(ctx, name)
                    bubbleText = it.raw
                    if (it.source.isNotBlank()) bubbleSource = it.source
                }
                .onFailure { bubbleError = it.message ?: "这次没翻出来，再点一下试试。" }
        }
    }

    /** 按气泡里填的意图就地重生成，不用再复制一次。 */
    private fun regenerate() {
        if (bubbleSource.isBlank() || bubbleWorking) return
        haptic(12)
        generate(bubbleSource)
    }

    /** 悬浮球气泡所在窗口是 FLAG_NOT_FOCUSABLE（不能抢聊天输入框的焦点），里面打不了字，
     *  所以点「我想表达的意思」弹一个小页面输入，回来立刻重生成。 */
    private fun editIntent(ignore: List<Pair<String, String>> = emptyList(), isNewPerson: Boolean = false) {
        haptic(12)
        IntentPrompt.newPersonMode = isNewPerson
        IntentPrompt.newPersonExisting = if (isNewPerson) ignore.map { it.first } else emptyList()
        IntentPrompt.initial = if (isNewPerson) {
            IntentPrompt.Result()
        } else {
            IntentPrompt.Result(bubbleIntent, bubbleContext, bubbleDraft, bubblePerson)
        }
        val ctx = applicationContext
        IntentPrompt.pending = { res ->
            // 回到聊天界面：把悬浮球放出来，按新填的内容重生成。
            promptOpen = false
            rootView?.visibility = View.VISIBLE
            IntentPrompt.newPersonMode = false
            bubbleIntent = res.intent
            bubbleContext = res.context
            bubbleDraft = res.draft
            if (isNewPerson) {
                // 新建对象：先把人加进记忆（加成功才会成为当前对象），再刷新列表。
                finishNewPerson(res.person, res.context)
            } else {
                if (res.person.isNotBlank() && res.person != bubblePerson) {
                    bubblePerson = res.person
                    // 换对象要写回共用记忆；不挡着生成，慢就慢
                    scope.launch { runCatching { CloudMemory.setCurrent(ctx, prefs, res.person) } }
                }
                if (bubbleSource.isNotBlank()) {
                    bubbleOpen = true
                    expandWindow()
                    generate(bubbleSource)
                }
            }
        }
        IntentPrompt.cancelled = {
            // 取消编辑：原气泡原样回来，不重生成
            promptOpen = false
            IntentPrompt.newPersonMode = false
            rootView?.visibility = View.VISIBLE
            if (bubbleSource.isNotBlank()) {
                bubbleOpen = true
                expandWindow()
            }
        }
        // 先把悬浮球收起来（它会盖在编辑页上），编辑页是独立 task，提交/取消后回到聊天界面
        promptOpen = true
        runCatching { rootView?.visibility = View.GONE }
        val started = runCatching {
            startActivity(
                Intent(this, IntentPromptActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                )
            )
        }.isSuccess
        if (!started) {
            promptOpen = false
            IntentPrompt.pending = null
            IntentPrompt.cancelled = null
            rootView?.visibility = View.VISIBLE
        }
    }

    /**
     * 点选一条候选：把英文直接写进当前聚焦的输入框（无障碍 ACTION_PASTE）。
     * 气泡保持打开，可以再点另一条往后拼，或者点空白处关掉。
     */
    private fun pickReply(reply: Translator.Reply) {
        val text = reply.en.trim()
        if (text.isEmpty()) return
        val written = insertText(text)
        haptic(if (written) 22 else 40)
        bubbleNotice = if (written) "已填进输入框" else "已复制，长按输入框粘贴"
        // 把这一轮（对方说的 + 我发的）记进和网页共用的记忆里；失败不打扰
        val them = bubbleSource
        if (them.isNotBlank()) {
            val ctx = applicationContext
            scope.launch { runCatching { CloudMemory.recordRound(ctx, prefs, them, text) } }
        }
    }

    /** 把一段英文写进正在输入的框（无障碍 ACTION_PASTE）；失败退回复制到剪贴板。 */
    private fun insertText(text: String): Boolean {
        val watcher = FieldWatcherService.instance
        val written = watcher?.insertAtCursor(text) == true
        if (!written) {
            runCatching {
                clipboard?.setPrimaryClip(ClipData.newPlainText("RMBLR", text))
            }
        }
        return written
    }

    /** 候选卡上的 ☆ 收藏：加到当前对象的 favs，写回共用记忆（网页版同款收藏）。 */
    private fun favReply(reply: Translator.Reply) {
        val en = reply.en.trim()
        if (en.isEmpty()) return
        val ctx = applicationContext
        val name = bubblePerson
        val had = bubbleFavs.contains(en)
        haptic(12)
        bubbleNotice = if (had) "已取消收藏" else "已收藏 ★（网页版收藏里也能看到）"
        bubbleFavs = if (had) bubbleFavs - en else bubbleFavs + en
        scope.launch {
            runCatching {
                if (had) CloudMemory.removeFav(ctx, prefs, name, en)
                else CloudMemory.addFav(ctx, prefs, name, en)
            }
        }
    }

    /** 候选卡上的 ＋ 草稿：放进草稿箱，写回共用记忆；气泡里点「草稿箱」就能直接用。 */
    private fun draftReply(reply: Translator.Reply) {
        val en = reply.en.trim()
        if (en.isEmpty()) return
        val ctx = applicationContext
        haptic(12)
        if (bubbleDrafts.any { it.first == en }) {
            bubbleNotice = "这条已经在草稿箱里了"
            return
        }
        bubbleDrafts = bubbleDrafts + Triple(en, reply.zh, System.currentTimeMillis())
        bubbleNotice = "已存进草稿箱（点下方「草稿箱」可直接填入输入框）"
        scope.launch {
            runCatching { CloudMemory.addDraft(ctx, prefs, en, reply.zh) }
        }
    }

    /** 气泡草稿箱里点「填入输入框」：把那条草稿写进聊天输入框，不用离开气泡。 */
    private fun pickDraft(index: Int) {
        val d = bubbleDrafts.getOrNull(index) ?: return
        val written = insertText(d.first)
        haptic(if (written) 22 else 40)
        bubbleNotice = if (written) "已从草稿箱填进输入框" else "已复制草稿，长按输入框粘贴"
    }

    /** 气泡草稿箱里点「删除」。 */
    private fun removeDraft(index: Int) {
        val d = bubbleDrafts.getOrNull(index) ?: return
        val ctx = applicationContext
        haptic(12)
        bubbleDrafts = bubbleDrafts.filterIndexed { i, _ -> i != index }
        bubbleNotice = "已删除草稿"
        scope.launch {
            runCatching {
                // 按 en 文本找下标删，避免本地列表和云端快照下标错位
                val now = CloudMemory.draftsOf(ctx)
                val real = now.indexOfFirst { it.first == d.first }
                if (real >= 0) CloudMemory.removeDraft(ctx, prefs, real)
            }
        }
    }

    // ---------------------------------------------------------------- game / video screen translate

    /** 横屏画面（游戏、全屏视频）也算“游戏/视频场景”，不需要额外配置。 */
    private fun isLandscapeNow(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** 当前前台应用声明了 FLAG_IS_GAME（Play/应用商店标注为游戏）。 */
    private fun isGameApp(): Boolean {
        val pkg = OrbState.currentPackage.value ?: return false
        if (pkg == packageName) return false
        if (pkg != gamePkgChecked) {
            gamePkgChecked = pkg
            gamePkgIsGame = runCatching {
                val info = packageManager.getApplicationInfo(pkg, 0)
                (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            }.getOrDefault(false)
        }
        return gamePkgIsGame
    }

    /**
     * 开实时翻译：切到 [LiveTranslateService]。
     *
     * 之所以是**另一个服务**，是因为聊天浮层要吃你的点击（挑回复、选来源），
     * 而实时翻译必须把触摸整个让给底下的游戏/视频。两者用不同的窗口，
     * 一个接你的手，一个只负责显示。
     */
    private fun startLiveTranslate() {
        pickerOpen = false
        collapseWindow()
        haptic(14)
        runCatching {
            LiveTranslateService.start(this)
        }.onFailure {
            haptic(30)
            OrbState.setPhase(OrbPhase.FAILED, "实时翻译起不来：${it.message ?: "再试一次"}")
        }
    }


    /**
     * 游戏 / 视频画面翻译：截屏 → 本机 OCR → 把识别出的英文行交给模型翻成中文 → 浮层列出来。
     * 点一次走完全程，不需要复制文字；截图只在内存里存在，识别完立刻回收。
     */
    private fun startGameTranslate() {
        if (gameWorking) return
        gameJob?.cancel()
        gameJob = null
        pickerOpen = false
        gameOpen = true
        gameWorking = true
        gameError = null
        gameNotice = null
        gameItems = emptyList()
        gameStage = "正在截屏…"
        haptic(14)

        val watcher = FieldWatcherService.instance
        if (watcher == null) {
            gameWorking = false
            gameError = "无障碍服务没开：到 设置 → 无障碍 → 已下载的应用 →「看哪翻哪」打开，再回来点「重新截屏」。"
            expandWindow()
            return
        }

        // 先把悬浮层整层藏掉，截到的是游戏画面而不是上面这张卡片。
        capturing = true
        runCatching { rootView?.visibility = View.GONE }
        expandWindow()

        gameJob = scope.launch {
            delay(320)
            val shot = withTimeoutOrNull(12_000L) { watcher.captureScreen() }
                ?: Result.failure(IllegalStateException("截屏没回应（等了 12 秒），再点「重新截屏」试试。"))
            capturing = false
            runCatching { rootView?.visibility = View.VISIBLE }
            if (shot.isFailure) {
                gameWorking = false
                gameError = shot.exceptionOrNull()?.message ?: "截屏失败，再点一次「重新截屏」。"
                return@launch
            }
            val bitmap = shot.getOrThrow()
            gameStage = "正在认画面里的文字…"
            val ocr = ScreenOcr.readLines(bitmap)
            runCatching { bitmap.recycle() }
            val ocrLines = ocr.getOrElse { emptyList() }
            val cleaned = GameText.clean(ocrLines.map { it.text })
            if (cleaned.isEmpty()) {
                gameWorking = false
                gameError = if (ocr.isFailure) {
                    "文字识别出错：${ocr.exceptionOrNull()?.message ?: "再点一次「重新截屏」"}"
                } else {
                    "画面里没认出英文。等字幕/提示出来再点「重新截屏」；画面太暗或字太小也会认不出。"
                }
                return@launch
            }
            // 每行原文对应它在屏幕上的像素框：译文直接盖回原位。
            val boxByKey = HashMap<String, Rect>()
            for (l in ocrLines) {
                val k = ocrKey(l.text)
                if (k.isNotEmpty() && !boxByKey.containsKey(k) && l.rect.width() > 0 && l.rect.height() > 0) {
                    boxByKey[k] = l.rect
                }
            }
            val fallbackBoxes: List<Rect?> = cleaned.map { boxByKey[ocrKey(it)] }
            // 先把原文标签摆到原位，翻译回来再就地换成中文，不用干等。
            gameItems = cleaned.mapIndexed { i, src -> GameItem(src, src, fallbackBoxes.getOrNull(i)) }
            gameStage = "认出 ${cleaned.size} 行，正在翻成中文…"
            val result = withContext(Dispatchers.IO) { Translator.translateGameLines(cleaned, prefs) }
            result.onSuccess { list ->
                gameItems = list.mapIndexed { i, pr ->
                    val box = boxByKey[ocrKey(pr.src)] ?: fallbackBoxes.getOrNull(i)
                    GameItem(pr.src, pr.zh, box)
                }
                gameError = null
            }.onFailure { e ->
                gameItems = emptyList()
                gameError = "文字认出来了，但翻译没成功：${e.message ?: "再点一次「重新截屏」。"}"
            }
            gameWorking = false
        }
    }

    /** OCR 行与模型回传原文对齐用的归一化 key。 */
    private fun ocrKey(s: String): String = s.replace(Regex("\\s+"), " ").trim().lowercase()

    /** 点画面上的某条译文标签：复制中文译文。 */
    private fun copyGameLine(index: Int) {
        val p = gameItems.getOrNull(index) ?: return
        val text = p.zh.ifBlank { p.src }
        if (text.isBlank()) return
        runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText("RMBLR game", text)) }
        haptic(16)
        gameNotice = "已复制：${text.take(30)}"
    }

    private fun closeGame() {
        gameJob?.cancel()
        gameJob = null
        capturing = false
        gameOpen = false
        gameWorking = false
        gameError = null
        gameNotice = null
        gameStage = ""
        gameItems = emptyList()
        collapseWindow()
    }

    private fun copyBubble() {
        val text = bubbleText ?: return
        runCatching {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("RMBLR translation", text))
        }
        haptic(18)
        dismissBubble()
    }

    private fun dismissBubble() {
        // Done with that copy: the orb has no reason to stay on screen.
        OrbState.clearCopied()
        translateMode = prefs.isTranslateEnabled()
        bubbleOpen = false
        pickerOpen = false
        bubbleWorking = false
        resetBubbleState()
        bubbleDrafts = emptyList()
        collapseWindow()
    }

    // ---------------------------------------------------------------- dictation

    /** Record, then hand back what was said in [language] rather than as it was said. */
    private fun beginTranslation(language: String) {
        if (language.isBlank()) {
            OrbState.setPhase(OrbPhase.FAILED, "扇形菜单里还没设语言。")
            handler.postDelayed({ OrbState.setPhase(OrbPhase.IDLE) }, 1600)
            return
        }
        activeTone = null
        activeTranslateTo = language
        recordingStartedAt = System.currentTimeMillis()
        OrbState.setPhase(OrbPhase.RECORDING)
        haptic(20)
        dictation.begin(translating = true)
    }

    private fun beginDictation(tone: Tone?) {
        // A tone the current engine cannot honour is dropped here rather than silently
        // ignored later, so what happens matches what Settings said would happen.
        activeTone = tone?.takeIf { prefs.getEngine().supportsTone }
        activeTranslateTo = null
        recordingStartedAt = System.currentTimeMillis()
        OrbState.setPhase(OrbPhase.RECORDING)
        haptic(20)
        dictation.begin()
    }

    private fun finishDictation() {
        val tone = activeTone
        OrbState.setPhase(OrbPhase.WORKING)
        haptic(14)

        scope.launch {
            // A plain tap asks for no tone, which means no rewriting call at all: the
            // words go straight into the field instead of taking a detour through a
            // second model first.
            val result = withContext(Dispatchers.IO) {
                dictation.finish(tone?.prompt, activeTranslateTo)
            }

            result.onSuccess { (raw, cleaned) ->
                // Said nothing: do nothing. No paste, no error, no history entry.
                if (cleaned.isBlank()) {
                    OrbState.setPhase(OrbPhase.IDLE)
                    return@onSuccess
                }
                history.addHistoryItem(
                    DictationHistoryItem(
                        rawText = raw,
                        cleanedText = cleaned,
                        mode = TranscriptionMode.POST_PROCESS_CLEANUP,
                        preset = CleanupPreset.SMART_CLEAN
                    )
                )
                val watcher = FieldWatcherService.instance
                val written = watcher?.insertAtCursor(cleaned) == true
                // The failure message promises the words are on the clipboard. With the
                // accessibility service off nothing has put them there, so do it here —
                // otherwise the promise is a lie and the dictation is simply gone.
                if (!written && watcher == null) {
                    runCatching {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("RMBLR", cleaned))
                    }
                }
                OrbState.setPhase(
                    if (written) OrbPhase.DONE else OrbPhase.FAILED,
                    if (written) null else "已复制。在无障碍里打开「看哪翻哪」即可自动粘贴。"
                )
                haptic(if (written) 24 else 40)
            }.onFailure { err ->
                OrbState.setPhase(OrbPhase.FAILED, err.message)
                haptic(40)
            }

            delay(1200)
            OrbState.setPhase(OrbPhase.IDLE)
        }
    }

        // ---------------------------------------------------------------- plumbing

    private fun startForegroundNotification() {
        val channelId = "ilight_orb"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "看哪翻哪悬浮球", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "输入时保持悬浮球可用"
                }
            )
        }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )


        val notification: Notification = androidx.core.app.NotificationCompat.Builder(this, channelId)
            .setContentTitle("看哪翻哪")
            .setContentText("点输入框时会出现悬浮球")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MIN)
            .build()

        // The orb only holds an overlay; it never records from this service. Claiming the
        // microphone type while idle is what Android 16 kills the process for.
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

        val ok = runCatching {
            ServiceCompat.startForeground(this, 101, notification, type)
        }.isSuccess

        if (!ok) {
            // Never let a refused type take the whole service down with it.
            Log.w(TAG, "foreground type $type refused; falling back")
            runCatching {
                ServiceCompat.startForeground(
                    this, 101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
        }
    }

    private fun haptic(ms: Long) {
        if (!prefs.isHapticEnabled()) return
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(ms)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun screenWidth(): Int = resources.displayMetrics.widthPixels
    private fun screenHeight(): Int = resources.displayMetrics.heightPixels
}
