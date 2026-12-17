package io.github.pastdaking.rmblr.orb

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import io.github.pastdaking.rmblr.MainActivity
import io.github.pastdaking.rmblr.R
import io.github.pastdaking.rmblr.ai.GameText
import io.github.pastdaking.rmblr.ai.Translator
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 实时翻译。
 *
 * ## 为什么单独一个服务
 *
 * 聊天翻译的浮层（[OrbOverlayService]）是**吃触摸**的——它要接收你的点击去挑回复。
 * 实时翻译要浮在游戏/视频上，如果沿用那个浮层，你就没法操作下面的应用了。
 *
 * 所以实时翻译自己开一个窗口：
 *
 * - `FLAG_NOT_TOUCHABLE` —— 触摸直接穿过去，底下的游戏照常点、照常滑。
 * - `FLAG_NOT_FOCUSABLE` —— 不抢输入焦点，你的键盘不会被打断。
 * - 只画译文，不画任何按钮。
 *
 * 唯一需要交互的地方（暂停/关闭）用一个**独立的、只占顶部一小条**的可触摸窗口，
 * 那个窗口不遮挡画面中部。
 *
 * ## 循环怎么跑
 *
 * 每隔一段时间截一次屏 → 本机 OCR → 跟上一帧比 → 只有**新出现的行**才送去翻译。
 * 翻过的句子记在缓存里，第二次出现直接用，不再花一次 API。
 *
 * 截屏走无障碍的 `takeScreenshot`（Android 11+），不需要录屏授权弹窗；
 * 画面只在本机识别，识别完立刻把图片丢掉，只把认出来的文字发给翻译模型。
 */
