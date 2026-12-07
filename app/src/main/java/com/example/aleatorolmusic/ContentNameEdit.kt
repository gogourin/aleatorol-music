package com.example.aleatorolmusic
/*
コンテンツの「名前(表記)」を直す部分。画面は SongEditAuthors.kt の NameEditDialog(作者と共通)と、
SongEditContents.kt の ContentSettingsDialog。
・runContentNameEdit    : 誤った表記の削除(作者側の ArtistNameEdit.kt のコンテンツ版)
・setContentPrimaryName : 標準表記の切り替え。まだ登録していない名前(入力中の表記揺れ)も選べる
*/
import android.content.Context
import androidx.room.withTransaction

// 誤った表記を消す。追加する表記(addNames)は、削除と一緒に登録する。
// ルール:
// ・表記は最低1つ残す
// ・空欄の表記は追加できない。追加する表記が、残る表記と normName で同じなら、追加しない
// ・消した結果、標準表記が無くなったら、追加した表記の最初のものを標準にする
//   (追加が無ければ、残った表記の名前順で最初のものを標準にする)
// ・実行前に自動バックアップを書く。失敗したら何も変えない。取り消せない
suspend fun runContentNameEdit(
    context: Context,
    db: AppDatabase,
    contentId: Long,
    removeNames: List<String>,
    addNames: List<String>
) {
    val adds = addNames.filter { !isBlankName(it) }.map { it.trim() }

    // ① バックアップ(失敗したらここで終わる)
    autoBackupDatabase(context)

    // ② 1回のトランザクションで変更
    db.withTransaction {
        val dao = db.contentDao()
        val existing = dao.namesOfContents(listOf(contentId))
        val remaining = existing.filter { it.name !in removeNames }
        val remainingNorms = remaining.map { it.normName }.toMutableSet()
        val toAdd = adds.filter { remainingNorms.add(normalizeName(it)) }
        if (remaining.isEmpty() && toAdd.isEmpty()) {
            throw IllegalStateException("表記が1つも残りません")
        }
        for (n in removeNames) dao.deleteContentName(contentId, n)
        for (n in toAdd) dao.insertName(ContentName(contentId, n, normalizeName(n), isPrimary = false))
        // 標準表記が無くなっていたら選び直す
        if (dao.primaryCount(contentId) == 0) {
            val chosen = toAdd.firstOrNull() ?: dao.firstNameOf(contentId)
            if (chosen != null) dao.setPrimaryName(contentId, chosen)
        }
    }
}

// 標準表記を name に切り替える。name がまだ登録されていない名前なら、先に登録する
// (normName が同じ名前がすでにあるなら、その名前を標準にする)。1回のトランザクションで行う
suspend fun setContentPrimaryName(db: AppDatabase, contentId: Long, name: String) {
    require(!isBlankName(name)) { "空欄の名前は標準表記にできません" }
    db.withTransaction {
        val dao = db.contentDao()
        val norm = normalizeName(name)
        val same = dao.namesOfContents(listOf(contentId)).firstOrNull { it.normName == norm }
        val target = same?.name ?: name.trim()
        if (same == null) dao.insertName(ContentName(contentId, target, norm, isPrimary = false))
        dao.setPrimaryName(contentId, target)
    }
}
