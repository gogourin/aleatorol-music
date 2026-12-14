package com.example.aleatorolmusic
/*
再生バッグ語の正規表現(BagRegex.kt の Joni)と、時間の上限のテスト。
  ・組み合わせ爆発する正規表現が、時間で止まるか
  ・書き方(\d・(?i)・\x{…}・\p{…})が思ったとおりか
  ・書き方の間違いが、日本語で説明されるか
  ・保存の前の確かめ(BagEvaluator.checkRegexTime)が、RAND や「当たったら残りを飛ばす」に惑わされないか
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BagRegexTest {

    /** 組み合わせ爆発する文字: a が40個の後に b(⦑(a+)+$⦒ は、末尾が b なので当たらないのに、試す組み合わせが爆発する) */
    private val evilText = "a".repeat(40) + "b"
    private val evilRegex = "(a+)+\$"

    private fun matches(re: String, text: String): Boolean =
        BagRegex.compile(re).containsMatchIn(text, BagRegexClock(BagRegexLimit.PLAY_MS))

    // ---------- 時間で止まる ----------

    @Test
    fun 組み合わせ爆発しても時間で止まる() {
        val re = BagRegex.compile(evilRegex)
        val t0 = System.nanoTime()
        try {
            re.containsMatchIn(evilText, BagRegexClock(200L))
            fail("止まらなかった")
        } catch (e: BagRegexTimeoutException) {
            assertEquals(200L, e.limitMs)
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("止まるまで ${ms}ミリ秒", ms < 5_000)
    }

    @Test
    fun 時間は合計で数える_使い切っていたら次は始めない() {
        val clock = BagRegexClock(0L)
        try {
            BagRegex.compile("a").containsMatchIn("a", clock)
            fail("時間切れにならなかった")
        } catch (e: BagRegexTimeoutException) {
            // OK
        }
    }

    // ---------- 書き方 ----------

    @Test
    fun ふつうの書き方() {
        assertTrue(matches("^\\d+\$", "12345"))
        assertFalse(matches("^\\d+\$", "12a"))
        assertTrue(matches("(?i)remix", "Live REMIX"))
        assertTrue(matches("(?<=a)b", "ab"))          // 後読み
        assertTrue(matches("(a)\\1", "xaay"))          // 後方参照
        assertFalse(matches("a.b", "a\nb"))            // . は改行に当たらない(Java と同じ)
        assertTrue(matches("(?s)a.b", "a\nb"))
        assertTrue(matches("(?m)^b", "a\nb"))
    }

    @Test
    fun Unicode_の文字にも効く_実機の標準と同じ() {
        assertTrue(matches("^\\d+\$", "１２３"))       // 全角の数字も \d
        assertTrue(matches("(?i)ｒｅｍｉｘ", "ＲＥＭＩＸ"))
        assertTrue(matches("\\x{3042}", "あ"))          // \x{…}(BAG_SYNTAX で足したもの)
        assertTrue(matches("\\u3042", "あ"))
        assertTrue(matches("\\p{InHiragana}", "あ"))
        assertTrue(matches("\\p{Hiragana}", "あ"))
        assertTrue(matches("[ぁ-ん]+", "ひらがな"))
    }

    // ---------- 書き方の間違い ----------

    private fun reasonOf(re: String): String = try {
        BagRegex.compile(re)
        fail("エラーにならなかった: $re")
        ""
    } catch (e: BagRegexSyntaxException) {
        e.reason
    }

    @Test
    fun 書き方の間違いは日本語で説明する() {
        assertEquals("[ が閉じていません", reasonOf("["))
        assertEquals("( が閉じていません", reasonOf("(abc"))
        assertEquals(") に対応する ( がありません", reasonOf("abc)"))
        assertTrue(reasonOf("*a").startsWith("繰り返しの記号"))
        assertTrue(reasonOf("\\p{IsHiragana}").contains("\\p{InHiragana}"))
        // 式の検査(BagChecker)では V1 になる
        val e = bagCheck("SRCH(sgnm,⦑(abc⦒)").error!!
        assertEquals(BagErrorCode.V1, e.code)
        assertTrue(e.message, e.message.contains("( が閉じていません"))
    }

    // ---------- 評価と、保存の前の確かめ ----------

    private fun song(id: Long, title: String) =
        BagSong(id, title, "", 100, false, 0, 0, null, null, null, null, null, null, 0.0)

    /** 小さな偽のデータ。曲1の曲名が、組み合わせ爆発する文字 */
    private class Src(
        val s: List<BagSong>,
        val cr: List<BagCredit> = emptyList(),
        val an: List<BagIdText> = emptyList()
    ) : BagSource {
        override fun songs() = s
        override fun aliases() = emptyList<BagIdText>()
        override fun credits() = cr
        override fun artistNames() = an
        override fun songContents() = emptyList<BagSongContent>()
        override fun contents() = emptyList<BagIdParent>()
        override fun contentNames() = emptyList<BagIdText>()
        override fun memos() = emptyList<BagIdText>()
        override fun lyricsPage(afterSongId: Long, limit: Int) = emptyList<BagIdText>()
    }

    private fun planOf(expr: String): BagSet = bagCheck(expr).plan ?: error("検査で落ちた: $expr")

    @Test
    fun 評価の中でも時間で止まる() {
        val src = Src(listOf(song(1, evilText), song(2, "ok")))
        try {
            BagEvaluator(src, regexLimitMs = 200L).evaluate(planOf("SRCH(sgnm,⦑$evilRegex⦒)"))
            fail("止まらなかった")
        } catch (e: BagRegexTimeoutException) {
            // OK
        }
    }

    @Test
    fun 保存の前の確かめ_正規表現が無ければ0_ふつうの正規表現は通る() {
        val src = Src(listOf(song(1, "abc"), song(2, "xyz")))
        val ev = BagEvaluator(src, regexLimitMs = BagRegexLimit.SAVE_MS)
        assertEquals(0L, ev.checkRegexTime(planOf("SRCH(sgnm,'abc')")))
        ev.checkRegexTime(planOf("SRCH(sgnm,⦑^a⦒)"))   // 時間切れにならない
    }

    @Test
    fun 保存の前の確かめ_RANDで選ばれない正規表現も試す() {
        // RAND で 'a' が選ばれた回は、重い正規表現は動かない。選ばれた回だけ重い。
        // 確かめでは、RAND に関係なく、全部の正規表現を全部の曲名にかける → 必ず時間切れになる
        val src = Src(listOf(song(1, evilText)))
        val ev = BagEvaluator(src, regexLimitMs = 200L)
        try {
            ev.checkRegexTime(planOf("SRCH(sgnm,RAND(1,{'a',⦑$evilRegex⦒}))"))
            fail("時間切れにならなかった")
        } catch (e: BagRegexTimeoutException) {
            // OK
        }
    }

    @Test
    fun 保存の前の確かめ_当たったら残りを飛ばす所でも試す() {
        // {'a', 重い正規表現} は、曲名に 'a' が当たった時点で、重い正規表現を飛ばす(本番の評価)。
        // 確かめでは飛ばさずにかける → 時間切れになる
        val src = Src(listOf(song(1, evilText)))
        val plan = planOf("SRCH(sgnm,{'a',⦑$evilRegex⦒})")
        BagEvaluator(src, regexLimitMs = 200L).evaluate(plan)   // 本番は 'a' で当たって、すぐ終わる
        try {
            BagEvaluator(src, regexLimitMs = 200L).checkRegexTime(plan)
            fail("時間切れにならなかった")
        } catch (e: BagRegexTimeoutException) {
            // OK
        }
    }

    @Test
    fun 保存の前の確かめ_役割名の正規表現は全部の関連の行に試す() {
        // 役割名のパターン(3つ目)は、本番では、名義(2つ目)に当たった行にしかかからない。
        // 名義に当たる人がいなくても、確かめでは全部の関連の行の役割名にかける
        val src = Src(
            s = listOf(song(1, "x")),
            cr = listOf(BagCredit(1, 100, evilText)),
            an = listOf(BagIdText(100, "だれか"))
        )
        val plan = planOf("SRCH(cpnm,'いない人',⦑$evilRegex⦒)")
        assertTrue(BagEvaluator(src, regexLimitMs = 200L).evaluate(plan).ids.isEmpty())
        try {
            BagEvaluator(src, regexLimitMs = 200L).checkRegexTime(plan)
            fail("時間切れにならなかった")
        } catch (e: BagRegexTimeoutException) {
            // OK
        }
    }
}
