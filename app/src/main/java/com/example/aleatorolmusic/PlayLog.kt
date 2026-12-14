package com.example.aleatorolmusic
/*
再生履歴の表 play_log と、その読み書き(DAO)と、アツさの書き込み(PlayLogRecorder)。DB version 17 で追加。
仕様: docs/アツさ仕様.txt

流れ(落ちても平気な仕組み):
 ① 曲が始まった   → 行を足す(result = NULL = 未決)。アツさには触らない。playCount を +1
 ② スキップ・完走 → 1つのトランザクションで「いまの DB のアツさを読む → b を当てて書く → 行を閉じる(result を入れる)」
 ③ 行方不明       → ②と同じやり方で、b = HOT_B_START_ONLY を当てて閉じる。
 ※ シャッフル以外の経路(route = OTHER。検索からの単曲再生)は、最後まで再生したときだけ b = HOT_B_OTHER_COMPLETE。
    スキップ・行方不明では、アツさを変えずに閉じる(2026-12-11 から)。
                     アプリが落ちて閉じられなかった行は、次にアプリのプロセスが再生を始めるとき(recoverPendingOnce)に閉じる。
アツさを「書く」と行を「閉じる」を必ず同じトランザクションで行うので、どの瞬間に落ちても、
「反映済みで閉じている」か「未反映で開いている」のどちらかになる(二重に足すこと・抜けることがない)。
手元にアツさを覚えておかないので、途中で別の経路(検索からの試聴など)の点が入っても、消えない。

書き込みは全部、1本だけのスレッド(writer)で順番に行う。「行を足す」より先に「閉じる」が走ることはない。
*/
import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/** 再生の経路(play_log.route) */
object PlayRoute {
    const val SHUFFLE = 0   // シャッフル再生(画面下の常駐部)
    const val OTHER = 1     // それ以外(検索モードからの単曲再生。SearchScreen.kt → PlaybackService.kt)
}

/** 再生の結果(play_log.result)。NULL = 未決(再生中、または落ちて閉じられていない) */
object PlayResult {
    const val LOST = 0          // 行方不明(シャッフル再生の破棄・冒頭への巻き戻し・アプリが落ちた)
    const val SKIP = 1          // スキップ
    const val COMPLETE = 2      // 完走
    const val START_ONLY = 3    // シャッフル以外の再生(開始ボーナスだけ)。2026-12-11 からは使わない(古い行に残るだけ)
    const val ERROR = 4         // 再生できなかった(アツさは変えない)
}

/**
 * 再生1回分の記録。
 * @param id          自動採番(AUTOINCREMENT)
 * @param songId      曲。曲を消すと、その曲の履歴も消える(CASCADE)
 * @param startedAt   再生を始めた時刻(ミリ秒)
 * @param route       経路(PlayRoute)
 * @param result      結果(PlayResult)。NULL = 未決
 * @param positionSec c: スキップしたときの再生位置(秒)。完走なら t と同じ。分からなければ NULL
 * @param durationSec t: そのとき再生の部品が知っていた曲の長さ(秒)。分からなければ NULL(計算では song.durationSec を使う)
 */
