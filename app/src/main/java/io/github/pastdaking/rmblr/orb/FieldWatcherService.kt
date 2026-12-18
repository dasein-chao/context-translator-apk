package io.github.pastdaking.rmblr.orb

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * The only Android API that can answer "is the cursor in a text box right now" and
 * "put this text where the cursor is" for an app you are not.
 *
 * Without it the orb has to sit on screen permanently and hand you the clipboard to
 * paste yourself, which is exactly the behaviour we are getting rid of.
 */
class FieldWatcherService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: FieldWatcherService? = null
            private set

        fun isRunning(): Boolean = instance != null

        /**
         * Labels on the text-selection toolbar that mean "this went to the clipboard".
         *
         * A backstop, not the main signal. Android will not deliver a clipboard change
         * to an app that is not in front, so on some versions the overlay's own listener
         * stays silent and this is what notices instead. Matching on a label is
         * unavoidably language-bound, which is why selecting text arms the orb too — the
         * two together cover the cases either one misses.
         */
        private val COPY_LABELS = setOf(
            "copy", "cut", "copy text", "copy link", "copy link address",
            "kopieer", "copier", "kopieren", "kopiëren", "copiar", "copia",
            "kopiraj", "kopiuj", "копировать", "복사", "コピー", "复制", "نسخ"
        )

        /**
         * Class names that mean "you type in this" even when the node forgets to say so.
         *
         * A last resort behind [AccessibilityNodeInfo.isEditable] and the input type,
         * for the widgets that report neither.
         */
        private val EDITABLE_CLASS_HINTS = listOf(
            "EditText", "AutoCompleteTextView", "SearchView", "TextInput", "TextField"
        )

        /**
         * 节点名里带这些词的，多半是聊天软件的那个输入框。
         *
         * 有些软件不用系统的 EditText，而是自己写一个类名带 ChatInput / MessageInput
         * 的输入框。只认 EditText 就会漏掉它——漏掉就等于输入框那一带没被划掉，
         * 输入框的提示语会被当成对方刚说的话。
         */
        private val INPUT_FIELD_CLASS_HINTS = listOf(
            "EditText", "TextInput", "AutoCompleteTextView", "TextField",
            "ChatInput", "MessageInput", "InputBox", "SearchView"
        )

        /** How long after the last event we keep re-asking quickly. */
        private const val BURST_MS = 1_500L

        /** Gap between the quick re-asks inside that window. */
        private const val BURST_STEP_MS = 150L

        /** Gap between re-asks once things have settled and the orb is up. */
        private const val STEADY_STEP_MS = 500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastEventAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wake()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        OrbState.setInputFocused(false)
        // Nothing else can see the keyboard, so leave the answer as "no idea" rather
        // than a stale "yes" that would keep the orb pinned on screen.
        OrbState.setKeyboardVisible(false)
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                // Knowing the app is free here and it is what per-app profiles run on.
                OrbState.setCurrentPackage(event.packageName?.toString())
                wake()
                noticeCopy(event)
            }
        }
    }

    /**
     * Re-ask now, and keep re-asking for a moment.
     *
     * The event that tells us a text box took the cursor routinely arrives *before* the
     * node tree agrees: ask at that instant and [findFocus] says nothing is focused, and
     * because nothing else was going to happen, the orb then stayed away until the next
     * keystroke shook another event loose. That is the "it only turns up once I start
     * typing" bug. So an event no longer answers the question once — it starts a short
     * burst of re-asks, and while a field really is focused the burst settles into a
     * slow tick that notices the field going away again.
     */
    private fun wake() {
        lastEventAt = SystemClock.uptimeMillis()
        handler.removeCallbacks(recheck)
        handler.post(recheck)
    }

    private val recheck = object : Runnable {
        override fun run() {
            val keyboard = keyboardIsUp()
            OrbState.setKeyboardVisible(keyboard)

            val focused = fieldIsFocused(keyboard)
            OrbState.setInputFocused(focused)

            val settled = SystemClock.uptimeMillis() - lastEventAt > BURST_MS
            // Idle at the home screen there is nothing to watch, so this stops dead
            // rather than ticking in the background for the sake of it.
            if (!settled) handler.postDelayed(this, BURST_STEP_MS)
            else if (focused || keyboard) handler.postDelayed(this, STEADY_STEP_MS)
        }
    }

    /**
     * Is the on-screen keyboard actually up right now?
     *
     * The only honest way to ask on modern Android. There is no public "is the IME
     * showing" call for an app that is not the one being typed into: WindowInsets answer
     * for your own window, and the orb's window deliberately never takes focus, so it
     * would always be told no. Listing the windows and looking for the input-method one
     * is what is left, and it needs nothing RMBLR does not already hold — the
     * accessibility service is declared with flagRetrieveInteractiveWindows already,
     * because findFocus needs it.
     *
     * A zero-height input-method window does not count: several keyboards, Samsung's
     * included, keep theirs in the list while it is collapsed.
     */
    private fun keyboardIsUp(): Boolean = runCatching {
        windows.any { w ->
            w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                Rect().also { w.getBoundsInScreen(it) }.height() > 0
        }
    }.getOrDefault(false)

    /**
     * Whether the orb should consider you to be writing something.
     *
     * A focused editable node is the good answer. The keyboard being up is the honest
     * fallback: plenty of fields — Compose ones, anything inside a WebView, a launcher's
     * own search box — never surface as a focused editable node to an outside service,
     * and an orb that refuses to appear in those is worse than one that appears while
     * the keyboard is up for some other reason. The keyboard is only ever up because
     * something, somewhere, is taking text.
     */
    private fun fieldIsFocused(keyboardUp: Boolean): Boolean {
        val node = focusedEditableNode()
        if (node != null) {
            node.recycle()
            return true
        }
        return keyboardUp
    }

    /**
     * Spot the moment text goes to the clipboard, so the orb can appear then and only
     * then. Nothing here reads the clipboard — it only decides whether to offer.
     */
    private fun noticeCopy(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                // A real selection in something you are reading rather than writing. A
                // caret moving in a text box is also a "selection change" and must not
                // count, or the orb would appear every time you tapped mid-sentence.
                val selected = event.toIndex - event.fromIndex
                if (selected > 0 && !sourceIsEditable(event)) OrbState.markCopied()
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val label = (event.text.joinToString(" ").ifBlank {
                    event.contentDescription?.toString().orEmpty()
                }).trim().lowercase()
                if (label.isNotEmpty() && label in COPY_LABELS) OrbState.markCopied()
            }
        }
    }

    private fun sourceIsEditable(event: AccessibilityEvent): Boolean {
        val node = runCatching { event.source }.getOrNull() ?: return false
        val editable = node.looksEditable()
        node.recycle()
        return editable
    }

    /**
     * Does anything you can type into hold the cursor, anywhere on screen?
     *
     * [findFocus] alone is documented to search every window and in practice does not:
     * it goes quiet for windows that are not the active one, which is how a launcher's
     * search box or a panel over another app ends up looking unfocused. So the search
     * falls back to the active window's own tree and then to every window in the list.
     * The caller owns the returned node and must recycle it.
     */
    private fun focusedEditableNode(): AccessibilityNodeInfo? {
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.let { node ->
            if (node.looksEditable()) return node
            node.recycle()
        }

        runCatching { rootInActiveWindow }.getOrNull()?.let { root ->
            val node = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            root.recycle()
            if (node != null) {
                if (node.looksEditable()) return node
                node.recycle()
            }
        }

        runCatching { windows }.getOrNull().orEmpty().forEach { window ->
            if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@forEach
            val root = runCatching { window.root }.getOrNull() ?: return@forEach
            val node = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            root.recycle()
            if (node != null) {
                if (node.looksEditable()) return node
                node.recycle()
            }
        }

        return null
    }

    /**
     * Four ways of asking "can I type in this", because one is not enough.
     *
     * `isEditable` is the right question and plenty of widgets answer it wrongly — most
     * of Compose's own text fields on older versions, and much of what a WebView
     * exposes. A non-zero input type and an offered SET_TEXT action both mean the same
     * thing from the other direction, and the class name catches the rest.
     */
    private fun AccessibilityNodeInfo.looksEditable(): Boolean {
        if (isEditable) return true
        if (inputType != 0) return true
        val name = className?.toString().orEmpty()
        if (EDITABLE_CLASS_HINTS.any { name.contains(it, ignoreCase = true) }) return true
        return runCatching {
            actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id }
        }.getOrDefault(false)
    }

    /**
     * Drop [text] in at the cursor.
     *
     * Paste first: it respects the caret and the app's own input handling. Only if the
     * field refuses to paste do we rewrite its whole contents, because that is the
     * version that can lose what was already typed.
     *
     * The clipboard is loaded before anything is attempted and deliberately left loaded
     * whatever happens, including when no field can be found at all — the failure the
     * user sees says "Copied", and it has to be true or a whole dictation is gone.
     */
    fun insertAtCursor(text: String): Boolean {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText("RMBLR", text)) }

        val node = focusedEditableNode() ?: return false
        try {
            if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return true

            val existing = node.text?.toString().orEmpty()
            val start = node.textSelectionStart.takeIf { it >= 0 } ?: existing.length
            val end = node.textSelectionEnd.takeIf { it >= 0 } ?: existing.length
            val lo = minOf(start, end).coerceIn(0, existing.length)
            val hi = maxOf(start, end).coerceIn(0, existing.length)
            val merged = existing.substring(0, lo) + text + existing.substring(hi)

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
            }
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } finally {
            node.recycle()
        }
    }

    /**
     * 读当前屏幕上那个 App 的文字（聊天消息），用来免复制直接翻译。
     *
     * 只认"当前真正在前台的那个应用窗口"，不再遍历所有窗口；只取叶子文本节点（有子文本的
     * 父容器不重复收）；跳过输入框、可点击的短标签（按钮/导航/表情/发送）、时间戳、纯符号，
     * 以及常见界面词。
     *
     * 采集时必须带上每行的横坐标：聊天软件里自己的气泡靠右、对方靠左，这是分辨"哪句是我
     * 说的"的唯一可靠办法，而分不清就会把我的话当成对方的话送进模型。
     *
     * 判断哪些该收、收到哪一条为止，都在 [ScreenText] 这个纯函数里，read screen 只管
     * 摊平节点树。
     */
    fun screenText(): String = runCatching {
        val own = packageName
        val root = activeAppRoot(own) ?: return@runCatching ""
        val dm = resources.displayMetrics
        val col = Collector(dm.heightPixels)
        try {
            collectLeafTexts(root, col, 0)
        } finally {
            root.recycle()
        }
        // 按屏幕上的上下顺序排好：collect 是深度优先，顺序大致对，但横坐标和纵向位置
        // 混着时以 top 为准更稳。
        val ordered = col.lines.sortedBy { it.top }
        ScreenText.joinForModel(
            ScreenText.pickOpponentLines(ordered, dm.widthPixels, dm.heightPixels)
        )
    }.getOrDefault("")

    /**
     * 读屏拿到的全部消息块（不替用户挑）。
     *
     * 以前这里是"自动挑出对方这一轮说了什么"，挑错的时候用户看到的是完全对不上的
     * 译文——引用块里的旧话、自己刚发的那条、标题栏，全混在一起。
     *
     * 现在只负责把屏幕上的话"原样搬出来"，每条带位置；哪些要翻、对方说了什么，
     * 交给用户在选择器里勾。
     */
    fun screenBlocks(): List<ContentPicker.ScreenBlock> = runCatching {
        val own = packageName
        val root = activeAppRoot(own) ?: return@runCatching emptyList()
        val dm = resources.displayMetrics
        val col = Collector(dm.heightPixels)
        try {
            collectLeafTexts(root, col, 0)
        } finally {
            root.recycle()
        }
        col.lines.sortedBy { it.top }
            .map { ContentPicker.ScreenBlock(it.text, it.left, it.top, it.right) }
    }.getOrDefault(emptyList())

    /**
     * 一次读屏的采集现场：结果 + 顺手记下的输入框位置。
     *
     * 聊天输入框永远在屏幕最下面，那一条横带上的文字——输入框的提示语、"发送"按钮、
     * "按住说话"——都不是消息。
     *
     * 这一条比看着像小事，其实是最容易把整次读屏毁掉的地方：从下往上划界时，
     * 底部那条输入框的提示会被当成"对方刚说的话"，界就在它那里断了，对方这一轮的
     * 内容会一条都收不到。所以这里用输入框的真实坐标把它那一带划掉。
     */
    private class Collector(val screenHeight: Int) {
        val lines = ArrayList<ScreenText.Line>()
        val rect = Rect()
        private var bandTop = Int.MAX_VALUE
        private var bandBottom = Int.MIN_VALUE

        /** 记下输入框在屏幕上的位置。 */
        fun noteInput(top: Int, bottom: Int) {
            if (top <= 0 || bottom <= top) return
            // 只有屏幕底部的才算输入框——聊天输入框永远在最下面。屏幕中间的可编辑
            // 节点（比如搜索框）不算，别把聊天区划掉。
            if (top < screenHeight * 0.55) return
            if (top < bandTop) bandTop = top
            if (bottom > bandBottom) bandBottom = bottom
        }

        /**
         * 取这个节点在屏幕上的位置。
         *
         * 取之前先把矩形清空：取失败时不能留着上一个节点的位置，不然会拿别人的
         * 坐标当成自己的——那会让输入框那一带划错地方。
         */
        fun readBounds(node: AccessibilityNodeInfo) {
            rect.setEmpty()
            runCatching { node.getBoundsInScreen(rect) }.getOrNull()
        }

        /** 这行是不是落在输入框那一带里。 */
        fun inInputBand(top: Int, bottom: Int): Boolean {
            if (bandTop == Int.MAX_VALUE) return false
            // 留一点余量：同一行里的图标按钮可能比输入框本身高一点点。
            val margin = 16
            return bottom > bandTop - margin && top < bandBottom + margin
        }
    }

    /** 当前前台应用窗口的根节点；是我们自己或找不到就返回 null（不瞎猜别的窗口）。 */
    private fun activeAppRoot(own: String): AccessibilityNodeInfo? {
        runCatching { rootInActiveWindow }.getOrNull()?.let { r ->
            if (r.packageName?.toString() != own && r.isVisibleToUser) return r
            r.recycle()
        }
        val ws = runCatching { windows }.getOrNull().orEmpty()
        // 优先有焦点的应用窗口，其次任意可见应用窗口
        val ordered = ws.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.isFocused }
        for (w in ordered) {
            val r = runCatching { w.root }.getOrNull() ?: continue
            if (r.packageName?.toString() != own) return r
            r.recycle()
        }
        return null
    }

    /**
     * 这次为什么没读到？给用户一句能照着做的话。
     *
     * 读屏读不到有几种常见原因，说清楚是哪一种，用户才知道该做什么——而不是看到
     * 一句"没读到"就以为应用坏了。
     */
    fun readScreenHint(): String {
        val own = packageName
        val hasService = isRunning()
        if (!hasService) {
            return "无障碍服务没在运行。到 设置 → 无障碍 → 看哪翻哪 打开它，再点一次。"
        }
        val root = runCatching { rootInActiveWindow }.getOrNull()
        if (root == null) {
            return "读不到当前窗口。先回到聊天窗口，让对方的消息显示在屏幕上，再点一次。"
        }
        val pkg = root.packageName?.toString().orEmpty()
        root.recycle()
        if (pkg == own) {
            return "读到的还是看哪翻哪自己的窗口。退回聊天窗口再点一次。"
        }
        return "这个应用没把消息文字交给系统（已经改用图像识别也没认出来）。" +
            "确认对方的话确实显示在屏幕上——它可能在更早的位置，往上滚一点让它露出来，" +
            "再点「重新读一次屏」。"
    }

    /**
     * 把节点树摊平成一行行文字，每行带它在屏幕上的位置。
     *
     * 只取叶子节点（有子节点的容器不重复收），但有三个地方以前把人消息弄丢了：
     *
     * - 气泡正文常常在 contentDescription 里而不在 text 里。聊天软件（微信、QQ、Line）
     *   为了让长按气泡能弹出操作菜单，会把正文挪到 contentDescription，text 反而是空的。
     *   只读 text 就等于什么都没读到。
     * - 气泡容器自己常常是可点击的（长按复制），而正文是它的子节点。旧逻辑因为
     *   "可点击且短就跳过"，把整条短消息丢了。
     * - 引用块和它引用的原消息在屏幕上挨着，内容一样。留着两份会让模型以为对方说了两遍。
     */
    private fun collectLeafTexts(
        node: AccessibilityNodeInfo,
        col: Collector,
        depth: Int
    ): Boolean {
        if (depth > 60) return false
        val name = node.className?.toString().orEmpty()
        val editable = node.isEditable ||
            INPUT_FIELD_CLASS_HINTS.any { name.contains(it, ignoreCase = true) }
        if (editable) {
            // 输入框自己不是消息。但它所在的那一条横带上的东西（提示语、"发送"按钮）
            // 也不是——记下它的位置，等会儿把那一带划掉。
            col.readBounds(node)
            col.noteInput(col.rect.top, col.rect.bottom)
            return false
        }
        var childHasText = false
        for (i in 0 until node.childCount) {
            val c = runCatching { node.getChild(i) }.getOrNull() ?: continue
            val got = collectLeafTexts(c, col, depth + 1)
            c.recycle()
            if (got) childHasText = true
        }
        if (childHasText) return true
        if (!node.isVisibleToUser) return false

        val t = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else ""
        // text 和 contentDescription 都空的节点没什么可读的。
        if (t.isEmpty() && desc.isEmpty()) return false
        // 输入框的提示文字（"请输入..."）不是消息。
        if (t == hint || desc == hint) return false

        col.readBounds(node)
        val left = col.rect.left
        val top = col.rect.top
        val right = col.rect.right
        val bottom = col.rect.bottom

        // 落在输入框那一带里的文字不是消息。
        if (col.inInputBand(top, bottom)) return false

        // text 优先；没有 text 就用 contentDescription（气泡正文多在这）。
        val content = if (t.isNotEmpty()) t else desc

        // 可点击的短标签是按钮/导航/气泡操作条，不当消息——但只在它自己就是文字的时候。
        // 气泡容器可点击而正文是子节点的情况，上面已经因为 childHasText 提前返回了。
        if (node.isClickable && content.length <= 8 && content != desc) return false

        // 只从 contentDescription 拿到的、又短、节点还点得动——那是图标按钮的
        // 无障碍描述（"返回""发送""更多"），不是消息。真正的气泡正文不会这么短。
        if (t.isEmpty() && desc.isNotEmpty() && node.isClickable && desc.length <= 12) return false

        col.lines.add(ScreenText.Line(content, left, top, right))
        return true
    }

    /**
     * 截当前屏幕（游戏/视频画面翻译用）。
     *
     * 走无障碍服务自带的 takeScreenshot（Android 11+）：不需要 MediaProjection 的授权弹窗，
     * 也不额外申请权限——无障碍服务本身已有截屏能力（配置里 canTakeScreenshot="true"）。
     * 仅把画面转成软件 Bitmap 返回给本机 OCR，不上传。
     */
    suspend fun captureScreen(): Result<Bitmap> = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (cont.isActive) cont.resume(
                Result.failure(IllegalStateException("游戏画面翻译需要 Android 11 及以上；当前系统是 Android ${Build.VERSION.RELEASE}。"))
            )
            return@suspendCancellableCoroutine
        }
        val main = Handler(Looper.getMainLooper())
        val executor = Executor { r -> main.post(r) }
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bmp = runCatching {
                            val hb = screenshot.hardwareBuffer
                            val color = screenshot.colorSpace
                            val wrapped = try {
                                Bitmap.wrapHardwareBuffer(hb, color)
                            } catch (e: Throwable) {
                                null
                            }
                            val copy = try {
                                wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                runCatching { wrapped?.recycle() }
                                runCatching { hb.close() }
                            }
                            copy
                        }.getOrNull()
                        if (!cont.isActive) return
                        if (bmp != null) cont.resume(Result.success(bmp))
                        else cont.resume(Result.failure(IllegalStateException("截到屏了，但转成图片失败。再点一次试试。")))
                    }

                    override fun onFailure(errorCode: Int) {
                        if (!cont.isActive) return
                        cont.resume(Result.failure(IllegalStateException(screenshotErrorText(errorCode))))
                    }
                }
            )
        }.onFailure { e ->
            if (cont.isActive) cont.resume(
                Result.failure(IllegalStateException("系统没接受截屏请求：${e.message ?: "未知原因"}"))
            )
        }
    }

    /** takeScreenshot 的失败码翻成人话，不甩数字。 */
    private fun screenshotErrorText(code: Int): String = when (code) {
        1 -> "截屏失败（系统内部错误），再点一次试试。"
        2 -> "系统没给截屏能力：到 无障碍 → 看哪翻哪 先关再开一次，再回来点。"
        3 -> "截屏太频繁，等一秒再点。"
        4 -> "当前显示不支持截屏，再点一次试试。"
        5 -> "这个画面禁止截屏（安全窗口 / DRM 保护），截不到。"
        else -> "截屏被系统拒绝（错误码 $code）。有些游戏/视频禁止截屏，这种画面截不到。"
    }

    /** Whatever is already in the field, so an action can rewrite it rather than append. */
    fun currentFieldText(): String? {
        val node = focusedEditableNode() ?: return null
        val text = node.text?.toString()
        node.recycle()
        return text
    }
}
