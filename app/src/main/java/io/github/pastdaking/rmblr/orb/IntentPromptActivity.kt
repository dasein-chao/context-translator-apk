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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.MyApplicationTheme
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextMid

/** 悬浮球气泡不能输入（窗口刻意不抢焦点），所以意图用这个小页面填。 */
object IntentPrompt {
    var pending: ((String) -> Unit)? = null
}

class IntentPromptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MyApplicationTheme {
                IntentEditor(onDone = { text ->
                    val cb = IntentPrompt.pending
                    IntentPrompt.pending = null
                    finish()
                    cb?.invoke(text)
                }, onCancel = {
                    IntentPrompt.pending = null
                    finish()
                })
            }
        }
    }
}

@Composable
private fun IntentEditor(onDone: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("我想表达的意思", color = TextHigh, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text("中文写大意就行，例：别太想我 / 不打扰你复习了，加油。\n填完回到气泡，会按这个意思重新生成 3 条。", color = TextMid, fontSize = 12.sp, lineHeight = 18.sp)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("例：别太想我", fontSize = 14.sp) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(onClick = { onDone(text.trim()) }, modifier = Modifier.weight(1f)) { Text("按这句重生成") }
        }
    }
}
