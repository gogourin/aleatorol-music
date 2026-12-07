package com.example.aleatorolmusic
/*
「曲IDと別名」「曲IDとメモ」「曲IDと歌詞」
(およびそれらに書き込みをするやつ)
*/
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Entity(
    tableName = "song_alias",
    primaryKeys = ["songId", "alias"],
    foreignKeys = [ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE)]
)
data class SongAlias(val songId: Long, val alias: String)

@Entity(
    tableName = "song_memo",
    primaryKeys = ["songId", "memo"],
    foreignKeys = [ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE)]
)
data class SongMemo(val songId: Long, val memo: String)

// 1曲につき最大1行（行がなければ歌詞なし）
@Entity(
    tableName = "song_lyrics",
    primaryKeys = ["songId"],
    foreignKeys = [ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE)]
)
data class SongLyrics(val songId: Long, val lyrics: String)


//以下書き込みとかのやつ
@Dao
interface SongExtraDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAlias(a: SongAlias)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemo(m: SongMemo)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setLyrics(l: SongLyrics)
    
    // 曲名の別名(曲の修正画面用)。保存のときは、全部消してから入れ直す
    @Query("SELECT alias FROM song_alias WHERE songId = :songId ORDER BY alias")
    suspend fun aliasesOf(songId: Long): List<String>

    @Query("DELETE FROM song_alias WHERE songId = :songId")
    suspend fun deleteAliasesOf(songId: Long)

    // メモ(曲の修正画面用)。並べ替えはアプリ側(memosToText)で行う。保存のときは、全部消してから入れ直す
    @Query("SELECT memo FROM song_memo WHERE songId = :songId")
    suspend fun memosOf(songId: Long): List<String>

    @Query("DELETE FROM song_memo WHERE songId = :songId")
    suspend fun deleteMemosOf(songId: Long)

    // 歌詞の本文(行が無ければ null)と、その削除
    @Query("SELECT lyrics FROM song_lyrics WHERE songId = :songId")
    suspend fun getLyrics(songId: Long): String?

    @Query("DELETE FROM song_lyrics WHERE songId = :songId")
    suspend fun deleteLyrics(songId: Long)

    @Query("SELECT COUNT(*) FROM song WHERE lyricsStatus IS NULL")
    suspend fun countLyricsUnchecked(): Int
}