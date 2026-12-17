package io.github.pastdaking.rmblr.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import io.github.pastdaking.rmblr.data.DictionaryEntry
import io.github.pastdaking.rmblr.data.DictionaryRepository
import io.github.pastdaking.rmblr.ui.components.pressable
import io.github.pastdaking.rmblr.ui.theme.OnAccent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.os.ConfigurationCompat
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.runtime.rememberCoroutineScope
import io.github.pastdaking.rmblr.ai.GeminiApiClient
import io.github.pastdaking.rmblr.data.CleanupPreset
import io.github.pastdaking.rmblr.data.PreferencesManager
import io.github.pastdaking.rmblr.orb.FieldWatcherService
import io.github.pastdaking.rmblr.orb.Tone
import io.github.pastdaking.rmblr.orb.ToneStore
import io.github.pastdaking.rmblr.ui.components.RmblrSheet
import io.github.pastdaking.rmblr.ui.components.SheetOption
import io.github.pastdaking.rmblr.ui.components.SheetOptions
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.pastdaking.rmblr.data.DictationHistoryItem
import io.github.pastdaking.rmblr.data.HistoryRepository
import io.github.pastdaking.rmblr.data.SnippetItem
import io.github.pastdaking.rmblr.data.TranscriptionMode
import io.github.pastdaking.rmblr.ui.components.Hairline
import io.github.pastdaking.rmblr.ui.components.Panel
import io.github.pastdaking.rmblr.ui.components.PrimaryAction
import io.github.pastdaking.rmblr.ui.components.Radius
import io.github.pastdaking.rmblr.ui.components.Space
import io.github.pastdaking.rmblr.ui.theme.Accent
import io.github.pastdaking.rmblr.ui.theme.AccentWash
import io.github.pastdaking.rmblr.ui.theme.Ink
import io.github.pastdaking.rmblr.ui.theme.Line
import io.github.pastdaking.rmblr.ui.theme.Raised
import io.github.pastdaking.rmblr.ui.theme.Surface
import io.github.pastdaking.rmblr.ui.theme.TextHigh
import io.github.pastdaking.rmblr.ui.theme.TextLow
import io.github.pastdaking.rmblr.ui.theme.TextMid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    historyRepo: HistoryRepository,
    modifier: Modifier = Modifier
) {
    val historyItems by historyRepo.historyFlow.collectAsState()
    val snippetItems by historyRepo.snippetsFlow.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    val dictionary = remember { DictionaryRepository.getInstance(context) }
    val words by dictionary.entries.collectAsState()

    // Recomputed only when one of its inputs actually changes: mining every dictation
    // on each recomposition would be wasteful for a list that barely moves.
    val suggestions = remember(historyItems, words) {
        DictionaryRepository.suggestionsFrom(historyItems, words)
    }
    var query by remember { mutableStateOf("") }
    var redoing by remember { mutableStateOf<DictationHistoryItem?>(null) }
    var redoBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val prefsManager = remember { PreferencesManager.getInstance(context) }
    val tones = remember { ToneStore(context) }

    // Matched against BOTH the raw and the tidied text: you remember what you said far
    // more often than you remember what came back.
    val shownHistory = remember(historyItems, query) {
        val q = query.trim()
        if (q.isEmpty()) historyItems
        else historyItems.filter {
            it.rawText.contains(q, ignoreCase = true) || it.cleanedText.contains(q, ignoreCase = true)
        }
    }

    var newWord by remember { mutableStateOf("") }
    var newSpelling by remember { mutableStateOf("") }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddSnippet by remember { mutableStateOf(false) }

    var newSnippetTitle by remember { mutableStateOf("") }
    var newSnippetContent by remember { mutableStateOf("") }
    var newSnippetShortcut by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Ink)
            .padding(horizontal = Space.xl)
            .padding(top = Space.xl)
            .testTag("history_screen")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("记录", color = TextHigh, style = MaterialTheme.typography.displaySmall)

            if (selectedTab == 0 && historyItems.isNotEmpty()) {
                IconButton(onClick = { historyRepo.clearHistory() }) {
                    Icon(Icons.Default.Delete, contentDescription = "清空记录", tint = TextMid)
                }
            } else if (selectedTab == 2) {
                IconButton(onClick = { showAddSnippet = !showAddSnippet }) {
                    Icon(Icons.Default.Add, contentDescription = "新建快捷短语", tint = Accent)
                }
            }
        }

        redoing?.let { item ->
            RedoSheet(
                item = item,
                tones = tones.load(),
                busy = redoBusy,
                onDismiss = { if (!redoBusy) redoing = null },
                onPick = { tone ->
                    redoBusy = true
                    scope.launch {
                        // Rewrites what was SAID, not what came back — running a tone
                        // over an already-toned result compounds the rewriting.
                        val result = GeminiApiClient.postProcessText(
                            inputText = item.rawText.ifBlank { item.cleanedText },
                            apiKey = prefsManager.getEffectiveApiKey(),
                            preset = CleanupPreset.CUSTOM,
                            customPrompt = tone.prompt
                        )
                        redoBusy = false
                        result.onSuccess { text ->
                            if (text.isNotBlank()) {
                                historyRepo.addHistoryItem(
                                    DictationHistoryItem(
                                        rawText = item.rawText,
                                        cleanedText = text,
                                        mode = TranscriptionMode.POST_PROCESS_CLEANUP,
                                        preset = CleanupPreset.CUSTOM
                                    )
                                )
                                clipboardManager.setText(AnnotatedString(text))
                            }
                        }
                        redoing = null
                    }
                }
            )
        }

        Spacer(Modifier.height(Space.lg))

        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            SegmentTab("转写记录", historyItems.size, selectedTab == 0) { selectedTab = 0 }
            SegmentTab("生词表", words.size, selectedTab == 1) { selectedTab = 1 }
            SegmentTab("快捷短语", snippetItems.size, selectedTab == 2) { selectedTab = 2 }
        }

        Spacer(Modifier.height(Space.lg))

        if (selectedTab == 0) {
            if (historyItems.isNotEmpty()) {
                SnippetField(query, { query = it }, "搜索你说过的话")
                Spacer(Modifier.height(Space.lg))
            }

            if (shownHistory.isEmpty()) {
                EmptyState(
                    headline = if (query.isBlank()) "还没有转写记录" else "没有匹配的内容",
                    body = if (query.isBlank())
                        "在任意 App 点输入框，点悬浮球开始说，文字会留在这里。"
                    else "换一个你记得说过的词试试。"
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Space.navClear),
                    modifier = Modifier.weight(1f)
                ) {
                    items(shownHistory, key = { it.id }) { item ->
                        HistoryCard(
                            item = item,
                            onCopy = { text -> clipboardManager.setText(AnnotatedString(text)) },
                            onDelete = { historyRepo.deleteHistoryItem(item.id) },
                            onRedo = { redoing = item }
                        )
                    }
                }
            }
        } else if (selectedTab == 1) {
            DictionaryTab(
                words = words,
                suggestions = suggestions,
                newWord = newWord,
                newSpelling = newSpelling,
                onNewWord = { newWord = it },
                onNewSpelling = { newSpelling = it },
                onAdd = {
                    if (dictionary.add(newWord, newSpelling)) {
                        newWord = ""
                        newSpelling = ""
                    }
                },
                onAddSuggestion = { dictionary.add(it) },
                onDelete = { dictionary.delete(it) },
                modifier = Modifier.weight(1f)
            )
        } else {
            Column(modifier = Modifier.weight(1f)) {
                AnimatedVisibility(visible = showAddSnippet) {
                    Column(modifier = Modifier.padding(bottom = Space.md)) {
                        Panel {
                            Text(
                                "新建快捷短语",
                                color = TextHigh,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.height(Space.md))
                            SnippetField(newSnippetTitle, { newSnippetTitle = it }, "名字，例：工作邮箱")
                            Spacer(Modifier.height(Space.sm))
                            SnippetField(newSnippetShortcut, { newSnippetShortcut = it }, "快捷词，例：/work")
                            Spacer(Modifier.height(Space.sm))
                            SnippetField(
                                value = newSnippetContent,
                                onValueChange = { newSnippetContent = it },
                                placeholder = "展开后打出来的内容",
                                height = 88.dp
                            )
                            Spacer(Modifier.height(Space.md))
                            PrimaryAction(
                                text = "保存快捷短语",
                                enabled = newSnippetTitle.isNotBlank() && newSnippetContent.isNotBlank(),
                                onClick = {
                                    historyRepo.addSnippet(
                                        SnippetItem(
                                            title = newSnippetTitle,
                                            content = newSnippetContent,
                                            shortcut = newSnippetShortcut
                                        )
                                    )
                                    newSnippetTitle = ""
                                    newSnippetContent = ""
                                    newSnippetShortcut = ""
                                    showAddSnippet = false
                                }
                            )
                        }
                    }
                }

                if (snippetItems.isEmpty() && !showAddSnippet) {
                    EmptyState(
                        headline = "还没有快捷短语",
                        body = "把经常重复打的句子存起来，用输入法里的快捷词直接带出来。"
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(Space.sm),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Space.navClear),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(snippetItems, key = { it.id }) { snippet ->
                            Panel(padding = androidx.compose.foundation.layout.PaddingValues(Space.lg)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = snippet.title,
                                        color = TextHigh,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (snippet.shortcut.isNotBlank()) {
                                        Text(
                                            text = snippet.shortcut,
                                            color = Accent,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AccentWash)
                                                .padding(horizontal = Space.sm, vertical = 2.dp)
                                        )
                                        Spacer(Modifier.width(Space.sm))
                                    }
                                    IconButton(
                                        onClick = {
                                            // Straight into whatever has the cursor, if
                                            // the accessibility service is on. Copying
                                            // was all it ever did, which made snippets a
                                            // thing you had to go and fetch.
                                            val typed = FieldWatcherService.instance
                                                ?.insertAtCursor(snippet.content) == true
                                            if (!typed) {
                                                clipboardManager.setText(AnnotatedString(snippet.content))
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "复制", tint = TextMid, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        onClick = { historyRepo.deleteSnippet(snippet.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", tint = TextLow, modifier = Modifier.size(16.dp))
                                    }
                                }

                                Spacer(Modifier.height(Space.xs))
                                Text(
                                    text = snippet.content,
                                    color = TextMid,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Re-run something already said through a different tone. */
@Composable
private fun RedoSheet(
    item: DictationHistoryItem,
    tones: List<Tone>,
    busy: Boolean,
    onPick: (Tone) -> Unit,
    onDismiss: () -> Unit
) {
    RmblrSheet("换个说法", onDismiss) {
        Text(
            text = item.rawText,
            color = TextMid,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3
        )
        Spacer(Modifier.height(Space.lg))
        if (busy) {
            Text("正在改写…", color = Accent, style = MaterialTheme.typography.bodyMedium)
        } else {
            SheetOptions {
                tones.forEach { tone ->
                    SheetOption(
                        title = tone.name,
                        supporting = tone.description,
                        selected = false,
                        onClick = { onPick(tone) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentTab(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(Radius.pill))
            .background(if (selected) Accent else Surface)
            .padding(horizontal = Space.lg, vertical = Space.md)
    ) {
        Text(
            text = label,
            color = if (selected) OnAccent else TextMid,
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.width(Space.sm))
        Text(
            text = count.toString(),
            color = if (selected) OnAccent.copy(alpha = 0.7f) else TextLow,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun SnippetField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    height: androidx.compose.ui.unit.Dp? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (height != null) Modifier.height(height) else Modifier),
        shape = RoundedCornerShape(Radius.control),
        singleLine = height == null,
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
        placeholder = {
            Text(placeholder, color = TextLow, style = MaterialTheme.typography.bodyMedium)
        }
    )
}

@Composable
private fun EmptyState(headline: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Space.xxl)
    ) {
        Text(headline, color = TextHigh, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Space.xs))
        Text(body, color = TextMid, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun HistoryCard(
    item: DictationHistoryItem,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit,
    onRedo: (() -> Unit)? = null
) {
    // Locale.getDefault() is not observable state, so a composable that reads it keeps
    // formatting dates in the old locale after the user changes theirs. The
    // configuration IS observable, so this recomposes when the phone's language does.
    val configuration = LocalConfiguration.current
    val dateStr = remember(configuration, item.timestamp) {
        val locale = ConfigurationCompat.getLocales(configuration)[0] ?: Locale.ROOT
        SimpleDateFormat("M月d日 HH:mm", locale).format(Date(item.timestamp))
    }
    val label = if (item.mode == TranscriptionMode.POST_PROCESS_CLEANUP) item.preset.displayName else "原样"

    Panel {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(label, color = TextMid, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.width(Space.sm))
            Text(dateStr, color = TextLow, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            if (onRedo != null) {
                IconButton(onClick = onRedo, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Autorenew,
                        contentDescription = "换个说法",
                        tint = TextMid,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            IconButton(onClick = { onCopy(item.cleanedText) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "复制", tint = TextMid, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = "删除", tint = TextLow, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(Space.sm))

        Text(
            text = item.cleanedText,
            color = TextHigh,
            style = MaterialTheme.typography.bodyLarge
        )

        if (item.rawText.isNotBlank() && item.rawText != item.cleanedText) {
            Spacer(Modifier.height(Space.md))
            Hairline()
            Spacer(Modifier.height(Space.md))
            Text("按原话", color = TextLow, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(2.dp))
            Text(item.rawText, color = TextMid, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * The dictionary: words RMBLR should stop guessing at.
 *
 * The list suggests itself. Nobody sits down and types out their own vocabulary, so
 * anything already said more than once — or said once with a capital letter, which is
 * usually a name — is offered as a chip to tap. Typing one in by hand is still there for
 * the word you know it will get wrong before you have ever dictated it.
 */
@Composable
private fun DictionaryTab(
    words: List<DictionaryEntry>,
    suggestions: List<String>,
    newWord: String,
    newSpelling: String,
    onNewWord: (String) -> Unit,
    onNewSpelling: (String) -> Unit,
    onAdd: () -> Unit,
    onAddSuggestion: (String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(Space.sm),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Space.navClear),
        modifier = modifier.fillMaxWidth()
    ) {
        item {
            Panel {
                Text(
                    "人名、地名和专业词最容易被猜错，而且每次猜得不一样。这里填的词会在转写前先告诉模型。",
                    color = TextMid,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(Space.md))
                SnippetField(newWord, onNewWord, "单词，例：Ntencane")
                Spacer(Modifier.height(Space.sm))
                SnippetField(newSpelling, onNewSpelling, "正确拼写（可选）")
                Spacer(Modifier.height(Space.md))
                PrimaryAction(
                    text = "添加单词",
                    enabled = newWord.isNotBlank(),
                    onClick = onAdd
                )
            }
        }

        if (suggestions.isNotEmpty()) {
            item {
                Spacer(Modifier.height(Space.md))
                Text(
                    "从你的转写记录里发现",
                    color = TextLow,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(Space.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    suggestions.forEach { candidate ->
                        Text(
                            text = "+ $candidate",
                            color = Accent,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Radius.pill))
                                .background(AccentWash)
                                .clickable { onAddSuggestion(candidate) }
                                .padding(horizontal = Space.md, vertical = Space.sm)
                        )
                    }
                }
            }
        }

        if (words.isEmpty()) {
            item {
                Spacer(Modifier.height(Space.lg))
                EmptyState(
                    headline = "还没有生词",
                    body = "把老是写错的人名、术语加进来。转写几次之后，上面会自动出现建议。"
                )
            }
        }

        items(words, key = { it.id }) { entry ->
            Panel(padding = androidx.compose.foundation.layout.PaddingValues(Space.lg)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.word,
                            color = TextHigh,
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (entry.spelling.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "正确拼写：${entry.spelling}",
                                color = TextMid,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    IconButton(onClick = { onDelete(entry.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "删除",
                            tint = TextLow,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
