package com.example.aleatorolmusic
/*
曲の追加、曲の一覧の読み出し
*/
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import androidx.room.OnConflictStrategy
import androidx.room.Update

data class RoleName(val role: String, val name: String?)


@Dao
interface SongDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(song: Song): Long

    @Query("SELECT * FROM song ORDER BY id")
    fun observeAll(): Flow<List<Song>>
    
    @Update
    suspend fun update(song: Song)

    // 1曲をIDで取る(曲の修正画面用)。無ければ null
    @Query("SELECT * FROM song WHERE id = :id")
    suspend fun getById(id: Long): Song?
    
    // 確認機能: 全曲のIDを、最終確認日が小さい順(同じなら id 順)で返す。0=未確認が先頭
    @Query("SELECT id FROM song ORDER BY lastCheckedAt ASC, id ASC")
    suspend fun idsByCheckedAt(): List<Long>

    // 確認機能: 指定したIDの曲をまとめて取る(順番は保証されない。呼ぶ側でIDをキーにして使う)
    @Query("SELECT * FROM song WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<Song>
    
    // 未確認を優先して、その中からランダムに1曲
    @Query("SELECT * FROM song ORDER BY (lastCheckedAt = 0) DESC, RANDOM() LIMIT 1")
    suspend fun pickForRecheck(): Song?

    @Query("SELECT COUNT(*) FROM song WHERE lastCheckedAt = 0")
    suspend fun uncheckedCount(): Int
    
    @Query(
        "SELECT c.role AS role, " +
        "(SELECT MIN(n.name) FROM artist_name n WHERE n.artistId = c.artistId) AS name " +
        "FROM song_credit c WHERE c.songId = :id"
    )
    suspend fun creditsOf(id: Long): List<RoleName>

    @Query(
        "SELECT sc.relation AS role, " +
        "(SELECT n.name FROM content_name n WHERE n.contentId = sc.contentId " +
        "ORDER BY n.isPrimary DESC, n.name LIMIT 1) AS name " +
        "FROM song_content sc WHERE sc.songId = :id"
    )
    suspend fun contentsOf(id: Long): List<RoleName>

    // 登録: 置き場にあるファイルのうち、DBに行があるものの判定用(孤児の回収に使う)
    @Query("SELECT filePath FROM song WHERE filePath IS NOT NULL")
    suspend fun allFilePaths(): List<String>

    // 重複の疑い(DuplicateCheck.kt)用: 曲名が names のどれかと、文字そのままで一致する曲のID
    @Query("SELECT id FROM song WHERE title IN (:names)")
    suspend fun idsWithTitleIn(names: List<String>): List<Long>

    // 同じく、曲の別名が names のどれかと一致する曲のID
    @Query("SELECT songId FROM song_alias WHERE alias IN (:names)")
    suspend fun idsWithAliasIn(names: List<String>): List<Long>
}
