package com.example.aleatorolmusic
/*
「次に流す1曲」を決める係(docs/通常モード仕様.txt 第5節。P2)。
再生の本体(PlaybackService.kt)から呼ばれる。画面からは呼ばない。

・再生開始(停止中の ▶)のときに begin で、バッグA・B と出やすさを読んで「抽選のしかた」(ShuffleSession)を決める。
  あとで A・B を書き換えても、再生破棄するまで変わらない(開発者の決定 M1 2026-12-13)。
    A の式を調べて(構文・型の検査)、エラーなら A の中身を {} として扱う(「皆無」でなければ、エラーを通知に残す)。B も同じ。
    A の出やすさが 0 なら、A の中身を {} として扱う(評価しない)。B も同じ。
    {} として扱わない側は、評価して当てはまる曲を調べる(ファイルの場所が決まっていない曲は除く)。
    中身が {} なら、出やすさを 0 として扱う。あとは ShuffleDraw.kt の decideDrawPlan。
・曲を選ぶたび(pick)に、選んだ曲のファイルがあるかを確かめる。無ければ:
    通知「曲名 はファイルが見つかりませんでした」(皆無なら出さない。ありとあらゆるものなら、曲ID とファイルの場所も)
    → 数えて、選び直す。見つかったら数えるのを 0 に戻す。
    3回続いたら: バッグから選んでいたなら、通知「ファイルがとても見つからないので全曲再生に切り替えます」(皆無なら出さない)
                  → 全曲(All())から選ぶ。
                  全曲から選んでいたなら、ファイルがある曲を全部調べて、それだけから選ぶ。
                  1曲も無ければ、通知「再生できるファイルがありません」(皆無なら出さない)→ 止まる。
    ファイルがある曲だけから選んでいて見つからなかったら(調べたあとに消えた)、その曲を外して選び直す。
  切り替えたもの(全曲・ファイルがある曲だけ)は、次の再生開始で元に戻る(begin で作り直すので)。
・デバッグ用の交互モードのときは、A・B を見ずに全曲から選ぶ(pickAlternate。原因が分かったら消す)。
*/
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.random.Random

// MediaItem の extras に入れる「再生のときに足す音量(dB)」の名前(PlaybackService.kt が読む)
const val EXTRA_GAIN_DB = "gainDb"
// MediaItem の extras に入れる「どこから選んだか」(「A」「B」「全曲」など。デバッグの通知用)
const val EXTRA_DRAWN_FROM = "drawnFrom"

/** ファイルが見つからないのが、何回続いたら切り替えるか */
private const val MISSING_LIMIT = 3

/**
 * 1回の再生(再生開始から再生破棄まで)の抽選の状態。PlaybackService が持つ。
 * 中身は NextSongPicker だけが触る(mutex で、同時に2つの抽選が走らないようにする)
 */
class ShuffleSession internal constructor(plan: DrawPlan, stage: ShuffleStage) {
    internal var plan: DrawPlan = plan
    internal var stage: ShuffleStage = stage
    /** ファイルが見つからないのが続いた回数 */
    internal var misses = 0
    /** 流せる曲が1曲も無いと分かった(もう選ばない。通知も繰り返さない) */
    internal var exhausted = false
    internal val mutex = Mutex()
}

/** どこから選んでいるか */
internal enum class ShuffleStage {
    /** A・B から(片方だけのときも) */
    BAGS,
    /** 全曲(All())から。A・B の出やすさが両方 0 のときは、最初からこれ */
    ALL,
    /** ファイルがある曲だけから(全曲でも見つからないのが続いたあと) */
    EXISTING
}

object NextSongPicker {

