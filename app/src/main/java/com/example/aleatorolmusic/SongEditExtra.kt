package com.example.aleatorolmusic
/*
曲の修正画面の「歌詞・メモ・BPM」の、画面を使わない部分(データの形・読み込み・解釈・判定・保存の規則)。
画面は SongEditExtraUi.kt。入力値の箱は SongEditState.kt の SongForm にある。

【歌詞】 ラジオ6つ(LyricsMode)。DBの lyricsStatus / lyricsFromSongId との対応:
    全部書いた        → status 3
    他の曲の歌詞を参照 → status 0 かつ lyricsFromSongId あり
    歌詞なしを確認    → status 0 かつ lyricsFromSongId なし
    一部だけ書いた    → status 2
    書き起こし不可    → status 1
    不明             → status NULL
  本文(song_lyrics、最大1行)は、状態が「全部書いた」「一部だけ書いた」で本文が空でないときだけ書く。
  それ以外は行を消す。「全部/一部」なのに本文が空なら、状態を NULL(不明)に書き換える。
  DBが「状態 1〜3 なのに lyricsFromSongId あり」でも、画面では「参照」が選ばれ、保存すると状態は 0 になる。
【メモ】 入力欄は1つ。改行ごとに別のメモ。1つのメモの中の改行は、画面では「\n」(文字)で表す。
【BPM】 単一値と、下限・上限。入力は文字で持ち、保存のときに数値にする。
*/
import java.math.BigDecimal
import java.math.MathContext
import java.text.Normalizer

// ============================================================
// 歌詞
// ============================================================

// 歌詞の状態。宣言した順が、画面のラジオの並び順
enum class LyricsMode(val label: String) {
    Full("全部書いた"),
    Reference("他の曲の歌詞を参照"),
    None("歌詞なしを確認"),
    Partial("一部だけ書いた"),
    Untranscribable("書き起こし不可"),
    Unknown("不明");

    // 本文の入力欄を出す状態か
    val hasBody: Boolean get() = this == Full || this == Partial
}

// 参照先の曲の情報(読み取り専用で表示する)。参照は1段まで: 参照先自身の歌詞だけを見る
data class LyricsRefInfo(
    val songId: Long,
    val title: String,
    val status: Int?,      // 参照先の lyricsStatus
    val lyrics: String     // 参照先の song_lyrics の本文(行が無ければ "")
) {
    // 参照先に歌詞があるか(状態が 2 か 3)
    val hasLyrics: Boolean get() = status == 2 || status == 3
}

// 歌詞の本文が「空」か。改行・半角空白・全角空白だけなら空。見えない文字は見ない。タブは文字として扱う
fun isBlankLyrics(s: String): Boolean = s.all { it == '\n' || it == '\r' || it == ' ' || it == '　' }

// 保存で DB に書く歌詞まわりの値
data class LyricsSave(val status: Int?, val fromSongId: Long?, val body: String?)

// 入力値から、保存する歌詞の値を決める(注意を無視した場合も、出なかった場合も、同じ規則でDBを矛盾させない)
fun SongForm.lyricsSave(): LyricsSave = when (lyricsMode) {
    LyricsMode.Full, LyricsMode.Partial -> {
        if (isBlankLyrics(lyricsText)) LyricsSave(null, null, null)      // 本文が空 → 状態は不明に
        else LyricsSave(if (lyricsMode == LyricsMode.Full) 3 else 2, null, lyricsText)
    }
    LyricsMode.Reference ->
        LyricsSave(0, lyricsFromSongId ?: throw IllegalStateException("参照先の曲が指定されていません"), null)
    LyricsMode.None -> LyricsSave(0, null, null)
    LyricsMode.Untranscribable -> LyricsSave(1, null, null)
    LyricsMode.Unknown -> LyricsSave(null, null, null)
}

// 参照先の曲を読む。曲が無い・自分自身なら null
suspend fun loadLyricsRef(db: AppDatabase, refId: Long, selfId: Long): LyricsRefInfo? {
    if (refId == selfId) return null
    val s = db.songDao().getById(refId) ?: return null
    return LyricsRefInfo(s.id, s.title, s.lyricsStatus, db.songExtraDao().getLyrics(s.id) ?: "")
}

