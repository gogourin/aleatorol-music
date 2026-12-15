package com.example.aleatorolmusic
/*
「役割」の選択肢のリストを、設定の保存場所(SharedPreferences)に持つ。DBの表にはしない。
・画面に出すのは「このリストだけ」
・修正画面を開くとき、DBを読んで「実際に使われているのにリストに無い役割」があればリストに足す
  (mergeUsedChoices)
・新しい選択肢は「追加専用のボタン」から足す(addChoice)
関連性(所属の仕方)の選択肢も同じ作り。key だけ変えて使い回している(CHOICE_KEY_RELATION)。
・アプリが自動で入れる役割(ファイル名・タグからの初期値)は、最初から選択肢に入れておく
  (DEFAULT_ROLE_CHOICES。mergeUsedChoices のときに、リストに無ければ足す)。
  一般的な役割は、今後もここに足していく予定
*/
import android.content.Context
import org.json.JSONArray

private const val PREFS_NAME = "aleatorol_choices"

// 保存場所の中の「役割リスト」の名前
const val CHOICE_KEY_ROLE = "role_choices"

// 保存場所の中の「関連性(所属の仕方)リスト」の名前
const val CHOICE_KEY_RELATION = "relation_choices"

// アプリが自動で入れる役割の名前(FileNameParser.kt・Registrar.kt が使う)
const val ROLE_COMPOSE = "作曲"    // ふつうの曲の作者(ファイル名の■の右、またはタグのアーティスト)
const val ROLE_VOCAL = "歌唱"      // カバーした人
const val ROLE_ORIGINAL = "原作"   // カバーの原曲の作者

// 役割の選択肢に、最初から入れておくもの(この順で、リストの先頭側に入る)
val DEFAULT_ROLE_CHOICES = listOf(ROLE_COMPOSE, ROLE_VOCAL, ROLE_ORIGINAL)

// key ごとの、最初から入れておく選択肢(関連性は、今は無し)
private fun defaultChoicesOf(key: String): List<String> =
    if (key == CHOICE_KEY_ROLE) DEFAULT_ROLE_CHOICES else emptyList()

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

// 最初から入れておく選択肢と、DBで使われている値(used)のうち、リストに無いものを足して、最新のリストを返す。
// 最初から入れておく選択肢は、ユーザーのリストに無ければ足す(既存のリストの並びは変えない)
fun mergeUsedChoices(context: Context, key: String, used: List<String>): List<String> {
    val current = loadChoices(context, key).toMutableList()
    val norms = current.map { normalizeName(it) }.toMutableSet()
    var changed = false
    for (u in defaultChoicesOf(key) + used.sorted()) {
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

// 選択肢を1つ消す(尋常ならざるモードの設定から。SettingsSection.kt)。
// 消しても、DBで使われている役割・関連性と、最初から入れておく選択肢は、次に修正画面を開いたときに戻ってくる(mergeUsedChoices)
fun removeChoice(context: Context, key: String, text: String) {
    val current = loadChoices(context, key)
    val next = current.filter { it != text }
    if (next.size != current.size) saveChoices(context, key, next)
}
