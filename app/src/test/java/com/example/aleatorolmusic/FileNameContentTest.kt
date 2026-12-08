package com.example.aleatorolmusic
/*
置き場のファイル名に書くコンテンツの並び(FileMover.kt の fileNameContentIds)のテスト。
直接紐づけたものが先、親子の登録でつながる祖先が後ろ、になっているかを確かめる
*/
import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameContentTest {

    // 例の親子関係:
    //   1(Arcaea) ← 2(Final Verdict)        2 の親が 1
    //   10 ← 11 ← 12                         12 の親が 11、11 の親が 10
    //   20 ← 21、20 ← 22                      21 と 22 の親が 20
    //   30 ⇄ 31                              循環(30 の親が 31、31 の親が 30)
    private val parents: Map<Long, Long?> = mapOf(
        1L to null, 2L to 1L,
        10L to null, 11L to 10L, 12L to 11L,
        20L to null, 21L to 20L, 22L to 20L,
        30L to 31L, 31L to 30L,
        40L to null
    )

    @Test
    fun noContents() {
        assertEquals(emptyList<Long>(), fileNameContentIds(emptyList(), parents))
    }

    @Test
    fun directOnly() {
        // 親がいないものだけなら、直接のものを ID 順に
        assertEquals(listOf(1L, 40L), fileNameContentIds(listOf(40L, 1L, 40L), parents))
    }

    @Test
    fun parentComesAfterDirect() {
        // 直接は 2 だけ → 親の 1 は後ろ
        assertEquals(listOf(2L, 1L), fileNameContentIds(listOf(2L), parents))
        // 直接に 40 もあると、ID が小さい 1 より、直接の 40 が先
        assertEquals(listOf(2L, 40L, 1L), fileNameContentIds(listOf(40L, 2L), parents))
    }

    @Test
    fun ancestorsByDistance() {
        // 12 の親 11、祖父母 10 の順。直接の 2 とその親 1 もまざる: 近い順、同じ近さは ID 順
        assertEquals(listOf(2L, 12L, 1L, 11L, 10L), fileNameContentIds(listOf(12L, 2L), parents))
    }

    @Test
    fun directAncestorIsNotRepeated() {
        // 1 を直接にも紐づけていれば、直接の側に1回だけ
        assertEquals(listOf(1L, 2L), fileNameContentIds(listOf(2L, 1L), parents))
        // 兄弟の 21 と 22 は、共通の親 20 を1回だけ
        assertEquals(listOf(21L, 22L, 20L), fileNameContentIds(listOf(22L, 21L), parents))
    }

    @Test
    fun cycleStops() {
        assertEquals(listOf(30L, 31L), fileNameContentIds(listOf(30L), parents))
    }
}
