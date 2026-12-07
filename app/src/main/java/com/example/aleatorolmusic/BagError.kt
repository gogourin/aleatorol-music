package com.example.aleatorolmusic
/*
再生バッグ語のエラー(docs/検索言語仕様.txt 第8節)。
検査では「最初に見つかった1件だけ」を報告する。

メッセージの形:  3行目5文字目: ( に対応する ) がありません。
位置は、利用者が書いた元の文字列で数える(正規化する前の文字列)。
行も文字も1から数える。絵文字のような「2つの char でできた文字」も1文字と数える。
*/

/** 式の中の位置。offset は元の文字列での char の位置(0から)。line と column は表示用(1から) */
data class BagPos(val offset: Int, val line: Int, val column: Int) {
    override fun toString(): String = "${line}行目${column}文字目"
}

/** エラーの種類。コードは仕様書 第8.2節と同じ */
enum class BagErrorCode(val label: String) {
    // 構文エラー
    S1("括弧の対応"),
    S2("引用符・⦑⦒が閉じていない"),
    S3("知らない名前"),
    S4("想定外の文字・区切りの抜け"),
    S5("数値・日付の書き方"),
    // 型・引数エラー
    T1("引数の数・空欄"),
    T2("引数の型"),
    T3("最上位が集合でない"),
    T4("使えない項目"),
    T5("3つ目以降の引数を取れない"),
    T6("日付は chk だけ"),
    T7("% の位置"),
    T8("正規表現に包み関数"),
    T9("追加の引数の重複"),
    // 値エラー
    V1("正規表現が正しくない"),
    V2("存在しない日付")
}

/**
 * エラー1件。
 * @param pos  場所。式全体についてのエラー(T3 など)は null
 */
data class BagError(val code: BagErrorCode, val pos: BagPos?, val message: String) {
    /** 画面に出す文。位置があれば先頭に付ける */
    fun display(): String = if (pos != null) "$pos: $message" else message
}

/** 字句解析・構文解析・型検査の途中で、エラーを見つけたら投げる。外には BagError として返す */
class BagException(val error: BagError) : Exception(error.display())

/** エラーを投げる短い書き方 */
fun bagFail(code: BagErrorCode, pos: BagPos?, message: String): Nothing =
    throw BagException(BagError(code, pos, message))

/**
 * 元の文字列の char 位置 → 行と文字の位置、を求めるための道具。
 * 改行は \n。\r\n の \r は文字として数えない。
 */
class BagPosTable(private val source: String) {
    // 各行の先頭の char 位置
    private val lineStarts: IntArray = run {
        val list = mutableListOf(0)
        for (i in source.indices) if (source[i] == '\n') list.add(i + 1)
        list.toIntArray()
    }

    fun at(offset: Int): BagPos {
        val o = offset.coerceIn(0, source.length)
        // offset を含む行を探す(二分探索)
        var lo = 0
        var hi = lineStarts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (lineStarts[mid] <= o) lo = mid else hi = mid - 1
        }
        val start = lineStarts[lo]
        // 行の先頭から offset までの「文字」の数(サロゲートペアは1文字。\r は数えない)
        var col = 1
        var i = start
        while (i < o) {
            val cp = source.codePointAt(i)
            if (cp != '\r'.code) col++
            i += Character.charCount(cp)
        }
        return BagPos(o, lo + 1, col)
    }

    /** 元の文字列の一部(メッセージに引用する用)。長すぎるときは途中で切って … を付ける */
    fun snippet(from: Int, to: Int, max: Int = 24): String {
        val s = source.substring(from.coerceIn(0, source.length), to.coerceIn(0, source.length))
            .replace(Regex("\\s+"), " ").trim()
        return if (s.codePointCount(0, s.length) <= max) s
        else s.substring(0, s.offsetByCodePoints(0, max)) + "…"
    }
}
