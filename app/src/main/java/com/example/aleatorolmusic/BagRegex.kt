package com.example.aleatorolmusic
/*
再生バッグ語の正規表現(⦑…⦒。docs/検索言語仕様.txt 第5.3節)を動かす部品。

なぜ Android 標準の正規表現(Kotlin の Regex)を使わないか(開発者の決定 2026-12-14):
  ⦑(a+)+$⦒ のような書き方は、当たらない文字に対して、試す組み合わせが爆発して、いつまでも終わらない
  (「組み合わせ爆発」。破滅的バックトラッキング)。Android 標準の正規表現は、中身が C++ の ICU で、
  文字をまるごと写してから照合するので、途中で時間を確かめたり、止めたりできない。
  そこで、Java だけで書かれた正規表現の部品 Joni(JRuby が使っている。Oniguruma の Java 版)を使う。
  Joni は、照合の手順を進めながら、ときどき(最初は256手順ごと、だんだん間を広げて最大32768手順ごと)
  時計を見て、時間切れなら止まる。組み合わせ爆発は「手順がとても多い」ことなので、これで確実に止まる。
  比べた案: RE2/J(爆発しないが、後方参照・先読み・後読みが使えない)、標準のまま別スレッド(止められず電池を使い続ける)。

書き方: Joni の「Java 風」の書き方(Syntax.Java)に、\x{3042} の書き方だけ足したもの(BAG_SYNTAX)。
  標準(ICU)と同じく、\d \w \s と (?i) は Unicode の文字にも効く(全角の数字も \d、ＲＥＭＩＸ も (?i)remix)。
  PC のテスト(TextSearchTest など)も同じ Joni で動くので、実機とテストで結果が食い違わない。
  標準と違うところ(主なもの。docs/検索言語仕様.txt 第5.3節):
    ・\p{IsHiragana} は書けない。\p{InHiragana}(ブロック)か \p{Hiragana}(文字の種類)と書く。
    ・後読み (?<=…) (?<!…) の中に、長さが決まらない書き方(+ * など)は書けない。
    ・無い組を参照する \1 は、エラー(標準は「当たらない」)。

時間の数え方(BagRegexClock):
  1回の評価の中で、正規表現の照合にかかった時間の合計で数える(DB を読む時間などは数えない)。
  上限は BagRegexLimit。保存(と ライブラリの[評価])は厳しめ、通常モード・検索モードは優しめ。

このファイルは Android に依存しない(テストで使うため)。
*/
import org.jcodings.specific.UTF8Encoding
import org.joni.Option
import org.joni.Regex as JoniRegex
import org.joni.Syntax

/** 正規表現にかけてよい時間(1回の評価の合計。ミリ秒)。開発者の決定 2026-12-14 */
object BagRegexLimit {
    /** 保存([評価して保存])と、ライブラリモードの[評価]。厳しめ */
    const val SAVE_MS = 1_000L
    /** 通常モード(再生開始の A・B)と検索モード。優しめ */
    const val PLAY_MS = 10_000L
}

/** 時間を「1秒」「1500ミリ秒」の形の文字にする(エラーの文で使う) */
internal fun regexLimitText(ms: Long): String = if (ms % 1000 == 0L) "${ms / 1000}秒" else "${ms}ミリ秒"

/** 正規表現の時間切れ(1回の評価の合計が limitMs を超えた) */
class BagRegexTimeoutException(val limitMs: Long) :
    RuntimeException("正規表現に時間がかかりすぎました(合計${regexLimitText(limitMs)}を超えました)")

/** 正規表現の書き方の間違い。reason は日本語の説明(よくあるもの以外は Joni の英語のまま) */
class BagRegexSyntaxException(val reason: String) : Exception(reason)

/** 1回の評価の中で、正規表現にかけた時間の合計を数える */
class BagRegexClock(val limitMs: Long) {
    private val limitNs = limitMs * 1_000_000L
    private var spentNs = 0L

    /** ここまでに使った時間(ミリ秒) */
    val spentMs: Long get() = spentNs / 1_000_000L

