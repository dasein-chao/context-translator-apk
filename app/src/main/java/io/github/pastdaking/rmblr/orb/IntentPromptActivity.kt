package io.github.pastdaking.rmblr.orb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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

    LaunchedEffect(Unit) {
        people = withContext(Dispatchers.IO) {
            runCatching { CloudMemory.refresh(ctx.applicationContext, prefs) }
            CloudMemory.peopleList(ctx.applicationContext)
        }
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
            shape = RoundedCornerShape(12.dp)
        )

        Text("② 补充上下文（对方前面说了什么 / 背景，可选）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = context,
            onValueChange = { context = it },
            placeholder = { Text("例：他昨天说考试很忙；我们刚聊到周末出去玩", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            shape = RoundedCornerShape(12.dp)
        )

        Text("③ 我写的英文草稿（可选，会让 AI 先纠错再润色）", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text("例：i very miss u", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            shape = RoundedCornerShape(12.dp)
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
