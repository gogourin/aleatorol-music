package com.example.aleatorolmusic
/*
一括取り込み(前提書の I1。仕様は docs/一括取り込み仕様.txt)の「中身」。画面は BatchImportScreen.kt。

考え方:
  1曲の登録は、単曲取り込みと同じ registerSong(Registrar.kt)を使う。
  人が修正画面に入れる内容(SongForm)を、「ファイル名+取り込みのルール」から自動で作って渡すだけ。
  だから、変換・タグ除去・置き場の名前・失敗したときに元に戻すこと、は単曲取り込みと全く同じ。

流れ:
  planBatchSong  … 1曲分の「どうするか」を決める(DB を読むだけ。何も変えない)。下見と実行の両方で使う
  runBatchSong   … 決めたとおりに、登録する(registerSong)か、出力へ送る
  BatchLog       … 取り込みごとのフォルダと「記録.txt」。1曲終わるごとに1行書き足す(途中で落ちても残る)

途中でアプリが落ちても:
  ・1曲ずつ「登録しきる」か「何もしなかった」かのどちらか(registerSong はトランザクション)。
    済んだ曲は登録済み、まだの曲は入力に残るので、同じフォルダでもう一度流せば続きになる。
  ・置き場へ移した直後・DB の確定前に落ちると、置き場に DB にない曲(孤児)が残ることがある。
    画面を開いたときに数えて、入力へ戻すかを聞く(BatchImportScreen.kt)。
  ・出力へ送るのは同じ記憶装置の中の名前の付け替えなので、ファイルは入力か出力のどちらかに必ずある。
*/
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================
// 取り込みのルール
// ============================================================

/** カバーかどうかの決め方 */
enum class BatchCover(val label: String) {
    FromName("ファイル名どおり"),
    Yes("はい(カバー)に固定"),
    No("いいえに固定")
}

/** ■も無く、タグにアーティストも無いファイルの扱い */
enum class BatchNoAuthor(val label: String) {
    Output("出力へ送る"),
    Unknown("ファイル名を曲名にして、作者は「不明」にする")
}

/**
 * 全部の曲に付ける「追加の作者」1人。
 * @param artistId 作者のID(検索して選んだ既存の作者)
 * @param label    画面に出す名前(選んだときの名義。DB の名前が変わっても、ここは変わらない)
 * @param role     役割
 */
data class BatchExtraAuthor(val artistId: Long, val label: String, val role: String)

/**
 * 全部の曲に付ける「追加のコンテンツ」1つ(例:「全部 Arcaea に『ゲームに収録』の曲」)。
 * @param contentId コンテンツのID(検索して選んだ既存のコンテンツ)
 * @param label     画面に出す名前(選んだときの名前)
 * @param relation  関係性
 * ファイル名から読んだコンテンツの個数(0個・1個・2個以上のルール)には、数えない。
 * ファイル名にも同じコンテンツがあれば、追加のコンテンツの関係性のほうを使う(ファイル名の側の行は付けない)。
 */
data class BatchExtraContent(val contentId: Long, val label: String, val relation: String)

/**
 * 取り込みのルール。
 * @param songness       曲度。null = NULL(未評価)
 * @param cover          カバーかどうか
 * @param lyricsNone     歌詞の状態。false = 不明(NULL)に固定 / true = なし(0)に固定
 * @param zeroContentOk  コンテンツが0個のとき。true = そのまま登録 / false = 出力へ
 * @param oneRelation    コンテンツが1個のときの関係性。null = 出力へ
 * @param manyRelation   コンテンツが2個以上のときの関係性(全部に同じものを付ける)。null = 出力へ
 * @param noAuthor       ■が無く、タグにアーティストも無いときの扱い
 * @param extraAuthors   全部の曲に付ける作者
 * @param extraContents  全部の曲に付けるコンテンツ
 */
data class BatchRules(
    val songness: Int? = null,
    val cover: BatchCover = BatchCover.FromName,
    val lyricsNone: Boolean = false,
    val zeroContentOk: Boolean = true,
    val oneRelation: String? = null,
    val manyRelation: String? = null,
    val noAuthor: BatchNoAuthor = BatchNoAuthor.Output,
    val extraAuthors: List<BatchExtraAuthor> = emptyList(),
    val extraContents: List<BatchExtraContent> = emptyList()
)

// ---------- 前回のルールを覚えておく(設定の保存場所。名前を付けての保存はしない) ----------

private const val BATCH_PREFS_NAME = "aleatorol_batch_import"
private const val KEY_RULES = "rules"

