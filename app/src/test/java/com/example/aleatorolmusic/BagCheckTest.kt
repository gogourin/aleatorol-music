package com.example.aleatorolmusic
/*
再生バッグ語の検査(X1: 字句解析・構文解析・型検査)のテスト。
例文は docs/検索言語仕様.txt 第12節から、そのまま持ってきた。
  ・正しい式(12.1〜12.9)は、全部エラーなしで通ること
  ・誤りの例(12.10)は、仕様書に書いてあるエラーの種類になること
仕様書の例文を変えたら、ここも合わせて直す。
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BagCheckTest {

    /** 仕様書 12.1〜12.9 の正しい式(BagOneLineTest でも使う) */
    val validExamples = listOf(
        "SRCH(t,5〜200)",
        "AND(SRCH(t,5〜200),SRCH(sgnm,\"生\"))",
        "SRCH(sgnm,'live')",
        "SRCH(sgnm,\"live\")",
        "SRCH(sgnm,EXACT('夜に駆ける'))",
        "SRCH(sgnm,STARTS(\"The \"))",
        "SRCH(sgnm,ENDS('remix'))",
        "SRCH(sgnm,⦑^\\d+\$⦒)",
        "SRCH(sgnm,⦑(?i)remix⦒)",
        "SRCH(sgnm,{\"生\",'live'})",
        "SRCH(曲名,含む('live'))",
        "SRCH(cpnm,'蜜柑星p')",
        "SRCH(cpnm,'蜜柑星p',2↑)",
        "SRCH(cpnm,'蜜柑星p',?)",
        "SRCH(cpnm,'leaf',EXACT(\"原曲作者\"))",
        "SRCH(cpnm,'leaf',EXACT(\"原曲作者\"),2↑)",
        "SRCH(cpnm,'leaf',2↑,EXACT(\"原曲作者\"))",
        "SRCH(cpnm,'leaf',{EXACT(\"作者\"),EXACT(\"原曲作者\")})",
        "SRCH(cpnm,'leaf',\"作者\")",
        "SRCH(cpid,5,EXACT(\"カバー\"))",
        "SRCH(cpid,{5,8})",
        "SRCH(cpid,0)",
        "SRCH(dpcp,'cover')",
        "SRCH(dpcp,EXACT(\"\"))",
        "SRCH(role,\"原曲作者\")",
        "SRCH(role,3?)",
        "SRCH(cover,1)",
        "SRCH(cover,0)",
        "SRCH(content,'arcaea')",
        "SRCH(content,'arcaea',3↑)",
        "SRCH(content,'arcaea',EXACT(\"ゲームに収録\"))",
        "SRCH(ctid,12)",
        "SRCH(ctid,12,EXACT(\"ゲームに収録\"),3↑)",
        "SRCH(rel,\"ゲームに収録\")",
        "SRCH(rel,EXACT(\"ゲームに収録\"))",
        "SRCH(rel,2↑)",
        "NOT(SRCH(ctid,0↑))",
        "SRCH(sn,1↑?)",
        "SRCH(sn,?)",
        "SRCH(sn,{0,3↑})",
        "SRCH(t,>30)",
        "SRCH(t,<=30)",
        "SRCH(t,{<10,>300})",
        "SRCH(t,3.5↑)",
        "SRCH(t,7〜3)",
        "SRCH(t,?)",
        "NOT(SRCH(t,200↓))",
        "AND(NOT(SRCH(t,200↓)),NOT(SRCH(t,?)))",
        "SRCH(lyst,0)",
        "SRCH(lyst,1↑)",
        "SRCH(lyst,{?,1,2})",
        "SRCH(bpm,150)",
        "SRCH(bpm,120〜180)",
        "AND(SRCH(bpmlo,120↑),SRCH(bpmhi,180↓))",
        "SRCH(bpmlo,120↑)",
        "NOT(SRCH(bpmmin,?))",
        "SRCH(bpms,88)",
        "NOT(SRCH(bpm,?))",
        "AND(SRCH(bpmlo,?),SRCH(bpmhi,?))",
        "SRCH(chk,0)",
        "SRCH(chk,2026-12-06)",
        "SRCH(chk,2026-12-01〜2026-12-31)",
        "SRCH(chk,<2026-12-01)",
        "SRCH(aff,1↑)",
        "SRCH(aff,-2〜-1)",
        "SRCH(count,0)",
        "SRCH(count,<3)",
        "OR(AND[SRCH(t,320↓),SRCH(sn,1↑?)],AND[SRCH(t,30↓),NOT(SRCH(memo,'nsfw'))],SRCH(cpnm,'蜜柑星p',2↑))",
        "SUB(SRCH(content,'arcaea'),SRCH(cover,1))",
        "JOIN(SRCH(sgnm,'a'),SRCH(sgnm,'b'))",
        "且(SRCH(t,<200),否定(SRCH(cover,1)))",
        "{101,205}",
        "SRCH(sgid,{1〜100})",
        "NOT(SRCH(memo,\"\"))",
        "ALL()",
        "全曲()",
        "BIGGEST(aff,30%,ALL())",
        "SMALLEST(count,100,ALL())",
        "SMALLEST(chk,50,ALL())",
        "SMALLEST?(sn,30,ALL())",
        "BIGGEST(aff,10,SRCH(t,300↓))",
        "AND(SRCH(t,300↓),BIGGEST(aff,10,ALL()))",
        "RAND(20,SRCH(t,<200))",
        "RAND(10%,ALL())",
        "RAND(LEN(SRCH(cover,1)),SRCH(cover,0))",
        "BIGGEST(aff,-5,ALL())",
        "BIGGEST(aff,500%,ALL())",
        "SRCH(count,LEN(SRCH(cover,1))↑)",
        "OR({2},{38,28},)",
        "AND(SRCH(t,5〜200),SRCH(sn,3),)",
        "SRCH(cpnm,'leaf',,2↑)",
        "{1,2,}",
        "SRCH(sgid,{})",
        "SRCH(cpid,{})",
        "OR({},{1})",
        "AND({},SRCH(t,5↑))",
        "RAND(3,{})",
        "SRCH(cpid,AND(RAND(1,{1,2}),{1}))",
        "{-1,-7}",
        "RAND(LEN({-1,-7}),ALL())",
        "RAND(2,SRCH(sgid,{101,102,103}))",
        "RAND(2,AND(ALL(),{101,102,103}))",
        "SRCH(ctid,RAND(1,{3,4,7}))",
        "SRCH(content,RAND(1,{'arcaea','phigros','cytus'}))",
        "SRCH(content,RAND(LEN(AND(RAND(1,{1,2}),{1})),{\"Arcaea\",'phigros'}))",
        "SRCH(sn,RAND(1,{<1,3↑}))",
        "SRCH(t,RAND(LEN({1,2,3}),{<10,>300,30〜60}))",
        // 仕様書の「RAND(0,{'a','b'})」は部品の例(パターンの場所に置いたとき)なので、SRCH に入れて確かめる
        "SRCH(sgnm,RAND(0,{'a','b'}))",
        "SRCH(chk,RAND(1,{2026-12-06,5}))",
        "SRCH(chk,RAND(1,{2026-12-06,2026-12-07}))"
    )

    /** 仕様書 12.10 の誤りの例と、そのエラーの種類(BagOneLineTest でも使う) */
    val invalidExamples = listOf(
        "5↑" to BagErrorCode.T3,
        "{\"a\"}" to BagErrorCode.T3,
        "{1〜100}" to BagErrorCode.T3,
        "AND({1〜100},ALL())" to BagErrorCode.T2,
        "OR({\"a\"},{1})" to BagErrorCode.T2,
        "NOT(RAND(1,{\"a\",\"b\"}))" to BagErrorCode.T2,
        "SMALLEST(t,1,{\"a\"})" to BagErrorCode.T2,
        "OR({\"a\"},{\"b\"})" to BagErrorCode.T2,
        "AND({<10},{<=9})" to BagErrorCode.T2,
        "SRCH(sgnm,EXACT(RAND(1,{\"a\",\"b\"})))" to BagErrorCode.T2,
        "SRCH(t,RAND(1,{2026-12-06,5}))" to BagErrorCode.T6,
        "SRCH(t,RAND(0,{2026-12-06}))" to BagErrorCode.T6,
        "SRCH(cpnm,'leaf',RAND(1,{2026-12-06,2〜3}))" to BagErrorCode.T6,
        "SRCH(t)" to BagErrorCode.T1,
        "SRCH(t,\"abc\")" to BagErrorCode.T2,
        "SRCH(sgnm,3↑)" to BagErrorCode.T2,
        "SRCH(sgnm,{})" to BagErrorCode.T2,
        "SRCH(sgnm,{\"a\",1})" to BagErrorCode.T2,
        "SRCH(dpcp,AND(RAND(1,{1,2}),{1}))" to BagErrorCode.T2,
        "SRCH(cpid,RAND(1,{\"Arcaea\",'phigros'}))" to BagErrorCode.T2,
        "SRCH(cpid,RAND(LEN(AND(RAND(1,{1,2}),{1})),{\"Arcaea\",'phigros'}))" to BagErrorCode.T2,
        "SMALLEST(cpid,5,ALL())" to BagErrorCode.T4,
        "SRCH(sgnm,⦑[⦒)" to BagErrorCode.V1,
        "SRCH(chk,2026-02-30)" to BagErrorCode.V2,
        "SRCH(t,2026-12-06)" to BagErrorCode.T6,
        "SRCH(t,30%)" to BagErrorCode.T7,
        "SRCH(sgnm,EXACT(⦑a⦒))" to BagErrorCode.T8,
        "SRCH(dpcp,\"a\",2↑)" to BagErrorCode.T5,
        "SRCH(sgnm,'a',\"b\")" to BagErrorCode.T5,
        "SRCH(cpnm,'leaf',\"a\",\"b\")" to BagErrorCode.T9,
        "SRCH(cpnm,'leaf',2↑,3↑)" to BagErrorCode.T9,
        "OR({1},,{3})" to BagErrorCode.T1,
        "AND(,{1},{2})" to BagErrorCode.T1,
        "SRCH(t,)" to BagErrorCode.T1,
        "AND(SRCH(t,5↑)" to BagErrorCode.S1,
        "SRCHH(t,5↑)" to BagErrorCode.S3
    )

    @Test
    fun specValidExamplesPass() {
        val failures = validExamples.mapNotNull { src ->
            bagCheck(src).error?.let { "$src  →  ${it.code} ${it.display()}" }
        }
        assertTrue("通るはずの式がエラーになった:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun specInvalidExamplesGiveExpectedCode() {
        val failures = invalidExamples.mapNotNull { (src, code) ->
            val e = bagCheck(src).error
            if (e?.code == code) null else "$src  →  期待 $code / 実際 ${e?.code} ${e?.display()}"
        }
        assertTrue("エラーの種類が違う:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    // ---------- 書き方のゆれ(第4.1節、第7節) ----------

    @Test
    fun alternativeSpellingsPass() {
        val ok = listOf(
            "SRCH(t,5以上)", "SRCH(t,5以下)", "SRCH(t,5超)", "SRCH(t,5未満)",
            "SRCH(t,>=5)", "SRCH(t,≥5)", "SRCH(t,<=5)", "SRCH(t,≤5)", "SRCH(t,=7)", "SRCH(t,=7?)", "SRCH(t,7?)",
            "SRCH(t,3~7)", "SRCH(t,3～7)", "SRCH(t, 7 ↑)", "SRCH(t,>5?)",
            "ＳＲＣＨ（ｔ，５↑）",                       // 全角
            "srch(T,5↑)",                               // 小文字・大文字
            "AND[SRCH(t,5↑),SRCH(sn,1)]",               // [ ] の括弧
            "SRCH(t,5↑)\n",                             // 改行
            "AND(\n  SRCH(t,5↑),\n  SRCH(sn,1)\n)",
            "SRCH(sgnm,“生”)", "SRCH(sgnm,‘live’)",     // “ ” と ‘ ’
            "SRCH(sgnm,\"a\\\"b\")",                     // \" のエスケープ
            "SRCH(chk,2026/12/6)", "SRCH(chk,2026-1-2〜2026-12-31)", "SRCH(chk,1765000000000↑)",
            "SRCH(aff,-2〜-1)",
            "小さい順?(sn,30,全曲())", "SMALLEST? (sn,30,ALL())",
            "RAND(12.5%,ALL())", "RAND(-30%,ALL())",
            "SRCH(t,LEN({1,2})〜LEN({1,2,3}))"
        )
        val failures = ok.mapNotNull { src -> bagCheck(src).error?.let { "$src  →  ${it.display()}" } }
        assertTrue("通るはずの式がエラーになった:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    // ---------- エラーの位置とメッセージ(第8.4節) ----------

    private fun errorOf(src: String): BagError {
        val e = bagCheck(src).error
        assertNotNull("エラーになるはず: $src", e)
        return e!!
    }

    @Test
    fun unclosedParenPointsToOpening() {
        val e = errorOf("AND(\n  SRCH(t,5↑),\n  SRCH(sn,1)")
        assertEquals(BagErrorCode.S1, e.code)
        assertEquals("1行目4文字目", e.pos.toString())
    }

    @Test
    fun unknownNameSuggests() {
        val e = errorOf("SRCHH(t,5↑)")
        assertEquals(BagErrorCode.S3, e.code)
        assertEquals("1行目1文字目: SRCHH という名前の関数はありません。もしかして SRCH ですか?", e.display())
        val f = errorOf("SRCH(sgmn,'a')")
        assertEquals(BagErrorCode.S3, f.code)
        assertTrue(f.message, f.message.contains("もしかして sgnm"))
    }

    @Test
    fun positionsCountCharactersOfOriginalText() {
        // 全角の文字も1文字。2行目の位置も正しいこと
        val e = errorOf("ＡＮＤ（ＳＲＣＨ（ｔ，５↑），\n ＳＲＣＨ（ｓｇｎｍ，３↑））")
        assertEquals(BagErrorCode.T2, e.code)
        assertEquals("2行目12文字目", e.pos.toString())
    }

    @Test
    fun topLevelMessageQuotesExpression() {
        val e = errorOf("5↑")
        assertEquals(BagErrorCode.T3, e.code)
        assertNull(e.pos)
        assertEquals("式の最上位は、曲の集合でなければなりません(5↑ は範囲です)。", e.display())
    }

    @Test
    fun emptyRequiredArgument() {
        val e = errorOf("OR({1},,{3})")
        assertEquals(BagErrorCode.T1, e.code)
        assertTrue(e.message, e.message.startsWith("OR の2番目の引数が空です"))
    }

    @Test
    fun regexErrorIsExplained() {
        val e = errorOf("SRCH(sgnm,⦑[⦒)")
        assertEquals(BagErrorCode.V1, e.code)
        assertTrue(e.message, e.message.contains("[ が閉じていません"))
    }

    @Test
    fun badNumberAndDateForms() {
        assertEquals(BagErrorCode.S5, errorOf("SRCH(t,.5)").code)
        assertEquals(BagErrorCode.S5, errorOf("SRCH(t,5.)").code)
        assertEquals(BagErrorCode.S5, errorOf("SRCH(chk,2026-12)").code)
        assertEquals(BagErrorCode.V2, errorOf("SRCH(chk,2026-13-01)").code)
        assertEquals(BagErrorCode.S2, errorOf("SRCH(sgnm,'abc)").code)
        assertEquals(BagErrorCode.S2, errorOf("SRCH(sgnm,⦑abc)").code)
        assertEquals(BagErrorCode.S1, errorOf("SRCH(t,5↑]").code)
        assertEquals(BagErrorCode.S4, errorOf("SRCH(t 5↑)").code)
        assertEquals(BagErrorCode.S4, errorOf("").code)
    }

    // ---------- 型の細かい決まり(第2節) ----------

    @Test
    fun dateMarkFollowsRangeSets() {
        assertEquals(BagErrorCode.T6, errorOf("SRCH(t,{2026-12-06↑,5})").code)
        assertNull(bagCheck("SRCH(chk,{2026-12-06↑,5})").error)
        assertNull(bagCheck("SRCH(t,RAND(1,{3↑,5}))").error)
        assertEquals(BagErrorCode.T6, errorOf("SRCH(cpid,1,{2026-12-06})").code)
    }

    @Test
    fun percentOnlyInCountPosition() {
        assertEquals(BagErrorCode.T7, errorOf("SRCH(t,{30%})").code)
        assertEquals(BagErrorCode.T7, errorOf("LEN(30%)").code)
        assertNull(bagCheck("BIGGEST(aff,LEN({1,2})%,ALL())").error)
    }

    @Test
    fun srchExtrasOnlyForSomeFields() {
        assertEquals(BagErrorCode.T5, errorOf("SRCH(role,'a',2↑)").code)
        assertEquals(BagErrorCode.T5, errorOf("SRCH(t,5,)").code)
        assertNull(bagCheck("SRCH(ctid,12,,)").error)
        assertNull(bagCheck("SRCH(cpnm,'x',{})").error)
        assertNull(bagCheck("SRCH(role,{})").error)
    }

    @Test
    fun usedFieldsAreCollected() {
        val r = bagCheck("AND(SRCH(t,5↑),BIGGEST(aff,3,SRCH(sgnm,'a')))")
        assertEquals(setOf(BagField.T, BagField.AFF, BagField.SGNM), r.usedFields)
    }

    @Test
    fun duplicateBraceElementsAreMerged() {
        // 書き方が同じ要素は1つにまとめる('A' と 'a' は正規化すると同じ)
        val plan = bagCheck("RAND(1,SRCH(sgnm,RAND(9,{'A','a',\"a\"})))").plan as BagSet.Rand
        val srch = plan.of as BagSet.Srch
        val lit = (srch.pattern as BagPatternSet.Rand).of as BagPatternSet.Lit
        assertEquals(2, lit.patterns.size)
    }
}