    /**
     * 再生開始: バッグA・B と出やすさを読んで、抽選のしかたを決める。DB を読むので、IOスレッドで呼ぶこと
     */
    suspend fun begin(context: Context): ShuffleSession {
        val bags = MainBagsStore.now(context)
        val db = AppDatabase.get(context)
        // ファイルの場所が決まっている曲(初めて要るときに1回だけ読む)
        var playable: Set<Long>? = null
        suspend fun playableSet(): Set<Long> =
            playable ?: db.songDao().playableIds().toHashSet().also { playable = it }

        // 片側の中身(流せる曲の ID)。{} として扱うなら空
        suspend fun side(slot: MainSlot): List<Long> {
            val m = bags.of(slot)
            if (m.text.isBlank()) return emptyList()   // 空の欄は {}(エラーの通知は出さない)
            val check = bagCheck(m.text)
            val plan = check.plan
            val error = check.error
            if (error != null || plan == null) {
                notifyError(
                    context,
                    "${slot.label} の再生バッグにエラーがあります",
                    "${slot.label} を空({})として扱って再生します。\n" +
                        (if (error != null) "[エラー ${error.code}] ${error.display()}\n" else "") +
                        "式: ${m.text}"
                )
                return emptyList()
            }
            if (m.weight == 0) return emptyList()   // 出やすさ 0 → 評価しない
            val ids = try {
                // 正規表現は、合計 BagRegexLimit.PLAY_MS(優しめ)で時間切れにする。時間切れも「評価できなかった」として下で通知
                BagEvaluator(RoomBagSource(db.bagDao()), regexLimitMs = BagRegexLimit.PLAY_MS).evaluate(plan).ids
            } catch (e: Exception) {
                notifyError(
                    context,
                    "${slot.label} の再生バッグを評価できませんでした",
                    "${slot.label} を空({})として扱って再生します。\n${e.message ?: e.toString()}"
                )
                return emptyList()
            }
            val ok = playableSet()
            return ids.filter { it in ok }
        }

        val a = side(MainSlot.A)
        val b = side(MainSlot.B)
        val plan = decideDrawPlan(a, bags.a.weight, b, bags.b.weight)
        val stage = if (plan is DrawPlan.All) ShuffleStage.ALL else ShuffleStage.BAGS
        // デバッグ用の通知(「ありとあらゆるもの」のときだけ出る。Notifications.kt)
        notifyDebug(context, "再生開始", "${plan.describe()}選びます。")
        return ShuffleSession(plan, stage)
    }