fun loadBatchRules(context: Context): BatchRules {
    val text = context.getSharedPreferences(BATCH_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_RULES, null) ?: return BatchRules()
    return try {
        val o = JSONObject(text)
        val extras = o.optJSONArray("extraAuthors") ?: JSONArray()
        val extraCs = o.optJSONArray("extraContents") ?: JSONArray()   // 古い保存には無い → 空
        BatchRules(
            songness = if (o.isNull("songness")) null else o.getInt("songness"),
            cover = BatchCover.valueOf(o.optString("cover", BatchCover.FromName.name)),
            lyricsNone = o.optBoolean("lyricsNone", false),
            zeroContentOk = o.optBoolean("zeroContentOk", true),
            oneRelation = if (o.isNull("oneRelation")) null else o.getString("oneRelation"),
            manyRelation = if (o.isNull("manyRelation")) null else o.getString("manyRelation"),
            noAuthor = BatchNoAuthor.valueOf(o.optString("noAuthor", BatchNoAuthor.Output.name)),
            extraAuthors = (0 until extras.length()).map {
                val e = extras.getJSONObject(it)
                BatchExtraAuthor(e.getLong("id"), e.getString("label"), e.getString("role"))
            },
            extraContents = (0 until extraCs.length()).map {
                val e = extraCs.getJSONObject(it)
                BatchExtraContent(e.getLong("id"), e.getString("label"), e.getString("relation"))
            }
        )
    } catch (e: Exception) {
        BatchRules()   // 読めなければ初期値
    }
}

