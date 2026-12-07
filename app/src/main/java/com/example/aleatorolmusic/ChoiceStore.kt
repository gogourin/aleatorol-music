package com.example.aleatorolmusic
/*
「役割」の選択肢のリストを、設定の保存場所(SharedPreferences)に持つ。DBの表にはしない。
・画面に出すのは「このリストだけ」
・修正画面を開くとき、DBを読んで「実際に使われているのにリストに無い役割」があればリストに足す
  (mergeUsedChoices)
・新しい選択肢は「追加専用のボタン」から足す(addChoice)
関連性(所属の仕方)の選択肢も同じ作り。key だけ変えて使い回している(CHOICE_KEY_RELATION)。
*/
import android.content.Context
import org.json.JSONArray

private const val PREFS_NAME = "aleatorol_choices"

// 保存場所の中の「役割リスト」の名前
const val CHOICE_KEY_ROLE = "role_choices"

// 保存場所の中の「関連性(所属の仕方)リスト」の名前
const val CHOICE_KEY_RELATION = "relation_choices"

enum class AddChoiceResult { Added, Duplicate, Empty }

// リストを読む(無ければ空)。中身は JSON の配列の文字列で保存している
fun loadChoices(context: Context, key: String): List<String> {
    val text = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(key, null) ?: return emptyList()
    return try {
        val arr = JSONArray(text)
        (0 until arr.length()).map { arr.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun saveChoices(context: Context, key: String, list: List<String>) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(key, JSONArray(list).toString())
        .apply()
}

// DBで使われている値(used)のうち、リストに無いものを足して、最新のリストを返す
fun mergeUsedChoices(context: Context, key: String, used: List<String>): List<String> {
    val current = loadChoices(context, key).toMutableList()
    val norms = current.map { normalizeName(it) }.toMutableSet()
    var changed = false
    for (u in used.sorted()) {
        if (isBlankName(u)) continue
        if (norms.add(normalizeName(u))) {
            current += u.trim()
            changed = true
        }
    }
    if (changed) saveChoices(context, key, current)
    return current
}

// 選択肢を1つ追加する。正規化(NFKC→前後空白除去→小文字化)して既存と一致したら拒否
fun addChoice(context: Context, key: String, text: String): AddChoiceResult {
    if (isBlankName(text)) return AddChoiceResult.Empty
    val current = loadChoices(context, key)
    val norm = normalizeName(text)
    if (current.any { normalizeName(it) == norm }) return AddChoiceResult.Duplicate
    saveChoices(context, key, current + text.trim())
    return AddChoiceResult.Added
}