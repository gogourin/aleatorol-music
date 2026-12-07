package com.example.aleatorolmusic
/*
コンテンツの統合を「実行する」部分(作者側の ArtistMergeRun.kt のコンテンツ版)。
確認ダイアログは、作者と共通の MergeConfirmDialog(MergeRequest の isContent = true)。

ルール:
・IDの小さいほうを残す
・名前は全部、残る側に移る。標準表記は、残る側のものを守る
  (消える側の標準表記は外し、標準が2つにならないようにする)
・同じ曲に、両方が同じ所属の仕方で付いていた場合は、1つにまとまる
・消える側の子は、残る側の子になる
・親子関係にあるコンテンツどうし(祖先と子孫)は統合できない。循環になるため。
  先に親の設定を外してから統合する
・統合の前に自動バックアップを書き出す。失敗したら統合しない。取り消せない
*/
import android.content.Context
import androidx.room.withTransaction

// ダイアログに出す情報を読む(ids の順に返す)。MergeArtistInfo を流用(names = 名前の一覧)
suspend fun loadContentMergeInfo(db: AppDatabase, ids: List<Long>): List<MergeArtistInfo> {
    val dao = db.contentDao()
    val index = loadContentIndex(db)
    return ids.map { id ->
        MergeArtistInfo(
            artistId = id,
            names = index.namesOf(id),
            songCount = index.songCountOf(id),
            sampleTitles = dao.sampleTitlesOfContent(id, 5)
        )
    }
}

// 統合する。IOスレッドから呼ぶこと。失敗したら例外を投げる(その場合、DBは変わっていない)
suspend fun runContentMerge(context: Context, db: AppDatabase, keepId: Long, dropIds: List<Long>) {
    require(dropIds.isNotEmpty()) { "統合するコンテンツが選ばれていません" }
    require(keepId !in dropIds) { "残すコンテンツと消すコンテンツが同じです" }

    // 親子関係にあるものは統合できない(バックアップの前に調べる)
    val index = loadContentIndex(db)
    for (d in dropIds) {
        if (d in index.ancestorsOf(keepId) || keepId in index.ancestorsOf(d)) {
            error("親子関係にあるコンテンツは統合できません。先に、親コンテンツの設定を外してください")
        }
    }

    // ① バックアップ(失敗したらここで終わる = 統合しない)
    autoBackupDatabase(context)

    // ② 1回のトランザクションで統合
    db.withTransaction {
        val dao = db.contentDao()
        for (dropId in dropIds) {
            dao.moveSongContents(keepId, dropId)   // 所属を付け替え(重なるものは飛ばす = 1つにまとまる)
            dao.demoteNames(dropId)                // 消える側の標準表記を外す
            dao.moveContentNames(keepId, dropId)   // 名前を付け替え
            dao.reparentChildren(keepId, dropId)   // 消える側の子を、残る側の子にする
            dao.deleteContent(dropId)              // 消える側を消す(残りは CASCADE で一緒に消える)
        }
        // 残る側に標準表記が無ければ、名前順で最初のものを標準にする
        if (dao.primaryCount(keepId) == 0) {
            dao.firstNameOf(keepId)?.let { dao.setPrimaryName(keepId, it) }
        }
    }
}