// ============================================================
// メモ
// ============================================================

// DBのメモたち → 入力欄の文字。メモの文字順に並べ、改行でつなぐ。メモの中の改行は「\n」(文字)にする
fun memosToText(memos: List<String>): String =
    memos.sorted().joinToString("\n") { m ->
        m.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n")
    }

// 入力欄の文字 → 保存するメモたち。
// ・改行ごとに別のメモ。「\n」「¥n」「￥n」(文字)は、メモの中の改行になる
// ・空行(見えない文字だけも空)は無視。空じゃない行の空白は消さない
// ・normalizeName が同じものは、最初に書いたものだけ残す
fun parseMemos(text: String): List<String> {
    val seen = HashSet<String>()
    return text.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        .map { it.replace("\\n", "\n").replace("¥n", "\n").replace("￥n", "\n") }
        .filter { !isBlankName(it) }
        .filter { seen.add(normalizeName(it)) }
}

// ============================================================
// BPM
// ============================================================

// BPM入力欄1つ分。text = いま入力中の文字、original = 開いたときのDBの値、shown = original を表示した文字。
// text が shown のままなら original をそのまま保存する(丸めた表示で保存し直しても、精度が落ちないように)。
// 触ったときだけ、text を読み取り直す
data class BpmInput(val text: String, val original: Double?, val shown: String)

fun bpmInputOf(v: Double?): BpmInput {
    val s = formatBpm(v)
    return BpmInput(s, v, s)
}

// 読み取りの結果。invalid = 数字として読めない(NaN も含む)
data class BpmParse(val value: Double?, val invalid: Boolean)

fun BpmInput.parsed(): BpmParse =
    if (text == shown) BpmParse(original, false) else parseBpmText(text)

// 保存する値。読めない入力は警告で止まるので、ここには来ない(念のため例外にする)
fun BpmInput.valueForSave(): Double? {
    val p = parsed()
    if (p.invalid) throw IllegalStateException("BPMの入力が読めません: $text")
    return p.value
}

// 表示用の文字。有効数字6桁、末尾の0は消す、指数表記にしない
fun formatBpm(v: Double?): String = when {
    v == null -> ""
    v.isNaN() -> "NaN"
    v == Double.POSITIVE_INFINITY -> "∞"
    v == Double.NEGATIVE_INFINITY -> "-∞"
    else -> BigDecimal(v).round(MathContext(6)).stripTrailingZeros().toPlainString()
}

private val BPM_NUMBER = Regex("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")

// 1つの数(または ∞ / inf / infinity)を読む。読めなければ null
private fun parseBpmToken(t: String): Double? {
    val neg = t.startsWith("-")
    val body = t.removePrefix("-").removePrefix("+")
    if (body == "∞" || body == "inf" || body == "infinity") {
        return if (neg) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
    }
    return if (BPM_NUMBER.matches(t)) t.toDoubleOrNull() else null
}

// 入力の文字を読む。
// ・空欄、?、？、null(大文字小文字は問わない)は NULL
// ・全角は NFKC で半角にそろえる。空白と見えない書式文字は無視する
// ・数値、または「数値/数値」(割り算だけ。0で割るのは読めない扱い)
// ・∞・inf・infinity(大文字小文字は問わない)は無限大
// ・読めないもの、計算結果が NaN になるものは invalid
fun parseBpmText(raw: String): BpmParse {
    val t = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        .filter { !it.isWhitespace() && Character.getType(it) != Character.FORMAT.toInt() }
        .lowercase()
    if (t.isEmpty() || t == "?" || t == "null") return BpmParse(null, false)
    val parts = t.split("/")
    val v: Double? = when (parts.size) {
        1 -> parseBpmToken(parts[0])
        2 -> {
            val a = parseBpmToken(parts[0])
            val b = parseBpmToken(parts[1])
            if (a == null || b == null || b == 0.0) null else a / b
        }
        else -> null
    }
    return if (v == null || v.isNaN()) BpmParse(null, true) else BpmParse(v, false)
}

