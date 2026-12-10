package com.example.aleatorolmusic
/*
アツさの計算(AffinityRule.kt)のテスト。値は手計算・式の性質で確かめる。
*/
import org.junit.Assert.assertEquals
import org.junit.Test

class AffinityRuleTest {
    private val eps = 1e-9

    @Test
    fun 完走は0から3分の2上がる() {
        // a=0, b=1/4, w=1: 2 - 2/(1 + 0.25*2) = 2 - 2/1.5 = 0.666…
        assertEquals(2.0 / 3.0, nextHot(0.0, HOT_B_COMPLETE, 200.0), eps)
    }

    @Test
    fun マイナス2からの完走は0になる() {
        // 2 - 4/(1 + 0.25*4) = 0
        assertEquals(0.0, nextHot(-2.0, HOT_B_COMPLETE, 200.0), eps)
    }

    @Test
    fun すぐスキップすると0点2下がる() {
        val b = hotBOfSkip(0.0, 200.0)
        assertEquals(-0.2, b, eps)
        assertEquals(-0.2, nextHot(0.0, b, 200.0), eps)
    }

    @Test
    fun 最後近くのスキップは0点2() {
        assertEquals(0.2, hotBOfSkip(200.0, 200.0), eps)
        // 180秒を超える部分は同じに扱う: 400秒の曲を180秒で飛ばしても満点
        assertEquals(0.2, hotBOfSkip(180.0, 400.0), eps)
        // 半分(90/180)なら 0.25*0.4-0.2 = -0.1
        assertEquals(-0.1, hotBOfSkip(90.0, 400.0), eps)
    }

    @Test
    fun 短い曲は効き目が小さい() {
        // t=15: m=0.5。すぐスキップ → a + (-0.2)*0.5 = -0.1
        assertEquals(-0.1, nextHot(0.0, hotBOfSkip(0.0, 15.0), 15.0), eps)
        // 完走: w=0.25 → 2 - 2/(1 + 0.25*0.25*2) = 2 - 2/1.125
        assertEquals(2.0 - 2.0 / 1.125, nextHot(0.0, HOT_B_COMPLETE, 15.0), eps)
    }

    @Test
    fun 範囲の端() {
        // -2 で即スキップしても -2 より下がらない
        assertEquals(-2.0, nextHot(-2.0, -0.2, 200.0), eps)
        // 2 は上がっても 2 のまま
        assertEquals(2.0, nextHot(2.0, HOT_B_COMPLETE, 200.0), eps)
    }

    @Test
    fun 長さが分からないときは変えない() {
        assertEquals(0.5, nextHot(0.5, HOT_B_COMPLETE, 0.0), eps)
        assertEquals(0.5, nextHot(0.5, HOT_B_START_ONLY, Double.NaN), eps)
        // c が t を超えていても t に収める
        assertEquals(0.2, hotBOfSkip(999.0, 100.0), eps)
        assertEquals(-0.2, hotBOfSkip(-5.0, 100.0), eps)
    }
}
