package com.example.aleatorolmusic
/*
名義(作者名・コンテンツ名)の「正規化」。同じ名前かどうかの判定(normName)に使う。
以前は Importer.kt にあったものを、画面と取り込みの両方から使うためにここへ移した。

やること:
  1. NFKC 正規化(全角英数→半角、互換文字の統一など)
  2. 前後の空白を除く
  3. 小文字にする
  4. 【新】結果が「見えない文字だけ」なら、空文字 "" にする
     (U+2029 や U+200B のような、空白に見えるのに空欄と判定されない文字の対策)

「見えない文字」の範囲(全部の文字がこのどれかのとき、その名前は空欄扱い):
名前の途中や前後に混ざった見えない文字は、そのまま残す
(絵文字をつなぐ U+200D などを壊さないため)。
範囲を変えたくなったら、isInvisibleCodePoint の中だけを直す。
注意: ここを変えると、すでにDBにある normName とずれる名前が出るかもしれない
(普通の名前の結果は変わらない)。
*/
import java.text.Normalizer

fun normalizeName(s: String): String {
    val n = Normalizer.normalize(s, Normalizer.Form.NFKC).trim().lowercase()
    return if (isAllInvisible(n)) "" else n
}

// 空欄(広義)の名前か。空文字・空白だけ・見えない文字だけ、のとき true
fun isBlankName(s: String): Boolean = normalizeName(s).isEmpty()

// 文字列の全部が「見えない文字」か(空文字も true)
private fun isAllInvisible(s: String): Boolean {
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)          // サロゲートペアも1文字として読む
        if (!isInvisibleCodePoint(cp)) return false
        i += Character.charCount(cp)
    }
    return true
}

private fun isInvisibleCodePoint(cp: Int): Boolean {
    // A. 空白・区切り
    if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return true
    // B. 制御文字(Cc)・書式文字(Cf)
    val type = Character.getType(cp)
    if (type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()) return true
    // C. 表示されない文字(上の分類に入らないもの)
    if (cp == 0x034F || cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0 ||
        cp == 0x17B4 || cp == 0x17B5 || cp in 0x180B..0x180D
    ) return true
    // D. 異体字セレクタ
    if (cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF) return true
    // E. 点字の空白
    if (cp == 0x2800) return true
    return false
}
