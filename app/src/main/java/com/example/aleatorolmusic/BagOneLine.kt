package com.example.aleatorolmusic
/*
「再生バッグの1行化」(docs/検索言語仕様.txt 第7.1節)。
再生バッグの式を、意味を変えずに、見やすい1行に直す。

    AND(
      SRCH(t,5〜200),
      SRCH(sgnm, "生 放送")
    )
  → AND( SRCH( t , 5〜200 ) , SRCH( sgnm , "生 放送" ) )

手順(仕様書のとおり):
  ① 改行をすべて抜く(引用符と ⦑⦒ の中も。改行は言語の中で意味を持たないので)
  ② 引用符と ⦑⦒ の外の空白(タブも)をすべて抜く
  ③ 引用符と ⦑⦒ の外の ( [ { , の後に、半角空白を1つ置く
  ④ 引用符と ⦑⦒ の外の ) ] } , の前に、半角空白を1つ置く
  ⑤ (␣␣) を () に、[␣␣] を [] に、{␣␣} を {} に直す

作り方: 式を「かたまり(Piece)」の列に分けてから、かたまりのあいだに空白をいくつ置くかを決めて並べ直す。
  かたまり = 開き括弧 / 閉じ括弧 / , / それ以外(名前・数値・記号・引用符の文字列・正規表現)
  あいだの空白の数 = (前が「開き括弧か ,」なら1) + (後が「閉じ括弧か ,」なら1)  … ③④
  ただし、前が開き括弧で後がそれと対になる閉じ括弧なら 0  … ⑤

引用符や ⦑⦒ が見分けられるように、字句解析(BagLexer.kt)と同じやり方で文字を読む
(全角の ＂ や （ も、半角と同じに扱う。ただし、書いてある文字そのものは書き換えない)。
引用符や ⦑⦒ が閉じていない式は、そこから最後までを中として扱う(エラーの式を一覧に出すときのため)。

アプリは、この関数の結果が正しいかを毎回は確かめない。
いろいろな式で正しく動くことは、開発のときの自動テスト(BagOneLineTest.kt)で確かめている。
*/
import java.text.Normalizer

/** 改行の文字か(\n \r と、行区切りの文字)。再生バッグ語では、どこにあっても意味を持たない */
fun isBagLineBreak(c: Char): Boolean =
    c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C' ||
        c == '\u0085' || c == ' ' || c == ' '

/** かたまりの種類 */
private enum class PieceKind { Open, Close, Comma, Other }

/**
 * かたまり1つ。
 * @param text    書いてあったとおりの文字
 * @param bracket 括弧のとき、正規化した括弧の文字(( [ { ) ] })。対になっているかを見るのに使う
 */
private class Piece(val text: String, val kind: PieceKind, val bracket: Char = ' ')

/** 再生バッグの式を1行化する */
fun bagOneLine(source: String): String {
    // ① 改行をすべて抜く
    val s = source.filterNot { isBagLineBreak(it) }

    // ② かたまりに分ける(引用符と ⦑⦒ の外の空白は、ここで捨てる)
    val pieces = mutableListOf<Piece>()
    var i = 0
    while (i < s.length) {
        // 「文字+後ろに続く結合文字」を1つのまとまりとして取る(BagLexer と同じ)
        var j = i + Character.charCount(s.codePointAt(i))
        while (j < s.length && isCombiningMark(s.codePointAt(j))) {
            j += Character.charCount(s.codePointAt(j))
        }
        val raw = s.substring(i, j)
        val norm = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val one = if (norm.length == 1) norm[0] else null
        when {
            one != null && one in BagLexer.DOUBLE_QUOTES -> {
                val end = endOfString(s, j, BagLexer.DOUBLE_QUOTES)
                pieces.add(Piece(s.substring(i, end), PieceKind.Other)); i = end; continue
            }
            one != null && one in BagLexer.SINGLE_QUOTES -> {
                val end = endOfString(s, j, BagLexer.SINGLE_QUOTES)
                pieces.add(Piece(s.substring(i, end), PieceKind.Other)); i = end; continue
            }
            norm == "⦑" -> {
                val end = endOfRegex(s, j)
                pieces.add(Piece(s.substring(i, end), PieceKind.Other)); i = end; continue
            }
            norm.isNotEmpty() && norm.all { Character.isWhitespace(it) || Character.isSpaceChar(it) } -> {
                // 外の空白は捨てる
            }
            one == '(' || one == '[' || one == '{' -> pieces.add(Piece(raw, PieceKind.Open, one))
            one == ')' || one == ']' || one == '}' -> pieces.add(Piece(raw, PieceKind.Close, one))
            one == ',' -> pieces.add(Piece(raw, PieceKind.Comma))
            else -> pieces.add(Piece(raw, PieceKind.Other))
        }
        i = j
    }

    // ③④⑤ かたまりのあいだに空白を置いて並べる
    val sb = StringBuilder()
    for ((k, piece) in pieces.withIndex()) {
        if (k > 0) {
            val prev = pieces[k - 1]
            var spaces = 0
            if (prev.kind == PieceKind.Open || prev.kind == PieceKind.Comma) spaces++   // ③
            if (piece.kind == PieceKind.Close || piece.kind == PieceKind.Comma) spaces++ // ④
            if (prev.kind == PieceKind.Open && piece.kind == PieceKind.Close &&
                isPair(prev.bracket, piece.bracket)
            ) spaces = 0                                                              // ⑤
            repeat(spaces) { sb.append(' ') }
        }
        sb.append(piece.text)
    }
    return sb.toString()
}

/** 開き括弧と閉じ括弧が対になっているか(( と )、[ と ]、{ と }) */
private fun isPair(open: Char, close: Char): Boolean =
    (open == '(' && close == ')') || (open == '[' && close == ']') || (open == '{' && close == '}')

/** 結合文字(濁点など)か。BagLexer の isCombining と同じ */
private fun isCombiningMark(cp: Int): Boolean {
    val t = Character.getType(cp)
    return t == Character.NON_SPACING_MARK.toInt() ||
        t == Character.ENCLOSING_MARK.toInt() ||
        t == Character.COMBINING_SPACING_MARK.toInt() ||
        cp == 0xFF9E || cp == 0xFF9F
}

/** 引用符の文字列の終わり(閉じの引用符の次の位置)。閉じていなければ最後まで。\ の次の1文字は飛ばす */
private fun endOfString(s: String, from: Int, closers: Set<Char>): Int {
    var k = from
    while (k < s.length) {
        val c = s[k]
        if (c == '\\' && k + 1 < s.length) { k += 2; continue }
        if (c in closers) return k + 1
        k++
    }
    return s.length
}

/** ⦑...⦒ の終わり(⦒ の次の位置)。閉じていなければ最後まで。\ の次の1文字は飛ばす */
private fun endOfRegex(s: String, from: Int): Int {
    var k = from
    while (k < s.length) {
        val c = s[k]
        if (c == '\\' && k + 1 < s.length) { k += 2; continue }
        if (c == '⦒') return k + 1
        k++
    }
    return s.length
}
