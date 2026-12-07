package com.example.aleatorolmusic
/*
再生バッグ語の「構文木」の部品(docs/検索言語仕様.txt 第10.1節の③)。
BagParser が作り、BagChecker が型を付けて検査する。

構文木は、式の「形」だけを表す。意味(型)はまだ付いていない。
    AND(SRCH(t,5〜200),{1,2})
  → Call(AND, [ Call(SRCH, [ NameRef(t), Range(Between, 5, 200) ]),
                Brace([ NumLit(1), NumLit(2) ]) ])

どの部品も、元の文字列での開始位置 start と終了位置 end を持つ(エラーの位置と引用に使う)。
*/

sealed class BagNode {
    abstract val start: Int
    abstract val end: Int

    /** 数値リテラル。12 / 0.5 / -2.0 。text は書いた数字(正規化後) */
    class NumLit(val text: String, override val start: Int, override val end: Int) : BagNode()

    /** 日付リテラル。2026-12-06。parts は [年, 月, 日] の数字の文字列 */
    class DateLit(val parts: List<String>, override val start: Int, override val end: Int) : BagNode()

    /** 文字列。"..." か '...' */
    class StrLit(val text: String, val quote: BagQuote, override val start: Int, override val end: Int) : BagNode()

    /** 正規表現。⦑...⦒ */
    class RegexLit(val text: String, override val start: Int, override val end: Int) : BagNode()

    /** 括弧の付かない名前。項目名(t, sgnm など)として使う */
    class NameRef(val field: BagField, override val start: Int, override val end: Int) : BagNode()

    /** 関数の呼び出し。args の中の Empty は「空欄の引数」。start は関数名の先頭 */
    class Call(
        val func: BagFunc,
        val args: List<BagNode>,
        override val start: Int,
        override val end: Int
    ) : BagNode()

    /** {...}。空の要素は、ここに入れる前に取り除いてある */
    class Brace(val elems: List<BagNode>, override val start: Int, override val end: Int) : BagNode()

    /** 範囲。op の種類によって a, b を使う(下の BagRangeOp を参照) */
    class Range(
        val op: BagRangeOp,
        val a: BagNode?,
        val b: BagNode?,
        val orNull: Boolean,
        override val start: Int,
        override val end: Int
    ) : BagNode()

    /** 割合。30% など。inner は % の前の式 */
    class Percent(val inner: BagNode, override val start: Int, override val end: Int) : BagNode()

    /** 空欄の引数( , , のあいだなど)。位置はその空欄の直後の , か ) */
    class Empty(override val start: Int, override val end: Int) : BagNode()
}

/** 範囲の種類(仕様書 第4.1節) */
enum class BagRangeOp {
    /** 一致。N / =N 。a だけ使う */
    Eq,
    /** 以上。N↑ N以上 >=N ≥N */
    Ge,
    /** 以下。N↓ N以下 <=N ≤N */
    Le,
    /** 超。>N N超 */
    Gt,
    /** 未満。<N N未満 */
    Lt,
    /** 区間。A〜B(閉区間。逆順でもよい)。a と b を使う */
    Between,
    /** NULL のみ。? 。a も b も使わない */
    NullOnly
}
