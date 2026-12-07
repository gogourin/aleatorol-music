package com.example.aleatorolmusic
/*
作者の統合を「実行する」部分(確認ダイアログに出す情報の読み出しと、統合そのもの)。
画面(確認ダイアログ)は SongEditAuthors.kt の MergeConfirmDialog。

統合のルール:
・IDの小さいほうを残す(残る側 = keepId、消える側 = dropIds)
・「不明」(ID 0)は統合に加えない(消す側にも、残す側にも)
・名義は全部、残る側に移る。「代表名」という概念はない
・同じ曲に、両方の作者が同じ役割で付いていた場合は、1つにまとまる
・統合の前に自動バックアップを書き出す。バックアップに失敗したら統合しない
・統合は取り消せない(戻したいときは、バックアップから戻す)
*/
import android.content.Context
import androidx.room.withTransaction

// 確認ダイアログに出す、作者1人分の情報
data class MergeArtistInfo(
    val artistId: Long,
    val names: List<String>,
    val songCount: Int,
    val sampleTitles: List<String>
)

// 「統合しますか?」の確認待ちの内容。
// rowKey: 統合のきっかけになった作者行(統合後に、その行の名義を最新にする)
data class MergeRequest(
    val rowKey: Long,
    val keepId: Long,
    val dropIds: List<Long>,
    val infos: List<MergeArtistInfo>,
    // true なら、作者ではなくコンテンツの統合(ID・名義は、コンテンツのものとして読み替える)
    val isContent: Boolean = false
)

// ダイアログに出す情報を読む(ids の順に返す)
suspend fun loadMergeInfo(db: AppDatabase, ids: List<Long>): List<MergeArtistInfo> {
    val dao = db.artistDao()
    val namesById = dao.namesOfArtists(ids).groupBy { it.artistId }
    val counts = dao.songCountsByArtist().associate { it.id to it.cnt }
    return ids.map { id ->
        MergeArtistInfo(
            artistId = id,
            names = (namesById[id] ?: emptyList()).map { it.name }.distinct().sorted(),
            songCount = counts[id] ?: 0,
            sampleTitles = dao.sampleTitlesOf(id, 5)
        )
    }
}

// 統合する。IOスレッドから呼ぶこと。失敗したら例外を投げる(その場合、DBは変わっていない)
suspend fun runArtistMerge(context: Context, db: AppDatabase, keepId: Long, dropIds: List<Long>) {
    require(dropIds.isNotEmpty()) { "統合する作者が選ばれていません" }
    require(keepId !in dropIds) { "残す作者と消す作者が同じです" }
    require(keepId != UNKNOWN_ARTIST_ID && UNKNOWN_ARTIST_ID !in dropIds) {
        "「不明」は統合できません"
    }

    // ① バックアップ(トランザクションの外で。失敗したら例外のままここで終わる = 統合しない)
    autoBackupDatabase(context)

    // ② 1回のトランザクションで統合(途中で失敗したら、全部なかったことになる)
    db.withTransaction {
        val dao = db.artistDao()
        for (dropId in dropIds) {
            dao.moveCredits(keepId, dropId)   // クレジットを付け替え(主キーが重なるものは飛ばす = 1つにまとまる)
            dao.moveNames(keepId, dropId)     // 名義を付け替え(同じ名前は飛ばす)
            dao.deleteArtist(dropId)          // 消える作者を消す(飛ばされた残りは CASCADE で一緒に消える)
        }
    }
}