fun saveBatchRules(context: Context, r: BatchRules) {
    val o = JSONObject()
    o.put("songness", r.songness ?: JSONObject.NULL)
    o.put("cover", r.cover.name)
    o.put("lyricsNone", r.lyricsNone)
    o.put("zeroContentOk", r.zeroContentOk)
    o.put("oneRelation", r.oneRelation ?: JSONObject.NULL)
    o.put("manyRelation", r.manyRelation ?: JSONObject.NULL)
    o.put("noAuthor", r.noAuthor.name)
    val arr = JSONArray()
    for (e in r.extraAuthors) {
        arr.put(JSONObject().put("id", e.artistId).put("label", e.label).put("role", e.role))
    }
    o.put("extraAuthors", arr)
    val carr = JSONArray()
    for (e in r.extraContents) {
        carr.put(JSONObject().put("id", e.contentId).put("label", e.label).put("relation", e.relation))
    }
    o.put("extraContents", carr)
    context.getSharedPreferences(BATCH_PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putString(KEY_RULES, o.toString()).apply()
}

// ============================================================
// 1曲分の「どうするか」
// ============================================================

/** 出力へ送る理由。folder は、出力の中の理由ごとのフォルダ名 */
enum class BatchSkipReason(val folder: String) {
    BadName("ファイル名が読めない"),
    ContentCount("コンテンツの数"),
    Ambiguous("名前が迷う"),
    Duplicate("重複の疑い"),
    Failed("登録できない")
}

/** ルールそのものがおかしい(1曲の問題ではない)。これが出たら、取り込み全体を止める */
class BatchRuleException(message: String) : Exception(message)

/** 1曲分の決定 */
sealed class BatchPlan {
    /** 登録する。summary は下見の一覧に出す説明 */
    class Register(val form: SongForm, val summary: String) : BatchPlan()

    /** 登録せず出力へ送る。detail は理由の説明 */
    class Skip(val reason: BatchSkipReason, val detail: String) : BatchPlan()
}

/** 拡張子(重なっていても全部)と、末尾の (2) などを外した名前。■が無いときの曲名に使う */
private fun bareTitle(fileName: String): String {
    var s = nameForParsing(fileName)
    while (true) {
        val ext = knownExt.firstOrNull { s.endsWith(it, ignoreCase = true) } ?: break
        s = s.dropLast(ext.length)
    }
    return s.trim()
}

/** 作者の名前1つを、既存の作者に自動で紐づけた行にする。迷ったら null */
private suspend fun autoAuthorRow(db: AppDatabase, key: Long, name: String, roles: List<String>): AuthorRow? {
    val base = emptyAuthorRow(key).copy(roles = roles, aliases = emptyList())
    if (isBlankName(name) || normalizeName(name) == normalizeName(UNKNOWN_ARTIST_NAME)) {
        return base.copy(name = UNKNOWN_ARTIST_NAME, artistId = UNKNOWN_ARTIST_ID)
    }
    val ids = db.artistDao().idsByNorm(normalizeName(name))
    return when (ids.size) {
        0 -> base.copy(name = name.trim(), createNew = true)       // 新しい作者を作る
        1 -> base.copy(name = name.trim(), artistId = ids[0])      // 既存の作者に紐づける
        else -> null                                                // 同じ名義の作者が2人以上 → 迷う
    }
}

/** コンテンツの名前1つを、既存のコンテンツに自動で紐づけた行にする。迷ったら null */
private suspend fun autoContentRow(db: AppDatabase, key: Long, name: String, relation: String): AuthorRow? {
    val base = emptyAuthorRow(key).copy(roles = listOf(relation), name = name.trim(), aliases = emptyList())
    val ids = db.contentDao().idsByNorm(normalizeName(name))
    return when (ids.size) {
        0 -> base.copy(createNew = true)
        1 -> base.copy(artistId = ids[0])
        else -> null
    }
}

/**
 * 1曲分の「どうするか」を決める。DB を読むだけで、何も変えない。ファイルのタグを読むことがあるので IO スレッドで呼ぶ。
 * 実行のときは、直前に呼び直す(前の曲で新しく作った作者・コンテンツを、既存として使うため)。
 */
suspend fun planBatchSong(db: AppDatabase, file: File, rules: BatchRules): BatchPlan {
    val name = nameForParsing(file.name)
    val marks = name.count { it == '■' }

    // ---------- ファイル名を読む(仕様書 第3A節) ----------
    val title: String
    val displayAuthor: String
    var isCover: Boolean
    val nameAuthors = mutableListOf<ParsedAuthor>()   // ファイル名(かタグ)から読んだ作者
    val contentNames: List<String>
    when {
        marks >= 2 -> return BatchPlan.Skip(BatchSkipReason.BadName, "■が${marks}個あります")
        marks == 1 -> {
            val p = parseFileName(name)
            if (p.needsCheck) return BatchPlan.Skip(BatchSkipReason.BadName, "カバーの作者を分けられません")
            title = p.title
            displayAuthor = p.displayAuthor
            isCover = p.isCover
            nameAuthors += p.authors
            contentNames = p.contents
        }
        else -> {
            // ■が無い: ファイル名を曲名にして、タグのアーティストを作者として試す
            val artist = readTagInfo(file).artist
            title = bareTitle(file.name)
            isCover = false
            contentNames = emptyList()
            if (artist != null) {
                displayAuthor = artist
                nameAuthors += ParsedAuthor(artist, ROLE_COMPOSE)
            } else if (rules.noAuthor == BatchNoAuthor.Unknown) {
                displayAuthor = ""
                nameAuthors += ParsedAuthor(UNKNOWN_ARTIST_NAME, ROLE_COMPOSE)
            } else {
                return BatchPlan.Skip(BatchSkipReason.BadName, "■が無く、タグにアーティストもありません")
            }
        }
    }
    isCover = when (rules.cover) {
        BatchCover.FromName -> isCover
        BatchCover.Yes -> true
        BatchCover.No -> false
    }

    // ---------- 作者 ----------
    // ファイル名の作者: 同じ名前(正規化して比べる)は1行にまとめて、役割を足す
    // (新しい作者が1曲の中で2人できないように)
    val grouped = LinkedHashMap<String, Pair<String, MutableList<String>>>()
    for (a in nameAuthors) {
        val n = if (isBlankName(a.name)) UNKNOWN_ARTIST_NAME else a.name
        val entry = grouped.getOrPut(normalizeName(n)) { n to mutableListOf() }
        if (a.role !in entry.second) entry.second += a.role
    }
    val authorRows = mutableListOf<AuthorRow>()
    for ((n, roles) in grouped.values) {
        val row = autoAuthorRow(db, authorRows.size + 1L, n, roles)
            ?: return BatchPlan.Skip(BatchSkipReason.Ambiguous, "作者「$n」と同じ名義の作者が2人以上います")
        authorRows += row
    }
    // 追加の作者(消えていたら止める。統合で消えた作者を勝手に作り直さないため)
    val dao = db.artistDao()
    for (e in rules.extraAuthors) {
        if (!dao.artistExists(e.artistId)) {
            throw BatchRuleException("追加の作者「${e.label}」(ID ${e.artistId})が見つかりません。ルールから外してください")
        }
        authorRows += emptyAuthorRow(authorRows.size + 1L).copy(
            roles = listOf(e.role), name = "", aliases = emptyList(), artistId = e.artistId
        )
    }
    // 追加の作者がいるなら、「不明」は付けない(誰の曲か分かっているので)
    val finalAuthors = if (rules.extraAuthors.isNotEmpty()) {
        authorRows.filter { it.artistId != UNKNOWN_ARTIST_ID }
    } else {
        authorRows
    }

    // ---------- コンテンツ ----------
    val distinctContents = contentNames.filter { !isBlankName(it) }.distinctBy { normalizeName(it) }
    val relation: String? = when (distinctContents.size) {
        0 -> null
        1 -> rules.oneRelation ?: return BatchPlan.Skip(BatchSkipReason.ContentCount, "コンテンツが1個")
        else -> rules.manyRelation
            ?: return BatchPlan.Skip(BatchSkipReason.ContentCount, "コンテンツが${distinctContents.size}個")
    }
    if (distinctContents.isEmpty() && !rules.zeroContentOk) {
        return BatchPlan.Skip(BatchSkipReason.ContentCount, "コンテンツが0個")
    }
    val contentRows = mutableListOf<AuthorRow>()
    for (c in distinctContents) {
        val row = autoContentRow(db, contentRows.size + 1L, c, relation ?: "")
            ?: return BatchPlan.Skip(BatchSkipReason.Ambiguous, "コンテンツ「$c」と同じ名前のコンテンツが2つ以上あります")
        contentRows += row
    }
    // 追加のコンテンツ(消えていたら止める。作者と同じ考え方)。
    // ファイル名にも同じコンテンツがあれば、ファイル名の側の行を外して、追加のコンテンツの関係性だけにする
    val cdao = db.contentDao()
    for ((i, e) in rules.extraContents.withIndex()) {
        if (!cdao.contentExists(e.contentId)) {
            throw BatchRuleException("追加のコンテンツ「${e.label}」(ID ${e.contentId})が見つかりません。ルールから外してください")
        }
        contentRows.removeAll { !it.createNew && it.artistId == e.contentId && it.name.isNotEmpty() }
        // key は画面用の番号。ファイル名の行と重ならないように 1000 から
        contentRows += emptyAuthorRow(1000L + i).copy(
            roles = listOf(e.relation), name = "", aliases = emptyList(), artistId = e.contentId
        )
    }

    // ---------- 重複の疑い(単曲取り込みの「重複の注意」と同じ判定) ----------
    // 新しく作る作者がいるときは、作者の組み合わせが既存の曲と一致することは無いので調べない
    if (finalAuthors.isNotEmpty() && finalAuthors.all { it.artistId != null }) {
        val ids = finalAuthors.mapNotNull { it.artistId }.toSet()
        val dups = findLikelyDuplicates(db, 0L, ids, listOf(title))
        if (dups.isNotEmpty()) {
            val d = dups.first()
            return BatchPlan.Skip(BatchSkipReason.Duplicate, "同じ作者・同じ曲名の曲があります(ID ${d.id}「${d.title}」)")
        }
    }

    // ---------- 入力の内容(SongForm)を作る ----------
    val form = SongForm(
        title = title,
        displayAuthor = displayAuthor,
        isCover = isCover,
        songness = rules.songness,
        authors = finalAuthors,
        aliases = emptyList(),
        contents = contentRows,
        lyricsMode = if (rules.lyricsNone) LyricsMode.None else LyricsMode.Unknown,
        lyricsText = "",
        lyricsFromSongId = null,
        lyricsRefInput = "",
        memoText = "",
        bpm = bpmInputOf(null),
        minBpm = bpmInputOf(null),
        maxBpm = bpmInputOf(null)
    )

    // 下見の一覧に出す説明
    val authorText = finalAuthors.joinToString(" / ") { r ->
        val who = when {
            r.artistId == UNKNOWN_ARTIST_ID -> UNKNOWN_ARTIST_NAME
            r.createNew -> "${r.name}(新規)"
            r.name.isNotEmpty() -> r.name
            else -> rules.extraAuthors.firstOrNull { it.artistId == r.artistId }?.label ?: "ID ${r.artistId}"
        }
        "$who(${r.roles.filterNotNull().joinToString("・")})"
    }
    val contentText = contentRows.joinToString(" / ") { r ->
        val name = when {
            r.createNew -> "${r.name}(新規)"
            r.name.isNotEmpty() -> r.name
            else -> rules.extraContents.firstOrNull { it.contentId == r.artistId }?.label ?: "ID ${r.artistId}"
        }
        name + "[${r.roles.filterNotNull().joinToString("・")}]"
    }
    val summary = buildString {
        append(title.ifEmpty { "(無題)" })
        if (isCover) append("(カバー)")
        append("\n作者: ").append(authorText.ifEmpty { "なし" })
        if (contentText.isNotEmpty()) append("\nコンテンツ: ").append(contentText)
    }
    return BatchPlan.Register(form, summary)
}

// ============================================================
// 実行
// ============================================================

/**
 * 1回の一括取り込みの、出力のフォルダと記録。
 * 出力/一括取り込み_2026-12-08_1530/ の下に、理由ごとのフォルダと「記録.txt」を作る。
 * フォルダは、最初に記録を書くときに作る。
 */
class BatchLog(dirs: StorageDirs, startedAt: Long) {
    val folder: File = run {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.JAPAN).format(Date(startedAt))
        val base = "一括取り込み_$stamp"
        var f = File(dirs.output, base)
        var n = 2
        while (f.exists()) { f = File(dirs.output, "$base ($n)"); n++ }
        f
    }
    private val logFile = File(folder, "記録.txt")

    /** 記録に1行書き足す。すぐ記憶装置へ書き出す(途中で落ちても、そこまでは残る) */
    fun write(line: String) {
        folder.mkdirs()
        FileOutputStream(logFile, true).use { out ->
            val w = OutputStreamWriter(out, Charsets.UTF_8)
            w.write(line + "\n")
            w.flush()
            out.fd.sync()
        }
    }

    /** ファイルを、理由ごとのフォルダへ移す(名前は入力のときのまま。重なったら (2) など) */
    fun moveToOutput(file: File, reason: BatchSkipReason) {
        val dir = File(folder, reason.folder)
        dir.mkdirs()
        val (stem, ext) = splitExtension(file.name)
        moveFileTo(file, File(dir, availableName(dir, stem, ext)))
    }
}

