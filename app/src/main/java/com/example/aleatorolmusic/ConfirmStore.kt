package com.example.aleatorolmusic
/*
確認機能の「今日の分」を、設定の保存場所(SharedPreferences)に持つ。DBの表にはしない
(毎日作り直す使い捨てのデータなので。ChoiceStore.kt と同じ考え方)。
保存するもの:
  day   : 日付キー(confirmDayKey)。今日と違えば、保存内容は古いものとして無視する
  pages : ページごとの曲ID。ページは ";" 区切り、曲IDは "," 区切り(例 "5,12,5;7,9")
  done  : 今日、修正画面で保存した曲ID("," 区切り)
*/
import android.content.Context

private const val CONFIRM_PREFS_NAME = "aleatorol_confirm"
private const val KEY_DAY = "day"
private const val KEY_PAGES = "pages"
private const val KEY_DONE = "done"

class ConfirmState(
    val dayKey: String,
    val pages: List<List<Long>>,
    val done: Set<Long>
)

private fun parseIds(text: String): List<Long> =
    text.split(",").mapNotNull { it.trim().toLongOrNull() }

private fun parsePages(text: String): List<List<Long>> =
    text.split(";").map { parseIds(it) }.filter { it.isNotEmpty() }

// 今日(dayKey)の分を読む。保存されているのが別の日なら、空の状態を返す
fun loadConfirmState(context: Context, dayKey: String): ConfirmState {
    val p = context.getSharedPreferences(CONFIRM_PREFS_NAME, Context.MODE_PRIVATE)
    if (p.getString(KEY_DAY, null) != dayKey) return ConfirmState(dayKey, emptyList(), emptySet())
    return ConfirmState(
        dayKey,
        parsePages(p.getString(KEY_PAGES, "") ?: ""),
        parseIds(p.getString(KEY_DONE, "") ?: "").toSet()
    )
}

// 日付・ページ・確認済みを、まとめて保存する
fun saveConfirmState(context: Context, state: ConfirmState) {
    context.getSharedPreferences(CONFIRM_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_DAY, state.dayKey)
        .putString(KEY_PAGES, state.pages.joinToString(";") { it.joinToString(",") })
        .putString(KEY_DONE, state.done.joinToString(","))
        .apply()
}

// 曲を1つ「確認済み」に足す。保存されている日付が dayKey と違う(日をまたいだ)ときは何もしない
fun markConfirmDone(context: Context, dayKey: String, songId: Long) {
    val p = context.getSharedPreferences(CONFIRM_PREFS_NAME, Context.MODE_PRIVATE)
    if (p.getString(KEY_DAY, null) != dayKey) return
    val done = parseIds(p.getString(KEY_DONE, "") ?: "").toMutableSet()
    if (done.add(songId)) {
        p.edit().putString(KEY_DONE, done.joinToString(",")).apply()
    }
}