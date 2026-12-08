package com.example.aleatorolmusic
/*
コンテンツ・名前・所属の追加と検索。
標準表記(isPrimary)と親コンテンツ(parentId)の読み書きもここ
*/
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

// コンテンツのIDと親のID(親なしは null)の組
data class ContentParent(val id: Long, val parentId: Long?)

@Dao
interface ContentDao {
    @Insert
    suspend fun insertContent(c: Content): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertName(n: ContentName)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongContent(sc: SongContent)

    @Query("SELECT contentId FROM content_name WHERE normName = :norm LIMIT 1")
    suspend fun findByNorm(norm: String): Long?

    // この normName の名前を持つコンテンツを全部(一括取り込みの自動の紐づけ用。2つ以上なら「迷う」)
    @Query("SELECT DISTINCT contentId FROM content_name WHERE normName = :norm ORDER BY contentId")
    suspend fun idsByNorm(norm: String): List<Long>

    @Query("SELECT COUNT(*) FROM content")
    suspend fun contentCount(): Int

    // 標準表記を name に切り替える。1文で「name だけ 1、他は 0」にするので途中状態が残らない
    // (name はそのコンテンツの既存の名前から選ぶこと。無い名前を渡すと標準が空になる)
    @Query(
        "UPDATE content_name SET isPrimary = CASE WHEN name = :name THEN 1 ELSE 0 END " +
        "WHERE contentId = :contentId"
    )
    suspend fun setPrimaryName(contentId: Long, name: String)

    // 表示用の名前。標準表記があればそれ、なければ名前順で最初のもの
    @Query(
        "SELECT name FROM content_name WHERE contentId = :contentId " +
        "ORDER BY isPrimary DESC, name LIMIT 1"
    )
    suspend fun displayName(contentId: Long): String?

    // そのIDのコンテンツがあるか(新規作成さんの親を、保存のときに確かめる)
    @Query("SELECT EXISTS(SELECT 1 FROM content WHERE id = :id)")
    suspend fun contentExists(id: Long): Boolean

    // 親コンテンツを設定する(null で親なしに戻す)。循環の防止は呼び出し側(画面)でやる
    @Query("UPDATE content SET parentId = :parentId WHERE id = :contentId")
    suspend fun setParent(contentId: Long, parentId: Long?)

    // ---- 曲の修正画面(コンテンツ行)用 ----

    // 1曲の所属(コンテンツID・所属の仕方)を全部
    @Query("SELECT * FROM song_content WHERE songId = :songId")
    suspend fun linksOfSong(songId: Long): List<SongContent>

    // 全コンテンツの名前(索引 ContentIndex を作るのに使う)
    @Query("SELECT * FROM content_name")
    suspend fun allContentNames(): List<ContentName>

    @Query("SELECT * FROM content_name WHERE contentId IN (:ids)")
    suspend fun namesOfContents(ids: List<Long>): List<ContentName>

    // コンテンツIDごとの曲数
    @Query("SELECT contentId AS id, COUNT(DISTINCT songId) AS cnt FROM song_content GROUP BY contentId")
    suspend fun songCountsByContent(): List<IdCount>

    // 全コンテンツの親子関係
    @Query("SELECT id, parentId FROM content")
    suspend fun allParents(): List<ContentParent>

    // 1曲の所属を全部消す(保存のとき、消してから作り直す)
    @Query("DELETE FROM song_content WHERE songId = :songId")
    suspend fun deleteSongContentsOf(songId: Long)

    // DBで実際に使われている「所属の仕方」(選択肢リストの補充用)
    @Query("SELECT DISTINCT relation FROM song_content")
    suspend fun distinctRelations(): List<String>

    // ---- コンテンツの統合用(ContentMergeRun.kt が、1回のトランザクションの中で順に呼ぶ) ----
    // 所属の付け替え。主キーが重なるもの(同じ曲・同じ所属の仕方)は飛ばす = 1つにまとまる
    @Query("UPDATE OR IGNORE song_content SET contentId = :keep WHERE contentId = :drop")
    suspend fun moveSongContents(keep: Long, drop: Long)

    // 消える側の名前の「標準表記」を外す(残る側の標準表記を守り、標準が2つになるのを防ぐ)
    @Query("UPDATE content_name SET isPrimary = 0 WHERE contentId = :drop")
    suspend fun demoteNames(drop: Long)

    // 名前の付け替え。まったく同じ名前は飛ばす
    @Query("UPDATE OR IGNORE content_name SET contentId = :keep WHERE contentId = :drop")
    suspend fun moveContentNames(keep: Long, drop: Long)

    // 消える側の子を、残る側の子にする
    @Query("UPDATE content SET parentId = :keep WHERE parentId = :drop")
    suspend fun reparentChildren(keep: Long, drop: Long)

    // コンテンツを消す(飛ばされた残りの所属・名前は、外部キーの CASCADE で一緒に消える)
    @Query("DELETE FROM content WHERE id = :id")
    suspend fun deleteContent(id: Long)

    // 名前を1つ消す(表記の削除用)
    @Query("DELETE FROM content_name WHERE contentId = :contentId AND name = :name")
    suspend fun deleteContentName(contentId: Long, name: String)

    @Query("SELECT COUNT(*) FROM content_name WHERE contentId = :id AND isPrimary = 1")
    suspend fun primaryCount(id: Long): Int

    @Query("SELECT name FROM content_name WHERE contentId = :id ORDER BY name LIMIT 1")
    suspend fun firstNameOf(id: Long): String?

    // 統合の確認ダイアログに出す「曲名の例」
    @Query(
        "SELECT s.title FROM song s " +
        "WHERE s.id IN (SELECT songId FROM song_content WHERE contentId = :contentId) " +
        "ORDER BY s.id LIMIT :limit"
    )
    suspend fun sampleTitlesOfContent(contentId: Long, limit: Int): List<String>

    // 前に作った CreditRow を流用（role の列に「所属の仕方」が入る）
    @Query(
        "SELECT s.title AS title, sc.relation AS role, " +
        "(SELECT n.name FROM content_name n WHERE n.contentId = sc.contentId " +
        "ORDER BY n.isPrimary DESC, n.name LIMIT 1) AS name " +
        "FROM song s JOIN song_content sc ON sc.songId = s.id ORDER BY s.id LIMIT 30"
    )
    suspend fun sampleContents(): List<CreditRow>
}