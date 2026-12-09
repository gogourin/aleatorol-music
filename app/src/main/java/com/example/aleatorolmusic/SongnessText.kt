package com.example.aleatorolmusic
/*
曲度(song.songness)の選択肢に出す説明の文章。曲の修正画面・登録画面(SongEditScreen.kt)と、
一括取り込みの画面(BatchImportScreen.kt)で同じものを使う。文章を変えるときは、ここだけ直せばよい。

画面では、1行目(head)を白、2行目(detail)を少し暗い色(DarkWhite)で出す(SongEditParts.kt の RadioRow)。
文章は 2026-12-09 に開発者と決めた。
  3: 曲 / 2: 多分曲 / 1: 多分曲ではない / 0: 曲ではない
  2 は「曲らしさ」ではなく「主な目的が曲かどうか」で分ける(起動音の目的は合図、CM の目的は宣伝)。
  CM は、3 に「CMソング」、2 に「CM(語りも含めた全体)」と並べて、比べて分かるようにした。
NULL(未評価)は、一括取り込みの画面にだけ出す(修正画面には NULL の選択肢が無い)。
*/

/** 曲度1つ分の説明。head = 1行目(白)、detail = 2行目(暗い色) */
class SongnessText(val head: String, val detail: String)

/** 曲度ごとの説明。キーの null は NULL(未評価) */
val SONGNESS_TEXTS: Map<Int?, SongnessText> = mapOf(
    3 to SongnessText("曲", "歌もの・インスト・ゲームのBGM・CMソングなど"),
    2 to SongnessText("多分曲", "音楽ではあるが、主な目的が曲ではないもの。アプリの起動音やCM(語りも含めた全体)など"),
    1 to SongnessText("多分曲ではない", "曲ではないが、リズムや節があるもの。漫才のリズムネタや俳句など"),
    0 to SongnessText("曲ではない", "大喜利の回答や雑談配信のアーカイブなど"),
    null to SongnessText("未評価", "あとで確認機能で決める")
)

/** 選択肢の1行目:「3  曲」「NULL  未評価」の形 */
fun songnessHead(v: Int?): String = (v?.toString() ?: "NULL") + "  " + (SONGNESS_TEXTS[v]?.head ?: "")

/** 選択肢の2行目(説明) */
fun songnessDetail(v: Int?): String = SONGNESS_TEXTS[v]?.detail ?: ""
