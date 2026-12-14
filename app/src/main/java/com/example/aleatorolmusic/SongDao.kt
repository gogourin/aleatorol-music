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

// 再生(P1)用: 次に流す曲を決めるのに要る列だけ(NextSongPicker.kt)
data class PlayPick(val id: Long, val title: String, val filePath: String)

// 再生用: PlayPick に、音量を決めるのに要る列(VolumeLevel.kt の playbackGainDb)を足したもの
data class PlayPickLevel(
    val id: Long,
    val title: String,
    val filePath: String,
    val loudnessLufs: Double?,
    val trackPeak: Double?,
    val volumeChoice: Int
)

// 再生(P1)用: 画面に出す「いまの曲」の情報。取得するのは曲名とアツさだけ(docs/再生仕様.txt 第5節)
data class NowPlayingInfo(val title: String, val displayAuthor: String, val affinity: Double)


@Dao
interface SongDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(song: Song): Long

    @Query("SELECT * FROM song ORDER BY id")
    fun observeAll(): Flow<List<Song>>
    
    @Update
    suspend fun update(song: Song)

    // 再生(P1)の仮の選び方: ファイルのある曲から、完全にランダムに1曲。1曲も無ければ null。
    // ORDER BY RANDOM() は全曲を並べ替えるが、2万曲でも数ミリ秒程度(曲を変えるときに1回だけ呼ぶ)
    // 音量を決める列(loudnessLufs・trackPeak・volumeChoice)も一緒に読む
    @Query(
        "SELECT id, title, filePath, loudnessLufs, trackPeak, volumeChoice FROM song " +
            "WHERE filePath IS NOT NULL ORDER BY RANDOM() LIMIT 1"
    )
    suspend fun pickRandomPlayable(): PlayPickLevel?

    // デバッグ用(無音の件。原因が分かったら消す): ファイルのある曲を、ランダムに n 曲。
    // 「上げる曲と普通の曲を交互」のときに、この中から選ぶ(NextSongPicker.kt)
    @Query(
        "SELECT id, title, filePath, loudnessLufs, trackPeak, volumeChoice FROM song " +
            "WHERE filePath IS NOT NULL ORDER BY RANDOM() LIMIT :n"
    )
    suspend fun pickRandomPlayableMany(n: Int): List<PlayPickLevel>

    // まだ音量を測っていない曲(trackPeak が null)の全部(ID順)。LoudnessSurvey.kt が測る
    @Query("SELECT id, title, filePath FROM song WHERE filePath IS NOT NULL AND trackPeak IS NULL ORDER BY id")
    suspend fun unmeasuredPlayable(): List<PlayPick>

    // 測った音量を書く。lufs は無音に近くて測れなかったら null。peak は 1.0 が上限(無音なら 0)
    @Query("UPDATE song SET loudnessLufs = :lufs, trackPeak = :peak WHERE id = :id")
    suspend fun setLoudness(id: Long, lufs: Double?, peak: Double)

    // 全曲(All())から1曲の ID をランダムに(ファイルの場所が決まっている曲だけ)。無ければ null。
    // シャッフル再生の抽選で使う(NextSongPicker.kt。docs/通常モード仕様.txt 第5節)
    @Query("SELECT id FROM song WHERE filePath IS NOT NULL ORDER BY RANDOM() LIMIT 1")
    suspend fun pickRandomPlayableId(): Long?

    // ファイルの場所が決まっている曲の ID の全部。再生バッグの結果から、流せない曲を除くのに使う
    @Query("SELECT id FROM song WHERE filePath IS NOT NULL")
    suspend fun playableIds(): List<Long>

    // ファイルのある曲の全部(ID順)。音量の下調べ(LoudnessSurvey.kt)で、全曲を測るときに使う
    @Query("SELECT id, title, filePath FROM song WHERE filePath IS NOT NULL ORDER BY id")
    suspend fun allPlayable(): List<PlayPick>

    // 再生中の曲の、曲名・表示作者・アツさだけ(画面の一番上に出す)。無ければ null
    @Query("SELECT title, displayAuthor, affinity FROM song WHERE id = :id")
    suspend fun nowPlayingInfo(id: Long): NowPlayingInfo?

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
