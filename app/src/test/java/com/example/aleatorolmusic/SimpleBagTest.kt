package com.example.aleatorolmusic
/*
通常モードの「簡単に書く」(SimpleBag.kt)のテスト。
欄の値から作った式の形と、その式が再生バッグ語の検査(bagCheck)を通ることを確かめる。
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleBagTest {

    /** 式を作って、検査を通ることも確かめる */
    private fun exprOf(f: SimpleBagForm): String {
        val r = buildSimpleBag(f)
        val e = r.expr ?: error("式ができなかった: ${r.error}")
        val check = bagCheck(e)
        assertNull("検査を通らない: $e / ${check.error?.display()}", check.error)
        return e
    }

    @Test
    fun 全部空欄なら全曲() {
        assertEquals("ALL()", exprOf(SimpleBagForm()))
    }

    @Test
    fun 絞り込み1つならそれだけ_2つ以上ならAND() {
        assertEquals("SRCH(sgnm,'a')", exprOf(SimpleBagForm(title = " a ")))
        assertEquals(
            "AND(OR(SRCH(dpcp,'x'),SRCH(cpnm,'x')),SRCH(role,'歌唱'),SRCH(content,'c'),SRCH(rel,'r'))",
            exprOf(SimpleBagForm(author = "x", role = "歌唱", content = "c", relation = "r"))
        )
    }

    @Test
    fun 長さとアツさは片方だけでもよい_全角の数字も読める() {
        assertEquals("SRCH(t,60↑)", exprOf(SimpleBagForm(minSec = "６０")))
        assertEquals(
            "AND(SRCH(t,60↑),SRCH(t,300↓),SRCH(hot,-0.5↑),SRCH(hot,2↓))",
            exprOf(SimpleBagForm(minSec = "60", maxSec = "300", hotMin = "-0.5", hotMax = "2"))
        )
    }

    @Test
    fun 数でない欄は式を作らずに理由を返す() {
        val r = buildSimpleBag(SimpleBagForm(maxSec = "3分"))
        assertNull(r.expr)
        assertTrue(r.error!!.contains("最高の長さ"))
        assertNull(buildSimpleBag(SimpleBagForm(hotMin = ".5")).expr)   // .5 は再生バッグ語で書けない形
    }

    @Test
    fun 除外はSUBでまとめる() {
        assertEquals(
            "SUB(ALL(),SRCH(sgnm,'inst'),OR(SRCH(dpcp,'y'),SRCH(cpnm,'y')),SRCH(content,'z'),SRCH(cover,1))",
            exprOf(SimpleBagForm(exTitle = "inst", exAuthor = "y", exContent = "z", exCover = SimpleCover.COVER))
        )
        assertEquals(
            "SUB(SRCH(sgnm,'a'),SRCH(cover,0))",
            exprOf(SimpleBagForm(title = "a", exCover = SimpleCover.NOT_COVER))
        )
    }

    @Test
    fun 引用符とバックスラッシュは逃がす() {
        assertEquals("'it\\'s \\\\ \\’'", simpleQuote("it's \\ ’"))
        exprOf(SimpleBagForm(title = "it's \\ ’ ‘＇\""))   // 検査を通る
    }
}
