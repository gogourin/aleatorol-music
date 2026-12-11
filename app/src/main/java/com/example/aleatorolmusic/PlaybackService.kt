package com.example.aleatorolmusic
/*
再生の本体(docs/再生仕様.txt 第4節)。
Media3 の MediaSessionService を継承したクラス。画面(Activity)とは別に動くので、
画面を消しても、他のアプリに切り替えても、鳴り続ける。

持っているもの:
・ExoPlayer    … 音を鳴らす本体
・MediaSession … 通知・ロック画面・Bluetooth のボタン・この画面(PlayerConnection.kt)との窓口
  (通知とロック画面の表示は、Media3 が MediaSession から自動で作る)

曲の並べ方:
・プレイリストを先に全部は作らない。「いまの曲」と「次の1曲」だけを持つ。
  いまの曲が始まったら、終わった曲を消して、次の1曲を NextSongPicker に決めてもらって足す。
  (P2 の抽選に、そのままつながるように)
・「次の曲」が常に1曲あるので、スキップ(次へ)は、ふつうの「次の曲へ進む」で動く。

節電(docs/再生仕様.txt 第8節「案C」):
・曲を選んだら、すぐにそのファイルをまるごとメモリに読み込む(SongMemoryCache.kt)。
  再生の部品は、メモリにあればメモリから読む(MemoryFirstDataSource)。記憶装置を読むのは曲の切り替わりの1回だけになる。
・プレイリストから外れた曲はメモリからも捨てる。停止したら全部捨てる。
音量(docs/音量仕様.txt):
・曲ごとに「足す量(dB)」を、曲を選んだときに決めて MediaItem に入れておく(NextSongPicker.kt・VolumeLevel.kt)。
  曲が変わったら(onMediaItemTransition)それを当てる(applyGain)。
  下げる → player.volume(0〜1)。上げる → player.volume は 1 にして、LoudnessEnhancer(Android の音の効果)で上げる。
  上げる量は、その曲の余裕(ピークを上限まで上げられる量)まで。上げない曲では LoudnessEnhancer を外す
  (音の効果が付いていると、将来オーディオオフロードを使えなくなるため)。
オーディオオフロード(docs/再生仕様.txt 第9節。開発者の決定 2026-12-10: 案A):
・音を作る処理を、端末の省電力な専用部品に任せる(CPU が休める)。基本はいつも頼む。
・ただし音量を上げる曲(LoudnessEnhancer を使う曲)では切る(オフロード中は音の効果がかけられないため)。
  切り替えると音を出す部品が作り直されるので、切り替わる曲の頭に短い途切れが出ることがある(開発者は了承済み)。
・曲と曲のつなぎ目なし(ギャップレス)は条件にしない(条件にすると、端末によってはオフロード自体が使われなくなる。
  ランダム再生なので、曲間に一瞬の間があってよい)。
・実際にオフロードで流れているか(音の出口の作られ方)、曲の形式、端末の答えを OffloadStatus.kt に入れ、通常モードのデバッグ表示に出す。
再生履歴とアツさ(docs/アツさ仕様.txt。書き込みは PlayLog.kt の PlayLogRecorder):
・曲が始まったら履歴に行を足し(未決)、終わり方が決まったら閉じてアツさに反映する(PlaySession)。
  完走 = 自動で次の曲へ進んだ・最後まで流れきった / スキップ = 次の曲へ飛ばした(そのときの位置が c)/
  行方不明 = 再生破棄・停止・冒頭への巻き戻し・アプリを履歴から消した / 再生できなかった = エラー。
・アプリが落ちて閉じられなかった行は、次にこのサービスが作られたときに行方不明として閉じる。
検索モードからの単曲再生(docs/検索モード仕様.txt 第5節。開発者の決定 D7・E1 2026-12-11):
・シャッフルの曲を流しているときに頼まれたら、その曲の位置を覚えて、プレイリストを [選んだ曲, 止めた曲] にする。
  選んだ曲が終わる(またはスキップされる)と、止めた曲が覚えた位置から続きを流す。
  止めた曲の再生履歴は閉じずに取っておき、続きを流したら同じ1回の再生として続ける(Interrupted)。
・停止中に頼まれたら、選んだ曲だけを流し、終わったら止まる(次の1曲を足さない)。
・選んだ曲を流している間に別の曲を頼まれたら、選んだ曲だけを入れ替える(戻る先はそのまま)。
・選んだ曲を流している間の[再生破棄]は、止めていたシャッフルの曲だけを捨てる(選んだ曲は続く)。
・選んだ曲の MediaItem には経路 OTHER が入っている(NextSongPicker.itemForSong)。履歴の経路もそれになる。
・メモリに載せない大きい曲(50MB 超)は、案B: ExoPlayer の読み込みの設定(LoadControl)で、まとめて読ませる。
  「先読みが 1分を切ったら、10分先まで(または 16MB まで)一気に読む」。設定はプレイヤー全体で1つなので、
  メモリに載せた曲にもかかる(メモリから読む回数も減るので、害は無い)。

決めごと(docs/再生仕様.txt 第6節):
・電話などで止まったら、終わったあと自動で再開(オーディオフォーカスを Media3 に任せる)
・イヤホンを抜いたら一時停止
・アプリを履歴から消したら、再生を止める(onTaskRemoved)
・再生できない曲は飛ばして次へ。何曲続いても止めない。流せる曲が1曲も無ければ止める
・「前の曲へ」は作らない(通知などからも使えないようにする)
*/
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.Format
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DecoderCounters
import android.media.AudioManager
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 画面から送る独自の命令「新しく再生を始める(1曲目を選んで鳴らす)」の名前。
// ふつうの play() は「いまの曲を鳴らす」なので、停止中(曲が無い)からの開始は、この命令で頼む
const val PLAYBACK_CMD_START = "com.example.aleatorolmusic.START_NEW"

