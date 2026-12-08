package com.example.aleatorolmusic
/*
再生バッグ語の「字句解析」(docs/検索言語仕様.txt 第7節、第10.1節の①②)。
式の文字列を、意味のある単位(字句 = トークン)の列に分ける。

    AND(SRCH(t,5〜200),SRCH(sgnm,"生"))
  → AND  (  SRCH  (  t  ,  5  〜  200  )  ,  SRCH  (  sgnm  ,  "生"  )  )

やること:
  1. 引用符("..." '...')と ⦑...⦒ の「外」だけを NFKC で正規化する。
     全角の（ ）， １２ ＳＲＣＨ ％ ？ も、半角と同じに読める。
     引用符と ⦑⦒ の「中」は、書いたまま使う。ただし改行だけは、中でも無いものとして読み飛ばす
     (仕様書 第5.1節・第5.3節。改行は言語の中で一切の意味を持たない)。
  2. 空白・タブ・改行は読み飛ばす(どこにあってもよい)。
  3. 各字句に、元の文字列での位置を付けておく(エラーの位置に使う)。

正規化は1文字ずつではなく「文字+後ろに続く濁点などの結合文字」のまとまりごとに行う。
(「か」+「゛(結合用)」を「が」にまとめるため。半角カナの ｶﾞ も同じ)
*/
import java.text.Normalizer

/** 字句の種類 */
enum class BagTok {
    LParen,     // ( か [
    RParen,     // ) か ]
    LBrace,     // {
    RBrace,     // }
    Comma,      // ,
    Number,     // 12 / 0.5 / -2.0   (text に数字の文字列)
    Date,       // 2026-12-06 / 2026/12/06   (dateParts に年・月・日)
    Str,        // "..." か '...'   (text に中身、quote に引用符の種類)
    Regex,      // ⦑...⦒   (text に中身)
    Name,       // 関数名・項目名・「以上」などの言葉
    Up,         // ↑
    Down,       // ↓
    Gt,         // >
    Lt,         // <
    Ge,         // >= ≥
    Le,         // <= ≤
    Eq,         // =
    Tilde,      // 〜 ~
    Question,   // ?
    Percent,    // %
    Eof         // 終わり
}

/** 引用符の種類(仕様書 第5.1節) */
enum class BagQuote {
    /** "..." 大文字小文字を区別する。正規化しない */
    Double,
    /** '...' 大文字小文字を区別しない。正規化する */
    Single
}

/**
 * 字句1つ。
 * @param start 元の文字列での開始位置(char)
 * @param end   元の文字列での終了位置(char。この位置は含まない)
 * @param text  Number: 数字の文字列 / Name: 名前 / Str, Regex: 中身 / 括弧: ( や [
 */
data class BagToken(
    val kind: BagTok,
    val start: Int,
    val end: Int,
    val text: String = "",
    val quote: BagQuote? = null,
    val dateParts: List<String>? = null
)

/** 文字列を字句の列にする。エラーがあれば BagException を投げる */
class BagLexer(private val source: String) {
    private val posTable = BagPosTable(source)

    // ---------- 段階A: 正規化した文字の列を作る ----------
    // 引用符・⦑⦒ の中身は、ここで字句(Raw)として切り出してしまう

    /** 正規化した後の1文字と、それが元の文字列のどこから来たか */
    private sealed class Item {
        abstract val start: Int
        abstract val end: Int
        class Ch(val c: Char, override val start: Int, override val end: Int) : Item()
        class Raw(val token: BagToken) : Item() {
            override val start get() = token.start
            override val end get() = token.end
        }
    }

    private val items = mutableListOf<Item>()

    private fun buildItems() {
        var i = 0
        while (i < source.length) {
            // 「文字+後ろに続く結合文字」を1つのまとまりとして取る
            var j = i + Character.charCount(source.codePointAt(i))
            while (j < source.length && isCombining(source.codePointAt(j))) {
                j += Character.charCount(source.codePointAt(j))
            }
            val group = Normalizer.normalize(source.substring(i, j), Normalizer.Form.NFKC)
            when {
                group.length == 1 && group[0] in DOUBLE_QUOTES -> {
                    i = readString(i, j, BagQuote.Double); continue
                }
                group.length == 1 && group[0] in SINGLE_QUOTES -> {
                    i = readString(i, j, BagQuote.Single); continue
                }
                group == "⦑" -> {
                    i = readRegex(i, j); continue
                }
                else -> for (c in group) items.add(Item.Ch(c, i, j))
            }
            i = j
        }
    }

