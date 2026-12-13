package com.example.aleatorolmusic
/*
シャッフル再生の抽選の計算(ShuffleDraw.kt)のテスト。docs/通常モード仕様.txt 第5節。
*/
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleDrawTest {

    @Test
    // 出やすさが両方0なら全曲
    fun bothZeroMeansAll() {
        assertTrue(decideDrawPlan(listOf(1L), 0, listOf(2L), 0) is DrawPlan.All)
    }

    @Test
    // 中身が空の側は出やすさ0として扱う
    fun emptySideCountsAsZero() {
        assertTrue(decideDrawPlan(emptyList(), 5, emptyList(), 3) is DrawPlan.All)
        val onlyB = decideDrawPlan(emptyList(), 5, listOf(7L, 8L), 3)
        assertTrue(onlyB is DrawPlan.One)
        assertEquals("B", (onlyB as DrawPlan.One).from)
        val onlyA = decideDrawPlan(listOf(1L), 9, listOf(2L), 0)
        assertEquals("A", (onlyA as DrawPlan.One).from)
    }

    @Test
    // 両方あればTwo
    fun bothSidesMeansTwo() {
        val p = decideDrawPlan(listOf(1L), 2, listOf(2L), 3)
        assertTrue(p is DrawPlan.Two)
    }

    @Test
    // 出やすさが上限どうしでも溢れない
    fun maxWeightsDoNotOverflow() = runBlocking {
        val p = decideDrawPlan(listOf(1L), Int.MAX_VALUE, listOf(2L), Int.MAX_VALUE)
        val r = Random(1)
        var a = 0
        repeat(2000) {
            val d = drawOnce(p, r) { null }!!
            if (d.from == "A") a++
        }
        // 半々くらいになる(溢れて負になったりすると、片方に偏るか落ちる)
        assertTrue("A が $a 回", a in 800..1200)
    }

    @Test
    // 出やすさの割合どおりに選ぶ
    fun followsWeightRatio() = runBlocking {
        val p = decideDrawPlan(listOf(1L), 1, listOf(2L), 3)
        val r = Random(2)
        var a = 0
        repeat(4000) { if (drawOnce(p, r) { null }!!.from == "A") a++ }
        assertTrue("A が $a 回(約1000回のはず)", a in 850..1150)
    }

    @Test
    // 同じ曲なら1回だけやり直す
    fun redrawOnceOnSameSong() = runBlocking {
        // 1曲しかないと、やり直しても同じ曲 → そのまま
        val one = DrawPlan.One(listOf(5L), "A")
        assertEquals(5L, drawAvoidingRepeat(one, 5L, Random(3)) { null }!!.id)
        // 全曲: 1回目が今の曲なら、2回目を使う(3回目は引かない)
        val seq = ArrayDeque(listOf(9L, 9L, 4L))
        var calls = 0
        val d = drawAvoidingRepeat(DrawPlan.All, 9L, Random(4)) { calls++; seq.removeFirst() }
        assertEquals(9L, d!!.id)   // 2回目も同じなので、そのまま同じ曲
        assertEquals(2, calls)
        val seq2 = ArrayDeque(listOf(9L, 4L))
        assertEquals(4L, drawAvoidingRepeat(DrawPlan.All, 9L, Random(5)) { seq2.removeFirst() }!!.id)
    }

    @Test
    // 再生開始のときはやり直さない
    fun noRedrawAtStart() = runBlocking {
        var calls = 0
        drawAvoidingRepeat(DrawPlan.All, null, Random(6)) { calls++; 1L }
        assertEquals(1, calls)
    }

    @Test
    // 全曲で曲が無ければnull
    fun allWithNoSongIsNull() = runBlocking {
        assertNull(drawAvoidingRepeat(DrawPlan.All, null, Random(7)) { null })
    }
}