// ============================================================
// 画面を開くときの読み込み
// ============================================================

// 歌詞の本文・メモ・参照先(SongEditData に入れて、SongForm の初期値を作るのに使う)
data class ExtraLoaded(
    val lyricsText: String,
    val memoText: String,
    val lyricsRef: LyricsRefInfo?
)

suspend fun loadExtra(db: AppDatabase, song: Song): ExtraLoaded {
    val dao = db.songExtraDao()
    return ExtraLoaded(
        lyricsText = dao.getLyrics(song.id) ?: "",
        memoText = memosToText(dao.memosOf(song.id)),
        lyricsRef = song.lyricsFromSongId?.let { loadLyricsRef(db, it, song.id) }
    )
}

// ============================================================
// 判定(警告・注意)
// ============================================================

// 歌詞・BPM の問題。lyricsRef は、いま form が参照している曲の情報(無ければ null)
fun extraIssues(form: SongForm, lyricsRef: LyricsRefInfo?): List<Issue> {
    val list = mutableListOf<Issue>()

    // ---- 歌詞 ----
    val f = IssueField.Lyrics
    val hasBody = !isBlankLyrics(form.lyricsText)
    if (hasBody && !form.lyricsMode.hasBody) {
        list += Issue("lyrics-hidden", f, Severity.Notice, "隠れている歌詞の本文があります(このまま保存すると消えます)")
    }
    if (!hasBody && form.lyricsMode.hasBody) {
        list += Issue("lyrics-empty", f, Severity.Notice, "歌詞の本文が空です(このまま保存すると、状態は「不明」になります)")
    }
    if (form.lyricsMode == LyricsMode.Reference) {
        if (form.lyricsFromSongId == null) {
            list += Issue("lyrics-ref-unset", f, Severity.Warning, "参照先の楽曲IDを指定してください")
        } else if (lyricsRef != null && !lyricsRef.hasLyrics) {
            list += Issue("lyrics-ref-empty", f, Severity.Notice, "参照先に歌詞がありません。本当にあっていますか?")
        }
    }

    // ---- BPM ----
    val single = form.bpm.parsed()
    val lo = form.minBpm.parsed()
    val hi = form.maxBpm.parsed()
    fun one(p: BpmParse, name: String, key: String, field: IssueField) {
        if (p.invalid) {
            list += Issue("$key-invalid", field, Severity.Warning, "${name}が数字として読めません")
        } else if (p.value != null && p.value < 0.0) {
            list += Issue("$key-negative", field, Severity.Warning, "${name}は0以上にしてください")
        }
    }
    one(single, "BPM", "bpm", IssueField.Bpm)
    one(lo, "下限", "bpm-min", IssueField.BpmMin)
    one(hi, "上限", "bpm-max", IssueField.BpmMax)
    if (!lo.invalid && !hi.invalid) {
        val l = lo.value
        val h = hi.value
        if (l != null && h != null && l > h) {
            list += Issue("bpm-range-order", IssueField.BpmRange, Severity.Warning, "下限が上限より大きくなっています")
        }
        if ((l == null) != (h == null)) {
            list += Issue("bpm-range-half", IssueField.BpmRange, Severity.Notice, "片方だけしかありません。")
        }
    }
    return list
}

// ============================================================
// 保存(saveSong の1回のトランザクションの中から呼ぶ)
// ============================================================

// 歌詞の本文: 書くべきときだけ書き、それ以外は行を消す(1曲につき最大1行)
internal suspend fun saveLyricsBody(db: AppDatabase, songId: Long, body: String?) {
    val dao = db.songExtraDao()
    if (body == null) dao.deleteLyrics(songId) else dao.setLyrics(SongLyrics(songId, body))
}

// メモ: この曲のメモを一度全部消し、入れ直す(曲名の別名と同じ作り)
internal suspend fun saveMemos(db: AppDatabase, songId: Long, memoText: String) {
    val dao = db.songExtraDao()
    dao.deleteMemosOf(songId)
    for (m in parseMemos(memoText)) dao.insertMemo(SongMemo(songId, m))
}