@Entity(
    tableName = "play_log",
    foreignKeys = [ForeignKey(
        entity = Song::class,
        parentColumns = ["id"],
        childColumns = ["songId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["songId"])]
)
data class PlayLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val startedAt: Long,
    val route: Int,
    val result: Int? = null,
    val positionSec: Double? = null,
    val durationSec: Double? = null
)

@Dao
interface PlayLogDao {
    @Insert
    suspend fun insert(log: PlayLog): Long

    @Query("SELECT * FROM play_log WHERE id = :id")
    suspend fun get(id: Long): PlayLog?

    /** 未決の行(落ちて閉じられなかった再生) */
    @Query("SELECT id FROM play_log WHERE result IS NULL ORDER BY id")
    suspend fun pendingIds(): List<Long>

    /** 行を閉じる(結果・c・t を入れる) */
    @Query("UPDATE play_log SET result = :result, positionSec = :positionSec, durationSec = :durationSec WHERE id = :id")
    suspend fun close(id: Long, result: Int, positionSec: Double?, durationSec: Double?)

    // ---- song 表の、アツさ・再生回数・長さ ----
    @Query("SELECT affinity FROM song WHERE id = :songId")
    suspend fun hotOf(songId: Long): Double?

    @Query("UPDATE song SET affinity = :hot WHERE id = :songId")
    suspend fun setHot(songId: Long, hot: Double)

    @Query("UPDATE song SET playCount = playCount + 1 WHERE id = :songId")
    suspend fun addPlayCount(songId: Long)

    @Query("SELECT durationSec FROM song WHERE id = :songId")
    suspend fun songDurationSec(songId: Long): Int?
}

/**
 * アツさが変わったときの記録(PlayLogRecorder.finish が返す。デバッグ用の通知に使う)。
 * @param songId 曲
 * @param result 終わり方(PlayResult)
 * @param b      当てた1回分の点数
 * @param before 変わる前のアツさ(a)
 * @param after  変わったあとのアツさ
 */
data class HotChange(val songId: Long, val result: Int, val b: Double, val before: Double, val after: Double)

/** 再生履歴とアツさの書き込み口。PlaybackService から使う */
object PlayLogRecorder {
    // 書き込み専用の1本のスレッド。ここに頼んだ処理は、頼んだ順に1つずつ行われる
    private val writer = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    // サービスが終わっても止めない(終わる瞬間の「行方不明で閉じる」を最後まで書くため)
    private val scope = CoroutineScope(SupervisorJob() + writer)

    // このプロセスで、未決の行の片づけを済ませたか(writer の中だけで読み書きする)
    private var recovered = false

    /** 書き込みを頼む(頼んだ順に行われる) */
    fun launch(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                // 履歴が書けなくても、再生は止めない
            }
        }
    }

    /**
     * このプロセスで1回だけ: 前に落ちて閉じられなかった行を、行方不明として閉じる。
     * 再生を始める前(PlaybackService.onCreate)に頼むので、いま流している曲の行を閉じてしまうことはない
     */
    fun recoverPendingOnce(context: Context) {
        val db = AppDatabase.get(context)
        launch {
            if (recovered) return@launch
            recovered = true
            for (id in db.playLogDao().pendingIds()) finish(db, id, PlayResult.LOST, null, null)
        }
    }

    /**
     * 再生の始まりを記録して、行の id を返す(writer の中で呼ぶ)。
     * どの経路も、終わり方が決まるまで開いておく(2026-12-11 から。以前はシャッフル以外はその場で閉じていた)
     */
    suspend fun start(db: AppDatabase, songId: Long, route: Int, nowMillis: Long): Long =
        db.withTransaction {
            val dao = db.playLogDao()
            val id = dao.insert(PlayLog(songId = songId, startedAt = nowMillis, route = route))
            dao.addPlayCount(songId)   // 再生開始で +1(完走でもう +1。count はその半分。検索言語仕様 count)
            id
        }

    /**
     * 行を閉じて、アツさに反映する(writer の中で呼ぶ)。もう閉じている行・無い行なら何もしない。
     * @param positionSec c(スキップの位置。完走なら t)
     * @param durationSec t(再生の部品が知っていた長さ)。null なら song.durationSec を使う
     * @return アツさを変えたら、その記録(HotChange)。変えなかったら null
     */
    suspend fun finish(db: AppDatabase, logId: Long, result: Int, positionSec: Double?, durationSec: Double?): HotChange? =
        db.withTransaction {
            val dao = db.playLogDao()
            val log = dao.get(logId) ?: return@withTransaction null
            if (log.result != null) return@withTransaction null
            val t = durationSec ?: dao.songDurationSec(log.songId)?.toDouble()
            val b = if (log.route == PlayRoute.SHUFFLE) {
                when (result) {
                    PlayResult.COMPLETE -> HOT_B_COMPLETE
                    PlayResult.SKIP -> if (t != null && t > 0.0) hotBOfSkip(positionSec ?: 0.0, t) else null
                    PlayResult.LOST, PlayResult.START_ONLY -> HOT_B_START_ONLY
                    else -> null   // ERROR: アツさは変えない
                }
            } else {
                // シャッフル以外(検索からの単曲再生): 最後まで再生したときだけ上げる。
                // 始めた・途中でやめた(スキップ)・行方不明・エラーでは変えない(開発者の決定 2026-12-11)
                if (result == PlayResult.COMPLETE) HOT_B_OTHER_COMPLETE else null
            }
            val a = dao.hotOf(log.songId)
            var change: HotChange? = null
            if (b != null && a != null && t != null) {
                val next = nextHot(a, b, t)
                dao.setHot(log.songId, next)
                change = HotChange(log.songId, result, b, a, next)
            }
            if (result == PlayResult.COMPLETE) dao.addPlayCount(log.songId)
            dao.close(logId, result, positionSec, t)
            change   // この withTransaction の答え(= finish の答え)
        }
}
