# 看哪翻哪（Context Translator）· 开发交接文档

> 更新：2026-12-17　　仓库：`rmblr-clean/`（应用源码）　`context-translator/`（网页版教程）　`pc-game-translator/`（PC 版，未完成）
> Android 应用名：看哪翻哪　包名：`io.github.daseinchao.contexttranslator`　发布仓库：`dasein-chao/context-translator-apk`

---

## 1. 这个应用是干什么的

在手机上看到外文（聊天、网页、游戏字幕）时，用悬浮球一键把"对方说的话"读出来并翻译成中文，
同时给出可以直接发回去的地道回复。它是**纯旁路**工具：不注入别的应用、不改别人的文件、
只读屏幕 + 把译文盖回屏幕上。

三条输入通道：

| 通道 | 怎么拿到的 | 现状 |
|---|---|---|
| 读屏（无障碍节点树） | `AccessibilityService` 读当前窗口节点 | 可用，但部分聊天软件不把正文交给无障碍 → 已加截屏+OCR 兜底 |
| 剪贴板 | 用户手动复制 | 可用，**必须用户显式选择**，绝不自动顶替读屏 |
| 画面 OCR | 无障碍服务自带 `takeScreenshot`（Android 11+）+ 打包在 APK 里的离线 ML Kit | 可用 |

---

## 2. 目录与关键文件

```
rmblr-clean/app/src/main/java/io/github/pastdaking/rmblr/
├── orb/                      悬浮球与读屏（核心）
│   ├── OrbOverlayService.kt  悬浮球服务：气泡、对象切换、翻译调度、读屏/OCR 兜底
│   ├── OrbUi.kt              气泡界面（Compose）
│   ├── FieldWatcherService.kt 无障碍服务：读节点树、截屏、输入框坐标
│   ├── ScreenText.kt         读屏结果 →「对方这一轮说了什么」的纯逻辑（可单测）
│   ├── ScreenOcr.kt          离线 OCR 封装（拉丁/日/韩/中 4 个模型 + 自动选语种）
│   ├── LiveTranslateService.kt 实时（游戏/视频）翻译
│   └── IntentPromptActivity.kt 悬浮窗里输入"我想表达的意思"的小页面
├── ai/
│   ├── Translator.kt         翻译调用（DeepSeek，OpenAI 兼容）
│   ├── CloudMemory.kt        记忆的本地缓存 + GitHub 私有仓库云端备份
│   └── GameText.kt           游戏画面的文本清洗
├── audio/AudioRecorderManager.kt 录音（口述/语音输入）
└── ui/screens/               首页、补充信息、引导页等
```

**纯逻辑层**：`ScreenText.kt` 不碰任何 Android API，所以能在 JVM 上单测
（`app/src/test/java/io/github/pastdaking/rmblr/orb/ScreenTextTest.kt`，26 条）。

---

## 3. 构建与发布

- CI：`.github/workflows/` 里的 workflow，**先跑 `testDebugUnitTest`，再 `assembleRelease`**。
  失败时把完整日志写进一个 GitHub Issue（匿名可读），这是排查编译错误的主要通道。
- 版本号：`ctx.{run_number}`，CI 每跑一次 +1；`latest` release 的资产是 `context-translator.apk`。
- 签名：仓库里的 keystore，**指纹必须与已发布 APK 一致**，否则用户装不上（见第 6 节）。

---

## 4. 已经做完的东西

**读屏三宗罪（2026-12-17 修）**
1. 只读到一点点 → 改成按「对方这一轮说了什么」划界（从屏幕底部往上扫，跳过最下连续的"我的"，
   收连续的"对方"，碰到"我的"就停）；另外修了两个真缺陷：单字中文（"嗯""在"）被当噪音丢掉；
   聊天输入框的提示语贴在屏幕最底、把整轮内容全吞掉。
2. 识屏是幌子（读了剪贴板）→ **删掉静默剪贴板兜底**。读不到就明说原因，并给
   「改用剪贴板」「重新读一次屏」两个按钮；气泡上标明来源是读屏还是剪贴板。
3. 读屏读不到 → 现在会 **截屏 + 离线 OCR 真的去看一眼屏幕**，来源标为「对方（读屏·看图识别）」。