// 上の命令の結果に入れる値の名前。true = 始められた / false = 流せる曲が無かった
const val PLAYBACK_RESULT_STARTED = "started"

// 独自の命令「この1曲を流す」(検索モードの単曲再生)。曲IDは PLAYBACK_ARG_SONG_ID に入れる。
// 結果は PLAYBACK_RESULT_STARTED(false = 曲が無い・ファイルの場所が分からない)
const val PLAYBACK_CMD_PLAY_SONG = "com.example.aleatorolmusic.PLAY_SONG"
const val PLAYBACK_ARG_SONG_ID = "songId"

// 独自の命令「再生破棄」。単曲再生の間は、止めていたシャッフルの曲だけを捨てる(それ以外は今までどおり全部やめる)
const val PLAYBACK_CMD_DISCARD = "com.example.aleatorolmusic.DISCARD"

// 独自の命令「スキップ」。次の曲があれば進む。単曲再生で次が無ければ(停止中から始めた単曲)、止める
const val PLAYBACK_CMD_SKIP = "com.example.aleatorolmusic.SKIP"

// 止めたシャッフルの曲の MediaItem に入れる目印(続きを流すときに、その曲だと分かるように)
private const val EXTRA_RESUME_TOKEN = "resumeToken"

// 読み込みの設定(案B。docs/再生仕様.txt 第8節)。
// 先読みが LOAD_MIN_BUFFER_MS を切ったら読み始め、LOAD_MAX_BUFFER_MS 先まで(または LOAD_TARGET_BYTES まで)読んだら止める。
// 読み始めと読み終わりの差を大きくして、「たまに一気に読む」形にする(標準は 50秒/50秒 で、少しずつ何度も読む)
private const val LOAD_MIN_BUFFER_MS = 60_000              // 1分
private const val LOAD_MAX_BUFFER_MS = 600_000             // 10分
private const val LOAD_TARGET_BYTES = 16 * 1024 * 1024     // 16MB(圧縮したままの音声。192kbps なら約11分)
private const val LOAD_FOR_PLAYBACK_MS = 2_500             // 再生を始めるのに要る量(標準のまま)
private const val LOAD_FOR_REBUFFER_MS = 5_000             // 途切れたあと、再開するのに要る量(標準のまま)

// 同じ曲の中で、この位置(ミリ秒)より前へ戻されたら「冒頭に巻き戻された」とみなす(行方不明で閉じて、新しい再生として数える)
private const val REWIND_TO_START_MS = 3_000L
// ↑ ただし、戻す前の位置がこれより前(始まってすぐ)なら、巻き戻しとはみなさない
private const val REWIND_MIN_PLAYED_MS = 3_000L

// オフロードに戻したあと、曲を頭から流し直すのは、再生位置がこれより前のときだけ(途中で聞いている曲は戻さない)
private const val RESTART_AFTER_SWITCH_MAX_MS = 3_000L

// 再生できない曲が続いたとき、次を試すまでに少し待つ(全部の曲が再生できない場合に、休みなく回り続けないように)
private const val ERROR_RETRY_DELAY_MS = 300L

