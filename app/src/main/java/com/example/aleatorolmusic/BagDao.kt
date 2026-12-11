package com.example.aleatorolmusic
/*
再生バッグ語の評価(X2)のために、DB を読むだけの DAO。
書き込みは一切しない。表も増やさないので、DB の version は上げなくてよい。

RoomBagSource は、この DAO を BagSource(BagData.kt)の形にしたもの。BagEvaluator に渡して使う。
ここの関数は suspend ではない(その場で読む)。メインスレッドから呼ぶと Room が止めるので、
必ず Dispatchers.IO などの裏のスレッドで呼ぶこと(SearchScreen.kt を参照)。
*/
import androidx.room.Dao
import androidx.room.Query

@Dao
interface BagDao {
    // 評価用(BagSource と同じもの)
    @Query(
        "SELECT id, title, displayAuthor, durationSec, isCover, playCount, lastCheckedAt, songness, " +
            "lyricsStatus, lyricsFromSongId, bpm, minBpm, maxBpm, affinity FROM song"
    )
    fun songs(): List<BagSong>

    @Query("SELECT songId AS id, alias AS text FROM song_alias")
    fun aliases(): List<BagIdText>

    @Query("SELECT songId, artistId, role FROM song_credit")
    fun credits(): List<BagCredit>

    @Query("SELECT artistId AS id, name AS text FROM artist_name")
    fun artistNames(): List<BagIdText>

    @Query("SELECT songId, contentId, relation FROM song_content")
    fun songContents(): List<BagSongContent>

    @Query("SELECT id, parentId FROM content")
    fun contents(): List<BagIdParent>

    @Query("SELECT contentId AS id, name AS text FROM content_name")
    fun contentNames(): List<BagIdText>

    @Query("SELECT songId AS id, memo AS text FROM song_memo")
    fun memos(): List<BagIdText>

    @Query("SELECT songId AS id, lyrics AS text FROM song_lyrics WHERE songId > :afterSongId ORDER BY songId LIMIT :limit")
    fun lyricsPage(afterSongId: Long, limit: Int): List<BagIdText>

    // 結果の曲の、作者IDとコンテンツIDの全部(以前の仮の画面 BagTestScreen で使っていた。今は使っていない)。songIds は 900 個以下で呼ぶこと
    @Query("SELECT songId, artistId, role FROM song_credit WHERE songId IN (:songIds)")
    fun creditsOf(songIds: List<Long>): List<BagCredit>

    @Query("SELECT songId, contentId, relation FROM song_content WHERE songId IN (:songIds)")
    fun contentsOf(songIds: List<Long>): List<BagSongContent>
}

/** BagDao を、評価の読み口(BagSource)として使えるようにしたもの */
class RoomBagSource(private val dao: BagDao) : BagSource {
    override fun songs() = dao.songs()
    override fun aliases() = dao.aliases()
    override fun credits() = dao.credits()
    override fun artistNames() = dao.artistNames()
    override fun songContents() = dao.songContents()
    override fun contents() = dao.contents()
    override fun contentNames() = dao.contentNames()
    override fun memos() = dao.memos()
    override fun lyricsPage(afterSongId: Long, limit: Int) = dao.lyricsPage(afterSongId, limit)
}
