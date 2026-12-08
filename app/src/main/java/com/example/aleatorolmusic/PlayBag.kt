package com.example.aleatorolmusic
/*
保存した再生バッグの表 play_bag と、その読み書き(DAO)。DB version 15 で追加した。
仕様: docs/検索言語仕様.txt 第9節、docs/ライブラリモード仕様.txt 第3節。

ライブラリモード(LibraryScreen.kt)の一覧と編集画面が使う。
DB ファイルごとバックアップしているので、この表もバックアップ・復元の対象になる。
*/
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 保存した再生バッグ1つ。
 * @param id          自動採番(AUTOINCREMENT なので、消したバッグの番号は二度と使われない)
 * @param name        表示名。重複してよい。空でもよい
 * @param expression  式。書いたまま(改行も含む)
 * @param sortOrder   一覧での並び。小さいほど上。開発者が[↑][↓]で決める
 * @param checked     検査して正当だったか。true = 青いバッグ、false = 赤いバッグ(未検査かエラー)
 * @param langVersion 保存したときの言語のバージョン(BAG_LANG_VERSION)
 * @param createdAt   作成日時(ミリ秒)
 * @param updatedAt   更新日時(ミリ秒)
 */
@Entity(tableName = "play_bag")
data class PlayBag(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val expression: String,
    val sortOrder: Long,
    val checked: Boolean,
    val langVersion: Int,
    val createdAt: Long,
    val updatedAt: Long
)

@Dao
interface PlayBagDao {
    /** 全部を一覧の順に。中身が変わるたびに新しい一覧が流れてくる(画面は勝手に描き直される) */
    @Query("SELECT * FROM play_bag ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<PlayBag>>

    /** 全部を一覧の順に(1回だけ読む。並べ替えで使う) */
    @Query("SELECT * FROM play_bag ORDER BY sortOrder, id")
    suspend fun all(): List<PlayBag>

    @Query("SELECT * FROM play_bag WHERE id = :id")
    suspend fun get(id: Long): PlayBag?

    /** 今の一番下の sortOrder。1つも無ければ -1 */
    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM play_bag")
    suspend fun maxSortOrder(): Long

    /** 追加して、付いた id を返す */
    @Insert
    suspend fun insert(bag: PlayBag): Long

    @Update
    suspend fun update(bag: PlayBag)

    @Query("DELETE FROM play_bag WHERE id = :id")
    suspend fun delete(id: Long)

    /** sortOrder が order より大きいものを、1つずつ下へずらす(複製を元のすぐ下に入れるため) */
    @Query("UPDATE play_bag SET sortOrder = sortOrder + 1 WHERE sortOrder > :order")
    suspend fun shiftDownBelow(order: Long)

    @Query("UPDATE play_bag SET sortOrder = :order WHERE id = :id")
    suspend fun setSortOrder(id: Long, order: Long)
}