    /** 結合文字(濁点など)か。前の文字と一緒に正規化する */
    private fun isCombining(cp: Int): Boolean {
        val t = Character.getType(cp)
        return t == Character.NON_SPACING_MARK.toInt() ||
            t == Character.ENCLOSING_MARK.toInt() ||
            t == Character.COMBINING_SPACING_MARK.toInt() ||
            cp == 0xFF9E || cp == 0xFF9F   // 半角の濁点・半濁点
    }

    /**
     * 引用符の中身を、元の文字列から書いたまま読む。
     * open..afterOpen が開きの引用符。戻り値は、閉じの引用符の次の位置。
     * \" \' \\ は、その文字そのもの。それ以外の \ は、そのまま残す。
     * 改行は無いものとして飛ばす(\ と次の文字のあいだに改行があっても、続けて読む)。
     */
    private fun readString(open: Int, afterOpen: Int, quote: BagQuote): Int {
        val closers = if (quote == BagQuote.Double) DOUBLE_QUOTES else SINGLE_QUOTES
        val sb = StringBuilder()
        var i = afterOpen
        while (i < source.length) {
            val c = source[i]
            if (isBagLineBreak(c)) { i++; continue }
            if (c == '\\') {
                val k = skipLineBreaks(i + 1)   // \ の「次の文字」(改行は飛ばす)
                if (k < source.length) {
                    val n = source[k]
                    if (n == '\\' || n in DOUBLE_QUOTES || n in SINGLE_QUOTES) sb.append(n)
                    else sb.append(c).append(n)
                    i = k + 1
                    continue
                }
            }
            if (c in closers) {
                items.add(Item.Raw(BagToken(BagTok.Str, open, i + 1, sb.toString(), quote = quote)))
                return i + 1
            }
            sb.append(c)
            i++
        }
        val q = if (quote == BagQuote.Double) "\"" else "'"
        bagFail(
            BagErrorCode.S2, posTable.at(open),
            "$q が閉じていません。文字列の終わりにも $q を書いてください。"
        )
    }

    /** ⦑...⦒ の中身を読む。\⦑ \⦒ はその文字。それ以外の \ は正規表現としてそのまま渡す */
    private fun readRegex(open: Int, afterOpen: Int): Int {
        val sb = StringBuilder()
        var i = afterOpen
        while (i < source.length) {
            val c = source[i]
            if (isBagLineBreak(c)) { i++; continue }   // 改行は無いものとして飛ばす
            if (c == '\\') {
                val k = skipLineBreaks(i + 1)
                if (k < source.length) {
                    val n = source[k]
                    if (n == '⦑' || n == '⦒') sb.append(n) else sb.append(c).append(n)
                    i = k + 1
                    continue
                }
            }
            if (c == '⦒') {
                items.add(Item.Raw(BagToken(BagTok.Regex, open, i + 1, sb.toString())))
                return i + 1
            }
            sb.append(c)
            i++
        }
        bagFail(BagErrorCode.S2, posTable.at(open), "⦑ が閉じていません。正規表現の終わりに ⦒ を書いてください。")
    }

    /** i から先の改行を飛ばした位置 */
    private fun skipLineBreaks(from: Int): Int {
        var k = from
        while (k < source.length && isBagLineBreak(source[k])) k++
        return k
    }

    // ---------- 段階B: 字句に分ける ----------

    private var p = 0
    private val out = mutableListOf<BagToken>()

    private fun ch(k: Int): Char? = (items.getOrNull(k) as? Item.Ch)?.c

    private fun isSpace(c: Char): Boolean = Character.isWhitespace(c) || Character.isSpaceChar(c)

    /** 名前に使える文字(文字・数字・_ と結合文字) */
    private fun isNameChar(c: Char): Boolean =
        Character.isLetterOrDigit(c) || c == '_' || isCombining(c.code)

    private fun emit(kind: BagTok, from: Int, toExclusive: Int, text: String = "", dateParts: List<String>? = null) {
        out.add(BagToken(kind, items[from].start, items[toExclusive - 1].end, text, dateParts = dateParts))
    }

    private fun fail(code: BagErrorCode, k: Int, message: String): Nothing =
        bagFail(code, posTable.at(items.getOrNull(k)?.start ?: source.length), message)

