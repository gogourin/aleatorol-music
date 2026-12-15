package com.example.aleatorolmusic
/*
通常モードの「簡単に書く」(前提書 N2 の最初の形。開発者の依頼 2026-12-15。docs/通常モード仕様.txt 第7節)。
欄に書くだけで、A・B の再生バッグの式を作る。このファイルは「欄の値 → 式」の計算と、欄の値の保存。
画面は SimpleBagPanel.kt。

絞り込み(書いた欄すべてに当てはまる曲。空欄の欄では絞り込まない):
  曲名        SRCH(sgnm,'…')                          曲名・別名に部分一致
  作者        OR(SRCH(dpcp,'…'),SRCH(cpnm,'…'))       表示作者か、作者の名義のどれかに部分一致
  作者の役割  SRCH(role,'…')                          役割名に部分一致
  コンテンツ  SRCH(content,'…')                       コンテンツ名に部分一致(その子孫に属する曲も)
  関連性      SRCH(rel,'…')                           関連性(関わり方)の名前に部分一致
  長さ        SRCH(t,最低↑) と SRCH(t,最高↓)          秒。片方だけでもよい
  アツさ      SRCH(hot,下限↑) と SRCH(hot,上限↓)      -2.0〜2.0。片方だけでもよい
除外(どれか1つでも当てはまれば除く。空欄の欄では除外しない):
  曲名・作者・コンテンツ(上と同じ書き方)、カバー(SRCH(cover,1) = カバー / SRCH(cover,0) = カバーでない)

組み立て:
  絞り込みが無ければ ALL()(全曲)、1つならそれだけ、2つ以上なら AND(…)。
  除外があれば SUB(絞り込み, 除外1, 除外2, …)。
文字は '…'(大文字小文字・全角半角を区別しない。前後の空白も無視)で書く。中の \ と ' の仲間(' ‘ ’ ＇)は \ を付ける。
数は、10進の整数か小数(-2.0、0.5)。全角の数字も読める。書けない形なら、式を作らずに、どの欄かを返す。
*/
import android.content.Context
import org.json.JSONObject
import java.text.Normalizer

/** カバーの除外のしかた */
enum class SimpleCover(val label: String) {
    NONE("除外しない"),
    COVER("カバーを除外"),
    NOT_COVER("カバーでない曲を除外")
}

/** 「簡単に書く」の欄の値。空欄("")の欄は使わない */
data class SimpleBagForm(
    // 絞り込み
    val title: String = "",
    val author: String = "",
    val role: String = "",
    val content: String = "",
    val relation: String = "",
    val minSec: String = "",
    val maxSec: String = "",
    val hotMin: String = "",
    val hotMax: String = "",
    // 除外
    val exTitle: String = "",
    val exAuthor: String = "",
    val exContent: String = "",
    val exCover: SimpleCover = SimpleCover.NONE
)

/** 式を作った結果。expr = できた式(できなければ null)/ error = できなかった理由 */
class SimpleBagResult(val expr: String?, val error: String?)

/** 文字を '…' の文字列にする(\ と ' の仲間に \ を付ける。改行は取り除く) */
internal fun simpleQuote(s: String): String {
    val sb = StringBuilder("'")
    for (c in s.trim()) {
        if (c == '\r' || c == '\n') continue
        if (c == '\\' || c in BagLexer.SINGLE_QUOTES) sb.append('\\')
        sb.append(c)
    }
    return sb.append('\'').toString()
}

// 数として書けるか(10進の整数か小数。先頭に - を付けてよい)
private val NUMBER = Regex("-?[0-9]+(\\.[0-9]+)?")

/** 数の欄を読む。空欄なら ""(使わない)、書けない形なら null。全角は半角にそろえる */
internal fun simpleNumber(s: String): String? {
    val t = Normalizer.normalize(s, Normalizer.Form.NFKC).trim().replace('−', '-')
    if (t.isEmpty()) return ""
    return if (NUMBER.matches(t)) t else null
}

