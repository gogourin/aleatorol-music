package com.example.aleatorolmusic
/*
曲の修正画面の保存。
「保存を押したとき、全部まとめて1回で反映」するので、1回のトランザクションで書く。
song 表の1行 + 作者(クレジットと名義)を、同じ withTransaction の中で書く。
コンテンツ・歌詞などを編集可能にしたら、ここに書き足す
*/
import androidx.room.withTransaction
import kotlin.math.roundToLong

// form の内容を DB に保存する。失敗したら例外を投げる(画面側で catch して表示する)。
// confidence: 確度 0〜1(DBには保存しない。lastCheckedAt の計算にだけ使う)
//
// 保存の直前に DB から最新の1曲を読み直し、その上に form の値を重ねる。
// 画面を開いたあとに DB 側(好感度など)が変わっていても、それを巻き戻さないため
suspend fun saveSong(
    db: AppDatabase,
    songId: Long,
    form: SongForm,
    confidence: Double,
    nowMillis: Long
) {
    db.withTransaction {
        val songDao = db.songDao()
        val cur = songDao.getById(songId)
            ?: throw IllegalStateException("曲が見つかりません(ID $songId)")

        // lastCheckedAt = max( round(確認時刻ミリ秒 × 確度), 確認前の lastCheckedAt )
        val c = confidence.coerceIn(0.0, 1.0)
        val newChecked = maxOf((nowMillis * c).roundToLong(), cur.lastCheckedAt)

        val lyrics = form.lyricsSave()   // 歌詞の状態・参照先・本文を、規則に沿って決める(SongEditExtra.kt)
        songDao.update(
            cur.copy(
                // 空白だけの曲名・表示作者は、DBの規則(空欄は "")に合わせて "" にする
                title = if (form.title.isBlank()) "" else form.title,
                displayAuthor = if (form.displayAuthor.isBlank()) "" else form.displayAuthor,
                isCover = form.isCover,
                songness = form.songness,
                lyricsStatus = lyrics.status,
                lyricsFromSongId = lyrics.fromSongId,
                bpm = form.bpm.valueForSave(),
                minBpm = form.minBpm.valueForSave(),
                maxBpm = form.maxBpm.valueForSave(),
                volumeChoice = form.volumeChoice,   // 音量の好み(次に選ばれたときから効く)
                lastCheckedAt = newChecked
            )
        )
        saveSongDetails(db, songId, form, lyrics.body)
    }
}

// 曲の1行(song 表)以外の保存: 歌詞の本文・メモ・作者・曲名の別名・コンテンツ。
// saveSong(既存の曲の保存)と、registerSong(新しい曲の登録。Registrar.kt)の両方から、
// 同じ withTransaction の中で呼ぶ。lyricsBody は SongForm.lyricsSave() が決めた本文
internal suspend fun saveSongDetails(db: AppDatabase, songId: Long, form: SongForm, lyricsBody: String?) {
    saveLyricsBody(db, songId, lyricsBody)
    saveMemos(db, songId, form.memoText)
    saveAuthors(db, songId, form.authors)
    saveAliases(db, songId, form)
    saveContents(db, songId, form.contents)
}

// コンテンツ: この曲の所属を一度全部消し、有効な行から作り直す(作者のクレジットと同じ作り)。
// ・コンテンツの入力が無い行(関連性だけ選んでいる行など)は登録しない
// ・同じコンテンツ・同じ関連性が複数の行にあっても、1つにまとまる(insertSongContent は重複を無視する)
// ・所属が無くなったコンテンツそのものは、DBに残す
private suspend fun saveContents(db: AppDatabase, songId: Long, rows: List<AuthorRow>) {
    val dao = db.contentDao()
    dao.deleteSongContentsOf(songId)
    for (row in rows) {
        if (!row.hasContentInput()) continue
        val relations = row.roles.filterNotNull().distinct()
        if (relations.isEmpty()) continue   // 関連性が無い行は警告で止まるので、ここには来ない(念のため)
        val contentId = resolveContentId(dao, row)
        for (relation in relations) {
            dao.insertSongContent(SongContent(songId, contentId, relation))
        }
    }
}

