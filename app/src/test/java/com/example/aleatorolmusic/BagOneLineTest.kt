package com.example.aleatorolmusic
/*
「改行の弱体化」と「再生バッグの1行化」(docs/検索言語仕様.txt 第5.1節・第5.3節・第7節・第7.1節)のテスト。
開発のときに GitHub Actions で毎回動く(アプリが保存のたびに確かめるのではない)。

確かめること:
  ・仕様書の例のとおりに1行化される
  ・1行化を2回しても同じ
  ・1行化の前後で、検査の結果(エラーの種類)と評価の結果(当たる曲)が変わらない
  ・引用符と ⦑⦒ の中の改行は無視される(\ と次の文字のあいだの改行も)
  ・改行を混ぜた式は、混ぜる前と同じ1行になり、同じ曲に当たる
使う式は、BagCheckTest の仕様書の例文(正しい式・誤りの式)。偽の曲は BagEvalTest の FakeSource。
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class BagOneLineTest {

    private val valid = BagCheckTest().validExamples
    private val invalid = BagCheckTest().invalidExamples.map { it.first }

    /** 式を評価して、当たった曲ID。検査で落ちたら、エラーの種類を文字にして返す */
    private fun outcome(src: String): String {
        val r = bagCheck(src)
        val plan = r.plan ?: return "エラー ${r.error?.code}"
        return try {
            BagEvaluator(BagEvalTest().FakeSource(), random = Random(7), zone = ZoneId.of("UTC"), lyricsPageSize = 2)
                .evaluate(plan).ids.sorted().toString()
        } catch (e: Exception) {
            "評価で例外 ${e::class.simpleName}: ${e.message}"
        }
    }

    /** 失敗をまとめて1回で報告する */
    private fun assertAll(label: String, failures: List<String>) =
        assertTrue("$label:\n" + failures.joinToString("\n"), failures.isEmpty())

    @Test
    fun specExamples() {
        assertEquals(
            "AND( SRCH( t , 5〜200 ) , SRCH( sgnm , \"生 放送\" ) )",
            bagOneLine("AND(\n  SRCH(t,5〜200),\n  SRCH(sgnm, \"生 放送\")\n)")
        )
        assertEquals("ALL()", bagOneLine("ALL()"))
        assertEquals("ALL()", bagOneLine("ALL( \n )"))
        assertEquals("SRCH( sgid , {} )", bagOneLine("SRCH(sgid,{  })"))
        assertEquals("OR( { 1 } ,  , { 3 } )", bagOneLine("OR({1},,{3})"))
        // 引用符と ⦑⦒ の中の空白は残す。中の改行は抜く
        assertEquals("SRCH( sgnm , STARTS( \"The \" ) )", bagOneLine("SRCH(sgnm,STARTS(\"The \"))"))
        assertEquals("SRCH( sgnm , '歌詞' )", bagOneLine("SRCH(sgnm,'歌\n詞')"))
        assertEquals("SRCH( sgnm , ⦑a, (b)⦒ )", bagOneLine("SRCH( sgnm ,\r\n⦑a, (b)⦒)"))
        // 全角の括弧・, も括弧・, として扱う(文字は書き換えない)
        assertEquals("ＳＲＣＨ（ t ， 5↑ ）", bagOneLine("ＳＲＣＨ（t，5↑）"))
        // 閉じていない引用符は、そこから最後までを中として扱う
        assertEquals("SRCH( sgnm , 'a, b)", bagOneLine("SRCH(sgnm,'a, b)"))
        assertEquals("", bagOneLine(" \n\t "))
    }

    @Test
    fun idempotent() {
        val failures = (valid + invalid).mapNotNull { src ->
            val once = bagOneLine(src)
            val twice = bagOneLine(once)
            if (once == twice) null else "$src\n  1回目: $once\n  2回目: $twice"
        }
        assertAll("2回1行化すると変わる", failures)
    }

    @Test
    fun sameResultAfterOneLine() {
        val failures = (valid + invalid).mapNotNull { src ->
            val before = outcome(src)
            val line = bagOneLine(src)
            val after = outcome(line)
            if (before == after) null else "$src → $line\n  前: $before / 後: $after"
        }
        assertAll("1行化で結果が変わる", failures)
    }

    /**
     * 改行を混ぜる。括弧・, ・引用符・⦑ の後と、閉じ括弧・⦒ の前に入れる。
     * 引用符や ⦑⦒ の中にも入るが、中の改行は無視されるので、意味は変わらないはず。
     */
    private fun withNewlines(src: String): String {
        val sb = StringBuilder()
        for (c in src) {
            if (c in ")]}⦒") sb.append("\n")
            sb.append(c)
            if (c in "([{,\"'⦑") sb.append("\r\n")
        }
        return sb.toString()
    }

    @Test
    fun newlinesHaveNoMeaning() {
        val failures = valid.mapNotNull { src ->
            val noisy = withNewlines(src)
            when {
                bagOneLine(noisy) != bagOneLine(src) ->
                    "1行化が違う: $src\n  ${bagOneLine(src)}\n  ${bagOneLine(noisy)}"
                outcome(noisy) != outcome(src) ->
                    "結果が違う: $src → ${outcome(src)} / 改行入り → ${outcome(noisy)}"
                else -> null
            }
        }
        assertAll("改行で意味が変わる", failures)
    }

    @Test
    fun newlinesInsideQuotesAreIgnored() {
        // 引用符の中: 'li<改行>ve' は 'live' と同じ曲に当たる
        assertEquals(outcome("SRCH(sgnm,'live')"), outcome("SRCH(sgnm,'li\nve')"))
        assertEquals(outcome("SRCH(sgnm,\"生\")"), outcome("SRCH(sgnm,\"\r\n生\n\")"))
        // ⦑⦒ の中も
        assertEquals(outcome("SRCH(sgnm,⦑^\\d+$⦒)"), outcome("SRCH(sgnm,⦑^\\d\n+$⦒)"))
        // \ と次の文字のあいだの改行も無視する(\<改行>" は \" と同じ)
        val tok = BagLexer("\"a\\\n\"b\"").tokenize()[0]
        assertEquals(BagTok.Str, tok.kind)
        assertEquals("a\"b", tok.text)
        val rx = BagLexer("⦑x\\\n⦒y⦒").tokenize()[0]
        assertEquals(BagTok.Regex, rx.kind)
        assertEquals("x⦒y", rx.text)
    }
}
