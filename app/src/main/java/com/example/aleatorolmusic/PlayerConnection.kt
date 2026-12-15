package com.example.aleatorolmusic
/*
画面側の、再生の窓口(docs/再生仕様.txt 第4節)。
・Media3 の MediaController で、再生の本体(PlaybackService.kt)につなぐ
・「曲があるか」「再生中か(再生するつもりか)」「いまの曲のID」を、Compose の状態として画面に渡す
・ボタンが押されたら、本体に「新しく始める / 一時停止 / 再開 / 次へ / やめる」を頼む(どれもシャッフル再生だけ)
・検索モードの ▶ / ⏸ は、検索からの再生(シャッフル再生とは別のプレイヤー)を頼む(playSong・searchPause・searchResume)。
  検索からの再生の状態は、本体が SearchPlayback に入れる(同じプロセスなので、MediaController を通さない)

画面は、この状態を見て表示を変えるだけ。本当の再生状態は本体が持っている
(画面を閉じても、本体は鳴り続ける。画面を開き直したら、つなぎ直して状態を読み直す)。
*/
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** 検索からの再生の今の様子。songId = 流している(一時停止中も)曲、無ければ null / playWhenReady = 再生中か */
data class SearchNow(val songId: Long?, val playWhenReady: Boolean)

/** 検索からの再生の状態の置き場(書くのは PlaybackService、読むのは SearchScreen) */
object SearchPlayback {
    val now = MutableStateFlow(SearchNow(null, false))
}

/** プレイヤーのいまの曲と位置。songId = いまの曲(無ければ null)、positionMs・durationMs = 位置と長さ(ミリ秒) */
class PlayerPosition(val songId: Long?, val positionMs: Long, val durationMs: Long)

/**
 * 2つのプレイヤーの「いまの曲・位置・長さ」を読む口。本体(PlaybackService)が動いている間だけ入っている。
 * 曲の情報のカードのシークバーが、開いている間だけ読む(InfoCard.kt)。
 * 同じプロセス・同じスレッド(画面の処理のスレッド)なので、プレイヤーを直接読む(MediaController を通すと、
 * 曲が変わった直後の位置が古いままになることがあったため。2026-12-14)
 */
object PlayerPositions {
    @Volatile var shuffle: (() -> PlayerPosition)? = null
    @Volatile var search: (() -> PlayerPosition)? = null
}

/**
 * 試し聴き(楽曲情報修正画面からの、記録しない再生)をやめる口。本体(PlaybackService)が動いている間だけ入っている。
 * 画面を閉じるとき(片付けの途中)に呼ぶので、MediaController を通さず直接呼ぶ(つなぎ終わりと重なって命令が届かないことがないように)。
 * その他の再生が試し聴きでなければ(検索から流した曲なら)、何もしない
 */
object PreviewControl {
    @Volatile var stop: (() -> Unit)? = null
}

class PlayerConnection(private val context: Context) {

    // ---------- 画面が読む状態 ----------

    /** 曲が入っているか(false = 停止の状態) */
    var hasSong by mutableStateOf(false)
        private set

    /** 再生するつもりか(true = 再生中。読み込み中・電話で止まっている間も true のことがある) */
    var playWhenReady by mutableStateOf(false)
        private set

    /** いまの曲の楽曲ID。曲が無ければ null */
    var songId by mutableStateOf<Long?>(null)
        private set

    /** 画面のボタンの見た目に使う状態(MusicPlayerScreen.kt の PlaybackState) */
    val state: PlaybackState
        get() = when {
            !hasSong -> PlaybackState.Stopped
            playWhenReady -> PlaybackState.Playing
            else -> PlaybackState.Paused
        }