// 行が指すコンテンツのIDを決める。新規作成さんなら作り、紐づけ済みなら新しい名前だけ足す。
// 名前は前後の空白を除いて保存し、normName が同じものは最初の1つだけ登録する。空欄の名前は登録しない
private suspend fun resolveContentId(dao: ContentDao, row: AuthorRow): Long {
    val names = (listOf(row.name) + row.aliases).filter { !isBlankName(it) }.map { it.trim() }

    if (row.createNew) {
        if (names.isEmpty()) throw IllegalStateException("コンテンツ名がありません")
        // 画面で親を選んでいたら、新しいコンテンツと一緒に設定する。
        // 選んだあとに、その親が(別の画面での統合などで)消えていたら、親なしで作る
        val parentId = row.newParentId?.takeIf { dao.contentExists(it) }
        val id = dao.insertContent(Content(parentId = parentId))
        val seen = HashSet<String>()
        var first = true
        for (n in names) {
            val norm = normalizeName(n)
            if (!seen.add(norm)) continue
            // 新しいコンテンツの最初の名前は、標準表記にする
            dao.insertName(ContentName(id, n, norm, isPrimary = first))
            first = false
        }
        return id
    }

    val id = row.artistId ?: throw IllegalStateException("コンテンツが紐づいていません")
    val seen = dao.namesOfContents(listOf(id)).map { it.normName }.toMutableSet()
    for (n in names) {
        val norm = normalizeName(n)
        if (seen.add(norm)) dao.insertName(ContentName(id, n, norm, isPrimary = false))
    }
    return id
}

// 曲名の別名: この曲の別名を一度全部消し、有効なものだけ入れ直す。
// 空欄・曲名と同じ(正規化して比べる)・別名どうしの重複は、何も出さずに1つにまとめる
private suspend fun saveAliases(db: AppDatabase, songId: Long, form: SongForm) {
    val dao = db.songExtraDao()
    dao.deleteAliasesOf(songId)
    val seen = HashSet<String>()
    if (!form.title.isBlank()) seen.add(normalizeName(form.title))
    for (a in form.aliases) {
        if (isBlankName(a)) continue
        if (seen.add(normalizeName(a))) dao.insertAlias(SongAlias(songId, a.trim()))
    }
}

// この曲のクレジットを一度全部消し、有効な行から作り直す。
// 同じ作者が複数の行にいても、同じ(作者, 役割)は1つにまとまる(insertCredit は重複を無視する)。
// クレジットが無くなった作者そのものは、DBに残す(整理は統合などの別機能)
private suspend fun saveAuthors(db: AppDatabase, songId: Long, rows: List<AuthorRow>) {
    val dao = db.artistDao()
    dao.deleteCreditsOf(songId)
    for (row in rows) {
        if (row.isBlankRow()) continue
        val roles = row.roles.filterNotNull().distinct()
        val artistId = resolveArtistId(dao, row)
        for (role in roles) {
            dao.insertCredit(SongCredit(songId, artistId, role))
        }
    }
}

// 行が指す作者のIDを決める。新規作成さんなら作者を作り、紐づけ済みなら新しい名義だけ足す
private suspend fun resolveArtistId(dao: ArtistDao, row: AuthorRow): Long {
    val authorBlank = isBlankName(row.name)
    val aliasNames = row.aliases.filter { !isBlankName(it) }

    if (row.createNew) {
        // 新規作成さんで作者欄が「不明」なら、作者は作らずに ID 0 にする
        if (row.resolvesToUnknown()) {
            dao.ensureUnknownArtist()
            return UNKNOWN_ARTIST_ID
        }
        val id = dao.insertArtist(Artist())
        // 作者欄が空なら、空欄の名義("")も登録する(別名義が必須。判定は SongEditCheck.kt)
        registerNames(dao, id, listOf(if (authorBlank) "" else row.name) + aliasNames)
        return id
    }

    val id = row.artistId ?: throw IllegalStateException("作者が紐づいていません")
    if (id == UNKNOWN_ARTIST_ID) {
        dao.ensureUnknownArtist()
        return id // 「不明」には名義を足さない
    }
    // 紐づけ済みの作者: すでにある名義(normName が同じもの)は足さない。空欄の名義も足さない
    val have = dao.namesOfArtists(listOf(id)).map { it.normName }.toMutableSet()
    have.add("")
    registerNames(dao, id, (if (authorBlank) emptyList() else listOf(row.name)) + aliasNames, have)
    return id
}

// 名義を登録する。normName が同じものは最初の1つだけ(表記揺れの重複を防ぐ)。
// 名前の前後の空白は除いて保存する。空欄(広義)の名義は name も "" にそろえる
internal suspend fun registerNames(
    dao: ArtistDao,
    artistId: Long,
    names: List<String>,
    alreadyHave: Set<String> = emptySet()
) {
    val seen = alreadyHave.toMutableSet()
    for (n in names) {
        val norm = normalizeName(n)
        if (!seen.add(norm)) continue
        dao.insertName(ArtistName(artistId, if (norm.isEmpty()) "" else n.trim(), norm))
    }
}
