package com.example.aleatorolmusic
/*
検索モードの「普通の検索」(TextSearch.kt)のテスト。
DB の代わりに、小さな偽のデータ(Src)で検索して、並び順と光らせる場所を確かめる。
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TextSearchTest {

    private fun song(id: Long, title: String, disp: String = "", t: Int? = 100, play: Int = 0, hot: Double = 0.0) =
        BagSong(id, title, disp, t, false, play, 0, null, null, null, null, null, null, hot)

    /** 偽のデータ。必要なものだけ渡す */
    private class Src(
        val s: List<BagSong>,
        val al: List<BagIdText> = emptyList(),
        val cr: List<BagCredit> = emptyList(),
        val an: List<BagIdText> = emptyList(),
        val sc: List<BagSongContent> = emptyList(),
        val ct: List<BagIdParent> = emptyList(),
        val cn: List<BagIdText> = emptyList()
    ) : BagSource {
        override fun songs() = s
        override fun aliases() = al
        override fun credits() = cr
        override fun artistNames() = an
        override fun songContents() = sc
        override fun contents() = ct
        override fun contentNames() = cn
        override fun memos() = emptyList<BagIdText>()
        override fun lyricsPage(afterSongId: Long, limit: Int) = emptyList<BagIdText>()
    }

    private fun ids(src: BagSource, x: String) = textSearch(src, x).map { it.songId }

    @Test
    fun 仕様の例_完全一致が部分一致より先() {
        val src = Src(listOf(song(1, "After All()"), song(2, "All()"), song(3, "別の曲")))
        assertEquals(listOf(2L, 1L), ids(src, "All()"))
    }

    @Test
    fun 大文字小文字と全角半角を区別しない_光らせる場所は元の文字の最初の当たりだけ() {
        val src = Src(listOf(song(1, "ＡＢＣ abc")))
        val hit = textSearch(src, "abc").single()
        // 全角の「ＡＢＣ」(0〜2文字目)だけ。半角の「abc」(4〜6文字目)も当たっているが、光らせるのは最初だけ
        assertEquals(listOf(0..2), hit.title.marks)
    }

    @Test
    fun 光らせるのは最初の当たりだけ_繰り返しの名前() {
        val src = Src(listOf(song(1, "a", disp = "mori9393939393")))
        val hit = textSearch(src, "9393").single()
        assertEquals(listOf(4..7), hit.displayAuthor.marks)
    }

    @Test
    fun どの項目も前方一致が部分一致より先() {
        // 曲名: 前方一致(2)が部分一致(1)より先
        val titles = Src(listOf(song(1, "xfoo"), song(2, "foox")))
        assertEquals(listOf(2L, 1L), ids(titles, "foo"))
        // 表示作者: 前方一致(4)が部分一致(3)より先
        val disps = Src(listOf(song(3, "a", disp = "xfoo"), song(4, "b", disp = "foox")))
        assertEquals(listOf(4L, 3L), ids(disps, "foo"))
        // 作者: 前方一致(6)が部分一致(5)より先(部分一致した作者の人数より前に比べる)
        val authors = Src(
            s = listOf(song(5, "a"), song(6, "b")),
            cr = listOf(BagCredit(5, 100, "作曲"), BagCredit(5, 101, "歌唱"), BagCredit(6, 102, "作曲")),
            an = listOf(BagIdText(100, "xfoo"), BagIdText(101, "yfoo"), BagIdText(102, "foox"))
        )
        assertEquals(listOf(6L, 5L), ids(authors, "foo"))
        // 前方一致の判定は、前の空白を除いて見る
        val spaced = Src(listOf(song(7, "xfoo"), song(8, "  foox")))
        assertEquals(listOf(8L, 7L), ids(spaced, "foo"))
    }

    @Test
    fun 表示作者に当たったら作者の行は出さない() {
        val src = Src(
            s = listOf(song(1, "a", disp = "みかんP"), song(2, "b", disp = "別の人")),
            cr = listOf(BagCredit(1, 100, "作曲"), BagCredit(2, 100, "作曲")),
            an = listOf(BagIdText(100, "みかんP"))
        )
        val hits = textSearch(src, "みかん")
        // 曲1: 表示作者に当たった → 作者の行は空(並べ順では作者にも当たった扱い)
        assertTrue(hits.first { it.songId == 1L }.authors.isEmpty())
        // 曲2: 表示作者に当たっていない → 作者の行を出す
        assertEquals("みかんP", hits.first { it.songId == 2L }.authors.single().text)
    }

    @Test
    fun 優先順位_曲名_別名_表示作者_作者_コンテンツ() {
        val src = Src(
            s = listOf(
                song(1, "xx"),                  // 作者に完全一致
                song(2, "a", disp = "foo"),     // 表示作者に完全一致
                song(3, "b"),                   // 別名に完全一致
                song(4, "foo"),                 // 曲名に完全一致
                song(5, "foobar"),              // 曲名に部分一致
                song(6, "c"),                   // コンテンツに完全一致
                song(7, "d", disp = "a foo")    // 表示作者に部分一致
            ),
            al = listOf(BagIdText(3, "FOO")),
            cr = listOf(BagCredit(1, 100, "作曲")),
            an = listOf(BagIdText(100, "foo")),
            sc = listOf(BagSongContent(6, 200, "収録")),
            ct = listOf(BagIdParent(200, null)),
            cn = listOf(BagIdText(200, "Foo"))
        )
        assertEquals(listOf(4L, 3L, 5L, 2L, 1L, 6L, 7L), ids(src, "foo"))
    }

    @Test
    fun 完全一致した作者の役割が多いほうが先() {
        val src = Src(
            s = listOf(song(1, "a"), song(2, "b")),
            cr = listOf(BagCredit(1, 100, "作曲"), BagCredit(2, 100, "作曲"), BagCredit(2, 100, "歌唱")),
            an = listOf(BagIdText(100, "P"))
        )
        assertEquals(listOf(2L, 1L), ids(src, "p"))
    }

    @Test
    fun 部分一致した作者の人数が多いほうが先() {
        val src = Src(
            s = listOf(song(1, "a"), song(2, "b")),
            cr = listOf(BagCredit(1, 100, "作曲"), BagCredit(2, 100, "作曲"), BagCredit(2, 101, "歌唱")),
            an = listOf(BagIdText(100, "みかんP"), BagIdText(101, "みかん星"))
        )
        assertEquals(listOf(2L, 1L), ids(src, "みかん"))
    }

    @Test
    fun コンテンツは祖先でも当たり_近いほうが先() {
        // 10 シリーズ > 11 作品 > 12 その中の小分け
        val src = Src(
            s = listOf(song(1, "a"), song(2, "b"), song(3, "c")),
            sc = listOf(BagSongContent(1, 12, "収録"), BagSongContent(2, 11, "収録"), BagSongContent(3, 13, "収録")),
            ct = listOf(BagIdParent(10, null), BagIdParent(11, 10), BagIdParent(12, 11), BagIdParent(13, null)),
            cn = listOf(BagIdText(10, "Arcaea シリーズ"), BagIdText(11, "作品"), BagIdText(12, "小分け"), BagIdText(13, "無関係"))
        )
        // 曲2 は距離1、曲1 は距離2。曲3 は当たらない
        assertEquals(listOf(2L, 1L), ids(src, "arcaea"))
        val hit = textSearch(src, "arcaea").first()
        assertEquals("Arcaea シリーズ", hit.contents.single().text)
        assertEquals(listOf(0..5), hit.contents.single().marks)
    }

    @Test
    fun コンテンツの親子が循環していても止まる() {
        val src = Src(
            s = listOf(song(1, "a")),
            sc = listOf(BagSongContent(1, 20, "関連")),
            ct = listOf(BagIdParent(20, 21), BagIdParent(21, 20)),
            cn = listOf(BagIdText(20, "Loop A"), BagIdText(21, "Loop B"))
        )
        assertEquals(listOf(1L), ids(src, "loop b"))
    }

    @Test
    fun 同じ順位なら曲IDの小さい順_当たらなければ空() {
        val src = Src(listOf(song(3, "same"), song(1, "same"), song(2, "nope")))
        assertEquals(listOf(1L, 3L), ids(src, "same"))
        assertTrue(ids(src, "zzz").isEmpty())
        assertTrue(ids(src, "   ").isEmpty())
    }

    @Test
    fun 空欄の検索_クオート2つで空欄の名前だけが当たる() {
        val src = Src(
            s = listOf(
                song(1, "", disp = "x"),          // 無題
                song(2, "a", disp = ""),          // 表示作者が空欄
                song(3, "b", disp = "y"),         // 空欄名義の作者
                song(4, "c", disp = "z"),         // 空欄の名前のコンテンツ(の子)
                song(5, "\"\"", disp = "w"),      // 曲名が本当に "" という文字(空欄ではないので当たらない)
                song(6, "d", disp = "v")          // 何も空欄でない
            ),
            cr = listOf(BagCredit(3, 100, "作曲"), BagCredit(6, 101, "作曲")),
            an = listOf(BagIdText(100, ""), BagIdText(100, "別名義"), BagIdText(101, "e")),
            sc = listOf(BagSongContent(4, 21, "関連")),
            ct = listOf(BagIdParent(20, null), BagIdParent(21, 20)),
            cn = listOf(BagIdText(20, " "), BagIdText(21, "子"))   // 親の名前が空白だけ → 空欄
        )
        // 曲名(3.1) → 表示作者(3.7) → 作者(3.8) → コンテンツ(3.9) の順
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(src, "\"\""))
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(src, "''"))
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(src, " ＂＂ "))         // 全角・前後の空白
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(src, "\u201C\u201D"))  // 日本語入力の “”
        // 当たった印(BLANK_HIT)が付く。作者は空欄の名義だけ
        val hits = textSearch(src, "''").associateBy { it.songId }
        assertEquals(BLANK_HIT, hits.getValue(1).title.marks)
        assertEquals(BLANK_HIT, hits.getValue(2).displayAuthor.marks)
        assertEquals(listOf(""), hits.getValue(3).authors.map { it.text })
        assertEquals(listOf(" "), hits.getValue(4).contents.map { it.text })
        // クオート1つは、ふつうの部分一致(曲5 の「""」に当たる)。3つも、ふつうの検索(どれにも当たらない)
        assertEquals(listOf(5L), ids(src, "\""))
        assertTrue(ids(src, "\"\"\"").isEmpty())
    }

    @Test
    fun 再生バッグ語の曲の並べ順() {
        val songs = listOf(song(1, "b", t = null, play = 5), song(2, "a", t = 50, play = 1), song(3, "c", t = 200, play = 5))
        val r = Random(1)
        assertEquals(listOf(1L, 2L, 3L), sortBagSongs(songs, SearchSortKey.ID, true, r).map { it.id })
        assertEquals(listOf(2L, 1L, 3L), sortBagSongs(songs, SearchSortKey.TITLE, true, r).map { it.id })
        assertEquals(2L, sortBagSongs(songs, SearchSortKey.PLAY_COUNT, false, r).last().id)
        // 長さが分からない曲は、向きに関係なく最後
        assertEquals(listOf(3L, 2L, 1L), sortBagSongs(songs, SearchSortKey.DURATION, false, r).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), sortBagSongs(songs, SearchSortKey.DURATION, true, r).map { it.id })
    }
}
