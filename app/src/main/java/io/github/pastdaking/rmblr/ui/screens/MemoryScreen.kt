package io.github.pastdaking.rmblr.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pastdaking.rmblr.ai.CloudMemory
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.Alert
import io.github.pastdaking.rmblr.ui.theme.Good
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.Surface
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextMid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun copyToClipboard(ctx: Context, text: String) {
    runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("语境翻译", text))
    }
}

/**
 * 手机上也能看/管和网页版共用的记忆：聊天对象、收藏、草稿箱、语料库。
 * 进去先拉一次云端最新；任何增删都写回共用快照并推送。
 */
@Composable
fun MemoryScreen(prefsManager: PreferencesManager) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var people by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var person by remember { mutableStateOf("") }
    var favs by remember { mutableStateOf<List<String>>(emptyList()) }
    var drafts by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var corpus by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    var notice by remember { mutableStateOf("") }
    var newExpr by remember { mutableStateOf("") }
    var newMeaning by remember { mutableStateOf("") }
    var newUsage by remember { mutableStateOf("") }
    var showAddPerson by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newAddr by remember { mutableStateOf("") }
    var newNotes by remember { mutableStateOf("") }
    var editAddr by remember { mutableStateOf("") }
    var editNotes by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf("") }

    fun reload(pick: String? = null) {
        people = CloudMemory.peopleList(ctx)
        val names = people.map { it.first }
        val cur = pick?.takeIf { names.contains(it) }
            ?: person.takeIf { names.contains(it) }
            ?: CloudMemory.currentName(ctx).takeIf { names.contains(it) }
            ?: names.firstOrNull().orEmpty()
        person = cur
        favs = CloudMemory.favsOf(ctx, cur)
        drafts = CloudMemory.draftsOf(ctx)
        corpus = CloudMemory.corpusOf(ctx)
        val detail = if (cur.isNotBlank()) CloudMemory.personDetail(ctx, cur) else "" to ""
        editAddr = detail.first
        editNotes = detail.second
        confirmDel = ""
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { CloudMemory.refresh(ctx, prefsManager) } }
        loading = false
        reload()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 24.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("语境记忆", color = TextHigh, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "和网页版共用同一份：聊天对象、收藏、草稿箱、语料。在这里改完自动同步回网页。",
            color = TextMid, fontSize = 12.sp, lineHeight = 18.sp
        )

        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                if (loading) "正在拉云端最新…" else "当前对象：" + (person.ifBlank { "（云端还没有对象）" }),
                color = TextMid, fontSize = 12.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                scope.launch {
                    loading = true
                    notice = ""
                    withContext(Dispatchers.IO) { runCatching { CloudMemory.refresh(ctx, prefsManager) } }
                    loading = false
                    reload()
                }
            }) { Text("刷新", fontSize = 12.sp) }
        }
        if (notice.isNotBlank()) Text(notice, color = Good, fontSize = 12.sp)

        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("聊天对象（${people.size}）", color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(
                if (showAddPerson) "收起" else "＋ 添加对象",
                color = Accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showAddPerson = !showAddPerson }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
        if (people.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                people.forEach { (name, summary) ->
                    val sel = name == person
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (sel) Accent else Raised)
                            .border(0.5.dp, if (sel) Accent else Line, RoundedCornerShape(14.dp))
                            .clickable {
                                person = name
                                favs = CloudMemory.favsOf(ctx, name)
                                runCatching {
                                    val d = CloudMemory.personDetail(ctx, name)
                                    editAddr = d.first
                                    editNotes = d.second
                                }
                                confirmDel = ""
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching { CloudMemory.setCurrent(ctx, prefsManager, name) }
                                    }
                                    notice = "已切换对象：$name"
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(name, color = if (sel) Surface else TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        if (summary.isNotBlank()) {
                            Text(summary, color = if (sel) Surface else TextMid, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        } else if (!showAddPerson) {
            Text("还没有聊天对象。点右上角「＋ 添加对象」，填个名字和背景就能用。", color = TextMid, fontSize = 12.sp)
        }

        if (showAddPerson) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Raised)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("新建聊天对象", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it },
                    placeholder = { Text("名字（必填），例：Lina / 小明", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = newAddr, onValueChange = { newAddr = it },
                    placeholder = { Text("对方称呼（可留空），例：Ate / didi", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = newNotes, onValueChange = { newNotes = it },
                    placeholder = { Text("背景 / 关系（可留空），例：菲律宾语伴，互称姐弟，有好感拉扯", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), maxLines = 4
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val n = newName.trim()
                        if (n.isEmpty()) {
                            notice = "名字不能为空"
                        } else if (people.any { it.first == n }) {
                            notice = "已经有叫「$n」的对象了"
                        } else {
                            scope.launch {
                                val ok = CloudMemory.addPerson(ctx, prefsManager, n, newAddr, newNotes)
                                if (ok) {
                                    newName = ""; newAddr = ""; newNotes = ""
                                    showAddPerson = false
                                    notice = "已添加对象：$n（已设为当前对象）"
                                    reload(pick = n)
                                } else {
                                    notice = "添加失败，稍后再试"
                                }
                            }
                        }
                    }, modifier = Modifier.weight(1f)) { Text("保存对象") }
                    TextButton(onClick = { showAddPerson = false; newName = ""; newAddr = ""; newNotes = "" }) { Text("取消") }
                }
            }
        }

        val hasPerson = person.isNotBlank()
        if (hasPerson) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Raised)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("「$person」的资料", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = editAddr, onValueChange = { editAddr = it },
                    placeholder = { Text("对方称呼，例：Ate / didi", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = editNotes, onValueChange = { editNotes = it },
                    placeholder = { Text("背景 / 关系，AI 每次生成都会参考", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), maxLines = 4
                )
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        if (confirmDel == person) "再点一次确认删除" else "删除这个对象",
                        color = Alert,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (confirmDel != person) {
                                    confirmDel = person
                                } else {
                                    val target = person
                                    scope.launch {
                                        val ok = CloudMemory.removePerson(ctx, prefsManager, target)
                                        notice = if (ok) "已删除对象：$target" else "删除失败，稍后再试"
                                        confirmDel = ""
                                        reload()
                                    }
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                    Box(modifier = Modifier.weight(1f))
                    Button(onClick = {
                        scope.launch {
                            val ok = CloudMemory.updatePerson(ctx, prefsManager, person, editAddr, editNotes)
                            notice = if (ok) "已保存「$person」的资料" else "保存失败，稍后再试"
                            reload(pick = person)
                        }
                    }) { Text("保存资料") }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text("收藏（${favs.size}）", color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (favs.isEmpty()) {
            Text("这个对象还没有收藏。在悬浮球候选卡上点 ☆ 收藏 就会出现在这里。", color = TextMid, fontSize = 12.sp)
        }
        favs.forEach { f ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Raised)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(f, color = TextHigh, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { copyToClipboard(ctx, f); notice = "已复制收藏的句子" }) {
                        Text("复制", fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            CloudMemory.removeFav(ctx, prefsManager, person, f)
                            notice = "已删除收藏"
                            reload()
                        }
                    }) { Text("删除", color = Alert, fontSize = 12.sp) }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text("草稿箱（${drafts.size}）", color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (drafts.isEmpty()) {
            Text("草稿箱是空的。在悬浮球候选卡上点 ＋ 草稿 就会存到这里。", color = TextMid, fontSize = 12.sp)
        }
        drafts.forEachIndexed { idx, (en, zh, _) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Raised)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(en, color = TextHigh, fontSize = 14.sp)
                if (zh.isNotBlank()) Text(zh, color = TextMid, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { copyToClipboard(ctx, en); notice = "已复制草稿" }) {
                        Text("复制", fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            CloudMemory.removeDraft(ctx, prefsManager, idx)
                            notice = "已删除草稿"
                            reload()
                        }
                    }) { Text("删除", color = Alert, fontSize = 12.sp) }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text("语料库（${corpus.size}）", color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (corpus.isEmpty()) {
            Text("还没有自定义语料。把你自己常用的地道表达加进来，之后每次生成都会参考。", color = TextMid, fontSize = 12.sp)
        }
        corpus.forEachIndexed { idx, (expr, meaning, usage) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Raised)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(expr, color = TextHigh, fontSize = 14.sp)
                Text(listOf(meaning, usage).filter { it.isNotBlank() }.joinToString(" · "), color = TextMid, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = {
                        scope.launch {
                            CloudMemory.removeCorpus(ctx, prefsManager, idx)
                            notice = "已删除语料"
                            reload()
                        }
                    }) { Text("删除", color = Alert, fontSize = 12.sp) }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text("加一条语料", color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = newExpr, onValueChange = { newExpr = it },
            placeholder = { Text("英文表达，例：don't miss me too much", fontSize = 13.sp) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
        )
        OutlinedTextField(
            value = newMeaning, onValueChange = { newMeaning = it },
            placeholder = { Text("中文意思，例：别太想我", fontSize = 13.sp) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
        )
        OutlinedTextField(
            value = newUsage, onValueChange = { newUsage = it },
            placeholder = { Text("使用场合（可选），例：暧昧/俏皮", fontSize = 13.sp) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    if (newExpr.isBlank() || newMeaning.isBlank()) {
                        notice = "表达和中文意思都要填"
                    } else {
                        scope.launch {
                            CloudMemory.addCorpus(ctx, prefsManager, newExpr, newMeaning, newUsage)
                            newExpr = ""
                            newMeaning = ""
                            newUsage = ""
                            notice = "已添加语料"
                            reload()
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("添加语料") }
        }
    }
}
