package com.example.aleatorolmusic
/*
再生バッグ語の「評価の設計図」。
BagChecker が、検査に通った式をこの形に直す。評価(X2 の BagEvaluator)は、これだけを見て動く。

構文木(BagAst)との違い:
  ・型が決まっている(集合 / 範囲集合 / パターン集合 / 数値 / 範囲 / パターン)。
  ・名前や位置などの「書き方」の情報は落としてある。
  ・正規表現はコンパイル済み。日付は LocalDate に直してある。
だから評価の側では、型エラーは起こりえない(仕様書 第2.3節「保存できた式は、評価のときに型エラーを起こさない」)。
*/
import java.time.LocalDate

/** RAND と LEN が受け取れるもの(集合・範囲集合・パターン集合)の共通の印 */
sealed interface BagCollection

// ============================================================
// 数値と個数
// ============================================================

/** 数値を返す式 */
sealed class BagNum {
    /** 書いた数(12 / 0.5 / -2.0) */
    data class Lit(val value: Double) : BagNum()
    /** LEN(…) の結果。評価するまで値は分からない */
    data class Len(val of: BagCollection) : BagNum()
}

/** SMALLEST / BIGGEST / RAND の N。percent なら割合(30% → num は 30) */
data class BagCount(val num: BagNum, val percent: Boolean)

// ============================================================
// 範囲
// ============================================================

/** 範囲の端 */
sealed class BagEnd {
    /** 数値(LEN の結果も含む) */
    data class Num(val num: BagNum) : BagEnd()
    /** 日付(chk 専用)。評価のとき、端末の時刻帯でミリ秒に直す */
    data class Day(val date: LocalDate) : BagEnd()
}

/**
 * 範囲1つ。op によって a, b を使う(BagRangeOp を参照)。
 * key は「書き方が同じか」を比べるための文字列(LEN の数え方と、{…} の重複を省くのに使う)
 */
data class BagRange(
    val op: BagRangeOp,
    val a: BagEnd?,
    val b: BagEnd?,
    val orNull: Boolean,
    val key: String
)

/** 範囲集合(範囲の並び。「そのどれか」として使う) */
sealed class BagRangeSet : BagCollection {
    data class Lit(val ranges: List<BagRange>) : BagRangeSet()
    data class Rand(val n: BagCount, val of: BagRangeSet) : BagRangeSet()
}

/**
 * 「範囲の場所」に置かれたもの(仕様書 第2.2節)。
 * 数値・範囲は One、集合は OfSet(要素の数のどれか)、範囲集合は OfRangeSet(範囲のどれか)
 */
sealed class BagRangeSpec {
    data class One(val range: BagRange) : BagRangeSpec()
    data class OfSet(val set: BagSet) : BagRangeSpec()
    data class OfRangeSet(val set: BagRangeSet) : BagRangeSpec()
}

// ============================================================
// パターン
// ============================================================

/** 一致の種類(仕様書 第5.2節、第5.3節) */
enum class BagMatch { Has, Exact, Starts, Ends, Regex }

/**
 * パターン1つ。
 * @param text   探す文字。quote が Single('...')なら、正規化済み(normalizeName)
 * @param quote  引用符の種類。正規表現なら null
 * @param regex  正規表現(コンパイル済み。BagRegex.kt の Joni)。正規表現でなければ null
 * @param key    書き方が同じかを比べるための文字列
 */
data class BagPattern(
    val match: BagMatch,
    val text: String,
    val quote: BagQuote?,
    val regex: BagRegex?,
    val key: String
)

/** パターン集合(パターンの並び。「そのどれか」として使う) */
sealed class BagPatternSet : BagCollection {
    data class Lit(val patterns: List<BagPattern>) : BagPatternSet()
    data class Rand(val n: BagCount, val of: BagPatternSet) : BagPatternSet()
}

// ============================================================
// 集合(曲IDの集合、または数の集合)
// ============================================================

sealed class BagSet : BagCollection {
    /** ALL() 全曲 */
    data object All : BagSet()

    /** {1, 2, LEN(…)} のような数の集合 */
    data class Lit(val nums: List<BagNum>) : BagSet()

    /**
     * SRCH(項目, 値, 追加の引数…)。
     * 値は、項目の種類によって range か pattern のどちらか一方に入る。
     * extraPattern / extraRange は、cpid cpnm ctid content の3つ目以降
     * (役割名・関わり方名のパターンと、作曲度・関連度の範囲)。無ければ null
     */
    data class Srch(
        val field: BagField,
        val range: BagRangeSpec?,
        val pattern: BagPatternSet?,
        val extraPattern: BagPatternSet?,
        val extraRange: BagRangeSpec?
    ) : BagSet()

    data class And(val parts: List<BagSet>) : BagSet()
    data class Or(val parts: List<BagSet>) : BagSet()
    data class Not(val of: BagSet) : BagSet()
    /** parts[0] から parts[1] 以降を全部引く */
    data class Sub(val parts: List<BagSet>) : BagSet()

    /** SMALLEST / BIGGEST(? 付きも)。nullFirst なら NULL を最初に並べる */
    data class Top(
        val field: BagField,
        val n: BagCount,
        val of: BagSet,
        val biggest: Boolean,
        val nullFirst: Boolean
    ) : BagSet()

    data class Rand(val n: BagCount, val of: BagSet) : BagSet()
}
