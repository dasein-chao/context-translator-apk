package io.github.pastdaking.rmblr.orb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pastdaking.rmblr.ai.CloudMemory
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.ui.theme.Alert
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.MyApplicationTheme
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextMid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 悬浮球气泡不能输入（窗口刻意不抢焦点），所以补充信息用这个小页面填。 */
object IntentPrompt {
    /** 一次补充的全部内容：意图 + 上下文 + 英文草稿 + 聊天对象。 */
    data class Result(
        val intent: String = "",
        val context: String = "",
        val draft: String = "",
        val person: String = ""
    )

    var pending: ((Result) -> Unit)? = null
    var cancelled: (() -> Unit)? = null
    var initial: Result = Result()

    /**
     * 新建对象模式：这一页只问名字和背景，不问意图/草稿。
     *
     * 新人没有对象时最需要的只是"先有一个能选的对象"，把意图、草稿那些一起塞过来
     * 会让人以为填不完就 用不了。
     */
    var newPersonMode: Boolean = false

    /** 新建对象时用这个名字去重（同名不重复建）。 */
    var newPersonExisting: List<String> = emptyList()
}

class IntentPromptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MyApplicationTheme {
                IntentEditor(
                    initial = IntentPrompt.initial,
                    onDone = { res ->
                        val cb = IntentPrompt.pending
                        IntentPrompt.pending = null
                        IntentPrompt.cancelled = null
                        // 先让悬浮球按新内容开始重生成，再关掉本页（关掉后回到原来的聊天 App）
                        cb?.invoke(res)
                        finish()
                    },
                    onCancel = {
                        val cb = IntentPrompt.cancelled
                        IntentPrompt.pending = null
                        IntentPrompt.cancelled = null
                        cb?.invoke()
                        finish()
                    }
                )
            }
        }
    }

    /** 被切到后台（按 Home / 切应用）也算取消：恢复悬浮球，别把它一直藏着。 */
    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) {
            val cb = IntentPrompt.cancelled
            IntentPrompt.pending = null
            IntentPrompt.cancelled = null
            cb?.invoke()
            finish()
        }
    }
}

/**
 * 新建对象页：只要一个名字就能用，背景以后再补。
 *
 * 顺序是刻意的：先问名字（必填），再问背景（选填）。反过来的话，新人看到一堆要填的
 * 框会直接放弃——名字填完就能用，这是最关键的。
 */
@Composable
private fun NewPersonEditor(
    name: String,
    background: String,
    error: String?,
    onName: (String) -> Unit,
    onBackground: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("新建聊天对象", color = TextHigh, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = "填个名字就能开始用。背景资料以后想补再去「记忆」页补，不填也没关系。",
            color = TextMid,
            fontSize = 13.sp
        )
        Box(modifier = Modifier.height(4.dp))

        Text("① 名字（必填）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            placeholder = { Text("例：Angela / 学姐 / 客户小王", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = CutCornerShape(12.dp)
        )

        Text("② 背景（选填）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(
            text = "你们是什么关系、在意什么。写一句就够，比如「网恋半年，她刚出国」或「客户，做外贸」。",
            color = TextMid,
            fontSize = 12.sp
        )
        OutlinedTextField(
            value = background,
            onValueChange = onBackground,
            placeholder = { Text("例：她刚换了工作，压力很大，需要被鼓励", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            shape = CutCornerShape(12.dp)
        )

        if (error != null) {
            Text(error, color = Alert, fontSize = 13.sp)
        }

        Box(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(onClick = onSubmit, modifier = Modifier.weight(1f)) { Text("建好，开始用") }
        }
    }
}

@Composable
private fun IntentEditor(
    initial: IntentPrompt.Result,
    onDone: (IntentPrompt.Result) -> Unit,
    onCancel: () -> Unit
) {
    val ctx = LocalContext.current
    val prefs = remember { PreferencesManager.getInstance(ctx.applicationContext) }
    var intent by remember { mutableStateOf(initial.intent) }
    var context by remember { mutableStateOf(initial.context) }
    var draft by remember { mutableStateOf(initial.draft) }
    var person by remember { mutableStateOf(initial.person) }
    var people by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    // 新建对象模式：只问名字，背景可选。
    val newMode = IntentPrompt.newPersonMode
    var newName by remember { mutableStateOf("") }
    var newBackground by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        people = withContext(Dispatchers.IO) {
            runCatching { CloudMemory.refresh(ctx.applicationContext, prefs) }
            CloudMemory.peopleList(ctx.applicationContext)
        }
    }

    if (newMode) {
        NewPersonEditor(
            name = newName,
            background = newBackground,
            error = nameError,
            onName = { newName = it; nameError = null },
            onBackground = { newBackground = it },
            onSubmit = {
                val n = newName.trim()
                if (n.isBlank()) {
                    nameError = "给对象起个名字，比如「Angela」或者「学姐」。"
                    return@NewPersonEditor
                }
                if (IntentPrompt.newPersonExisting.any { it == n }) {
                    nameError = "已经有叫「$n」的对象了，换个名字或者直接选它。"
                    return@NewPersonEditor
                }
                onDone(IntentPrompt.Result(person = n, context = newBackground.trim()))
            },
            onCancel = onCancel
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("补充信息（都可以不填）", color = TextHigh, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "对象：" + (if (person.isBlank()) "自动" else person),
                color = TextMid,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { picking = true }) { Text("切换对象") }
        }

        Text("① 我想表达的意思（中文写大意就行）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = intent,
            onValueChange = { intent = it },
            placeholder = { Text("例：别太想我 / 不打扰你复习了，加油", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            shape = CutCornerShape(12.dp)
        )

        Text("② 补充上下文（对方前面说了什么 / 背景，可选）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = context,
            onValueChange = { context = it },
            placeholder = { Text("例：他昨天说考试很忙；我们刚聊到周末出去玩", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            shape = CutCornerShape(12.dp)
        )

        Text("③ 我写的英文草稿（可选，会让 AI 先纠错再润色）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text("例：i very miss u", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            shape = CutCornerShape(12.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(
                onClick = {
                    // 立刻提交回悬浮球，不等网络（换对象的记忆写回由悬浮球在后台做）
                    onDone(IntentPrompt.Result(intent.trim(), context.trim(), draft.trim(), person))
                },
                modifier = Modifier.weight(1f)
            ) { Text("按这个重生成") }
        }
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("选择聊天对象", fontSize = 16.sp) },
            text = {
                Column {
                    if (people.isEmpty()) {
                        Text("记忆里还没有聊天对象；去网页版新建，或联网等同步后再试。", fontSize = 13.sp)
                    } else {
                        people.forEach { (name, summary) ->
                            TextButton(
                                onClick = {
                                    person = name
                                    picking = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(name + if (name == person) "  ✓" else "", fontSize = 14.sp)
                                    if (summary.isNotBlank()) Text(summary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("关闭") } }
        )
    }
}
