package com.example.aleatorolmusic
/*
作者に関する3つの表。
作者そのもの（ID発行元）、作者の名義、
「どの曲にどの作者が、どの役割で関わるか」
*/
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "artist")
data class Artist(@PrimaryKey(autoGenerate = true) val id: Long = 0)

@Entity(
    tableName = "artist_name",
    primaryKeys = ["artistId", "name"],
    foreignKeys = [ForeignKey(Artist::class, ["id"], ["artistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("normName")]
)
data class ArtistName(val artistId: Long, val name: String, val normName: String)

@Entity(
    tableName = "song_credit",
    primaryKeys = ["songId", "artistId", "role"],
    foreignKeys = [
        ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Artist::class, ["id"], ["artistId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("artistId")]
)
data class SongCredit(val songId: Long, val artistId: Long, val role: String)

// 「不明」の作者は ID を 0 に固定する。
// Room の autoGenerate は id=0 を「未指定」と扱うので、この行は SQL で直接作る
// (ArtistDao.ensureUnknownArtistRow)。insertArtist(Artist(id = 0)) では作れない
const val UNKNOWN_ARTIST_ID = 0L
const val UNKNOWN_ARTIST_NAME = "不明"

// 「不明」の作者(ID 0)と、その名義を確実に作る。すでにあれば何もしない
suspend fun ArtistDao.ensureUnknownArtist() {
    ensureUnknownArtistRow()
    insertName(
        ArtistName(
            UNKNOWN_ARTIST_ID,
            UNKNOWN_ARTIST_NAME,
            normalizeName(UNKNOWN_ARTIST_NAME)
        )
    )
}