/** 欄の値から、再生バッグの式を作る */
fun buildSimpleBag(f: SimpleBagForm): SimpleBagResult {
    // 作者: 表示作者か、作者の名義のどれか
    fun authorOf(x: String) = "OR(SRCH(dpcp,${simpleQuote(x)}),SRCH(cpnm,${simpleQuote(x)}))"

    val filters = ArrayList<String>()
    if (f.title.isNotBlank()) filters += "SRCH(sgnm,${simpleQuote(f.title)})"
    if (f.author.isNotBlank()) filters += authorOf(f.author)
    if (f.role.isNotBlank()) filters += "SRCH(role,${simpleQuote(f.role)})"
    if (f.content.isNotBlank()) filters += "SRCH(content,${simpleQuote(f.content)})"
    if (f.relation.isNotBlank()) filters += "SRCH(rel,${simpleQuote(f.relation)})"

    // 数の欄(長さ・アツさ)。書けない形なら、その欄の名前を返して終わる
    val numbers = listOf(
        Triple("最低の長さ", f.minSec, "SRCH(t,%s↑)"),
        Triple("最高の長さ", f.maxSec, "SRCH(t,%s↓)"),
        Triple("アツさの下限", f.hotMin, "SRCH(hot,%s↑)"),
        Triple("アツさの上限", f.hotMax, "SRCH(hot,%s↓)")
    )
    for ((name, text, form) in numbers) {
        val n = simpleNumber(text) ?: return SimpleBagResult(null, "「$name」は数で書いてください(例: 120、-0.5)")
        if (n.isNotEmpty()) filters += form.format(n)
    }

    val excludes = ArrayList<String>()
    if (f.exTitle.isNotBlank()) excludes += "SRCH(sgnm,${simpleQuote(f.exTitle)})"
    if (f.exAuthor.isNotBlank()) excludes += authorOf(f.exAuthor)
    if (f.exContent.isNotBlank()) excludes += "SRCH(content,${simpleQuote(f.exContent)})"
    when (f.exCover) {
        SimpleCover.NONE -> {}
        SimpleCover.COVER -> excludes += "SRCH(cover,1)"
        SimpleCover.NOT_COVER -> excludes += "SRCH(cover,0)"
    }

    val base = when (filters.size) {
        0 -> "ALL()"
        1 -> filters[0]
        else -> filters.joinToString(",", "AND(", ")")
    }
    val expr = if (excludes.isEmpty()) base else (listOf(base) + excludes).joinToString(",", "SUB(", ")")
    return SimpleBagResult(expr, null)
}

// ---------- 欄の値の保存(A・B で別々。SharedPreferences「aleatorol_simple_bag」。DB の外) ----------

private const val SIMPLE_PREFS_NAME = "aleatorol_simple_bag"

fun loadSimpleBagForm(context: Context, slot: MainSlot): SimpleBagForm {
    val text = context.getSharedPreferences(SIMPLE_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(slot.key, null) ?: return SimpleBagForm()
    return try {
        val o = JSONObject(text)
        SimpleBagForm(
            title = o.optString("title"),
            author = o.optString("author"),
            role = o.optString("role"),
            content = o.optString("content"),
            relation = o.optString("relation"),
            minSec = o.optString("minSec"),
            maxSec = o.optString("maxSec"),
            hotMin = o.optString("hotMin"),
            hotMax = o.optString("hotMax"),
            exTitle = o.optString("exTitle"),
            exAuthor = o.optString("exAuthor"),
            exContent = o.optString("exContent"),
            exCover = SimpleCover.values().firstOrNull { it.name == o.optString("exCover") } ?: SimpleCover.NONE
        )
    } catch (e: Exception) {
        SimpleBagForm()   // 読めなければ空
    }
}

fun saveSimpleBagForm(context: Context, slot: MainSlot, f: SimpleBagForm) {
    val o = JSONObject()
        .put("title", f.title).put("author", f.author).put("role", f.role)
        .put("content", f.content).put("relation", f.relation)
        .put("minSec", f.minSec).put("maxSec", f.maxSec).put("hotMin", f.hotMin).put("hotMax", f.hotMax)
        .put("exTitle", f.exTitle).put("exAuthor", f.exAuthor).put("exContent", f.exContent)
        .put("exCover", f.exCover.name)
    context.getSharedPreferences(SIMPLE_PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putString(slot.key, o.toString()).apply()
}