class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    // この中で動かす非同期の処理(曲選びのDB読み込み)。サービスが終わるときに全部止める
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 「次の1曲」を選んでいる最中の処理(二重に足さないため)
    private var appendJob: Job? = null

    // 音量を上げるときだけ使う、Android の音の効果。上げない曲では外す(null)
    private var enhancer: LoudnessEnhancer? = null

    // オフロードをいま頼んでいるか(null = まだ一度も決めていない)。同じ値を何度も設定しないため
    private var offloadOn: Boolean? = null

    // いま流している1回分の再生(履歴の行と対応)。終わり方が決まったら閉じて null にする
    private var playing: PlaySession? = null

    // 検索からの単曲再生に割り込まれて、止めているシャッフルの曲(無ければ null)。
    // token = その曲の MediaItem に入れた目印、positionMs = 止めた位置、session = 閉じずに取っておいた再生履歴
    private class Interrupted(val token: Long, val positionMs: Long, val session: PlaySession?)
    private var interrupted: Interrupted? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // 前に落ちて閉じられなかった再生履歴を、行方不明として閉じる(このプロセスで1回だけ)
        PlayLogRecorder.recoverPendingOnce(this)
        // ファイルを開くとき、メモリに読み込んであればメモリから読む(SongMemoryCache.kt)
        val mediaSourceFactory = DefaultMediaSourceFactory(MemoryFirstDataSource.Factory(DefaultDataSource.Factory(this)))
        // 大きい曲(メモリに載せない曲)を、まとめて読ませる設定(案B)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(LOAD_MIN_BUFFER_MS, LOAD_MAX_BUFFER_MS, LOAD_FOR_PLAYBACK_MS, LOAD_FOR_REBUFFER_MS)
            .setTargetBufferBytes(LOAD_TARGET_BYTES)
            .build()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            // 音楽として鳴らす。true = オーディオフォーカスを Media3 に任せる
            // (電話などで一時停止し、終わったら再開する)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)   // イヤホンが抜けたら一時停止
            .build()
        player.addListener(PlayerEvents(player))
        // デバッグ表示用(OffloadStatus.kt): CPU を休ませているか
        player.addAudioOffloadListener(object : ExoPlayer.AudioOffloadListener {
            override fun onSleepingForOffloadChanged(sleepingForOffload: Boolean) {
                OffloadStatus.setSleeping(sleepingForOffload)
                PlaybackDebugLog.add("CPU 休み: $sleepingForOffload")
            }
        })
        // デバッグ表示用: 音の出口が実際にオフロードで作られたか・曲の形式・端末の答え
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig
            ) {
                OffloadStatus.setTrack(audioTrackConfig.offload, audioTrackConfig.encoding, audioTrackConfig.sampleRate)
                PlaybackDebugLog.add("音の出口を作った: ${trackText(audioTrackConfig)} / ${where(eventTime)}")
            }
            override fun onAudioTrackReleased(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig
            ) {
                PlaybackDebugLog.add("音の出口を捨てた: ${trackText(audioTrackConfig)} / ${where(eventTime)}")
            }
            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                OffloadStatus.setFormat("${format.sampleMimeType} ${format.codecs ?: ""} ${format.sampleRate}Hz")
                OffloadStatus.setDevice(askDeviceOffload())   // 曲が変わるたびに、いまの出力先でたずね直す
                PlaybackDebugLog.add(
                    "曲の形式: ${format.sampleMimeType} ${format.codecs ?: ""} ${format.sampleRate}Hz " +
                        "遅延${format.encoderDelay} 詰め物${format.encoderPadding} / ${where(eventTime)}"
                )
            }
            // ---- ここから下は、無音の件の記録用(PlaybackDebugLog.kt)----
            override fun onAudioEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
                PlaybackDebugLog.add("音の部品を使い始めた / ${where(eventTime)}")
            }
            override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
                PlaybackDebugLog.add("音の部品を止めた / ${where(eventTime)}")
            }
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                PlaybackDebugLog.add("CPU 側のデコーダを作った: $decoderName / ${where(eventTime)}")
            }
            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                PlaybackDebugLog.add("音の出口が進み始めた / ${where(eventTime)}")
            }
            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long
            ) {
                PlaybackDebugLog.add("音のデータが足りなくなった(${bufferSizeMs}ms、最後に渡してから${elapsedSinceLastFeedMs}ms)/ ${where(eventTime)}")
            }
            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                PlaybackDebugLog.add("音の出口のエラー: $audioSinkError / ${where(eventTime)}")
            }
            override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
                PlaybackDebugLog.add("デコーダのエラー: $audioCodecError / ${where(eventTime)}")
            }
            override fun onVolumeChanged(eventTime: AnalyticsListener.EventTime, volume: Float) {
                PlaybackDebugLog.add("音量(player.volume) = $volume / ${where(eventTime)}")
            }
            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
                PlaybackDebugLog.add("音のセッション = $audioSessionId")
            }
            override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) {
                PlaybackDebugLog.add("---- 曲の切り替わり(理由$reason): 曲${mediaItem?.mediaId} 足す量${mediaItem?.mediaMetadata?.extras?.getDouble(EXTRA_GAIN_DB)}dB ----")
            }
            override fun onPositionDiscontinuity(
                eventTime: AnalyticsListener.EventTime,
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                PlaybackDebugLog.add("位置が飛んだ(理由$reason): ${oldPosition.positionMs}ms → ${newPosition.positionMs}ms")
            }
            override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
                PlaybackDebugLog.add("再生中: $isPlaying / ${where(eventTime)}")
            }
            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
                PlaybackDebugLog.add("状態: $state(1停止 2読込 3準備完了 4終わり)/ ${where(eventTime)}")
            }
            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
                PlaybackDebugLog.add("再生のエラー: $error / ${where(eventTime)}")
            }
        })
        // [無音の記録を保存]を押したときの、そのときの様子
        PlaybackDebugLog.snapshotProvider = { snapshot(player) }
        setOffload(player, true)   // 基本はオフロードを頼む
        session = MediaSession.Builder(this, player)
            .setCallback(SessionCallback())
            .build()
    }

    // 画面や通知などが、このサービスにつなごうとしたときに、窓口(MediaSession)を渡す
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // アプリを履歴から消したら、再生を止めてサービスも終わる(開発者の決定 Q4)
    override fun onTaskRemoved(rootIntent: Intent?) {
        session?.let { stopAll(it.player) }
        stopSelf()
    }

    override fun onDestroy() {
        PlaybackDebugLog.snapshotProvider = null
        endSession(PlayResult.LOST, null, null)
        dropInterrupted()
        scope.cancel()
        SongMemoryCache.clear()
        releaseEnhancer()
        OffloadStatus.reset()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    // ---------- 曲の並べ方 ----------

    // 新しく再生を始める: 1曲目を選んで鳴らす。流せる曲が無ければ止めて false
    private suspend fun startNew(player: Player): Boolean {
        appendJob?.cancel()
        val item = pickNext()
        if (item == null) {
            stopAll(player)
            return false
        }
        player.setMediaItem(item)
        player.prepare()
        player.play()
        return true
    }

    // ---------- 検索からの単曲再生 ----------

    // 曲の経路(MediaItem に入れてある。無ければシャッフル)
    private fun routeOf(item: MediaItem?): Int =
        item?.mediaMetadata?.extras?.getInt(EXTRA_ROUTE, PlayRoute.SHUFFLE) ?: PlayRoute.SHUFFLE

    // 検索からの単曲再生の曲か
    private fun isSingle(item: MediaItem?): Boolean = routeOf(item) == PlayRoute.OTHER

    // 止めた曲の目印(無ければ 0)
    private fun tokenOf(item: MediaItem?): Long =
        item?.mediaMetadata?.extras?.getLong(EXTRA_RESUME_TOKEN, 0L) ?: 0L

    // 目印を入れた、同じ曲の MediaItem を作る
    private fun withToken(item: MediaItem, token: Long): MediaItem {
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle()).apply { putLong(EXTRA_RESUME_TOKEN, token) }
        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
    }

    // プレイリストの中で、目印 token の曲の位置(無ければ -1)
    private fun indexOfToken(player: Player, token: Long): Int {
        for (i in 0 until player.mediaItemCount) if (tokenOf(player.getMediaItemAt(i)) == token) return i
        return -1
    }

    // 止めていたシャッフルの曲を捨てる(履歴は行方不明で閉じる)。プレイリストからは外さない(呼ぶ側で)
    private fun dropInterrupted() {
        val r = interrupted ?: return
        interrupted = null
        r.session?.let { closeSession(it, PlayResult.LOST, r.positionMs, null) }
    }

    // 1曲を流す。曲が無い・ファイルの場所が分からなければ、何も変えずに false
    private suspend fun playSingle(player: Player, songId: Long): Boolean {
        val item = withContext(Dispatchers.IO) {
            val found = NextSongPicker.itemForSong(this@PlaybackService, songId)
            found?.localConfiguration?.uri?.let { u -> SongMemoryCache.load(u) }
            found
        } ?: return false
        appendJob?.cancel()
        val cur = player.currentMediaItem
        when {
            // 停止中: 選んだ曲だけ。終わったら止まる(開発者の決定 E1)
            cur == null || player.mediaItemCount == 0 -> {
                dropInterrupted()
                player.setMediaItem(item)
            }
            // 単曲を流している: 選んだ曲だけ入れ替える。戻る先(止めているシャッフルの曲)はそのまま後ろに置く。
            // いまの単曲の履歴は、入れ替わったときに行方不明で閉じる(シャッフル以外なのでアツさは変わらない)
            isSingle(cur) -> {
                val items = mutableListOf(item)
                val r = interrupted
                if (r != null) {
                    val i = indexOfToken(player, r.token)
                    if (i >= 0) items += player.getMediaItemAt(i) else interrupted = null
                }
                player.setMediaItems(items, 0, 0L)
            }
            // シャッフルの曲を流している: 位置を覚えて止め、[選んだ曲, 止めた曲] にする。
            // 止めた曲の履歴は閉じずに取っておく(続きを流したら、同じ1回の再生として続ける)
            else -> {
                val token = System.nanoTime()
                interrupted = Interrupted(token, player.currentPosition, playing)
                playing = null
                player.setMediaItems(listOf(item, withToken(cur, token)), 0, 0L)
            }
        }
        player.prepare()
        player.play()
        return true
    }

    // 再生破棄。単曲を流している間は、止めていたシャッフルの曲だけ捨てる(選んだ曲は続く。開発者の決定 2026-12-11)
    private fun discard(player: Player) {
        if (!isSingle(player.currentMediaItem)) {
            stopAll(player)
            return
        }
        val r = interrupted ?: return
        val i = indexOfToken(player, r.token)
        dropInterrupted()
        if (i >= 0) player.removeMediaItem(i)
        dropPlayed(player)   // メモリからも捨てる
    }

    // スキップ。次の曲があれば進む。単曲で次が無い(停止中から始めた単曲・再生破棄のあと)なら、止める
    private fun skip(player: Player) {
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            return
        }
        if (isSingle(player.currentMediaItem)) {
            endSession(PlayResult.SKIP, player.currentPosition, player.duration)
            stopAll(player)
        }
        // シャッフルで次の1曲をまだ選んでいる一瞬は、今までどおり何もしない
    }

    // ---------- 音量 ----------

    // いまの曲の「足す量(dB)」を当てる。下げるのは player.volume、上げるのは LoudnessEnhancer
    @OptIn(UnstableApi::class)
    private fun applyGain(player: Player, item: MediaItem) {
        val gainDb = item.mediaMetadata.extras?.getDouble(EXTRA_GAIN_DB, 0.0) ?: 0.0
        PlaybackDebugLog.add("音量を当てる: 曲${item.mediaId} 足す量${"%.2f".format(gainDb)}dB 位置${player.currentPosition}ms")
        if (gainDb <= 0.0) {
            // 対策(docs/再生仕様.txt 第9節「無音の不具合」): オフロードに戻るとき、まれに再生位置は進むのに無音になる。
            // 実機で「曲の頭へ戻すと鳴る(途中へ動かしても鳴らない)」ことが分かったので、
            // 切り替えたら、始まったばかりの今の曲を頭から流し直す。
            // 流し直す前に音量を 0 にしておくので、最初の一瞬が2回聞こえることはない(曲の頭に短い無音が入るだけ)。
            // 再生の部品への頼みごと(音量・設定・位置)は、頼んだ順に処理される
            val restart = offloadOn == false && player.currentPosition < RESTART_AFTER_SWITCH_MAX_MS
            if (restart) player.volume = 0f
            releaseEnhancer()
            setOffload(player, true)          // 下げる(または そのまま)の曲は、オフロードで流す
            if (restart) player.seekTo(player.currentMediaItemIndex, 0L)
            player.volume = volumeOfGain(gainDb)
            return
        }
        setOffload(player, false)             // 上げる曲は、オフロードを切ってから音の効果をかける
        player.volume = 1f
        val sessionId = (player as? ExoPlayer)?.audioSessionId ?: return
        try {
            val e = enhancer ?: LoudnessEnhancer(sessionId).also { enhancer = it }
            e.setTargetGain((gainDb * 100).toInt())   // 単位は mB(100分の1 dB)
            e.enabled = true
            PlaybackDebugLog.add("効果(LoudnessEnhancer)をかけた: ${(gainDb * 100).toInt()}mB セッション$sessionId")
        } catch (ex: Exception) {
            // 端末が音の効果に対応していない → 上げずに流す
            PlaybackDebugLog.add("効果をかけられなかった: $ex")
            releaseEnhancer()
        }
    }

    // オフロードを頼む / 切る。値が変わるときだけ、再生の部品の設定(TrackSelectionParameters)を書き換える。
    // 書き換えると音を出す部品が作り直されるので、短い途切れが出ることがある
    @OptIn(UnstableApi::class)
    private fun setOffload(player: Player, on: Boolean) {
        if (offloadOn == on) return
        PlaybackDebugLog.add("オフロードを ${if (on) "頼む" else "切る"}(前: $offloadOn)位置${player.currentPosition}ms")
        offloadOn = on
        val mode = if (on) TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                   else TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        val prefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(mode)
            .setIsGaplessSupportRequired(false)   // つなぎ目なしは条件にしない
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(prefs)
            .build()
        OffloadStatus.setRequested(on)
    }

    private fun releaseEnhancer() {
        if (enhancer != null) PlaybackDebugLog.add("効果(LoudnessEnhancer)を外した")
        try {
            enhancer?.release()
        } catch (e: Exception) {
        }
        enhancer = null
    }

    // 次の1曲を選ぶ(DBを読むので IO スレッドで)。
    // 選んだら、そのファイルをすぐにまるごとメモリに読み込む(節電。読めなくても、ふつうにファイルから流れる)
    private suspend fun pickNext(): MediaItem? =
        withContext(Dispatchers.IO) {
            val item = NextSongPicker.pick(this@PlaybackService)
            item?.localConfiguration?.uri?.let { SongMemoryCache.load(it) }
            item
        }

    // 再生をやめて、曲も空にする(=停止の状態。通知も消える)
    private fun stopAll(player: Player) {
        endSession(PlayResult.LOST, null, null)   // 途中で止めた = 行方不明
        dropInterrupted()                         // 単曲に割り込まれて止めていた曲も、行方不明
        player.stop()
        player.clearMediaItems()
        SongMemoryCache.clear()   // メモリに読み込んだ曲も捨てる
    }

    // いまの曲が最後なら、次の1曲を選んで足しておく
    private fun ensureNextQueued(player: Player) {
        if (player.mediaItemCount == 0) return
        if (player.currentMediaItemIndex < player.mediaItemCount - 1) return   // もう次がある
        if (isSingle(player.currentMediaItem)) return                          // 単曲で戻る先が無い → 終わったら止まる
        if (appendJob?.isActive == true) return                                // いま選んでいる
        appendJob = scope.launch {
            val item = pickNext() ?: return@launch
            if (player.mediaItemCount > 0) player.addMediaItem(item)
        }
    }

    // 終わった曲(いまの曲より前)をプレイリストから消す。「前の曲へ」は作らないので要らない
    private fun dropPlayed(player: Player) {
        val i = player.currentMediaItemIndex
        if (i > 0) player.removeMediaItems(0, i)
        // プレイリストに残っている曲(いまの曲・次の曲)以外は、メモリからも捨てる
        val keep = HashSet<String>()
        for (j in 0 until player.mediaItemCount) {
            player.getMediaItemAt(j).localConfiguration?.uri?.toString()?.let { keep += it }
        }
        SongMemoryCache.retainOnly(keep)
    }

    // ---------- 無音の件の記録用(PlaybackDebugLog.kt。原因が分かったら消す) ----------

    // 出来事が起きたときの「どの曲の、どの位置か」
    private fun where(t: AnalyticsListener.EventTime): String {
        val id = if (t.windowIndex < t.timeline.windowCount)
            t.timeline.getWindow(t.windowIndex, Timeline.Window()).mediaItem.mediaId else "-"
        return "曲$id 位置${t.eventPlaybackPositionMs}ms"
    }

    // 音の出口の説明
    @OptIn(UnstableApi::class)
    private fun trackText(c: AudioSink.AudioTrackConfig): String =
        "${if (c.offload) "オフロード" else "普通"} 形式${c.encoding} ${c.sampleRate}Hz 大きさ${c.bufferSize}"

    // [無音の記録を保存]を押したときの様子(メインスレッドで呼ばれる)
    @OptIn(UnstableApi::class)
    private fun snapshot(player: ExoPlayer): String {
        val am = getSystemService(AudioManager::class.java)
        val effect = enhancer?.let {
            try { "あり(有効=${it.enabled} 目標=${it.targetGain}mB)" } catch (e: Exception) { "あり(読めない: $e)" }
        } ?: "なし"
        return "様子: 再生中=${player.isPlaying} 状態=${player.playbackState} 曲=${player.currentMediaItem?.mediaId} " +
            "位置=${player.currentPosition}ms 長さ=${player.duration}ms 音量=${player.volume} " +
            "端末の音量=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)} " +
            "端末が鳴っていると思っているか=${am.isMusicActive} 効果=$effect 頼んでいるオフロード=$offloadOn " +
            "セッション=${player.audioSessionId}\n" +
            OffloadStatus.state.value.debugText()
    }

    // ---------- 再生履歴とアツさ(PlayLog.kt) ----------

    // 1回分の再生。logId は書き込み用のスレッドで行を足したあとに入る(0 = まだ・失敗)
    private class PlaySession(val songId: Long) {
        @Volatile var logId: Long = 0
    }

    // この曲の再生を始めたことを記録する(いまの再生が開いていたら、先に行方不明で閉じる)。
    // ただし、単曲再生に割り込まれて止めていた曲なら、新しく数えずに、取っておいた再生の続きにして、止めた位置へ動かす
    private fun beginSession(player: Player, item: MediaItem?) {
        endSession(PlayResult.LOST, null, null)
        val r = interrupted
        if (r != null && item != null && tokenOf(item) == r.token) {
            interrupted = null
            playing = r.session
            if (r.positionMs > 0) player.seekTo(r.positionMs)   // いまの曲(=止めた曲)の、止めた位置へ
            return
        }
        val songId = item?.mediaId?.toLongOrNull() ?: return   // mediaId = 楽曲ID(NextSongPicker.kt)
        val s = PlaySession(songId)
        playing = s
        val db = AppDatabase.get(this)
        val now = System.currentTimeMillis()
        val route = routeOf(item)
        PlayLogRecorder.launch { s.logId = PlayLogRecorder.start(db, songId, route, now) }
    }

    // いまの再生を閉じる。positionMs = c(スキップの位置)、durationMs = t(分からなければ null。DB の長さを使う)。
    // 完走なら c = t にする
    private fun endSession(result: Int, positionMs: Long?, durationMs: Long?) {
        val s = playing ?: return
        playing = null
        closeSession(s, result, positionMs, durationMs)
    }

    // 1回分の再生を閉じる(endSession の中身。止めていた曲を捨てるときにも使う)
    private fun closeSession(s: PlaySession, result: Int, positionMs: Long?, durationMs: Long?) {
        val t = durationMs?.takeIf { it > 0 && it != C.TIME_UNSET }?.let { it / 1000.0 }
        val c = if (result == PlayResult.COMPLETE) t else positionMs?.takeIf { it >= 0 }?.let { it / 1000.0 }
        val db = AppDatabase.get(this)
        PlayLogRecorder.launch {
            val id = s.logId
            if (id > 0) PlayLogRecorder.finish(db, id, result, c, t)
        }
    }

    // 飛ぶ前の曲(old)の長さ(ミリ秒)。分からなければ null(そのときは DB の長さを使う)。
    // 念のため、プレイリストのその位置に同じ曲がまだあるときだけ読む
    private fun durationOf(player: Player, old: Player.PositionInfo): Long? {
        val tl = player.currentTimeline
        val index = old.mediaItemIndex
        if (index < 0 || index >= tl.windowCount) return null
        val w = tl.getWindow(index, Timeline.Window())
        if (old.mediaItem != null && w.mediaItem != old.mediaItem) return null
        return if (w.durationMs == C.TIME_UNSET) null else w.durationMs
    }

    // ---------- 再生の出来事への反応 ----------
    private inner class PlayerEvents(private val player: Player) : Player.Listener {

        // 曲が変わった(次の曲に進んだ・最初の曲が入った)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem == null) {
                // 曲が空になった(画面の[再生破棄]など)→ メモリに読み込んだ曲も全部捨てる
                endSession(PlayResult.LOST, null, null)   // 再生破棄 = 行方不明
                dropInterrupted()
                SongMemoryCache.clear()
                releaseEnhancer()
                return
            }
            applyGain(player, mediaItem)   // この曲の音量にする
            // 再生履歴: 自動で進んだ・飛ばしたときは onPositionDiscontinuity で始めてある。
            // それ以外(1曲目を入れた・エラーの曲を外して次になった など)は、ここで始める
            if (playing == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                beginSession(player, mediaItem)
            }
            dropPlayed(player)
            ensureNextQueued(player)
        }

        // 再生位置が飛んだ(次の曲へ進んだ・飛ばした・シークした)
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val changed = oldPosition.mediaItemIndex != newPosition.mediaItemIndex
            when {
                // 自動で次の曲へ進んだ = 完走
                reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> {
                    endSession(PlayResult.COMPLETE, null, durationOf(player, oldPosition))
                    beginSession(player, newPosition.mediaItem)
                }
                // 次の曲へ飛ばした = スキップ(飛ばす前の位置が c)
                reason == Player.DISCONTINUITY_REASON_SEEK && changed -> {
                    endSession(PlayResult.SKIP, oldPosition.positionMs, durationOf(player, oldPosition))
                    beginSession(player, newPosition.mediaItem)
                }
                // 同じ曲の冒頭に巻き戻された = 行方不明で閉じて、新しい再生として数え直す
                reason == Player.DISCONTINUITY_REASON_SEEK &&
                    newPosition.positionMs < REWIND_TO_START_MS &&
                    oldPosition.positionMs >= REWIND_MIN_PLAYED_MS &&
                    newPosition.positionMs < oldPosition.positionMs -> {
                    endSession(PlayResult.LOST, oldPosition.positionMs, durationOf(player, oldPosition))
                    beginSession(player, newPosition.mediaItem)
                }
            }
        }

        // 最後まで流れきった(次の1曲を足すのが間に合わなかったなど)→ 完走として閉じ、新しく選んで続ける。
        // 単曲再生の曲(戻る先が無い)なら、止まる(開発者の決定 E1)
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && player.mediaItemCount > 0) {
                endSession(PlayResult.COMPLETE, null, player.duration)
                if (isSingle(player.currentMediaItem)) stopAll(player) else scope.launch { startNew(player) }
            }
        }

        // 再生できなかった(ファイルが無い・壊れているなど)→ その曲を外して次へ。何曲続いても止めない
        override fun onPlayerError(error: PlaybackException) {
            endSession(PlayResult.ERROR, player.currentPosition, player.duration)   // アツさは変えない
            scope.launch {
                delay(ERROR_RETRY_DELAY_MS)
                if (player.mediaItemCount == 0) return@launch   // その間に再生破棄された
                val wasSingle = isSingle(player.currentMediaItem)
                player.removeMediaItem(player.currentMediaItemIndex)
                if (player.mediaItemCount == 0) {
                    // 次の1曲がまだ無かった → 新しく選ぶ(無ければ止まる)。単曲再生の曲だったなら止まる
                    if (wasSingle) stopAll(player) else startNew(player)
                } else {
                    player.prepare()       // 次の1曲が「いまの曲」になったので、それを鳴らす
                }
            }
        }
    }

    // ---------- 窓口(MediaSession)への頼みごとへの反応 ----------
    private inner class SessionCallback : MediaSession.Callback {

        // つないできた相手に、使ってよい命令を決める。
        // ・独自の命令「新しく再生を始める」を足す
        // ・「前の曲へ」を外す(作らないため。通知やロック画面にもボタンが出なくなる)
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val base = super.onConnect(session, controller)
            val sessionCommands = base.availableSessionCommands.buildUpon()
                .add(SessionCommand(PLAYBACK_CMD_START, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_PLAY_SONG, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_DISCARD, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_SKIP, Bundle.EMPTY))
                .build()
            val playerCommands = base.availablePlayerCommands.buildUpon()
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        // 独自の命令を受けたとき
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                PLAYBACK_CMD_START, PLAYBACK_CMD_PLAY_SONG -> {
                    // 曲選びは DB を読むので、終わったら結果を返す(それまでは「結果待ち」の入れ物を返しておく)
                    val songId = args.getLong(PLAYBACK_ARG_SONG_ID, 0L)
                    val isPlaySong = customCommand.customAction == PLAYBACK_CMD_PLAY_SONG
                    val result = SettableFuture.create<SessionResult>()
                    scope.launch {
                        val started = if (isPlaySong) playSingle(session.player, songId) else startNew(session.player)
                        val extras = Bundle().apply { putBoolean(PLAYBACK_RESULT_STARTED, started) }
                        result.set(SessionResult(SessionResult.RESULT_SUCCESS, extras))
                    }
                    return result
                }
                PLAYBACK_CMD_DISCARD, PLAYBACK_CMD_SKIP -> {
                    if (customCommand.customAction == PLAYBACK_CMD_DISCARD) discard(session.player) else skip(session.player)
                    val done = SettableFuture.create<SessionResult>()
                    done.set(SessionResult(SessionResult.RESULT_SUCCESS))
                    return done
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
        }
    }
}