class LiveTranslateService : Service(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private lateinit var prefs: PreferencesManager
    private var clipboard: ClipboardManager? = null

    private var windowManager: WindowManager? = null

    /** 译文层：全屏、触摸穿透，只画文字。 */
    private var textView: android.view.View? = null
    private var textParams: WindowManager.LayoutParams? = null

    /** 控制条：只在顶部一小条，可触摸（暂停/关闭/复制最后一条）。 */
    private var barView: android.view.View? = null
    private var barParams: WindowManager.LayoutParams? = null

    private var overlayJob: Job? = null
    private var diff = LiveDiff()

    /** 自动判断语种：先拉丁（英文最多），认不出再试日/韩/中；记住上次成功的那个。 */
    private val detector = ScreenOcr.AutoDetector()

    /** 屏幕上当前显示的所有行（含已翻和待翻）。 */
    private var liveLines by mutableStateOf<List<LiveLine>>(emptyList())
    private var liveStage by mutableStateOf("")
    private var liveError by mutableStateOf<String?>(null)
    private var liveNotice by mutableStateOf<String?>(null)
    private var livePaused by mutableStateOf(false)

    @Volatile
    private var running = true

    /** 最近一次扫描出来的行。翻译回话到达时按它重算显示。 */
    @Volatile
    private var currentRows: List<LiveDiff.Row> = emptyList()

    companion object {
        private const val TAG = "LiveTranslate"
        private const val CHANNEL = "live_translate"
        private const val NOTIF_ID = 202

        /** 扫描间隔档位（毫秒）。快一点更实时，但更费电、更费 OCR。 */
        val INTERVALS = intArrayOf(1200, 2000, 3500)

        /** 档位的中文说明，给设置页用。 */
        val INTERVAL_LABELS = arrayOf("快（1.2 秒）", "中（2 秒）", "慢（3.5 秒）")

        /** 刚开始时先缓冲这么久，等画面场景稳定下来再开始扫。 */
        const val BUFFER_MS = 2500L

        /** 启动命令：开始实时翻译。 */
        const val ACTION_START = "io.github.pastdaking.rmblr.action.START_LIVE"
        const val ACTION_STOP = "io.github.pastdaking.rmblr.action.STOP_LIVE"

        fun start(context: Context) {
            val i = Intent(context, LiveTranslateService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveTranslateService::class.java))
        }

        /**
         * 服务还在不在。
         *
         * 实时翻译跑在独立服务里，首页看不见它的内部状态，
         * 只能问一下系统在不在跑这个服务——用来让首页的按钮显示对。
         */
        fun isRunning(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            @Suppress("DEPRECATION")
            val running = manager.getRunningServices(Int.MAX_VALUE)
            return running.any { it.service.className == LiveTranslateService::class.java.name }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        prefs = PreferencesManager.getInstance(this)
        clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        startForegroundNotification()
        addTextWindow()
        addBarWindow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                if (overlayJob == null) startLoop()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        overlayJob?.cancel()
        overlayJob = null
        runCatching { textView?.let { windowManager?.removeView(it) } }
        runCatching { barView?.let { windowManager?.removeView(it) } }
        textView = null
        barView = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- windows

    /**
     * 译文层：全屏 + 触摸穿透 + 不抢焦点。
     *
     * 这一层画的东西（译文）只是"贴"在画面上，不参与任何触摸分发，
     * 所以底下那个游戏/视频的点击、滑动、长按全都照常。
     */
    private fun addTextWindow() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            // 关键两行：不吃触摸、不抢焦点。
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val view = androidx.compose.ui.platform.ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@LiveTranslateService)
            visibility = android.view.View.VISIBLE
            setContent {
                MyApplicationTheme {
                    LiveOverlay(
                        working = !livePaused && overlayJob != null,
                        stage = liveStage,
                        lines = liveLines,
                        error = liveError,
                        notice = liveNotice,
                        density = resources.displayMetrics.density,
                        screenW = resources.displayMetrics.widthPixels,
                        screenH = resources.displayMetrics.heightPixels,
                        onCopyLine = { copyLine(it) },
                        onClose = { stopSelf() }
                    )
                }
            }
        }

        textView = view
        textParams = p
        runCatching { windowManager?.addView(view, p) }
    }

    /**
     * 控制条：只有顶部一条，可触摸。
     *
     * 它是实时翻译里唯一能点的东西，所以单独一个窗口：
     * 位置固定在顶部，只占一条窄条，不遮画面中部。
     */
    private fun addBarWindow() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            // 可触摸（这是控制条），但不抢焦点，键盘不会被打断。
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(6)
        }

        val view = androidx.compose.ui.platform.ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@LiveTranslateService)
            setContent {
                MyApplicationTheme {
                    LiveControlBar(
                        running = !livePaused,
                        lineCount = liveLines.count { it.zh.isNotBlank() },
                        onToggle = { togglePause() },
                        onClose = { stopSelf() }
                    )
                }
            }
        }

        barView = view
        barParams = p
        runCatching { windowManager?.addView(view, p) }
    }

    // ---------------------------------------------------------------- loop

    private fun startLoop() {
        diff = LiveDiff()
        liveLines = emptyList()
        liveError = null
        liveNotice = null
        liveStage = "准备中…"
        livePaused = false
        running = true

        overlayJob = scope.launch {
            // 先缓冲几秒：刚点开的时候画面往往还在切场景，这时候扫出来的
            // 文字是乱的。等画面稳了再开始，才不会翻出一堆莫名其妙的内容。
            liveStage = "缓冲中…"
            delay(BUFFER_MS)

            while (running) {
                if (livePaused) {
                    liveStage = "已暂停"
                    delay(400)
                    continue
                }
                val interval = currentInterval()
                liveStage = "扫描中…"
                val ok = scanOnce()
                if (!ok) {
                    // 出错时歇久一点，别在错误状态里疯狂重试。
                    delay(1500)
                    continue
                }
                delay(interval)
            }
        }
    }

    /** 当前扫描间隔（毫秒）。 */
    private fun currentInterval(): Long {
        val idx = prefs.getLiveIntervalIndex().coerceIn(0, INTERVALS.size - 1)
        return INTERVALS[idx].toLong()
    }

    /**
     * 扫一帧：截屏 → OCR → 找出新行 → 翻译 → 更新显示。
     *
     * @return false 表示这一步没能完成（截屏失败等），调用方会稍后重试。
     */
    private suspend fun scanOnce(): Boolean {
        val watcher = FieldWatcherService.instance
        if (watcher == null) {
            liveError = "无障碍服务没开：到 设置 → 无障碍 → 已下载的应用 →「看哪翻哪」打开，然后重新开始实时翻译。"
            liveStage = ""
            return false
        }

        // 截屏前把自己的译文层藏一下，否则会把自己写的字再认一遍。
        hideTextWindow()
        val shot = withTimeoutOrNull(12_000L) { watcher.captureScreen() }
        showTextWindow()
        if (shot == null || shot.isFailure) {
            liveError = shot?.exceptionOrNull()?.message ?: "截屏失败，再试一次。"
            liveStage = ""
            return false
        }

        val bitmap = shot.getOrThrow()
        // 用户手动指定了语种就照做；默认自动：先拉丁，认不出再试日/韩/中。
        val forced = when (prefs.getLiveOcrScript()) {
            "latin" -> OcrScript.LATIN
            "japanese" -> OcrScript.JAPANESE
            "korean" -> OcrScript.KOREAN
            "chinese" -> OcrScript.CHINESE
            else -> null
        }
        val ocr = if (forced != null) {
            ScreenOcr.readLines(bitmap, forced)
        } else {
            detector.read(bitmap)
        }
        runCatching { bitmap.recycle() }
        val ocrLines = ocr.getOrElse { emptyList() }

        // 认出来的行 → 归一 → 跟上一帧比
        //
        // 整行中文的直接丢掉：它不需要翻译，留着只会每帧重发一次请求。
        val rows = LiveDiff.canonicalKeys(
            ocrLines
                .filter { GameText.clean(listOf(it.text)).isNotEmpty() }
                .filter { !GameText.isChineseLine(it.text) }
                .map { LiveDiff.Row(it.text, LiveDiff.normalize(it.text), it.rect) }
        )
        diff.commitFrame(rows)
        // 记住当前这一帧。翻译回话可能晚一两拍才到，那时画面已经变了，
        // 拿旧的 rows 重算会把刚出现的新句子刷掉。
        currentRows = rows

        // 只有新出现的行才送去翻译。
        val fresh = diff.newRows(rows)
        if (fresh.isNotEmpty()) {
            diff.markInFlight(fresh)
            val texts = fresh.map { it.text }
            // 不阻塞这一轮扫描：翻译请求在后台跑，扫下一帧继续。
            scope.launch {
                val result = withContext(Dispatchers.IO) { Translator.translateLiveLines(texts, prefs) }
                result.onSuccess { pairs ->
                    // 模型回的行数和发过去的不一定对得上，按顺序对齐最稳。
                    fresh.forEachIndexed { i, row ->
                        val zh = pairs.getOrNull(i)?.zh.orEmpty()
                        diff.putTranslation(row, zh)
                    }
                    refreshLines(currentRows)
                    liveError = null
                }.onFailure { e ->
                    fresh.forEach { diff.failInFlight(it) }
                    liveError = "翻译失败：${e.message ?: "稍后再试"}"
                }
            }
        }

        refreshLines(rows)
        liveStage = ""
        return true
    }

    /** 按当前帧重新算一遍要显示的译文列表。 */
    private fun refreshLines(rows: List<LiveDiff.Row>) {
        val map = diff.translationsFor(rows)
        val out = ArrayList<LiveLine>(rows.size)
        for (r in rows) {
            val zh = map[r.key].orEmpty()
            if (zh.isBlank() && !diff.isInFlight(r)) continue
            out.add(LiveLine(r.text, zh, r.rect, pending = zh.isBlank()))
        }
        liveLines = out
    }

    // ---------------------------------------------------------------- actions

    private fun togglePause() {
        livePaused = !livePaused
        liveStage = if (livePaused) "已暂停" else ""
    }

    /** 点译文复制中文。 */
    private fun copyLine(index: Int) {
        val item = liveLines.getOrNull(index) ?: return
        val text = item.zh.ifBlank { item.src }
        if (text.isBlank()) return
        runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText("看哪翻哪", text)) }
        liveNotice = "已复制：${text.take(24)}"
        scope.launch {
            delay(1600)
            liveNotice = null
        }
    }

    /**
     * 截屏前把译文层藏起来。
     *
     * 不藏的话会把自己刚写的译文又认一遍，变成"自己翻译自己"的死循环。
     * 只藏译文层，控制条留着——它很小，藏了反而让人以为程序挂了。
     */
    private fun hideTextWindow() {
        textView?.visibility = android.view.View.INVISIBLE
    }

    private fun showTextWindow() {
        textView?.visibility = android.view.View.VISIBLE
    }

    // ---------------------------------------------------------------- plumbing

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "实时翻译", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "实时翻译运行时显示"
                }
            )
        }

        val open = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("实时翻译运行中")
            .setContentText("顶部小条可以暂停或关闭")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }.onFailure {
            Log.w(TAG, "foreground refused", it)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
