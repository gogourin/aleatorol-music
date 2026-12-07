package com.example.aleatorolmusic
/*
重複しているかもしれない曲の検出。
条件(両方を満たす、ほかの曲):
  ① 作者の集合が完全に一致する(役割が違っても同じ作者なら一致。作者の数も同じ)
  ② 曲名または曲の別名が、ひとつ以上、文字そのままで一致する(曲名どうし・別名どうし・曲名と別名のどれでもよい)
修正画面で、曲名・別名・作者の行を書き換えるたびに調べて「注意」(無視できる)に出す。
新規登録でも、既存の曲の修正でも使う(修正のときは、自分自身は除く)。

調べ方: まず「曲名か別名が一致する曲」をSQLで集め(少ない)、その曲だけ作者の集合を比べる。
*/

// authorIds: この曲の作者のID(全員がDBの作者に紐づいているときだけ調べる。新規作成の作者がいれば呼ばない)
// names    : この曲の曲名と別名
// 戻り値   : 重複の疑いがある曲(IDの小さい順、最大5件)
suspend fun findLikelyDuplicates(
    db: AppDatabase,
    selfId: Long,
    authorIds: Set<Long>,
    names: Collection<String>
): List<Song> {
    if (authorIds.isEmpty()) return emptyList()
    val nameList = names.filter { it.isNotEmpty() }.distinct()
    if (nameList.isEmpty()) return emptyList()

    val songDao = db.songDao()
    val artistDao = db.artistDao()

    // ② 曲名か別名が一致する曲(SQLite の変数の数の上限に当たらないよう、400個ずつ)
    val candidates = LinkedHashSet<Long>()
    for (chunk in nameList.chunked(400)) {
        candidates += songDao.idsWithTitleIn(chunk)
        candidates += songDao.idsWithAliasIn(chunk)
    }
    candidates.remove(selfId)
    if (candidates.isEmpty()) return emptyList()

    // ① その中で、作者の集合が完全に一致するもの
    val matched = mutableListOf<Long>()
    for (id in candidates.sorted()) {
        val ids = artistDao.creditsOfSong(id).map { it.artistId }.toSet()
        if (ids == authorIds) {
            matched += id
            if (matched.size >= 5) break
        }
    }
    if (matched.isEmpty()) return emptyList()
    return songDao.getByIds(matched).sortedBy { it.id }
}
