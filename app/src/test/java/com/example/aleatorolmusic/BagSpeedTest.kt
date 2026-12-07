package com.example.aleatorolmusic
/*
再生バッグ語の評価の速さのテスト(2万曲の偽データ)。
PC(GitHub のサーバー)はスマホより速いので、ここの時間は目安。実機の時間は、検索モードの仮の画面に出る。
時間の上限はゆるめにしてある(サーバーの混み具合で遅くなっても落ちないように)。
データの読み込み(BagSource から読む時間)も含めて測る。

偽のデータ:
  曲 20000 / 別名 10000 / 作者 3000(名義は2つずつ)/ 作者の関連 40000
  コンテンツ 500(3段の親子)/ 所属 20000 / メモ 約6700 / 歌詞 10000曲(1曲 約1500字)
*/
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BagSpeedTest {

    private class BigSource : BagSource {
        private val n = 20_000
        private val words = listOf("live", "night", "sakura", "remix", "夜", "桜", "rain", "star", "生", "blue")

        private val songList: List<BagSong> = run {
            val r = Random(42)
            (1..n).map { i ->
                BagSong(
                    id = i.toLong(),
                    title = "${words[i % 10]} song $i ${words[(i / 10) % 10]}",
                    displayAuthor = "artist${i % 3000}",
                    durationSec = if (i % 50 == 0) null else 30 + r.nextInt(400),
                    isCover = i % 7 == 0,
                    playCount = r.nextInt(100),
                    lastCheckedAt = if (i % 3 == 0) 0 else 1_760_000_000_000L + r.nextLong(10_000_000_000L),
                    songness = if (i % 4 == 0) null else r.nextInt(4),
                    lyricsStatus = if (i % 5 == 0) null else r.nextInt(4),
                    lyricsFromSongId = if (i % 97 == 0) (i - 1).toLong() else null,
                    bpm = if (i % 3 == 0) null else 60.0 + r.nextInt(200),
                    minBpm = if (i % 11 == 0) 60.0 else null,
                    maxBpm = if (i % 11 == 0) 240.0 else null,
                    affinity = r.nextDouble(-2.0, 2.0)
                )
            }
        }

        override fun songs() = songList
        override fun aliases() = (1..n step 2).map { BagIdText(it.toLong(), "別名 ${words[it % 10]} $it") }
        override fun credits() = (1..n).flatMap { i ->
            listOf(
                BagCredit(i.toLong(), (i % 3000).toLong(), "作者"),
                BagCredit(i.toLong(), ((i * 7) % 3000).toLong(), if (i % 5 == 0) "原曲作者" else "編曲")
            )
        }
        override fun artistNames() = (0 until 3000).flatMap { a ->
            listOf(BagIdText(a.toLong(), "artist$a"), BagIdText(a.toLong(), "アーティスト$a"))
        }
        override fun songContents() = (1..n).map { BagSongContent(it.toLong(), (it % 500).toLong() + 1, "ゲームに収録") }
        override fun contents() = (1..500).map { c ->
            BagIdParent(c.toLong(), if (c > 50) ((c - 1) / 10).toLong().coerceAtLeast(1) else null)
        }
        override fun contentNames() = (1..500).map { BagIdText(it.toLong(), "game$it") }
        override fun memos() = (1..n step 3).map { BagIdText(it.toLong(), "memo ${words[it % 10]}") }

        // 歌詞は DB と同じく、ページごとに作って返す(全部をいっぺんにメモリに置かない)
        private val lyricsBase = (1..150).joinToString("") { "らららlalala${it}" }   // 約1500字
        override fun lyricsPage(afterSongId: Long, limit: Int): List<BagIdText> {
            val from = maxOf(afterSongId + 1, 1L)
            return (from..n.toLong()).asSequence()
                .filter { it % 2 == 0L }
                .take(limit)
                .map { BagIdText(it, lyricsBase + (if (it % 1000 == 0L) " sakura" else "")) }
                .toList()
        }
    }

    @Test
    fun twentyThousandSongsAreFastEnough() {
        val source = BigSource()
        val cases = listOf(
            "SRCH(t,30〜300)",
            "SRCH(sgnm,'live')",
            "SRCH(sgnm,⦑(?i)^night.*sakura$⦒)",
            "SRCH(cpnm,'artist12')",
            "SRCH(cpnm,'artist12',EXACT(\"原曲作者\"))",
            "SRCH(content,'game3')",
            "SRCH(ctid,{1,2,3})",
            "SRCH(cpid,ALL())",
            "NOT(SRCH(memo,\"\"))",
            "SRCH(bpm,120〜180)",
            "BIGGEST(aff,30%,ALL())",
            "RAND(100,SRCH(t,<200))",
            "OR(AND[SRCH(t,320↓),SRCH(sn,1↑?)],AND[SRCH(t,30↓),NOT(SRCH(memo,'nsfw'))],SRCH(cpnm,'artist5',2↑))",
            "SRCH(lyrics,'sakura')"
        )
        val report = StringBuilder()
        var worst = 0L
        for (src in cases) {
            val plan = bagCheck(src).plan ?: error("検査で落ちた: $src")
            val t0 = System.nanoTime()
            val r = BagEvaluator(source, random = Random(1)).evaluate(plan)
            val ms = (System.nanoTime() - t0) / 1_000_000
            worst = maxOf(worst, ms)
            report.append("${ms}ms  ${r.ids.size}曲  $src\n")
        }
        println(report)
        assertTrue("遅すぎる(一番遅いもの ${worst}ms):\n$report", worst < 5_000)
    }
}
