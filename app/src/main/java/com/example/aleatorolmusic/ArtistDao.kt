package com.example.aleatorolmusic
/*
作者・名義・クレジットの追加と検索。
件数の確認、曲数の多い作者、統合候補のための読み出し。
曲の修正画面(作者行)のための読み書きもここ
*/
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class CreditRow(val title: String, val role: String, val name: String?)
data class NameCount(val name: String, val cnt: Int)
// 作者IDごとの曲数など「IDと数」の組(Room の列名 id, cnt と対応)
data class IdCount(val id: Long, val cnt: Int)

@Dao
interface ArtistDao {
    @Insert
    suspend fun insertArtist(a: Artist): Long

    // ID 0 の作者の行を作る(あれば何もしない)。@Insert では 0 が採番に回るので SQL で書く
    @Query("INSERT OR IGNORE INTO artist(id) VALUES (0)")
    suspend fun ensureUnknownArtistRow()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertName(n: ArtistName)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCredit(c: SongCredit)

    @Query("SELECT artistId FROM artist_name WHERE normName = :norm LIMIT 1")
    suspend fun findByNorm(norm: String): Long?

    // この normName の名義を持つ作者を全部(一括取り込みの自動の紐づけ用。2人以上なら「迷う」)
    @Query("SELECT DISTINCT artistId FROM artist_name WHERE normName = :norm ORDER BY artistId")
    suspend fun idsByNorm(norm: String): List<Long>

    // その作者が今もあるか(一括取り込みの「追加の作者」が、統合などで消えていないかの確認)
    @Query("SELECT EXISTS(SELECT 1 FROM artist WHERE id = :id)")
    suspend fun artistExists(id: Long): Boolean

    @Query("SELECT COUNT(*) FROM song")
    suspend fun songCount(): Int

    @Query("SELECT COUNT(*) FROM artist")
    suspend fun artistCount(): Int

    @Query(
        "SELECT s.title AS title, c.role AS role, " +
        "(SELECT MIN(n.name) FROM artist_name n WHERE n.artistId = c.artistId) AS name " +
        "FROM song s JOIN song_credit c ON c.songId = s.id ORDER BY s.id LIMIT 30"
    )
    suspend fun sampleCredits(): List<CreditRow>

    // 曲数の多い作者（重複して別人にならないか、名義がまとまりすぎていないかの確認用）
    @Query(
        "SELECT MIN(n.name) AS name, COUNT(*) AS cnt " +
        "FROM song_credit c JOIN artist_name n ON n.artistId = c.artistId " +
        "GROUP BY c.artistId ORDER BY cnt DESC LIMIT 30"
    )
    suspend fun topArtists(): List<NameCount>

    // 複数人の可能性がある名義（&、feat.、×、カンマなどを含む）
    @Query(
        "SELECT name AS name, 1 AS cnt FROM artist_name " +
        "WHERE name LIKE '%&%' OR name LIKE '%feat%' OR name LIKE '%×%' " +
        "OR name LIKE '%、%' OR name LIKE '%,%' OR name LIKE '% vs %' " +
        "ORDER BY name LIMIT 100"
    )
    suspend fun maybeMultiple(): List<NameCount>

    @Query("SELECT artistId, name, normName FROM artist_name")
    suspend fun allNames(): List<ArtistName>

    // ---- 曲の修正画面(作者行)用 ----

    // 1曲のクレジット(作者ID・役割)を全部
    @Query("SELECT * FROM song_credit WHERE songId = :songId")
    suspend fun creditsOfSong(songId: Long): List<SongCredit>

    // 指定した作者たちの名義を全部
    @Query("SELECT * FROM artist_name WHERE artistId IN (:ids)")
    suspend fun namesOfArtists(ids: List<Long>): List<ArtistName>

    // 作者IDごとの曲数(同じ曲に複数の役割で関わっていても1曲と数える)
    @Query("SELECT artistId AS id, COUNT(DISTINCT songId) AS cnt FROM song_credit GROUP BY artistId")
    suspend fun songCountsByArtist(): List<IdCount>

    // 1人の作者の、全曲のクレジット(作者の分割用)
    @Query("SELECT * FROM song_credit WHERE artistId = :artistId")
    suspend fun creditsOfArtist(artistId: Long): List<SongCredit>

    // 1曲のクレジットを全部消す(保存のとき、消してから作り直す)
    @Query("DELETE FROM song_credit WHERE songId = :songId")
    suspend fun deleteCreditsOf(songId: Long)

    // DBで実際に使われている役割の一覧(役割の選択肢リストの補充用)
    @Query("SELECT DISTINCT role FROM song_credit")
    suspend fun distinctRoles(): List<String>

    // ---- 作者の統合・名義の確認用 ----

    // 統合: drop 側の名義・クレジットを keep 側へ移す。
    // 「OR IGNORE」は、移したあとに主キーがぶつかるもの(同じ名義、同じ曲の同じ役割)を
    // 移さずに残す、という意味。残ったものは、drop の作者を消すときに一緒に消える
    @Query("UPDATE OR IGNORE artist_name SET artistId = :keep WHERE artistId = :drop")
    suspend fun moveNames(keep: Long, drop: Long)

    @Query("UPDATE OR IGNORE song_credit SET artistId = :keep WHERE artistId = :drop")
    suspend fun moveCredits(keep: Long, drop: Long)

    // 名義を1つ消す(名義の編集用)
    @Query("DELETE FROM artist_name WHERE artistId = :artistId AND name = :name")
    suspend fun deleteName(artistId: Long, name: String)

    // 作者を消す(その作者の名義・クレジットも、外部キーの CASCADE で一緒に消える)
    @Query("DELETE FROM artist WHERE id = :id")
    suspend fun deleteArtist(id: Long)

    // その作者の曲名の例(統合ダイアログの表示用)
    @Query(
        "SELECT s.title FROM song s " +
        "WHERE s.id IN (SELECT songId FROM song_credit WHERE artistId = :artistId) " +
        "ORDER BY s.id LIMIT :limit"
    )
    suspend fun sampleTitlesOf(artistId: Long, limit: Int): List<String>

    // 指定した normName を持つ名義を全部(別の作者にも登録されていないかの確認用)
    @Query("SELECT * FROM artist_name WHERE normName IN (:norms)")
    suspend fun namesByNorms(norms: List<String>): List<ArtistName>
}
