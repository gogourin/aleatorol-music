package com.example.aleatorolmusic
/*
FileNameParserの結果をDBに書き込む。
作者・コンテンツの重複を避け、
A〜Dのプリセット（曲度と所属の仕方）を当てはめる
(名前の正規化 normalizeName は NameNormalize.kt に移動した)
*/
import androidx.room.withTransaction

data class ImportPreset(
    val songness: Int?,
    val relationFor: (contentCount: Int) -> String
)

val presetA = ImportPreset(3) { n -> if (n == 1) "ゲームに収録" else "ゲームに収録(要確認)" }
val presetB = ImportPreset(3) { "ゲーム以外" }
val presetC = ImportPreset(0) { "不明" }
val presetD = ImportPreset(null) { "不明" }

data class ImportResult(
    val added: Int,
    val duplicate: Int,
    val notAudio: Int,
    val skippedCheck: List<String>,
    val newArtists: Int,
    val newContents: Int
)

suspend fun importSongs(db: AppDatabase, fileNames: List<String>, preset: ImportPreset): ImportResult {
    val songDao = db.songDao()
    val artistDao = db.artistDao()
    val contentDao = db.contentDao()
    var added = 0
    var dup = 0
    var notAudio = 0
    var newArtists = 0
    var newContents = 0
    val skipped = mutableListOf<String>()
    val artistCache = HashMap<String, Long>()
    val contentCache = HashMap<String, Long>()

    db.withTransaction {
            suspend fun artistIdFor(rawName: String): Long {
            // 空欄(空文字・空白だけ・見えない文字だけ)は「不明」にする
            val name = if (isBlankName(rawName)) UNKNOWN_ARTIST_NAME else rawName
            val norm = normalizeName(name)
            artistCache[norm]?.let { return it }
            val id = if (norm == normalizeName(UNKNOWN_ARTIST_NAME)) {
                // 「不明」(空欄、または名前が「不明」)は、常に ID 0 の作者にまとめる
                artistDao.ensureUnknownArtist()
                UNKNOWN_ARTIST_ID
            } else {
                artistDao.findByNorm(norm) ?: run {
                    val newId = artistDao.insertArtist(Artist())
                    artistDao.insertName(ArtistName(newId, name, norm))
                    newArtists++
                    newId
                }
            }
            artistCache[norm] = id
            return id
        }
        
        suspend fun contentIdFor(name: String): Long {
            val norm = normalizeName(name)
            contentCache[norm]?.let { return it }
            val id = contentDao.findByNorm(norm) ?: run {
                val newId = contentDao.insertContent(Content())
                // 新しいコンテンツの最初の名前は、そのまま標準表記にする
                contentDao.insertName(ContentName(newId, name, norm, isPrimary = true))
                newContents++
                newId
            }
            contentCache[norm] = id
            return id
        }

        for (name in fileNames) {
            if (knownExt.none { name.endsWith(it, ignoreCase = true) }) { notAudio++; continue }
            val p = parseFileName(name)
            if (p.needsCheck) { skipped += name; continue }

            val songId = songDao.insert(
                Song(
                    title = p.title,
                    displayAuthor = p.displayAuthor,
                    isCover = p.isCover,
                    songness = preset.songness,
                    rawFileName = name
                )
            )
            if (songId == -1L) { dup++; continue }

            for (a in p.authors) {
                artistDao.insertCredit(SongCredit(songId, artistIdFor(a.name), a.role))
            }

            val relation = preset.relationFor(p.contents.size)
            for (c in p.contents) {
                contentDao.insertSongContent(SongContent(songId, contentIdFor(c), relation))
            }
            added++
        }
    }
    return ImportResult(added, dup, notAudio, skipped, newArtists, newContents)
}