**对象（聊天对象）体系**
- 气泡顶部常驻对象条 → 选对象列表（当前项打勾）→ ＋新建对象（只要名字，背景可留空）。
- 首页新增「聊天对象」面板；引导末页让新人建第一个对象。
- 切换对象写回云端记忆并就地重新生成。

**气泡关不掉（2026-12-17 修）**
- 原因：回复卡一多，卡片超出屏幕且不滚动，底部的「关闭」被顶到屏幕外 → 人被困住。
- 修法：卡片高度限制在屏幕 86%、中间内容可滚动、底部操作条固定；
  **右上角新增常驻「✕ 关闭」按钮**（两道保险）。

**其它**
- 触摸穿透浮层（`FLAG_NOT_TOUCHABLE`），不挡聊天。
- 增量 OCR 循环：只有新出现的行才送去翻译，不重复烧 API。
- 记忆走 GitHub 私有仓库云端备份；翻译请求慢网时先拉本地缓存开干。

---

## 5. 已知问题 / 风险

1. **没有真机验证**：本机没有 Android SDK/JDK/模拟器，所有改动只过了 JVM 单测 + 编译，
   **没有在真机上跑过**。读屏在微信里到底读不读得到，只能靠用户实测。
2. 截屏兜底需要 **Android 11+**；低版本会明确提示"游戏画面翻译需要 Android 11 及以上"。
3. 截图识别整屏要 1~3 秒，比节点树读屏慢；节点树读得到时不会走这条路。
4. 气泡展开时铺满整屏（要能盖住别人家的界面）；空白处**故意**不响应点击（防止手滑把内容丢掉），
   关闭只能点按钮。
5. PC 版（`pc-game-translator/`）没做完，见第 7 节。

---

## 6. 数据安全（覆盖安装不丢数据）

三个必要条件同时满足才行：**applicationId 不变 + 签名证书不变 + 非卸载安装**。

已核对（2026-12-17）：
- `applicationId` = `io.github.daseinchao.contexttranslator`，自 12-16 21:31 起未变；
- 仓库 keystore blob 哈希 `48f855e6…`，自建库起只写过一次；
- **已发布 APK 里提取出的证书指纹与仓库 keystore 完全一致**
  （`CC:A2:3D:D3:BE:2A:B5:FD:14:26:B5:42:44:39:39:49:CA:78:2D:B2:D1:FE:D6:02:D8:DE:2B:60:0F:0D:71:2D`）。
- 所有数据在 `SharedPreferences`（文件名固定，不含应用名），记忆另有云端备份。

**边界**：12-16 21:27 之前发的是 debug 签名包。若用户装的是那批，无法覆盖安装，
需先卸载（本地数据会没，记忆可从云端拉回）。

---

## 7. 未完成：PC 版（`pc-game-translator/`）

用户想在电脑上玩《白银之城》(SilverPalace) 时看中文翻译，需要两条通道：
英文字幕走截图 OCR、英文配音走语音识别。安卓 APK 在 Windows 上跑不了，需要另做一个助手程序。

已完成：
- `vision.py` 截屏 + OCR（实测能读出游戏画面上的字；一条字幕约 0.35 秒）
- `core.py` 字幕增量状态机（只翻新句子，不重复烧 API；17 条自测通过）
- `translate.py` 翻译（DeepSeek）、`audio.py` 语音、`overlay.py` 浮层、`main.py` 调度
- `安装.bat` / `启动.bat` / `config.json`（需要手填 API key，key 只存在手机上）

未完成 / 未验证：
- **浮层在《白银之城》这个全屏 UE5 窗口上能不能显示，没验证**（本机截图工具拍不到分层窗口）。
- 语音识别没装模型、没实测（`faster-whisper` 体积大）。
- 没打包成 exe。

下一步建议：先只做「字幕」这一条（填 key → 框选区域 → 看浮层出不出来），
再决定要不要加语音。

---

## 8. 怎么自测

```bash
cd rmblr-clean
./gradlew testDebugUnitTest      # 26 条读屏纯逻辑单测 + 22 条候选清单单测
./gradlew assembleRelease        # 出 APK
```

`context-translator/` 是网页版教程（静态站），改动后需要重新部署。

---

## 9. 2026-12-16 改版：不再自动猜，改成用户勾选

### 问题
1. **识屏判定错**：原来只看气泡左边缘（`left >= screenWidth/2`）。微信里对方那条长
   消息气泡横跨大半屏，左边缘早就在中线左边 → 用户自己刚发的那条被当成对方的话翻出去。