    // ---------- つなぐ・切る ----------

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    // 本体の出来事を受けて、状態を読み直す
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh(player)
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        // つながったら(画面の処理と同じスレッドで)状態を読む
        f.addListener({
            val c = try {
                f.get()
            } catch (e: Exception) {
                null   // つなげなかった(再生ボタンを押しても何も起きない)
            }
            if (c != null) {
                controller = c
                c.addListener(listener)
                refresh(c)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        controller?.removeListener(listener)
        controller = null
        future?.let { MediaController.releaseFuture(it) }
        future = null
    }

    private fun refresh(player: Player) {
        val item = player.currentMediaItem
        hasSong = item != null
        playWhenReady = player.playWhenReady
        songId = item?.mediaId?.toLongOrNull()
    }

    // ---------- ボタンからの頼みごと ----------

    // 停止中に ▶: 新しく再生を始める。流せる曲が無かったら onNoSong を呼ぶ
    fun startNew(onNoSong: () -> Unit) {
        val c = controller ?: return
        val result = c.sendCustomCommand(SessionCommand(PLAYBACK_CMD_START, Bundle.EMPTY), Bundle.EMPTY)
        result.addListener({
            val started = try {
                result.get().extras.getBoolean(PLAYBACK_RESULT_STARTED, false)
            } catch (e: Exception) {
                false
            }
            if (!started) onNoSong()
        }, ContextCompat.getMainExecutor(context))
    }

    // 再生中に ||: 一時停止
    fun pause() {
        controller?.pause()
    }

    // 一時停止中に ▶: 再開
    fun resume() {
        controller?.play()
    }

    // スキップ: 次の1曲へ(本体が、いつも次の1曲を用意している)
    fun skip() {
        controller?.seekToNextMediaItem()
    }

    // 再生破棄: 再生をやめて、停止の状態に戻す(通知も消える)
    fun discard() {
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
    }

    // ---------- 曲の情報のカードから(InfoCard.kt) ----------

    // シークバーからの操作。search = 検索からの再生のほうか
    fun cardSeek(search: Boolean, positionMs: Long) = sendCard(PLAYBACK_CMD_CARD_SEEK, search, positionMs)
    fun cardRestart(search: Boolean) = sendCard(PLAYBACK_CMD_CARD_RESTART, search, 0L)
    fun cardSkip(search: Boolean) = sendCard(PLAYBACK_CMD_CARD_SKIP, search, 0L)

    private fun sendCard(action: String, search: Boolean, positionMs: Long) {
        val args = Bundle().apply {
            putInt(PLAYBACK_ARG_TARGET, if (search) CARD_TARGET_SEARCH else CARD_TARGET_SHUFFLE)
            putLong(PLAYBACK_ARG_POSITION_MS, positionMs)
        }
        controller?.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
    }

    // アンコール: シャッフル再生の次の曲を、この曲にする。できたかを onResult に返す
    fun encore(songId: Long, onResult: (Boolean) -> Unit) {
        val c = controller ?: return onResult(false)
        val args = Bundle().apply { putLong(PLAYBACK_ARG_SONG_ID, songId) }
        val result = c.sendCustomCommand(SessionCommand(PLAYBACK_CMD_ENCORE, Bundle.EMPTY), args)
        result.addListener({
            val ok = try {
                result.get().extras.getBoolean(PLAYBACK_RESULT_STARTED, false)
            } catch (e: Exception) {
                false
            }
            onResult(ok)
        }, ContextCompat.getMainExecutor(context))
    }

    // ---------- 検索からの再生(シャッフル再生とは別) ----------

    // この1曲を流す(本体の playSearch。始まるとシャッフル再生は一時停止される)。
    // 流せなかった(曲が無い・ファイルの場所が分からない)ら onFail を呼ぶ
    // noRecord = true: 楽曲情報修正画面からの試し聴き(再生履歴・アツさ・再生回数に何も残さない。仮決定 2026-12-15)
    fun playSong(songId: Long, noRecord: Boolean = false, onFail: () -> Unit) {   // onFail を最後に(呼ぶ側が { } で書けるように)
        val c = controller ?: return
        val args = Bundle().apply {
            putLong(PLAYBACK_ARG_SONG_ID, songId)
            putBoolean(PLAYBACK_ARG_NO_RECORD, noRecord)
        }
        val result = c.sendCustomCommand(SessionCommand(PLAYBACK_CMD_PLAY_SONG, Bundle.EMPTY), args)
        result.addListener({
            val started = try {
                result.get().extras.getBoolean(PLAYBACK_RESULT_STARTED, false)
            } catch (e: Exception) {
                false
            }
            if (!started) onFail()
        }, ContextCompat.getMainExecutor(context))
    }

    // 検索からの再生を一時停止
    fun searchPause() {
        controller?.sendCustomCommand(SessionCommand(PLAYBACK_CMD_SEARCH_PAUSE, Bundle.EMPTY), Bundle.EMPTY)
    }

    // 検索からの再生を再開(始まるとシャッフル再生は一時停止される)
    fun searchResume() {
        controller?.sendCustomCommand(SessionCommand(PLAYBACK_CMD_SEARCH_RESUME, Bundle.EMPTY), Bundle.EMPTY)
    }
}

// 画面で使う: 画面が出ている間だけ、本体につないでおく
@Composable
fun rememberPlayerConnection(): PlayerConnection {
    val context = LocalContext.current.applicationContext
    val connection = remember { PlayerConnection(context) }
    DisposableEffect(connection) {
        connection.connect()
        onDispose { connection.release() }
    }
    return connection
}