    /**
     * 次の1曲を、そのまま再生できる形(MediaItem)で返す。流せる曲が無いときは null。
     * @param current いま流れている曲の ID(同じ曲が出たら1回だけ選び直す)。再生開始のときは null
     * DBを読むので、IOスレッドで呼ぶこと
     */
    suspend fun pick(context: Context, session: ShuffleSession, current: Long?): MediaItem? =
        session.mutex.withLock {
            val dirs = loadStorageDirs(context) ?: return@withLock null   // 保存場所が未設定なら、ファイルの場所が分からない
            val dao = AppDatabase.get(context).songDao()
            if (DebugAlternate.enabled.value) {
                val song = pickAlternate(dao) ?: return@withLock null
                return@withLock itemOf(
                    dirs, song.id, song.title, song.filePath,
                    playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice), "交互モード"
                )
            }
            if (session.exhausted) return@withLock null
            drawLoop(context, session, current, dirs, dao)
        }

    // 選んで、ファイルがあるかを確かめる。無ければ選び直す(見つかるか、流せる曲が無いと分かるまで)
    private suspend fun drawLoop(
        context: Context, session: ShuffleSession, current: Long?, dirs: StorageDirs, dao: SongDao
    ): MediaItem? {
        val debug = NotifyStore.level(context).debug
        while (true) {
            val drawn = drawAvoidingRepeat(session.plan, current, Random.Default) { dao.pickRandomPlayableId() }
            if (drawn == null) {
                // 全曲から選ぼうとしたが、ファイルの場所が決まっている曲が1曲も無い
                session.exhausted = true
                return null
            }
            val song = dao.getById(drawn.id)
            val path = song?.filePath
            val file = if (path != null) dirs.fromRelativePath(path) else null
            if (song != null && path != null && file != null && file.exists()) {
                session.misses = 0
                return itemOf(
                    dirs, song.id, song.title, path,
                    playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice), drawn.from
                )
            }
            // ---------- ファイルが見つからない ----------
            val title = song?.title?.ifBlank { "(無題)" } ?: "(曲ID ${drawn.id}。もう無い曲)"
            notifyError(
                context,
                "${title}はファイルが見つかりませんでした",
                if (debug) "曲ID ${drawn.id}\nファイル: ${file?.path ?: "(場所が決まっていない)"}" else ""
            )
            if (!onMissing(context, session, drawn.id)) {
                session.exhausted = true
                return null
            }
        }
    }

    // ファイルが見つからなかったあとの処理。続けて選んでよければ true、流せる曲が無ければ false
    private suspend fun onMissing(context: Context, session: ShuffleSession, id: Long): Boolean {
        if (session.stage == ShuffleStage.EXISTING) {
            // ファイルがある曲だけから選んでいた(調べたあとに消えた)→ その曲を外す
            val plan = session.plan as? DrawPlan.One ?: return false
            val rest = plan.ids.filter { it != id }
            if (rest.isEmpty()) {
                notifyError(context, "再生できるファイルがありません", "再生を止めます。")
                return false
            }
            session.plan = DrawPlan.One(rest, plan.from)
            return true
        }
        session.misses += 1
        if (session.misses < MISSING_LIMIT) return true
        session.misses = 0
        if (session.stage == ShuffleStage.BAGS) {
            notifyError(context, "ファイルがとても見つからないので全曲再生に切り替えます", "")
            session.plan = DrawPlan.All
            session.stage = ShuffleStage.ALL
            return true
        }
        // 全曲からでも見つからないのが続いた → ファイルがある曲を全部調べて、それだけから選ぶ
        val dirs = loadStorageDirs(context) ?: return false
        val existing = AppDatabase.get(context).songDao().allPlayable()
            .filter { dirs.fromRelativePath(it.filePath).exists() }
            .map { it.id }
        if (existing.isEmpty()) {
            notifyError(context, "再生できるファイルがありません", "再生を止めます。")
            return false
        }
        notifyDebug(context, "ファイルがある曲だけから選びます", "${existing.size} 曲")   // デバッグ用の通知
        session.plan = DrawPlan.One(existing, "ファイルがある曲")
        session.stage = ShuffleStage.EXISTING
        return true
    }

    // 検索からの再生用: 曲IDで指定した1曲を、再生できる形にする。
    // 曲が無い・ファイルの場所が決まっていない・保存場所が未設定なら null。DBを読むので、IOスレッドで呼ぶこと
    suspend fun itemForSong(context: Context, songId: Long, from: String = "検索"): MediaItem? {
        val dirs = loadStorageDirs(context) ?: return null
        val song = AppDatabase.get(context).songDao().getById(songId) ?: return null
        val path = song.filePath ?: return null
        return itemOf(
            dirs, song.id, song.title, path,
            playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice), from
        )
    }

    // 1曲分の MediaItem を作る
    private fun itemOf(
        dirs: StorageDirs, id: Long, title: String, filePath: String, gainDb: Double, from: String
    ): MediaItem {
        val file: File = dirs.fromRelativePath(filePath)
        return MediaItem.Builder()
            .setMediaId(id.toString())   // 楽曲ID(画面側は、これで「いまの曲」を知る)
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(
                // 通知・ロック画面に出す情報。P1 では曲名だけ。
                // extras に、再生のときに足す音量(dB)と、どこから選んだかを入れておく(選んだ時点の値。VolumeLevel.kt)
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setExtras(Bundle().apply {
                        putDouble(EXTRA_GAIN_DB, gainDb)
                        putString(EXTRA_DRAWN_FROM, from)
                    })
                    .build()
            )
            .build()
    }

    // デバッグ用(無音の件。原因が分かったら消す): 上げる曲と普通の曲を交互に選ぶ。
    // ランダムに 60 曲引いて、その中から「次に欲しい種類」の最初の1曲。無ければ、種類は気にせず最初の1曲
    private suspend fun pickAlternate(dao: SongDao): PlayPickLevel? {
        val candidates = dao.pickRandomPlayableMany(ALTERNATE_CANDIDATES)
        if (candidates.isEmpty()) return null
        val wantBoost = DebugAlternate.nextBoost
        val hit = candidates.firstOrNull {
            (playbackGainDb(it.loudnessLufs, it.trackPeak, it.volumeChoice) > 0.0) == wantBoost
        }
        if (hit != null) DebugAlternate.nextBoost = !wantBoost
        PlaybackDebugLog.add("交互モード: ${if (wantBoost) "上げる曲" else "普通の曲"}を選ぶ → ${if (hit != null) "曲${hit.id}" else "見つからず、種類を気にせず選ぶ"}")
        return hit ?: candidates.first()
    }
}

private const val ALTERNATE_CANDIDATES = 60