2. **只读最近一条**：剪贴板只取 `primaryClip.getItemAt(0)`。对方一次发三句就只翻一句。
3. **面板挡住要选的内容**：全屏黑幕 + 居中大卡片，用户判断「屏幕上那几条该翻」时
   什么也看不见。

### 做法：候选清单 + 用户勾选
`app/src/main/java/io/github/pastdaking/rmblr/orb/ContentPicker.kt`（纯函数层，可 JVM 单测）：

| 函数 | 作用 |
|---|---|
| `fromClipboard(items)` | 剪贴板**全部条目**按行拆成一条条候选（去重、去空行、压空白） |
| `fromScreen(blocks, w, h)` | 屏幕气泡块 → 候选，标「对方 / 我 / 屏幕」 |
| `merge(groups)` | 跨组去重 + **重新编号**（两组各自从 0 编号直接拼会撞号） |
| `join(selected)` | 勾中的用换行拼成一段，1200 字截断 |
| `sideOf(left, right, screenWidth)` | **两侧留白比**判定左右（见下） |

`sideOf` 是修「识屏完全不对」的关键：不再看左边缘，改看左右留白谁明显小。
`dl*2 > dr*3` → 我说的；`dl*3 < dr*2` → 对方说的；差不多 → 不猜，标「屏幕」。

### 交互流程
单击悬浮球 → 自动弹出「选要翻译的内容」面板（不再自动读最近一条开翻）：
- 候选分两组列：**剪贴板里的** / **屏幕上的**（点「读屏幕上的消息」才读屏）
- 每条前面一个勾选框，勾选状态**按文本记**（不是按序号——候选列表会随「再读一次屏」增删，序号会漂）
- 底部固定操作条：全选 / 清空 / 读屏幕上的消息 / 「翻译选中的 N 条」
- 面板**贴在屏幕下半部分**（最多占 72%），上面留出聊天窗口可见

### 剪贴板缓存（避免抢焦点收走键盘）
Android 10+ 后台读剪贴板必须抢焦点（临时去掉 `FLAG_NOT_FOCUSABLE`），会让聊天窗口
失去焦点、**键盘当场收起**。改用 `OnPrimaryClipChangedListener` 在复制那一刻顺手存
一份（`cachedClip` / `cachedClipAt`，有效期 `CLIP_CACHE_MS = 120s`），点悬浮球时直接用
存好的，不抢焦点。没缓存时才走老的抢焦点路径兜底。

### 涉及文件
- `orb/ContentPicker.kt`（新）— 候选清单纯逻辑
- `orb/OrbOverlayService.kt` — `openPicker` / `openPickerThenReadScreen` / `readClipboardItems`
  / `readClipItemsNow` / `togglePick` / `setAllPicks` / `readScreenIntoPicker` / `confirmPicks`
  / `pickedLabel` / `dismissPicker`；状态拆成 `pickerClip` + `pickerScreen`
  （回填时机不同，写同一个变量会互相覆盖）和 `pickerClipLoading` + `pickerScreenLoading`
  （否则屏幕读取会被 loading 标志卡死）
- `orb/OrbUi.kt` — `ContentPickerPanel`（新，贴底布局）、`TranslationBubble` 加
  `sourceLabel` / `onRepick` / `onReadScreen`；删掉废弃的 `TranslateChoiceSheet`
- `orb/ScreenOcr.kt` — `readBlocks()` 块级识别（按行切会把一句英文切成碎片）
- `orb/FieldWatcherService.kt` — `screenBlocks()` 只把屏幕上的话原样搬出，不替用户挑
- `test/.../ContentPickerTest.kt`（新，22 条用例）

### 还没做 / 需要真机验
- **未做真机验证**（本机没有 Android SDK，编译只靠 CI）。
- 面板开着的时候**上方的聊天看得见但点不动**（悬浮窗是全屏的，触摸全被它吃掉）。
  翻页看更多消息要先关掉面板再滚，再点悬浮球重新开。
- OCR 分支会把悬浮层设成 INVISIBLE 再截屏（220ms），截屏那一瞬间屏幕会闪一下。
- OCR 块的实际左右边界未知，`sideOf` 可能把长消息标成「屏幕」——现在由用户自己勾，
  标错不致命。
