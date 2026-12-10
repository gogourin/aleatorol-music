package com.example.aleatorolmusic
/*
再生バッグ語の評価(X2)のテスト。
DB の代わりに、6曲だけの偽のデータ(FakeSource)で評価して、当たる曲IDを確かめる。
例文は、なるべく docs/検索言語仕様.txt 第12節のものを使っている。

偽のデータの中身(曲):
  id 曲名            表示作者     長さ  カバー 再生 確認日        曲度 歌詞状態 BPM(単/最小/最大) アツさ
  1  生きる          Aさん        100   ×     0    未確認         3    3        150/-/-           1.5
  2  LIVE in Tokyo   B            250   ○     6    2026-12-06    -    -        -/64/256          -1.0
  3  live remix      (空欄)       ?     ×     1    2026-12-07    1    0        -/-/-              0
  4  夜に駆ける      YOASOBI      261   ×     3    未確認         0    2        130/130/130        2.0
  5  12345           x            5     ○     4    2026-11-30    2    1        -/-/-             -2.0  (歌詞は曲4から借りる)
  6  The End         cover by Z   200   ×     10   2026-12-08    3    -        88/-/-             0.5
別名: 曲1「Ikiru live」、曲6「おわり」
作者: 0 不明 / 5 蜜柑星P・みかん / 8 LeaF / 9 Other
関連: 曲1=5(作者) 曲2=8(原曲作者)・9(カバー) 曲3=0(作者) 曲4=5(作者) 曲6=8(作者)
コンテンツ: 10 Arcaea / 11 Final Verdict(親は10) / 12 Phigros / 20 Loop A と 21 Loop B(親子が循環)
所属: 曲1=10(ゲームに収録) 曲2=11(ゲームに収録(要確認)) 曲4=12(ゲームに収録) 曲6=21(関連)
メモ: 曲1「nsfw」、曲4「メモ」
歌詞: 曲1「生きている」、曲4「沈むように溶けてゆくように」、曲6「」(空の歌詞がある)
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

class BagEvalTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private fun ms(date: String): Long = LocalDate.parse(date).atStartOfDay(utc).toInstant().toEpochMilli()

    private fun song(
        id: Long, title: String, dpcp: String, t: Int?, cover: Boolean, play: Int, chk: Long,
        sn: Int?, lyst: Int?, bpm: Double?, minBpm: Double?, maxBpm: Double?, aff: Double, from: Long? = null
    ) = BagSong(id, title, dpcp, t, cover, play, chk, sn, lyst, from, bpm, minBpm, maxBpm, aff)

    inner class FakeSource : BagSource {
        override fun songs() = listOf(
            song(1, "生きる", "Aさん", 100, false, 0, 0, 3, 3, 150.0, null, null, 1.5),
            song(2, "LIVE in Tokyo", "B", 250, true, 6, ms("2026-12-06") + 36_000_000, null, null, null, 64.0, 256.0, -1.0),
            song(3, "live remix", "", null, false, 1, ms("2026-12-07"), 1, 0, null, null, null, 0.0),
            song(4, "夜に駆ける", "YOASOBI", 261, false, 3, 0, 0, 2, 130.0, 130.0, 130.0, 2.0),
            song(5, "12345", "x", 5, true, 4, ms("2026-11-30") + 86_000_000, 2, 1, null, null, null, -2.0, from = 4),
            song(6, "The End", "cover by Z", 200, false, 10, ms("2026-12-08"), 3, null, 88.0, null, null, 0.5)
        )
        override fun aliases() = listOf(BagIdText(1, "Ikiru live"), BagIdText(6, "おわり"))
        override fun credits() = listOf(
            BagCredit(1, 5, "作者"), BagCredit(2, 8, "原曲作者"), BagCredit(2, 9, "カバー"),
            BagCredit(3, 0, "作者"), BagCredit(4, 5, "作者"), BagCredit(6, 8, "作者")
        )
        override fun artistNames() = listOf(
            BagIdText(0, "不明"), BagIdText(5, "蜜柑星P"), BagIdText(5, "みかん"),
            BagIdText(8, "LeaF"), BagIdText(9, "Other")
        )
        override fun songContents() = listOf(
            BagSongContent(1, 10, "ゲームに収録"), BagSongContent(2, 11, "ゲームに収録(要確認)"),
            BagSongContent(4, 12, "ゲームに収録"), BagSongContent(6, 21, "関連")
        )
        override fun contents() = listOf(
            BagIdParent(10, null), BagIdParent(11, 10), BagIdParent(12, null),
            BagIdParent(20, 21), BagIdParent(21, 20)
        )
        override fun contentNames() = listOf(
            BagIdText(10, "Arcaea"), BagIdText(11, "Final Verdict"), BagIdText(12, "Phigros"),
            BagIdText(20, "Loop A"), BagIdText(21, "Loop B")
        )
        override fun memos() = listOf(BagIdText(1, "nsfw"), BagIdText(4, "メモ"))
        private val lyrics = listOf(BagIdText(1, "生きている"), BagIdText(4, "沈むように溶けてゆくように"), BagIdText(6, ""))
        override fun lyricsPage(afterSongId: Long, limit: Int) =
            lyrics.filter { it.id > afterSongId }.sortedBy { it.id }.take(limit)
    }

    /** 式を評価して、当たった曲IDを返す */
    private fun ids(src: String, seed: Int = 1): Set<Long> {
        val r = bagCheck(src)
        val plan = r.plan ?: error("検査で落ちた: $src → ${r.error?.display()}")
        // 歌詞のページ分けも確かめるため、1ページ2曲にする
        return BagEvaluator(FakeSource(), random = Random(seed), zone = utc, lyricsPageSize = 2).evaluate(plan).ids
    }

    private fun check(cases: List<Pair<String, Set<Long>>>) {
        val failures = cases.mapNotNull { (src, want) ->
            val got = ids(src)
            if (got == want) null else "$src  →  期待 ${want.sorted()} / 実際 ${got.sorted()}"
        }
        assertTrue("結果が違う:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun numbersAndNull() = check(listOf(
        "SRCH(t,5〜200)" to setOf(1L, 5, 6),
        "SRCH(t,200〜5)" to setOf(1L, 5, 6),
        "SRCH(t,?)" to setOf(3L),
        "SRCH(t,200↓?)" to setOf(1L, 3, 5, 6),
        "NOT(SRCH(t,200↓))" to setOf(2L, 3, 4),
        "AND(NOT(SRCH(t,200↓)),NOT(SRCH(t,?)))" to setOf(2L, 4),
        "SRCH(t,>200)" to setOf(2L, 4),
        "SRCH(t,<100)" to setOf(5L),
        "SRCH(t,{<10,>255})" to setOf(4L, 5),
        "SRCH(t,4.5↑)" to setOf(1L, 2, 4, 5, 6),
        "SRCH(count,<3)" to setOf(1L, 3, 4, 5),
        "SRCH(count,0)" to setOf(1L),
        "SRCH(count,?)" to emptySet(),
        "NOT(SRCH(count,?))" to setOf(1L, 2, 3, 4, 5, 6),
        "SRCH(hot,-2〜-1)" to setOf(2L, 5),
        "SRCH(cover,1)" to setOf(2L, 5),
        "SRCH(sn,{0,3↑})" to setOf(1L, 4, 6),
        "SRCH(sn,1↑?)" to setOf(1L, 2, 3, 5, 6),
        "SRCH(lyst,{?,1,2})" to setOf(2L, 4, 5, 6),
        "SRCH(sgid,{1〜3})" to setOf(1L, 2, 3),
        "SRCH(sgid,{})" to emptySet()
    ))

    @Test
    fun dates() = check(listOf(
        "SRCH(chk,0)" to setOf(1L, 4),
        "SRCH(chk,2026-12-06)" to setOf(2L),
        "SRCH(chk,2026-12-06〜2026-12-07)" to setOf(2L, 3),
        "SRCH(chk,2026-12-07〜2026-12-06)" to setOf(2L, 3),
        "SRCH(chk,<2026-12-01)" to setOf(1L, 4, 5),
        "SRCH(chk,>2026-12-06)" to setOf(3L, 6),
        "SRCH(chk,2026-12-06↓)" to setOf(1L, 2, 4, 5),
        "SRCH(chk,2026-12-07↑)" to setOf(3L, 6),
        "SRCH(chk,2026/12/8)" to setOf(6L)
    ))

    @Test
    fun text() = check(listOf(
        "SRCH(sgnm,'live')" to setOf(1L, 2, 3),
        "SRCH(sgnm,\"live\")" to setOf(1L, 3),
        "SRCH(sgnm,'ＬＩＶＥ')" to setOf(1L, 2, 3),
        "SRCH(sgnm,EXACT('夜に駆ける'))" to setOf(4L),
        "SRCH(sgnm,⦑^\\d+$⦒)" to setOf(5L),
        "SRCH(sgnm,⦑(?i)^live⦒)" to setOf(2L, 3),
        "SRCH(sgnm,STARTS(\"The \"))" to setOf(6L),
        "SRCH(sgnm,ENDS('remix'))" to setOf(3L),
        "SRCH(sgnm,{\"生\",'tokyo'})" to setOf(1L, 2),
        "SRCH(曲名,含む('おわり'))" to setOf(6L),
        "SRCH(dpcp,EXACT(\"\"))" to setOf(3L),
        "SRCH(dpcp,'cover')" to setOf(6L),
        "SRCH(memo,'NSFW')" to setOf(1L),
        "NOT(SRCH(memo,\"\"))" to setOf(2L, 3, 5, 6),
        "SRCH(lyrics,\"溶け\")" to setOf(4L, 5),
        "NOT(SRCH(lyrics,\"\"))" to setOf(2L, 3),
        "SRCH(sgnm,RAND(0,{'a','b'}))" to emptySet()
    ))

    @Test
    fun artists() = check(listOf(
        "SRCH(cpnm,'蜜柑星p')" to setOf(1L, 4),
        "SRCH(cpnm,'みかん')" to setOf(1L, 4),
        "SRCH(cpnm,'leaf',EXACT(\"原曲作者\"))" to setOf(2L),
        "SRCH(cpnm,'leaf',\"作者\")" to setOf(2L, 6),
        "SRCH(cpnm,'leaf',{EXACT(\"作者\"),EXACT(\"カバー\")})" to setOf(6L),
        "SRCH(cpid,0)" to setOf(3L),
        "SRCH(cpid,{5,8})" to setOf(1L, 2, 4, 6),
        "SRCH(cpid,9,EXACT(\"カバー\"))" to setOf(2L),
        "SRCH(cpid,8,EXACT(\"カバー\"))" to emptySet(),
        // 作曲度は X4 まで全部 NULL(不明)
        "SRCH(cpnm,'蜜柑星p',2↑)" to emptySet(),
        "SRCH(cpnm,'蜜柑星p',?)" to setOf(1L, 4),
        "SRCH(role,\"原曲作者\")" to setOf(2L),
        "SRCH(role,3?)" to setOf(1L, 2, 3, 4, 6),
        "SRCH(cpnm,'x',{})" to emptySet(),
        "SRCH(cpid,{})" to emptySet()
    ))

    @Test
    fun contents() = check(listOf(
        "SRCH(content,'arcaea')" to setOf(1L, 2),
        "SRCH(content,'final')" to setOf(2L),
        "SRCH(ctid,10)" to setOf(1L, 2),
        "SRCH(ctid,11)" to setOf(2L),
        "SRCH(content,'arcaea',EXACT(\"ゲームに収録\"))" to setOf(1L),
        "SRCH(rel,\"ゲームに収録\")" to setOf(1L, 2, 4),
        "SRCH(rel,EXACT(\"ゲームに収録\"))" to setOf(1L, 4),
        "SRCH(ctid,20)" to setOf(6L),              // 親子が循環していても止まる
        "NOT(SRCH(ctid,0↑))" to setOf(3L, 5),
        "SUB(SRCH(content,'arcaea'),SRCH(cover,1))" to setOf(1L)
    ))

    @Test
    fun bpm() = check(listOf(
        "SRCH(bpm,150)" to setOf(1L, 2),
        "SRCH(bpm,256)" to setOf(2L),
        "SRCH(bpm,>256)" to emptySet(),
        "SRCH(bpm,<64)" to emptySet(),
        "SRCH(bpm,<89)" to setOf(2L, 6),
        "SRCH(bpm,89〜129)" to setOf(2L),
        "SRCH(bpm,?)" to setOf(1L, 2, 3, 5, 6),
        "NOT(SRCH(bpm,?))" to setOf(4L),
        "AND(SRCH(bpmlo,?),SRCH(bpmhi,?))" to setOf(3L, 5),
        "NOT(SRCH(bpmmin,?))" to setOf(2L, 4),
        "SRCH(bpms,88)" to setOf(6L),
        "AND(SRCH(bpmlo,120↑),SRCH(bpmhi,180↓))" to setOf(1L, 4),
        "SRCH(bpm,{88,500})" to setOf(2L, 6)
    ))

    @Test
    fun setsAndMissingIds() = check(listOf(
        "{101,205}" to emptySet(),
        "{1,2,-7}" to setOf(1L, 2),
        "{1.5,2.0}" to setOf(2L),
        "OR({},{1})" to setOf(1L),
        "AND({},SRCH(t,5↑))" to emptySet(),
        "RAND(3,{})" to emptySet(),
        "ALL()" to setOf(1L, 2, 3, 4, 5, 6),
        "全曲()" to setOf(1L, 2, 3, 4, 5, 6),
        "且(SRCH(t,<200),否定(SRCH(cover,1)))" to setOf(1L)
    ))

    @Test
    fun topN() = check(listOf(
        "BIGGEST(hot,2,ALL())" to setOf(1L, 4),
        "SMALLEST(t,2,ALL())" to setOf(1L, 5),
        "SMALLEST?(t,1,ALL())" to setOf(3L),
        "BIGGEST?(t,1,ALL())" to setOf(3L),
        "BIGGEST(t,1,ALL())" to setOf(4L),
        "BIGGEST(hot,50%,ALL())" to setOf(1L, 4, 6),
        "BIGGEST(hot,-5,ALL())" to emptySet(),
        "BIGGEST(hot,500%,ALL())" to setOf(1L, 2, 3, 4, 5, 6),
        "BIGGEST(hot,2.8,ALL())" to setOf(1L, 4),
        "SMALLEST(chk,3,ALL())" to setOf(1L, 4, 5),
        // 30% × 10個 = 3個ちょうど(Double の誤差で 4 にならないこと)
        "SMALLEST(sgid,30%,{1,2,3,4,5,6,7,8,9,10})" to setOf(1L, 2, 3),
        // 存在しない曲IDの sgid はその数自身
        "SMALLEST(sgid,2,{-5,1,2,3})" to setOf(1L),
        "BIGGEST(hot,10,SRCH(t,200↓))" to setOf(1L, 5, 6)
    ))

    @Test
    fun randomPartsHaveRightSize() {
        for (seed in 1..20) {
            val r = ids("RAND(2,ALL())", seed)
            assertEquals(2, r.size)
            assertEquals(2, ids("RAND(LEN({-1,-7}),ALL())", seed).size)
            // 書き方が同じ要素は1つと数える
            assertEquals(1, ids("RAND(LEN({'a','A'}),ALL())", seed).size)
            assertEquals(1, ids("RAND(LEN({1〜2,2〜1}),ALL())", seed).size)
            // 同じ値(曲度3は曲1と曲6)のどちらか1曲
            val tie = ids("BIGGEST(sn,1,ALL())", seed)
            assertTrue(tie == setOf(1L) || tie == setOf(6L))
            val c = ids("SRCH(ctid,RAND(1,{10,12}))", seed)
            assertTrue(c == setOf(1L, 2L) || c == setOf(4L))
            val p = ids("SRCH(content,RAND(LEN(AND(RAND(1,{1,2}),{1})),{\"Arcaea\",'phigros'}))", seed)
            assertTrue(p.isEmpty() || p == setOf(1L, 2L) || p == setOf(4L))
        }
        // 境界の同値は、種によってどちらも選ばれる
        val picked = (1..40).map { ids("BIGGEST(sn,1,ALL())", it) }.toSet()
        assertEquals(setOf(setOf(1L), setOf(6L)), picked)
    }
}
