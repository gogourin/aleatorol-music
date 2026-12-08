package com.example.aleatorolmusic
/*
再生バッグ語の評価(X2)で使う「データの読み口」。
評価(BagEvaluator)は、DB を直接さわらず、この BagSource を通してデータを読む。
  ・アプリでは RoomBagSource(BagDao.kt)が、DB から読む。
  ・テストでは、偽のデータを返す BagSource を作って渡す(DB なしで評価を確かめられる)。

読み込みは「式が使う項目の分だけ」にする。BagEvaluator が、必要になったときに初めて読む(by lazy)。
歌詞だけは量が多いので、まとめて読まず、ページ(500曲ずつなど)に分けて読む。

このファイルは Android に依存しない(テストで使うため)。
*/

/**
 * 評価に使う、曲の表の1行(歌詞・ファイルの場所などは含まない)。
 * 名前は DB の列名と同じにしてある(BagDao の SELECT でそのまま受け取れるように)
 */
data class BagSong(
    val id: Long,
    val title: String,
    val displayAuthor: String,
    val durationSec: Int?,
    val isCover: Boolean,
    val playCount: Int,
    val lastCheckedAt: Long,
    val songness: Int?,
    val lyricsStatus: Int?,
    val lyricsFromSongId: Long?,
    val bpm: Double?,
    val minBpm: Double?,
    val maxBpm: Double?,
    val affinity: Double
)

/** 「ID と文字」の組(別名・名義・メモ・歌詞など) */
data class BagIdText(val id: Long, val text: String)

/** 「ID と、親の ID」の組(コンテンツの親子) */
data class BagIdParent(val id: Long, val parentId: Long?)

/** 曲と作者の関連(song_credit の1行) */
data class BagCredit(val songId: Long, val artistId: Long, val role: String)

/** 曲とコンテンツの関連(song_content の1行) */
data class BagSongContent(val songId: Long, val contentId: Long, val relation: String)

/** 評価のためのデータの読み口 */
interface BagSource {
    /** 全曲(歌詞は含まない) */
    fun songs(): List<BagSong>
    /** 曲名の別名(id = 曲ID) */
    fun aliases(): List<BagIdText>
    /** 曲と作者の関連 */
    fun credits(): List<BagCredit>
    /** 作者の名義(id = 作者ID) */
    fun artistNames(): List<BagIdText>
    /** 曲とコンテンツの関連 */
    fun songContents(): List<BagSongContent>
    /** コンテンツの親子 */
    fun contents(): List<BagIdParent>
    /** コンテンツの名前(id = コンテンツID) */
    fun contentNames(): List<BagIdText>
    /** メモ(id = 曲ID) */
    fun memos(): List<BagIdText>
    /** 歌詞を、曲IDの小さい順に limit 曲ずつ読む。afterSongId より大きい曲IDから(id = 曲ID) */
    fun lyricsPage(afterSongId: Long, limit: Int): List<BagIdText>
}

/**
 * 作曲度・関連度の対応表(仕様書 第4.7節、第10.6節)。
 * 「役割名 → 作曲度」「関わり方名 → 関連度」。表に無い名前と「不明」は null。
 * 対応表の画面と保存は X4。それまでは、全部 null を返す BagNoDegrees を使う。
 */
interface BagDegrees {
    fun roleDegree(role: String): Double?
    fun relationDegree(relation: String): Double?
}

/** X4 までの仮の対応表。度数は全部 null(=不明) */
object BagNoDegrees : BagDegrees {
    override fun roleDegree(role: String): Double? = null
    override fun relationDegree(relation: String): Double? = null
}
