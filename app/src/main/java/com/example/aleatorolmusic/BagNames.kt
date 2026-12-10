package com.example.aleatorolmusic
/*
再生バッグ語(docs/検索言語仕様.txt)の「名前の表」。
  ・項目(SRCH の1つ目に書くもの): sgid, t, sgnm など。第3節
  ・関数: SRCH, AND, RAND など。第6節
どちらも「正式名+別名」を、ここ1か所にまとめて持つ(仕様書 第10.7節)。
別名を足したいときは、このファイルの表に足すだけでよい。

照合は、NFKC+小文字化した文字で行う(bagNameKey)。
だから「ＳＲＣＨ」「srch」「Srch」は、どれも SRCH として見つかる。

項目の表と関数の表は別々なので、同じ綴りがあってもぶつからない
(例: 項目の「コンテンツ」と、関数の…はないが、将来あっても大丈夫)。
*/
import java.text.Normalizer

/**
 * 再生バッグ語のバージョン(仕様書の langVersion)。再生バッグを保存するたび、play_bag にこの値を書く。
 * 将来、文法を変えて古い式が読めなくなるときに +1 する(古い式を機械的に直すための目印)。
 */
const val BAG_LANG_VERSION = 1

/** 名前を表で引くときの形。NFKC にして小文字にする */
fun bagNameKey(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()

// ============================================================
// 項目
// ============================================================

/** 項目の値の種類。どの「場所」の引数を取るかが決まる(仕様書 第6.1節) */
enum class BagFieldKind {
    /** 数値の項目。2つ目は「範囲の場所」 */
    Number,
    /** 文字列の項目。2つ目は「パターンの場所」 */
    Text,
    /** role / rel。2つ目は、パターンでも範囲(度数)でもよい */
    Both
}

/**
 * 項目1つ分の情報。
 * @param canonical   正式名(メッセージに出す名前)
 * @param kind        値の種類
 * @param extras      SRCH の3つ目以降(役割名・関わり方名と度数)を取れるか。cpid cpnm ctid content だけ true
 * @param sortable    SMALLEST / BIGGEST で使えるか(1曲に値が1つの数値の項目だけ)
 * @param multiValued 1曲に値が複数あるか(T4 のメッセージで理由を言うため)
 * @param aliases     別名
 */
enum class BagField(
    val canonical: String,
    val kind: BagFieldKind,
    val extras: Boolean = false,
    val sortable: Boolean = false,
    val multiValued: Boolean = false,
    val aliases: List<String> = emptyList()
) {
    // ---- 数値の項目(第3.1節) ----
    SGID("sgid", BagFieldKind.Number, sortable = true, aliases = listOf("楽曲id", "曲id", "songid", "id")),
    CPID("cpid", BagFieldKind.Number, extras = true, multiValued = true, aliases = listOf("作者id", "作曲者id", "artistid")),
    CTID("ctid", BagFieldKind.Number, extras = true, multiValued = true, aliases = listOf("コンテンツid", "contentid")),
    T("t", BagFieldKind.Number, sortable = true, aliases = listOf("長さ", "時間", "time", "durationsec")),
    SN("sn", BagFieldKind.Number, sortable = true, aliases = listOf("曲度", "songness")),
    LYST("lyst", BagFieldKind.Number, sortable = true, aliases = listOf("歌詞状態", "歌詞ステータス", "歌詞ステ", "lyricsstatus")),
    COUNT("count", BagFieldKind.Number, sortable = true, aliases = listOf("再生回数", "回数", "playcount")),
    // アツさ(最近は飽きていないっぽい度。DB の列名は affinity のまま。docs/アツさ仕様.txt)
    HOT("hot", BagFieldKind.Number, sortable = true, aliases = listOf("アツさ", "あつさ", "熱さ")),
    CHK("chk", BagFieldKind.Number, sortable = true, aliases = listOf("確認度", "確認", "確認日", "lastcheckedat")),
    COVER("cover", BagFieldKind.Number, sortable = true, aliases = listOf("カバー", "iscover")),

    // ---- BPM の項目(第3.2節) ----
    BPMS("bpms", BagFieldKind.Number, sortable = true, aliases = listOf("sbpm")),
    BPMMIN("bpmmin", BagFieldKind.Number, sortable = true, aliases = listOf("minbpm")),
    BPMMAX("bpmmax", BagFieldKind.Number, sortable = true, aliases = listOf("maxbpm")),
    BPMLO("bpmlo", BagFieldKind.Number, sortable = true, aliases = listOf("lobpm")),
    BPMHI("bpmhi", BagFieldKind.Number, sortable = true, aliases = listOf("hibpm")),
    // bpm は「区間の重なり」で判定する特別な項目。1曲に値が区間なので、SMALLEST には使えない
    BPM("bpm", BagFieldKind.Number, multiValued = true, aliases = listOf("bpmall", "allbpm")),

    // ---- 文字列の項目(第3.3節) ----
    SGNM("sgnm", BagFieldKind.Text, multiValued = true, aliases = listOf("曲名", "title")),
    CPNM("cpnm", BagFieldKind.Text, extras = true, multiValued = true, aliases = listOf("作者名", "作曲者名")),
    DPCP("dpcp", BagFieldKind.Text, aliases = listOf("表示作者", "dpnm", "displayauthor")),
    CONTENT("content", BagFieldKind.Text, extras = true, multiValued = true, aliases = listOf("コンテンツ名", "コンテンツ", "cont")),
    MEMO("memo", BagFieldKind.Text, multiValued = true, aliases = listOf("メモ")),
    LYRICS("lyrics", BagFieldKind.Text, aliases = listOf("歌詞", "歌詞本文")),

    // ---- 役割・関わり方(第3.4節) ----
    ROLE("role", BagFieldKind.Both, multiValued = true, aliases = listOf("役割", "作者役割")),
    REL("rel", BagFieldKind.Both, multiValued = true, aliases = listOf("関わり方", "関わり", "relation"));

    companion object {
        /** 照合用の名前 → 項目。正式名と別名の全部が入る */
        private val table: Map<String, BagField> = buildMap {
            for (f in BagField.entries) {   // buildMap の中の entries は Map のほうを指すので、型名を付ける
                put(bagNameKey(f.canonical), f)
                for (a in f.aliases) put(bagNameKey(a), f)
            }
        }

        /** 名前から項目を引く。無ければ null */
        fun find(name: String): BagField? = table[bagNameKey(name)]

        /** 「もしかして」用の、全部の名前(照合用の形)と正式名の組 */
        val allNames: List<Pair<String, String>> by lazy {
            table.map { (key, f) -> key to f.canonical }
        }
    }
}

// ============================================================
// 関数
// ============================================================

/** 関数1つ分。canonical は正式名(メッセージに出す名前) */
enum class BagFunc(val canonical: String, val aliases: List<String> = emptyList()) {
    ALL("ALL", listOf("全曲", "全", "A")),
    SRCH("SRCH", listOf("SEARCH", "検索")),
    AND("AND", listOf("且", "かつ")),
    OR("OR", listOf("JOIN", "UNION", "又", "または", "又は")),
    NOT("NOT", listOf("否定", "非", "否")),
    SUB("SUB", listOf("MINUS", "EXCEPT", "引く", "引")),
    SMALLEST("SMALLEST", listOf("LOWEST", "小さい順")),
    SMALLEST_NULL_FIRST("SMALLEST?", listOf("LOWEST?", "小さい順?")),
    BIGGEST("BIGGEST", listOf("LARGEST", "HIGHEST", "大きい順")),
    BIGGEST_NULL_FIRST("BIGGEST?", listOf("LARGEST?", "HIGHEST?", "大きい順?")),
    RAND("RAND", listOf("RANDOM", "ランダム", "PICK", "RANDOMELEMENT", "乱")),
    LEN("LEN", listOf("LENGTH", "SIZE", "曲数")),
    HAS("HAS", listOf("CONTAINS", "含む", "部分", "部分一致")),
    EXACT("EXACT", listOf("完全", "完全一致")),
    STARTS("STARTS", listOf("STARTSWITH", "前方", "前方一致")),
    ENDS("ENDS", listOf("ENDSWITH", "後方", "後方一致"));

    companion object {
        private val table: Map<String, BagFunc> = buildMap {
            for (f in BagFunc.entries) {
                put(bagNameKey(f.canonical), f)
                for (a in f.aliases) put(bagNameKey(a), f)
            }
        }

        fun find(name: String): BagFunc? = table[bagNameKey(name)]

        val allNames: List<Pair<String, String>> by lazy {
            table.map { (key, f) -> key to f.canonical }
        }
    }
}

// ============================================================
// 「もしかして」
// ============================================================

/**
 * 知らない名前 name に一番近い正式名を探す。近いものが無ければ null。
 * 近さは「編集距離」(1文字の追加・削除・置き換えを何回すれば同じになるか)で測る。
 * 名前の長さに応じて、2回(短い名前は1回)までの違いなら候補にする。
 */
fun bagSuggest(name: String, candidates: List<Pair<String, String>>): String? {
    val key = bagNameKey(name)
    val limit = if (key.length <= 3) 1 else 2
    var best: String? = null
    var bestDist = Int.MAX_VALUE
    for ((candKey, canonical) in candidates) {
        val d = editDistance(key, candKey)
        if (d < bestDist) {
            bestDist = d
            best = canonical
        }
    }
    return if (bestDist in 1..limit) best else null
}

/**
 * 編集距離。1文字の追加・削除・置き換えと、隣どうしの2文字の入れ替え(sgmn → sgnm)を、
 * それぞれ1回と数える(制限付きダメラウ・レーベンシュタイン距離)
 */
private fun editDistance(a: String, b: String): Int {
    val d = Array(a.length + 1) { IntArray(b.length + 1) }
    for (i in 0..a.length) d[i][0] = i
    for (j in 0..b.length) d[0][j] = j
    for (i in 1..a.length) {
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
    }
    return d[a.length][b.length]
}