    /** 残りの時間(ナノ秒)。0 以下なら、もう時間切れ */
    internal fun remainingNs(): Long = limitNs - spentNs

    internal fun add(ns: Long) {
        spentNs += ns
    }
}

/** コンパイル済みの正規表現1つ */
class BagRegex private constructor(
    /** ⦑⦒ の中に書いた文字(そのまま) */
    val source: String,
    private val re: JoniRegex
) {
    /**
     * text のどこかに当たるか(部分一致。端は ^ $ で指定する)。
     * 時間は clock に足す。合計が上限を超えたら BagRegexTimeoutException
     */
    fun containsMatchIn(text: String, clock: BagRegexClock): Boolean {
        val left = clock.remainingNs()
        if (left <= 0) throw BagRegexTimeoutException(clock.limitMs)
        // Joni は UTF-8 のバイトの並びで照合する
        val bytes = text.toByteArray(Charsets.UTF_8)
        val t0 = System.nanoTime()
        try {
            // 残りの時間を、この照合の上限にする(Joni が手順の途中で時計を見て、超えたら止まる)
            val m = re.matcherNoRegion(bytes, 0, bytes.size, left)
            return m.searchInterruptible(0, bytes.size, Option.NONE) >= 0
        } catch (e: org.joni.exception.TimeoutException) {
            throw BagRegexTimeoutException(clock.limitMs)
        } finally {
            clock.add(System.nanoTime() - t0)
        }
    }

    override fun toString(): String = "⦑$source⦒"

    companion object {
        /** Joni の「Java 風」の書き方に、\x{3042}(16進で文字を指定)を足したもの */
        private val BAG_SYNTAX = Syntax(
            "Bag",
            Syntax.Java.op or Syntax.OP_ESC_X_BRACE_HEX8,
            Syntax.Java.op2,
            Syntax.Java.op3,
            Syntax.Java.behavior,
            Syntax.Java.options,
            Syntax.Java.metaCharTable
        )

        /** コンパイルする。書き方が正しくなければ BagRegexSyntaxException */
        fun compile(pattern: String): BagRegex {
            val bytes = pattern.toByteArray(Charsets.UTF_8)
            val re = try {
                JoniRegex(bytes, 0, bytes.size, Option.NONE, UTF8Encoding.INSTANCE, BAG_SYNTAX)
            } catch (e: Exception) {
                // Joni・jcodings の書き方のエラー(SyntaxException・ValueException・CharacterPropertyException など)
                throw BagRegexSyntaxException(reasonOf(e.message ?: e.toString()))
            }
            return BagRegex(pattern, re)
        }

        /** Joni のエラーの文(英語)を、よくあるものだけ日本語にする */
        internal fun reasonOf(m: String): String = when {
            m.startsWith("premature end of char-class") -> "[ が閉じていません"
            m.startsWith("end pattern with unmatched parenthesis") -> "( が閉じていません"
            m.startsWith("unmatched close parenthesis") -> ") に対応する ( がありません"
            m.startsWith("target of repeat operator is not specified") ->
                "繰り返しの記号(* + ? {…})の前に、繰り返す文字がありません"
            m.startsWith("upper is smaller than lower in repeat range") -> "{n,m} の m が n より小さくなっています"
            m.startsWith("too big number for repeat range") -> "繰り返しの回数が大きすぎます"
            m.startsWith("end pattern at escape") -> "最後の \\ の後に文字がありません"
            m.startsWith("invalid backref number") || m.startsWith("undefined name") ->
                "参照している組 ( ) がありません"
            m.startsWith("empty range in char class") -> "[…] の範囲が逆になっています(例: [b-a])"
            m.startsWith("invalid character property name") ->
                "\\p{…} の名前が正しくありません(${m.substringAfter("name", "").trim()})。" +
                    "ひらがなは \\p{InHiragana} か \\p{Hiragana} と書きます"
            m.startsWith("invalid pattern in look-behind") ->
                "後読み (?<=…) (?<!…) の中には、長さが決まらない書き方(+ * など)は書けません"
            m.startsWith("undefined group option") -> "(? の後の文字が正しくありません"
            else -> m
        }
    }
}
