package io.github.pastdaking.rmblr.ai

import android.content.Context
import android.util.Base64
import io.github.pastdaking.rmblr.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 和网页版共用的一份语境记忆。
 *
 * 网页攒下来的「聊天对象 / 背景 / 历史对话 / 收藏 / 草稿」存在：
 *  - 有 GitHub Token（设置 → Backup）→ 私有仓库 dasein-chao/context-translator-data 的 latest.json
 *  - 没填 → 内置云端表 ct_backup（和网页同一张）
 * 悬浮球生成回复前拉一次，把当前对象的背景 + 最近几轮拼进 prompt；
 * 点选一条回复后把这一轮追加进 history 再推回去。网断了就用本机缓存，不卡生成、不丢历史。
 */
object CloudMemory {

    private const val DEF_REPO = "dasein-chao/context-translator-data"
    private const val BRANCH = "main"
    private const val CLOUD_HOST = "https://context-translator-41232.app.workbuddy.host"
    private const val CLOUD_KEY = "wbpk_9TNppRKsHHdWqmJ0Ym7Q7R_Vdk4USy3s3Wyf2em61fCjEIaRi0JCXtf"
    private const val CACHE = "ct_memory_cache"
    private const val K_SNAP = "snapshot"
    private const val K_SHA = "sha"

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun cache(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(CACHE, Context.MODE_PRIVATE)

    private class Pulled(val data: JSONObject?, val sha: String?)

    // ---------------------------------------------------------------- pull

    /** 拉最新一份记忆进本机缓存。失败返回 false 且不动缓存（生成仍可用旧的）。 */
    suspend fun refresh(ctx: Context, prefs: PreferencesManager): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val token = prefs.getGhToken().trim()
            val repo = prefs.getGhRepo().trim().ifBlank { DEF_REPO }
            val pulled = if (token.isNotBlank()) fetchGithub(repo, token) else fetchCloud()
            val data = pulled?.data ?: return@runCatching false
            // 本机缓存里可能有还没推上去的一轮（上次断网）：并集合并进远端，别让远端直接盖掉
            val local = cache(ctx).getString(K_SNAP, null)?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }
            if (local != null) {
                mergePeople(data, local)
                if (local.optLong("savedAt") >= data.optLong("savedAt")) {
                    // 本机刚切过对象：别让远端旧快照把 current 改回去
                    val lc = local.optString("current", "")
                    if (lc.isNotBlank()) data.put("current", lc)
                }
                if (local.optLong("savedAt") > data.optLong("savedAt")) data.put("savedAt", local.optLong("savedAt"))
            }
            val ed = cache(ctx).edit().putString(K_SNAP, data.toString())
            if (!pulled.sha.isNullOrBlank()) ed.putString(K_SHA, pulled.sha)
            ed.apply()
            true
        }.getOrDefault(false)
    }

    private fun fetchGithub(repo: String, token: String): Pulled? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/contents/latest.json?ref=$BRANCH&t=${System.currentTimeMillis()}")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            val j = JSONObject(body)
            val sha = j.optString("sha", "")
            val b64 = j.optString("content", "").replace("\n", "").replace("\r", "")
            if (b64.isBlank()) return null
            val txt = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val wrap = JSONObject(txt)
            val data = wrap.optJSONObject("data") ?: wrap
            return Pulled(data, sha)
        }
    }

    private fun fetchCloud(): Pulled? {
        val req = Request.Builder()
            .url("$CLOUD_HOST/.cloud/database/rest/ct_backup?select=slot,rev,updated_at,data&t=${System.currentTimeMillis()}")
            .header("x-wb-webapp-access-key", CLOUD_KEY)
            .header("Origin", CLOUD_HOST)
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string() ?: "[]")
            val row = arr.optJSONObject(0) ?: return null
            val data = row.optJSONObject("data") ?: return null
            return Pulled(data, null)
        }
    }

    // ---------------------------------------------------------------- read

    /** 拼进 prompt 的语境段：当前对象的背景 + 最近 6 轮。没有记忆返回空串。 */
    fun memoryBlock(ctx: Context): String {
        val s = cache(ctx).getString(K_SNAP, null) ?: return ""
        return runCatching {
            val snap = JSONObject(s)
            val p = pickPerson(snap) ?: return@runCatching ""
            val sb = StringBuilder()
            val name = p.optString("name", "")
            val notes = p.optString("notes", "")
            val addr = p.optString("address", "")
            if (notes.isNotBlank() || addr.isNotBlank()) {
                sb.append("【聊天对象背景（据此判断关系和语气）】\n")
                if (name.isNotBlank()) sb.append(name).append("：")
                sb.append(listOf(addr, notes).filter { it.isNotBlank() }.joinToString("；"))
                sb.append("\n\n")
            }
            val hist = p.optJSONArray("history")
            if (hist != null && hist.length() > 0) {
                sb.append("最近对话：\n")
                val from = maxOf(0, hist.length() - 6)
                var n = 0
                for (i in from until hist.length()) {
                    val h = hist.optJSONObject(i) ?: continue
                    n++
                    sb.append(n).append(". 对方：").append(h.optString("them", ""))
                        .append(" ｜ 我回：").append(h.optString("mine", "")).append("\n")
                }
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    /** 当前对象的显示名（气泡里标「语境：xxx」）。 */
    fun currentName(ctx: Context): String {
        val s = cache(ctx).getString(K_SNAP, null) ?: return ""
        return runCatching { pickPerson(JSONObject(s))?.optString("name", "") ?: "" }.getOrDefault("")
    }

    /** 记忆里所有聊天对象：名字 → 一句背景摘要（给「切换对象」列表用）。 */
    fun peopleList(ctx: Context): List<Pair<String, String>> {
        val s = cache(ctx).getString(K_SNAP, null) ?: return emptyList()
        return runCatching {
            val people = JSONObject(s).optJSONArray("people") ?: return@runCatching emptyList()
            val out = ArrayList<Pair<String, String>>(people.length())
            for (i in 0 until people.length()) {
                val p = people.optJSONObject(i) ?: continue
                val name = p.optString("name", "").trim()
                if (name.isBlank()) continue
                val summary = listOf(p.optString("address", ""), p.optString("notes", ""))
                    .filter { it.isNotBlank() }.joinToString("；").take(28)
                out.add(name to summary)
            }
            out
        }.getOrDefault(emptyList())
    }

    /** 切换当前聊天对象（和网页的「当前对象」是同一个），写回云端/仓库并更新缓存。 */
    suspend fun setCurrent(ctx: Context, prefs: PreferencesManager, name: String): Boolean =
        withContext(Dispatchers.IO) {
            if (name.isBlank()) return@withContext false
            runCatching {
                val snap = cache(ctx).getString(K_SNAP, null)?.let { JSONObject(it) } ?: JSONObject()
                snap.put("current", name)
                val savedAt = System.currentTimeMillis()
                snap.put("savedAt", savedAt)
                if (!snap.has("v")) snap.put("v", 1)
                cache(ctx).edit().putString(K_SNAP, snap.toString()).apply()
                push(ctx, prefs, snap, savedAt)
            }.getOrDefault(false)
        }

    private fun pickPerson(snap: JSONObject): JSONObject? {
        val people = snap.optJSONArray("people") ?: return null
        val cur = snap.optString("current", "")
        var first: JSONObject? = null
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            if (cur.isNotBlank() && p.optString("name") == cur) return p
            if (first == null) first = p
        }
        return first
    }

    /** 新建聊天对象（同名已存在则返回 false，不覆盖旧资料）。 */
    suspend fun addPerson(ctx: Context, prefs: PreferencesManager, name: String, address: String, notes: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val people = snap.optJSONArray("people") ?: JSONArray().also { snap.put("people", it) }
            for (i in 0 until people.length()) {
                if (people.optJSONObject(i)?.optString("name") == n) return@mutate false
            }
            people.put(
                JSONObject().put("name", n).put("address", address.trim()).put("notes", notes.trim())
                    .put("history", JSONArray()).put("favs", JSONArray())
            )
            snap.put("current", n)
            true
        }
    }

    /** 某个对象的称呼和背景原文（编辑资料用）。 */
    fun personDetail(ctx: Context, name: String): Pair<String, String> = runCatching {
        val p = findPerson(loadSnap(ctx), name) ?: return@runCatching "" to ""
        p.optString("address", "") to p.optString("notes", "")
    }.getOrDefault("" to "")

    /** 改某个对象的称呼和背景（不动历史和收藏）。 */
    suspend fun updatePerson(ctx: Context, prefs: PreferencesManager, name: String, address: String, notes: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val people = snap.optJSONArray("people") ?: return@mutate false
            var found = false
            for (i in 0 until people.length()) {
                val p = people.optJSONObject(i) ?: continue
                if (p.optString("name") == n) {
                    p.put("address", address.trim())
                    p.put("notes", notes.trim())
                    found = true
                    break
                }
            }
            found
        }
    }

    /** 删除某个对象（连同它的历史和收藏）；删的是当前对象就切到剩下第一个。 */
    suspend fun removePerson(ctx: Context, prefs: PreferencesManager, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val people = snap.optJSONArray("people") ?: return@mutate false
            val out = JSONArray()
            var removed = false
            for (i in 0 until people.length()) {
                val p = people.optJSONObject(i) ?: continue
                if (p.optString("name") == n) { removed = true; continue }
                out.put(p)
            }
            if (!removed) return@mutate false
            snap.put("people", out)
            if (snap.optString("current", "") == n) {
                val next = out.optJSONObject(0)?.optString("name", "").orEmpty()
                snap.put("current", next)
            }
            true
        }
    }

    // ---------------------------------------------------------------- lists / manage

    private fun loadSnap(ctx: Context): JSONObject =
        cache(ctx).getString(K_SNAP, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    /** 某对象收藏的句子（en 文本数组）。 */
    fun favsOf(ctx: Context, name: String): List<String> = runCatching {
        val snap = loadSnap(ctx)
        val per = findPerson(snap, name) ?: return@runCatching emptyList()
        val arr = per.optJSONArray("favs") ?: return@runCatching emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotBlank() }?.let { out.add(it) }
        out
    }.getOrDefault(emptyList())

    /** 草稿箱：[{en, zh, ts}]。 */
    fun draftsOf(ctx: Context): List<Triple<String, String, Long>> = runCatching {
        val arr = loadSnap(ctx).optJSONArray("drafts") ?: return@runCatching emptyList()
        val out = ArrayList<Triple<String, String, Long>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val en = o.optString("en", "")
            if (en.isNotBlank()) out.add(Triple(en, o.optString("zh", ""), o.optLong("ts", 0L)))
        }
        out
    }.getOrDefault(emptyList())

    /** 自定义语料库：[{expr, meaning, usage}]。 */
    fun corpusOf(ctx: Context): List<Triple<String, String, String>> = runCatching {
        val arr = loadSnap(ctx).optJSONArray("corpus") ?: return@runCatching emptyList()
        val out = ArrayList<Triple<String, String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val expr = o.optString("expr", "")
            if (expr.isNotBlank()) out.add(Triple(expr, o.optString("meaning", ""), o.optString("usage", "")))
        }
        out
    }.getOrDefault(emptyList())

    private fun findPerson(snap: JSONObject, name: String): JSONObject? {
        val people = snap.optJSONArray("people") ?: return null
        val want = name.trim()
        if (want.isNotEmpty()) {
            for (i in 0 until people.length()) {
                val p = people.optJSONObject(i) ?: continue
                if (p.optString("name") == want) return p
            }
        }
        return pickPerson(snap)
    }

    /** 找对象；没有就按名字新建，保证收藏/历史有地方落。 */
    private fun ensurePerson(snap: JSONObject, name: String): JSONObject {
        val people = snap.optJSONArray("people") ?: JSONArray().also { snap.put("people", it) }
        val want = name.trim().ifBlank { snap.optString("current", "").ifBlank { "默认" } }
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            if (p.optString("name") == want) return p
        }
        val per = JSONObject()
            .put("name", want).put("address", "").put("notes", "")
            .put("history", JSONArray()).put("favs", JSONArray())
        people.put(per)
        if (snap.optString("current", "").isBlank()) snap.put("current", want)
        return per
    }

    /** 改本机缓存里的快照，然后走原来的合并推回云端/仓库。 */
    private suspend fun mutate(ctx: Context, prefs: PreferencesManager, edit: (JSONObject) -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val snap = loadSnap(ctx)
                if (!edit(snap)) return@runCatching false
                val savedAt = System.currentTimeMillis()
                snap.put("savedAt", savedAt)
                if (!snap.has("v")) snap.put("v", 1)
                cache(ctx).edit().putString(K_SNAP, snap.toString()).apply()
                push(ctx, prefs, snap, savedAt)
                true
            }.getOrDefault(false)
        }

    suspend fun addFav(ctx: Context, prefs: PreferencesManager, name: String, en: String): Boolean {
        val text = en.trim()
        if (text.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val per = ensurePerson(snap, name)
            val favs = per.optJSONArray("favs") ?: JSONArray().also { per.put("favs", it) }
            for (i in 0 until favs.length()) if (favs.optString(i) == text) return@mutate true
            favs.put(text)
            true
        }
    }

    suspend fun removeFav(ctx: Context, prefs: PreferencesManager, name: String, en: String): Boolean {
        val text = en.trim()
        return mutate(ctx, prefs) { snap ->
            val per = findPerson(snap, name) ?: return@mutate false
            val favs = per.optJSONArray("favs") ?: return@mutate false
            val out = JSONArray()
            for (i in 0 until favs.length()) if (favs.optString(i) != text) out.put(favs.optString(i))
            per.put("favs", out)
            true
        }
    }

    suspend fun addDraft(ctx: Context, prefs: PreferencesManager, en: String, zh: String): Boolean {
        val text = en.trim()
        if (text.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val arr = snap.optJSONArray("drafts") ?: JSONArray().also { snap.put("drafts", it) }
            arr.put(JSONObject().put("en", text).put("zh", zh).put("ts", System.currentTimeMillis()))
            true
        }
    }

    suspend fun removeDraft(ctx: Context, prefs: PreferencesManager, index: Int): Boolean =
        mutate(ctx, prefs) { snap ->
            val arr = snap.optJSONArray("drafts") ?: return@mutate false
            if (index !in 0 until arr.length()) return@mutate false
            val out = JSONArray()
            for (i in 0 until arr.length()) if (i != index) out.put(arr.get(i))
            snap.put("drafts", out)
            true
        }

    suspend fun addCorpus(ctx: Context, prefs: PreferencesManager, expr: String, meaning: String, usage: String): Boolean {
        val e = expr.trim()
        if (e.isEmpty()) return false
        return mutate(ctx, prefs) { snap ->
            val arr = snap.optJSONArray("corpus") ?: JSONArray().also { snap.put("corpus", it) }
            arr.put(
                JSONObject().put("expr", e).put("meaning", meaning.trim())
                    .put("usage", usage.trim().ifBlank { "自定义" }).put("example", e)
            )
            true
        }
    }

    suspend fun removeCorpus(ctx: Context, prefs: PreferencesManager, index: Int): Boolean =
        mutate(ctx, prefs) { snap ->
            val arr = snap.optJSONArray("corpus") ?: return@mutate false
            if (index !in 0 until arr.length()) return@mutate false
            val out = JSONArray()
            for (i in 0 until arr.length()) if (i != index) out.put(arr.get(i))
            snap.put("corpus", out)
            true
        }

    // ---------------------------------------------------------------- write back

    /** 点选一条回复后，把这一轮（对方说的 + 我发的）追加进当前对象的历史并推回去。 */
    suspend fun recordRound(ctx: Context, prefs: PreferencesManager, them: String, mine: String): Boolean =
        withContext(Dispatchers.IO) {
            if (them.isBlank() || mine.isBlank()) return@withContext false
            runCatching {
                val snap = cache(ctx).getString(K_SNAP, null)?.let { JSONObject(it) } ?: JSONObject()
                val people = snap.optJSONArray("people") ?: JSONArray().also { snap.put("people", it) }
                var per = pickPerson(snap)
                if (per == null) {
                    per = JSONObject()
                        .put("name", "默认").put("address", "").put("notes", "")
                        .put("history", JSONArray()).put("favs", JSONArray())
                    people.put(per)
                    snap.put("current", "默认")
                }
                val hist = per.optJSONArray("history") ?: JSONArray()
                hist.put(JSONObject().put("them", them).put("mine", mine).put("ts", System.currentTimeMillis()))
                val kept = JSONArray()
                val from = maxOf(0, hist.length() - 30)
                for (i in from until hist.length()) kept.put(hist.get(i))
                per.put("history", kept)
                val savedAt = System.currentTimeMillis()
                snap.put("savedAt", savedAt)
                if (!snap.has("v")) snap.put("v", 1)
                cache(ctx).edit().putString(K_SNAP, snap.toString()).apply()
                push(ctx, prefs, snap, savedAt)
            }.getOrDefault(false)
        }

    private fun push(ctx: Context, prefs: PreferencesManager, snap: JSONObject, savedAt: Long): Boolean {
        val token = prefs.getGhToken().trim()
        val repo = prefs.getGhRepo().trim().ifBlank { DEF_REPO }
        return if (token.isNotBlank()) pushGithub(ctx, repo, token, snap, savedAt) else pushCloud(ctx, snap, savedAt)
    }

    private fun pushGithub(ctx: Context, repo: String, token: String, snapIn: JSONObject, savedAt: Long): Boolean {
        var sha = cache(ctx).getString(K_SHA, null)
        var data: JSONObject = snapIn
        for (round in 0 until 2) {
            val wrap = JSONObject()
                .put("savedAt", savedAt)
                .put("updatedAt", savedAt)
                .put("data", data)
            val body = JSONObject()
                .put("message", "android sync: $savedAt")
                .put("content", Base64.encodeToString(wrap.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                .put("branch", BRANCH)
            if (!sha.isNullOrBlank()) body.put("sha", sha)
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/contents/latest.json")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .put(body.toString().toRequestBody(jsonType))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val newSha = runCatching {
                        JSONObject(resp.body?.string() ?: "{}").optJSONObject("content")?.optString("sha", "")
                    }.getOrNull()
                    if (!newSha.isNullOrBlank()) cache(ctx).edit().putString(K_SHA, newSha).apply()
                    return true
                }
                if (resp.code != 409 && resp.code != 422) return false
            }
            // 版本冲突：拉最新的，把本机这一轮并进去再用新 sha 推
            val pulled = fetchGithub(repo, token) ?: return false
            sha = pulled.sha
            val remote = pulled.data
            if (remote != null) {
                mergePeople(remote, snapIn)
                val c = snapIn.optString("current", "")
                if (c.isNotBlank()) remote.put("current", c)
                if (remote.optLong("savedAt") < savedAt) remote.put("savedAt", savedAt)
                data = remote
            }
        }
        return false
    }

    private fun pushCloud(ctx: Context, snap: JSONObject, savedAt: Long): Boolean {
        // 先拉云端最新一份并合并再写，避免覆盖网页/另一台设备刚写的数据（镜像到 GitHub 之前的 1 小时窗口也不丢）
        val merged: JSONObject = fetchCloud()?.data?.let { remote ->
            mergePeople(remote, snap)
            for (k in listOf("corpus", "drafts", "inputs", "settings")) {
                if (!remote.has(k) && snap.has(k)) remote.put(k, snap.opt(k))
            }
            if (snap.optString("current").isNotBlank())
                remote.put("current", snap.optString("current"))
            if (remote.optLong("savedAt") < savedAt) remote.put("savedAt", savedAt)
            remote
        } ?: snap
        runCatching { cache(ctx).edit().putString(K_SNAP, merged.toString()).apply() }
        val body = JSONObject()
            .put("slot", "default")
            .put("data", merged)
            .put("rev", savedAt)
            .put("updated_at", savedAt)
            .toString()
        val req = Request.Builder()
            .url("$CLOUD_HOST/.cloud/database/rest/ct_backup")
            .header("x-wb-webapp-access-key", CLOUD_KEY)
            .header("Origin", CLOUD_HOST)
            .header("Prefer", "resolution=merge-duplicates,return=representation")
            .post(body.toRequestBody(jsonType))
            .build()
        return runCatching {
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** 把 local 的 people（同名对象的历史/收藏取并集）并进 remote，避免冲突时丢任何一边。 */
    private fun mergePeople(remote: JSONObject, local: JSONObject) {
        val rp = remote.optJSONArray("people") ?: JSONArray()
        val lp = local.optJSONArray("people") ?: return
        for (i in 0 until lp.length()) {
            val a = lp.optJSONObject(i) ?: continue
            var hit: JSONObject? = null
            for (j in 0 until rp.length()) {
                val b = rp.optJSONObject(j) ?: continue
                if (b.optString("name") == a.optString("name")) { hit = b; break }
            }
            if (hit == null) {
                rp.put(a)
                continue
            }
            if (hit.optString("notes").isBlank() && a.optString("notes").isNotBlank()) hit.put("notes", a.optString("notes"))
            hit.put("history", unionHist(hit.optJSONArray("history"), a.optJSONArray("history")))
            hit.put("favs", unionFavs(hit.optJSONArray("favs"), a.optJSONArray("favs")))
        }
    }

    private fun unionHist(x: JSONArray?, y: JSONArray?): JSONArray {
        val out = JSONArray()
        val seen = HashSet<String>()
        for (arr in listOf(x, y)) {
            if (arr == null) continue
            for (i in 0 until arr.length()) {
                val h = arr.optJSONObject(i) ?: continue
                val key = h.optString("them") + "\u0001" + h.optString("mine") + "\u0001" + h.optLong("ts")
                if (seen.add(key)) out.put(h)
            }
        }
        if (out.length() > 30) {
            val kept = JSONArray()
            for (i in out.length() - 30 until out.length()) kept.put(out.get(i))
            return kept
        }
        return out
    }

    private fun unionFavs(x: JSONArray?, y: JSONArray?): JSONArray {
        val out = JSONArray()
        val seen = HashSet<String>()
        for (arr in listOf(x, y)) {
            if (arr == null) continue
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank() && seen.add(s)) out.put(s)
            }
        }
        return out
    }
}