/** 1曲の結果 */
sealed class BatchOutcome {
    object Registered : BatchOutcome()
    class Skipped(val reason: BatchSkipReason, val detail: String) : BatchOutcome()
    /** 出力へも送れなかった(入力に残っている) */
    class Stuck(val detail: String) : BatchOutcome()
}

/**
 * 1曲を流す: 直前に「どうするか」を決め直して、登録するか出力へ送る。結果を記録に書く。
 * 登録に失敗したら(変換できない・壊れているなど)、出力の「登録できない」へ送る。
 * IO スレッドで呼ぶこと。
 */
suspend fun runBatchSong(
    context: Context,
    db: AppDatabase,
    dirs: StorageDirs,
    file: File,
    rules: BatchRules,
    log: BatchLog
): BatchOutcome {
    val rel = file.relativeToOrNull(dirs.input)?.path ?: file.name
    val plan = try {
        planBatchSong(db, file, rules)
    } catch (e: BatchRuleException) {
        throw e   // ルールの問題は、曲を出力へ送らずに、取り込み全体を止める
    } catch (e: Exception) {
        BatchPlan.Skip(BatchSkipReason.Failed, "読み取れません: ${e.message}")
    }
    val outcome: BatchOutcome = when (plan) {
        is BatchPlan.Register -> try {
            val req = RegisterRequest(
                dirs = dirs,
                source = file,
                draft = Song(title = plan.form.title, displayAuthor = plan.form.displayAuthor, isCover = plan.form.isCover),
                initialAuthors = plan.form.authors,
                contentNames = emptyList(),
                stripTags = loadStripArtwork(context),
                aacBitrateKbps = loadAacBitrateKbps(context),
                cacheDir = context.cacheDir
            )
            // 確度 0 で登録する(lastCheckedAt = 0 = 未確認。確認機能で見直す前提)
            registerSong(db, req, plan.form, confidence = 0.0, nowMillis = System.currentTimeMillis())
            BatchOutcome.Registered
        } catch (e: Exception) {
            skipToOutput(file, BatchSkipReason.Failed, "登録できません: ${e.message}", log)
        }
        is BatchPlan.Skip -> skipToOutput(file, plan.reason, plan.detail, log)
    }
    val line = when (outcome) {
        BatchOutcome.Registered -> "登録\t$rel"
        is BatchOutcome.Skipped -> "出力へ(${outcome.reason.folder}: ${outcome.detail})\t$rel"
        is BatchOutcome.Stuck -> "入力に残った(${outcome.detail})\t$rel"
    }
    try { log.write(line) } catch (e: Exception) { /* 記録が書けなくても、取り込みは続ける */ }
    return outcome
}

private fun skipToOutput(file: File, reason: BatchSkipReason, detail: String, log: BatchLog): BatchOutcome {
    if (!file.exists()) return BatchOutcome.Stuck("$detail / ファイルが見つかりません")
    return try {
        log.moveToOutput(file, reason)
        BatchOutcome.Skipped(reason, detail)
    } catch (e: Exception) {
        BatchOutcome.Stuck("$detail / 出力へ送れません: ${e.message}")
    }
}