    /** 字句の列を作る。最後に Eof を1つ付ける */
    fun tokenize(): List<BagToken> {
        buildItems()
        while (p < items.size) {
            val it = items[p]
            if (it is Item.Raw) {
                out.add(it.token); p++; continue
            }
            val c = (it as Item.Ch).c
            when {
                isSpace(c) -> p++
                c == '(' || c == '[' -> { emit(BagTok.LParen, p, p + 1, c.toString()); p++ }
                c == ')' || c == ']' -> { emit(BagTok.RParen, p, p + 1, c.toString()); p++ }
                c == '{' -> { emit(BagTok.LBrace, p, p + 1); p++ }
                c == '}' -> { emit(BagTok.RBrace, p, p + 1); p++ }
                c == ',' -> { emit(BagTok.Comma, p, p + 1); p++ }
                c == '↑' -> { emit(BagTok.Up, p, p + 1); p++ }
                c == '↓' -> { emit(BagTok.Down, p, p + 1); p++ }
                c == '≥' || c == '≧' -> { emit(BagTok.Ge, p, p + 1); p++ }
                c == '≤' || c == '≦' -> { emit(BagTok.Le, p, p + 1); p++ }
                c == '>' || c == '<' -> {
                    val eq = ch(p + 1) == '='
                    val kind = if (c == '>') (if (eq) BagTok.Ge else BagTok.Gt) else (if (eq) BagTok.Le else BagTok.Lt)
                    val len = if (eq) 2 else 1
                    emit(kind, p, p + len); p += len
                }
                c == '=' -> { emit(BagTok.Eq, p, p + 1); p++ }
                c == '〜' || c == '~' || c == '∼' -> { emit(BagTok.Tilde, p, p + 1); p++ }
                c == '?' -> { emit(BagTok.Question, p, p + 1); p++ }
                c == '%' -> { emit(BagTok.Percent, p, p + 1); p++ }
                c == '-' -> {
                    if (ch(p + 1)?.isAsciiDigit() == true) readNumber(negative = true)
                    else fail(BagErrorCode.S4, p, "- は、負の数(-2.0 など)にだけ使えます。区間は 3〜7 のように 〜 で書きます。")
                }
                c == '.' && ch(p + 1)?.isAsciiDigit() == true ->
                    fail(BagErrorCode.S5, p, "数は . から書き始められません(.5 ではなく 0.5 と書きます)。")
                c.isAsciiDigit() -> readNumber(negative = false)
                isNameChar(c) -> readName()
                c == '、' -> fail(BagErrorCode.S4, p, "、 は使えません。引数の区切りは , です。")
                else -> fail(BagErrorCode.S4, p, "「$c」は、ここでは使えない文字です。")
            }
        }
        out.add(BagToken(BagTok.Eof, source.length, source.length))
        return out
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    /** 数字が続くところまで読んで、その文字列を返す */
    private fun readDigits(): String {
        val sb = StringBuilder()
        while (ch(p)?.isAsciiDigit() == true) { sb.append(ch(p)); p++ }
        return sb.toString()
    }

    /** 数値か日付を読む。p は、数字(負なら -)の位置 */
    private fun readNumber(negative: Boolean) {
        val from = p
        if (negative) p++
        val intPart = readDigits()
        // 日付: 数字 - 数字 - 数字(/ でもよい)
        val sep = ch(p)
        if ((sep == '-' || sep == '/') && ch(p + 1)?.isAsciiDigit() == true) {
            if (negative) fail(BagErrorCode.S5, from, "日付に - は付けられません。")
            p++
            val month = readDigits()
            val sep2 = ch(p)
            if ((sep2 == '-' || sep2 == '/') && ch(p + 1)?.isAsciiDigit() == true) {
                p++
                val day = readDigits()
                emit(BagTok.Date, from, p, dateParts = listOf(intPart, month, day))
                return
            }
            fail(BagErrorCode.S5, from, "日付は 2026-12-06 のように、年・月・日の3つで書きます。")
        }
        // 小数
        var text = intPart
        if (ch(p) == '.') {
            if (ch(p + 1)?.isAsciiDigit() != true) {
                fail(BagErrorCode.S5, from, "数は . で終われません($intPart. ではなく $intPart か $intPart.0 と書きます)。")
            }
            p++
            text += "." + readDigits()
        }
        emit(BagTok.Number, from, p, if (negative) "-$text" else text)
    }

    /** 名前を読む。直後(空白は飛ばす)が ( か [ のときだけ、名前の後ろの ? を名前に含める */
    private fun readName() {
        val from = p
        val sb = StringBuilder()
        while (p < items.size && ch(p)?.let { isNameChar(it) } == true) { sb.append(ch(p)); p++ }
        if (ch(p) == '?') {
            var k = p + 1
            while (ch(k)?.let { isSpace(it) } == true) k++
            val after = ch(k)
            if (after == '(' || after == '[') { sb.append('?'); p++ }
        }
        emit(BagTok.Name, from, p, sb.toString())
    }

    companion object {
        /** " の仲間。“ ” は " の別表記(仕様書 第5.1節) */
        val DOUBLE_QUOTES = setOf('"', '“', '”', '＂')
        /** ' の仲間。‘ ’ は ' の別表記 */
        val SINGLE_QUOTES = setOf('\'', '‘', '’', '＇')
    }
}
