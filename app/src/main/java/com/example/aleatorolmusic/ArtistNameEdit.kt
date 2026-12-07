package com.example.aleatorolmusic
/*
作者の「名義の編集」を実行する部分(名義の追加と削除)。画面は SongEditAuthors.kt の NameEditDialog。
作者IDも曲のクレジットも変わらない(その作者の全曲に、名義の変更が効く)。
ルール:
・名義は最低1つ残す
・「不明」(ID 0)の名義は編集できない。「不明」という名義も、他の作者には付けられない
・空欄の名義は追加できない
・追加する名義が、すでに残る名義と normName で同じなら、追加しない
・実行前に自動バックアップを書く。失敗したら何も変えない。取り消せない
*/
import android.content.Context
import androidx.room.withTransaction

suspend fun runArtistNameEdit(
    context: Context,
    db: AppDatabase,
    artistId: Long,
    removeNames: List<String>,
    addNames: List<String>
) {
    require(artistId != UNKNOWN_ARTIST_ID) { "「不明」の名義は編集できません" }
    val unknownNorm = normalizeName(UNKNOWN_ARTIST_NAME)
    val adds = addNames.filter { !isBlankName(it) }.map { it.trim() }
    require(adds.none { normalizeName(it) == unknownNorm }) { "「不明」は名義に使えません" }

    // ① バックアップ(失敗したらここで終わる)
    autoBackupDatabase(context)

    // ② 1回のトランザクションで変更
    db.withTransaction {
        val dao = db.artistDao()
        val existing = dao.namesOfArtists(listOf(artistId))
        val remaining = existing.filter { it.name !in removeNames }
        val remainingNorms = remaining.map { it.normName }.toMutableSet()
        val toAdd = adds.filter { remainingNorms.add(normalizeName(it)) }
        if (remaining.isEmpty() && toAdd.isEmpty()) {
            throw IllegalStateException("名義が1つも残りません")
        }
        for (n in removeNames) dao.deleteName(artistId, n)
        for (n in toAdd) dao.insertName(ArtistName(artistId, n, normalizeName(n)))
    }
}
