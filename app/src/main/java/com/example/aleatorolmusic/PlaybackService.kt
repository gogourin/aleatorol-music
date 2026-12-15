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
・プレイリストから外れた曲はメモリからも捨てる。停止したら全部捨てる(検索からの再生の曲は残す)。
音量(docs/音量仕様.txt):
・曲ごとに「足す量(dB)」を、曲を選んだときに決めて MediaItem に入れておく(NextSongPicker.kt・VolumeLevel.kt)。
  曲が変わったら(onMediaItemTransition)それを当てる(AudioLevel.apply。プレイヤーごと)。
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
検索からの再生(docs/検索モード仕様.txt 第5節。開発者の決定 2026-12-13):
・シャッフル再生とは別のプレイヤー(searchPlayer)で流す。画面下の3つのボタン・通知・ロック画面は、シャッフル再生だけを動かす。
  検索からの再生は、検索モードの一覧の ▶ / ⏸ だけで動かす。
・お互いに干渉するのは2つだけ:
  検索からの再生が始まる(再開も)→ シャッフル再生を一時停止 / シャッフル再生が始まる(再開も)→ 検索からの再生を一時停止。
・検索からの曲は1曲だけ。最後まで流れたら止まる(次の曲は無い)。再生履歴の経路は OTHER(アツさは最後まで再生したときだけ)。
・シャッフル再生中に検索から流した曲が最後まで流れたら、一時停止したシャッフル再生を再開する(2026-12-13 の開発者の決定)。
・音量補正・オフロードは、プレイヤーごとに持つ(AudioLevel)。メモリに読み込んだ曲は、両方のプレイヤーの曲を残す(trimMemory)。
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
import android.content.Context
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
import androidx.media3.common.ForwardingPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// 画面から送る独自の命令「新しく再生を始める(1曲目を選んで鳴らす)」の名前。
// ふつうの play() は「いまの曲を鳴らす」なので、停止中(曲が無い)からの開始は、この命令で頼む
const val PLAYBACK_CMD_START = "com.example.aleatorolmusic.START_NEW"

// 上の命令の結果に入れる値の名前。true = 始められた / false = 流せる曲が無かった
const val PLAYBACK_RESULT_STARTED = "started"

// 独自の命令「検索からの再生で、この1曲を流す」。曲IDは PLAYBACK_ARG_SONG_ID に入れる。
// 結果は PLAYBACK_RESULT_STARTED(false = 曲が無い・ファイルの場所が分からない)
const val PLAYBACK_CMD_PLAY_SONG = "com.example.aleatorolmusic.PLAY_SONG"
const val PLAYBACK_ARG_SONG_ID = "songId"
// 上の命令に付ける「記録しない」印(true = 楽曲情報修正画面からの試し聴き。再生履歴・アツさ・再生回数に何も残さない。
// 「アツさは動かさない」は仮決定 2026-12-15。docs/再生仕様.txt 第11節)
const val PLAYBACK_ARG_NO_RECORD = "noRecord"

// 独自の命令「検索からの再生を一時停止 / 再開」
const val PLAYBACK_CMD_SEARCH_PAUSE = "com.example.aleatorolmusic.SEARCH_PAUSE"
const val PLAYBACK_CMD_SEARCH_RESUME = "com.example.aleatorolmusic.SEARCH_RESUME"

// 独自の命令: 曲の情報のカード(InfoCard.kt)のシークバーから(docs/再生仕様.txt 第5節)。
// どちらのプレイヤーかを PLAYBACK_ARG_TARGET に入れる(CARD_TARGET_SHUFFLE / CARD_TARGET_SEARCH)
//   PLAYBACK_CMD_CARD_SEEK    … この位置へ動かす(PLAYBACK_ARG_POSITION_MS)
//   PLAYBACK_CMD_CARD_RESTART … 最初から再生し直す(いまの再生を行方不明で閉じて、同じ曲の新しい再生として始める)
//   PLAYBACK_CMD_CARD_SKIP    … スキップ(シャッフル再生: 次の曲へ / 検索からの再生: やめて、止めていたシャッフル再生を再開)
const val PLAYBACK_CMD_CARD_SEEK = "com.example.aleatorolmusic.CARD_SEEK"
const val PLAYBACK_CMD_CARD_RESTART = "com.example.aleatorolmusic.CARD_RESTART"
const val PLAYBACK_CMD_CARD_SKIP = "com.example.aleatorolmusic.CARD_SKIP"
const val PLAYBACK_ARG_TARGET = "target"
const val PLAYBACK_ARG_POSITION_MS = "positionMs"
const val CARD_TARGET_SHUFFLE = 0
const val CARD_TARGET_SEARCH = 1

// 独自の命令「アンコール」: シャッフル再生の次の曲を、この曲(PLAYBACK_ARG_SONG_ID)にする。
// 結果は PLAYBACK_RESULT_STARTED(false = シャッフル再生をしていない・ファイルが無い)
const val PLAYBACK_CMD_ENCORE = "com.example.aleatorolmusic.ENCORE"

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

// オフロードの見張り(docs/再生仕様.txt 第9節「mp3 で止まる件」):
// 流すはずなのに、オフロードのまま「読込中」がこれ以上続いたら、その曲だけオフロードを切る(作り直して流れ出す)
private const val OFFLOAD_STALL_MS = 4_000L

// オフロードの有無が変わる曲の境目で、前の音の出口が閉じ終わるのを待つ時間の上限(ミリ秒)。
// ふつうは「閉じた」の知らせ(onAudioTrackReleased)ですぐ進む。知らせが来なくても、この時間で進む
private const val TRACK_RELEASE_WAIT_MS = 1_000L

// 再生できない曲が続いたとき、次を試すまでに少し待つ(全部の曲が再生できない場合に、休みなく回り続けないように)
private const val ERROR_RETRY_DELAY_MS = 300L

class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    // この中で動かす非同期の処理(曲選びのDB読み込み)。サービスが終わるときに全部止める
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 「次の1曲」を選んでいる最中の処理(二重に足さないため)
    private var appendJob: Job? = null

    // いまの再生(再生開始から再生破棄まで)の抽選のしかた(NextSongPicker.kt)。停止中は null。
    // 再生開始の時点の A・B・出やすさで決めて、再生破棄するまで変えない(docs/通常モード仕様.txt 第5節)
    private var shuffleSession: ShuffleSession? = null

    // 音量補正とオフロード(プレイヤーごと)。シャッフル再生用と、検索からの再生用
    private var shuffleLevel: AudioLevel? = null
    private var searchLevel: AudioLevel? = null

    // 検索からの再生のプレイヤー(シャッフル再生とは別。MediaSession にはつながない)と、その再生履歴
    private var searchPlayer: ExoPlayer? = null
    private var searchPlaying: PlaySession? = null
    // その他の再生で、いま流している曲を記録するか(false = 楽曲情報修正画面からの試し聴き。
    // 再生履歴の行を作らないので、アツさも再生回数も変わらない)
    private var searchRecords = true
    // 検索からの再生が、流れていたシャッフル再生を一時停止したか(検索の曲が最後まで流れたら、シャッフル再生を再開する)。
    // 自分でシャッフル再生を始めた(再開した)ら false に戻す
    private var resumeShuffleAfterSearch = false

    // いま流している1回分の再生(履歴の行と対応)。終わり方が決まったら閉じて null にする
    private var playing: PlaySession? = null

    // シャッフル再生のプレイヤーそのもの。MediaSession には SessionPlayer(下)で包んで渡す。
    // このクラスの中の処理は、包んだほうではなく、こちらを直接さわる(イヤホンの振り分けを通さないように)
    private var shufflePlayer: ExoPlayer? = null

    // イヤホンの操作が、どちらの再生に効くか(docs/再生仕様.txt 第10節)。
    // 「直近に再生状態が切り替わった(人が切り替えた)ほう」。SHUFFLE = シャッフル再生、OTHER = その他の再生(検索からの再生)
    private enum class Touch { SHUFFLE, OTHER }
    private var lastTouched = Touch.SHUFFLE
    // true の間は、再生状態が切り替わっても「触った」に数えない(片方が始まったら、もう片方を止める、などの自動の切り替え)
    private var quiet = false
    // true = 次の SessionPlayer.play() で、その他の再生を切り替える(onPlaybackResumption が立てる。下の説明)
    private var toggleSearchOnNextPlay = false

    // オフロードの有無が変わる曲の境目で、音の出口を閉じてから次の曲を始める処理(docs/再生仕様.txt 第9節)
    private var switchJob: Job? = null
    // 音の出口が閉じ終わったら完了にする(switchToNext が待つ)
    private var trackReleased: CompletableDeferred<Unit>? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // 前に落ちて閉じられなかった再生履歴を、行方不明として閉じる(このプロセスで1回だけ)
        PlayLogRecorder.recoverPendingOnce(this)
        createNotificationChannel(this)   // お知らせの通知(ファイルが見つからない など)を、画面を開く前でも出せるように
        val player = buildPlayer()
        shufflePlayer = player
        player.addListener(PlayerEvents(player))
        shuffleLevel = AudioLevel(player, isShuffle = true)
        // 検索からの再生のプレイヤー(同じ作り。別の音のセッションになるので、音量補正も別に持つ)
        val sp = buildPlayer()
        sp.addListener(SearchEvents(sp))
        searchPlayer = sp
        searchLevel = AudioLevel(sp, isShuffle = false).also { it.setOffload(true) }
        // 曲の情報のカードのシークバーが、位置を読む口(同じプロセス・同じスレッドなので直接読む。PlayerConnection.kt)
        PlayerPositions.search = { positionOf(sp) }
        PreviewControl.stop = { stopPreview() }   // 楽曲情報修正画面を閉じたときに呼ばれる
        PlayerPositions.shuffle = { positionOf(player) }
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
                trackReleased?.complete(Unit)   // 閉じ終わるのを待っていたら、進んでよい(switchToNext)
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
        shuffleLevel?.setOffload(true)   // 基本はオフロードを頼む
        // MediaSession には包んだプレイヤーを渡す(イヤホンの操作の振り分け。SessionPlayer)
        session = MediaSession.Builder(this, SessionPlayer(player))
            .setCallback(SessionCallback())
            .build()
    }

    // 再生のプレイヤーを1つ作る(シャッフル再生用・検索からの再生用で同じ作り)
    @OptIn(UnstableApi::class)
    private fun buildPlayer(): ExoPlayer {
        // ファイルを開くとき、メモリに読み込んであればメモリから読む(SongMemoryCache.kt)
        val mediaSourceFactory = DefaultMediaSourceFactory(MemoryFirstDataSource.Factory(DefaultDataSource.Factory(this)))
        // 大きい曲(メモリに載せない曲)を、まとめて読ませる設定(案B)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(LOAD_MIN_BUFFER_MS, LOAD_MAX_BUFFER_MS, LOAD_FOR_PLAYBACK_MS, LOAD_FOR_REBUFFER_MS)
            .setTargetBufferBytes(LOAD_TARGET_BYTES)
            .build()
        return ExoPlayer.Builder(this)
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
    }

    // 画面や通知などが、このサービスにつなごうとしたときに、窓口(MediaSession)を渡す
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // アプリを履歴から消したら、再生を止めてサービスも終わる(開発者の決定 Q4)
    override fun onTaskRemoved(rootIntent: Intent?) {
        shufflePlayer?.let { stopAll(it) }
        stopSearch()
        stopSelf()
    }

    override fun onDestroy() {
        PlaybackDebugLog.snapshotProvider = null
        endSession(PlayResult.LOST, null, null)
        closeSearchSession(PlayResult.LOST, null, null)
        scope.cancel()
        SongMemoryCache.clear()
        shuffleLevel?.release()
        searchLevel?.release()
        searchPlayer?.release()
        searchPlayer = null
        SearchPlayback.now.value = SearchNow(null, false)
        PlayerPositions.search = null
        PreviewControl.stop = null
        PlayerPositions.shuffle = null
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
    // fresh = 停止中の ▶ から(A・B を読み直して、抽選のしかたを決め直す)。
    // false = 再生中の立て直し(最後まで流れきった・再生できなかった)。いまの抽選のしかたのまま
    private suspend fun startNew(player: Player, fresh: Boolean): Boolean {
        appendJob?.cancel()
        if (fresh || shuffleSession == null) {
            shuffleSession = withContext(Dispatchers.IO) { NextSongPicker.begin(this@PlaybackService) }
        }
        val item = pickNext(null)
        if (item == null) {
            stopAll(player)
            return false
        }
        player.setMediaItem(item)
        player.prepare()
        player.play()
        return true
    }

    // ---------- 曲の情報のカードからの操作(InfoCard.kt。docs/再生仕様.txt 第5節) ----------

    // プレイヤーのいまの曲・位置・長さ(カードのシークバー用)
    private fun positionOf(p: Player) =
        PlayerPosition(p.currentMediaItem?.mediaId?.toLongOrNull(), p.currentPosition, p.duration)

    // シークバーで動かした位置へ。search = 検索からの再生のプレイヤーか
    private fun cardSeek(shuffle: Player, search: Boolean, positionMs: Long) {
        val p: Player = if (search) searchPlayer ?: return else shuffle
        if (p.mediaItemCount == 0) return
        p.seekTo(positionMs.coerceAtLeast(0L))
    }

    // 最初から再生し直す: いまの再生をすぐに行方不明で閉じて、同じ曲を新しい再生として始める(再生履歴に新しい行)
    private fun cardRestart(shuffle: Player, search: Boolean) {
        if (search) {
            val sp = searchPlayer ?: return
            val id = sp.currentMediaItem?.mediaId?.toLongOrNull() ?: return
            closeSearchSession(PlayResult.LOST, sp.currentPosition, sp.duration)
            sp.seekTo(0L)
            if (searchRecords) beginSearchSession(id)   // 試し聴きなら、記録は作らない
            return
        }
        if (shuffle.mediaItemCount == 0) return
        endSession(PlayResult.LOST, shuffle.currentPosition, shuffle.duration)   // playing = null になる
        // 頭へ戻す。3秒以上流していたなら、ここで onPositionDiscontinuity の「冒頭に巻き戻された」が呼ばれて
        // 新しい再生が始まる(閉じる分は上で閉じたので何もしない)。呼ばれなかったときは、下で始める
        shuffle.seekTo(shuffle.currentMediaItemIndex, 0L)
        if (playing == null) beginSession(shuffle.currentMediaItem)
    }

    // スキップ。シャッフル再生: 次の曲へ(ふつうのスキップと同じ。飛ばす前の位置が c)。
    // 検索からの再生: スキップとして閉じてやめ、検索の曲のために一時停止していたシャッフル再生を再開する
    private fun cardSkip(shuffle: ExoPlayer, search: Boolean) {
        if (!search) {
            lastTouched = Touch.SHUFFLE
            if (shuffle.mediaItemCount > 0) skipShuffle(shuffle)
            return
        }
        val sp = searchPlayer ?: return
        if (sp.mediaItemCount == 0) return
        closeSearchSession(PlayResult.SKIP, sp.currentPosition, sp.duration)
        stopSearch()
        if (resumeShuffleAfterSearch) {
            resumeShuffleAfterSearch = false
            if (shuffle.mediaItemCount > 0) shuffle.play()
        }
    }

    // アンコール: シャッフル再生の次の曲を、この曲にする(すでに選んであった次の曲は捨てる)。
    // シャッフル再生をしていない・ファイルが無いなら、何も変えずに false
    private suspend fun encore(shuffle: Player, songId: Long): Boolean {
        if (shuffle.mediaItemCount == 0) return false
        appendJob?.cancel()   // いま次の曲を選んでいる途中なら、やめる(あとから足されないように)
        val item = withContext(Dispatchers.IO) {
            val found = NextSongPicker.itemForSong(this@PlaybackService, songId, "アンコール")
                ?: return@withContext null                                   // 曲が無い・置き場が分からない
            val uri = found.localConfiguration?.uri ?: return@withContext null
            val path = uri.path ?: return@withContext null
            if (!java.io.File(path).exists()) return@withContext null      // ファイルが無い
            SongMemoryCache.load(uri)
            found
        } ?: return false
        if (shuffle.mediaItemCount == 0) return false   // 選んでいる間に再生破棄された
        val next = shuffle.currentMediaItemIndex + 1
        if (next < shuffle.mediaItemCount) shuffle.removeMediaItems(next, shuffle.mediaItemCount)
        shuffle.addMediaItem(item)
        updatePauseAtEnd()   // アンコールの曲とオフロードの有無が違えば、境目で止まるようにする
        trimMemory()   // 捨てた次の曲を、メモリからも捨てる
        return true
    }

    // ---------- 検索からの再生(シャッフル再生とは別のプレイヤー) ----------

    // 検索からの再生で、この1曲を流す。曲が無い・ファイルの場所が分からなければ、何も変えずに false。
    // 流していた検索の曲があれば、それは行方不明で閉じる(経路 OTHER なのでアツさは変わらない)。
    // record = false: 楽曲情報修正画面からの試し聴き。再生履歴の行を作らない(アツさ・再生回数も変わらない)
    private suspend fun playSearch(songId: Long, record: Boolean = true): Boolean {
        val sp = searchPlayer ?: return false
        val item = withContext(Dispatchers.IO) {
            val found = NextSongPicker.itemForSong(this@PlaybackService, songId)
            found?.localConfiguration?.uri?.let { u -> SongMemoryCache.load(u) }
            found
        } ?: return false
        closeSearchSession(PlayResult.LOST, sp.currentPosition, sp.duration)
        searchRecords = record
        sp.setMediaItem(item)
        sp.prepare()
        sp.play()   // → SearchEvents.onPlayWhenReadyChanged が、シャッフル再生を一時停止する
        if (record) beginSearchSession(songId)
        trimMemory()
        return true
    }

    // 検索からの再生を止めて、曲も空にする(アプリを履歴から消したとき・最後まで流れたとき・再生できなかったとき)
    private fun stopSearch() {
        val sp = searchPlayer ?: return
        closeSearchSession(PlayResult.LOST, sp.currentPosition, sp.duration)
        sp.stop()
        sp.clearMediaItems()
        searchLevel?.release()
        trimMemory()
        publishSearch()
    }

    // 試し聴き(記録しない再生)をやめる。楽曲情報修正画面を閉じたとき(PreviewControl.stop から)。
    // 試し聴きのために一時停止していたシャッフル再生があれば、再開する。
    // その他の再生が、記録する再生(検索からの再生)なら何もしない(試し聴きのあとに検索から流した曲は止めない)
    private fun stopPreview() {
        val sp = searchPlayer ?: return
        if (searchRecords || sp.mediaItemCount == 0) return
        stopSearch()
        if (resumeShuffleAfterSearch) {
            resumeShuffleAfterSearch = false
            shufflePlayer?.let { if (it.mediaItemCount > 0) it.play() }
        }
    }

    // 検索からの再生の状態を、画面へ知らせる(SearchPlayback。同じプロセスなので直接渡す)
    private fun publishSearch() {
        val sp = searchPlayer
        val id = sp?.currentMediaItem?.mediaId?.toLongOrNull()
        SearchPlayback.now.value = SearchNow(id, id != null && sp?.playWhenReady == true)
    }

    // メモリに読み込んだ曲のうち、両方のプレイヤーのプレイリストに無いものを捨てる
    private fun trimMemory() {
        val keep = HashSet<String>()
        val players = listOfNotNull(shufflePlayer, searchPlayer)
        for (p in players) {
            for (j in 0 until p.mediaItemCount) {
                p.getMediaItemAt(j).localConfiguration?.uri?.toString()?.let { keep += it }
            }
        }
        SongMemoryCache.retainOnly(keep)
    }

    private fun beginSearchSession(songId: Long) {
        val s = PlaySession(songId)
        searchPlaying = s
        val db = AppDatabase.get(this)
        val now = System.currentTimeMillis()
        PlayLogRecorder.launch { s.logId = PlayLogRecorder.start(db, songId, PlayRoute.OTHER, now) }
    }

    private fun closeSearchSession(result: Int, positionMs: Long?, durationMs: Long?) {
        val s = searchPlaying ?: return
        searchPlaying = null
        closeSession(s, result, positionMs, durationMs)
    }

    // 検索からの再生のプレイヤーの出来事への反応
    private inner class SearchEvents(private val sp: ExoPlayer) : Player.Listener {
        // 再生が始まった(再開も)→ シャッフル再生を一時停止する(干渉その1)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // 人が切り替えた(再生・一時停止)なら、イヤホンの操作は、こちら(その他の再生)に効くようになる
            if (!quiet && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) lastTouched = Touch.OTHER
            if (!playWhenReady) return
            val shuffle = shufflePlayer ?: return
            if (shuffle.playWhenReady) {
                quietly { shuffle.pause() }
                resumeShuffleAfterSearch = true   // 終わったら再開する(下の STATE_ENDED)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null) searchLevel?.apply(mediaItem)   // この曲の音量にする
        }

        // 最後まで流れた → 完走で閉じて、止まる(次の曲は無い)。
        // シャッフル再生を一時停止させていたなら、再開する(一時停止のあとに再生破棄されていれば、曲が無いので何もしない)
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && sp.mediaItemCount > 0) {
                closeSearchSession(PlayResult.COMPLETE, null, sp.duration)
                stopSearch()
                if (resumeShuffleAfterSearch) {
                    resumeShuffleAfterSearch = false
                    shufflePlayer?.let { if (it.mediaItemCount > 0) it.play() }
                }
            }
        }

        // 再生できなかった → 記録して止まる(アツさは変えない)
        override fun onPlayerError(error: PlaybackException) {
            closeSearchSession(PlayResult.ERROR, sp.currentPosition, sp.duration)
            stopSearch()
        }

        override fun onEvents(player: Player, events: Player.Events) = publishSearch()
    }

    // ---------- 音量とオフロード(プレイヤーごと) ----------

    // 1つのプレイヤーの、音量補正(LoudnessEnhancer)とオフロードの状態。
    // isShuffle = シャッフル再生のプレイヤーか(デバッグ表示 OffloadStatus と記録は、シャッフル再生のものだけ)
    private inner class AudioLevel(private val player: ExoPlayer, private val isShuffle: Boolean) {
        // オフロードの見張り(OFFLOAD_STALL_MS 待つ処理)。null = 見張っていない
        private var stallJob: Job? = null

        init {
            // 再生の様子が変わるたびに、オフロードで止まっていないかを見る
            player.addListener(object : Player.Listener {
                override fun onEvents(p: Player, events: Player.Events) = watchStall()
            })
        }
        // 音量を上げるときだけ使う、Android の音の効果。上げない曲では外す(null)
        var enhancer: LoudnessEnhancer? = null
            private set

        // オフロードをいま頼んでいるか(null = まだ一度も決めていない)。同じ値を何度も設定しないため
        var offloadOn: Boolean? = null
            private set

        private fun log(text: String) {
            PlaybackDebugLog.add(if (isShuffle) text else "[検索] $text")
        }

        // いまの曲の「足す量(dB)」を当てる。下げるのは player.volume、上げるのは LoudnessEnhancer
        @OptIn(UnstableApi::class)
        fun apply(item: MediaItem) {
            val gainDb = item.mediaMetadata.extras?.getDouble(EXTRA_GAIN_DB, 0.0) ?: 0.0
            log("音量を当てる: 曲${item.mediaId} 足す量${"%.2f".format(gainDb)}dB 位置${player.currentPosition}ms")
            if (gainDb <= 0.0 && isMp3(item)) {
                // mp3 はオフロードしない(docs/再生仕様.txt 第9節「mp3 で止まる件」。実機で、オフロードの mp3 が
                // 曲の頭の「読込中」のまま止まった)。下げるのは player.volume なので、オフロードなしでもふつうに効く
                release()
                setOffload(false)
                player.volume = volumeOfGain(gainDb)
                return
            }
            if (gainDb <= 0.0) {
                // 下げる(または そのまま)の曲は、オフロードで流す。
                // ※ 以前は「オフロードに戻したら、曲を頭から流し直す」対策(docs/再生仕様.txt 第9節「無音の不具合」)を
                //   していたが、曲の頭から音がある曲では流し直しがはっきり聞こえて変なので、やめた(開発者の決定 2026-12-13)。
                //   止まったときの見張り(watchStall)は残している
                release()
                setOffload(true)
                player.volume = volumeOfGain(gainDb)
                return
            }
            setOffload(false)             // 上げる曲は、オフロードを切ってから音の効果をかける
            player.volume = 1f
            val sessionId = player.audioSessionId
            try {
                val e = enhancer ?: LoudnessEnhancer(sessionId).also { enhancer = it }
                e.setTargetGain((gainDb * 100).toInt())   // 単位は mB(100分の1 dB)
                e.enabled = true
                log("効果(LoudnessEnhancer)をかけた: ${(gainDb * 100).toInt()}mB セッション$sessionId")
            } catch (ex: Exception) {
                // 端末が音の効果に対応していない → 上げずに流す
                log("効果をかけられなかった: $ex")
                release()
            }
        }

        // オフロードを頼む / 切る。値が変わるときだけ、再生の部品の設定(TrackSelectionParameters)を書き換える。
        // 書き換えると音を出す部品が作り直されるので、短い途切れが出ることがある
        @OptIn(UnstableApi::class)
        fun setOffload(on: Boolean) {
            if (offloadOn == on) return
            log("オフロードを ${if (on) "頼む" else "切る"}(前: $offloadOn)位置${player.currentPosition}ms")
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
            if (isShuffle) {
                OffloadStatus.setRequested(on)
                updatePauseAtEnd()   // いまのやり方が変わったので、次の曲の境目で止まるかを決め直す
            }
        }

        // この曲をオフロードで流したいか(apply と同じ決め方): 下げる(またはそのまま)の曲で、mp3 でない
        fun wantsOffload(item: MediaItem): Boolean {
            val gainDb = item.mediaMetadata.extras?.getDouble(EXTRA_GAIN_DB, 0.0) ?: 0.0
            return gainDb <= 0.0 && !isMp3(item)
        }

        // 曲のファイルが mp3 か(ファイル名の拡張子で見る。NextSongPicker の itemOf は file:// で入れている)
        private fun isMp3(item: MediaItem): Boolean =
            item.localConfiguration?.uri?.lastPathSegment?.lowercase()?.endsWith(".mp3") == true

        // オフロードの見張り。「流すはず(playWhenReady)なのに、オフロードのまま読込中」が OFFLOAD_STALL_MS 続いたら、
        // この曲だけオフロードを切る(音の出口が作り直されて流れ出す)。次の曲に変わったら apply がまた決め直す
        private fun watchStall() {
            val stalled = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING && offloadOn == true
            if (!stalled) {
                stallJob?.cancel()
                stallJob = null
                return
            }
            if (stallJob != null) return   // もう見張っている
            val item = player.currentMediaItem
            stallJob = scope.launch {
                delay(OFFLOAD_STALL_MS)
                stallJob = null
                val still = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING &&
                    offloadOn == true && player.currentMediaItem == item
                if (still) {
                    log("オフロードのまま${OFFLOAD_STALL_MS}ms 読込中で止まっていたので、この曲はオフロードを切る(曲${item?.mediaId})")
                    setOffload(false)
                }
            }
        }

        // 音の効果を外す
        fun release() {
            if (enhancer != null) log("効果(LoudnessEnhancer)を外した")
            try {
                enhancer?.release()
            } catch (e: Exception) {
            }
            enhancer = null
        }
    }

    // 次の1曲を選ぶ(DBを読むので IO スレッドで)。
    // 選んだら、そのファイルをすぐにまるごとメモリに読み込む(節電。読めなくても、ふつうにファイルから流れる)
    // current = いま流れている曲の ID(同じ曲が出たら1回だけ選び直す)。再生開始のときは null
    private suspend fun pickNext(current: Long?): MediaItem? =
        withContext(Dispatchers.IO) {
            val s = shuffleSession ?: return@withContext null
            val item = NextSongPicker.pick(this@PlaybackService, s, current)
            item?.localConfiguration?.uri?.let { SongMemoryCache.load(it) }
            item
        }

    // 再生をやめて、曲も空にする(=停止の状態。通知も消える)
    private fun stopAll(player: Player) {
        switchJob?.cancel()                       // 曲の境目の切り替えを待っていたら、やめる
        endSession(PlayResult.LOST, null, null)   // 途中で止めた = 行方不明
        shuffleSession = null                     // 抽選のしかたも捨てる(次の再生開始で決め直す)
        player.stop()
        player.clearMediaItems()
        trimMemory()   // メモリに読み込んだ曲も捨てる(検索からの再生の曲は残す)
    }

    // いまの曲が最後なら、次の1曲を選んで足しておく
    private fun ensureNextQueued(player: Player) {
        if (player.mediaItemCount == 0) return
        if (player.currentMediaItemIndex < player.mediaItemCount - 1) return   // もう次がある
        if (appendJob?.isActive == true) return                                // いま選んでいる
        val current = player.currentMediaItem?.mediaId?.toLongOrNull()
        appendJob = scope.launch {
            val item = pickNext(current) ?: return@launch
            if (player.mediaItemCount > 0) {
                player.addMediaItem(item)
                updatePauseAtEnd()   // 次の曲とオフロードの有無が違えば、いまの曲の終わりで止まるようにする
            }
        }
    }

    // ---------- オフロードの有無が変わる曲の境目(docs/再生仕様.txt 第9節「曲の頭が二重になる件」) ----------
    // 次の曲とオフロードの有無が違うときは、つなぎ目なしで次の曲へ進まない(進んでから切り替えると、音の出口が
    // 作り直されて、曲の頭が二重に聞こえることがあった)。代わりに:
    //   いまの曲の終わりで止まる(pauseAtEndOfMediaItems)→ 音の出口を閉じる(stop)→ 閉じ終わるのを待つ
    //   → 次の曲のやり方(オフロードの有無)にする → 次の曲を頭から始める
    // 境目に、ごく短い無音が入る(上げる曲・mp3 の前後だけ)。

    // 次の曲がいまの曲とオフロードの有無が違うなら、いまの曲の終わりで止まるようにする(違わなければ、つなぎ目なしで進む)
    private fun updatePauseAtEnd() {
        val player = shufflePlayer ?: return
        val level = shuffleLevel ?: return
        val i = player.currentMediaItemIndex
        val next = if (i + 1 < player.mediaItemCount) player.getMediaItemAt(i + 1) else null
        player.pauseAtEndOfMediaItems = next != null && level.offloadOn != level.wantsOffload(next)
    }

    // 曲の終わりで止まった(オフロードの有無が変わる境目)→ 完走として閉じて、次の曲へ
    private fun switchAtEnd(player: ExoPlayer) {
        val next = player.currentMediaItemIndex + 1
        if (next >= player.mediaItemCount) return
        endSession(PlayResult.COMPLETE, null, player.duration)
        switchToNext(player, next, resume = true)   // 流していた途中で止まったので、次の曲は流す
    }

    // 音の出口を閉じて、閉じ終わってから、次の曲(next 番目)を、その曲のやり方で頭から始める。
    // いまの曲の再生は、呼ぶ側が先に閉じておくこと(完走・スキップ)。
    // resume = 次の曲を流すか(false なら、一時停止のまま次の曲の頭で待つ。一時停止中のスキップ)
    private fun switchToNext(player: ExoPlayer, next: Int, resume: Boolean) {
        switchJob?.cancel()
        switchJob = scope.launch {
            PlaybackDebugLog.add("オフロードの有無が変わるので、音の出口を閉じてから次の曲を始める")
            val released = CompletableDeferred<Unit>()
            trackReleased = released
            player.stop()   // 音の出口を閉じる(閉じ終わると onAudioTrackReleased → released が完了する)
            withTimeoutOrNull(TRACK_RELEASE_WAIT_MS) { released.await() }
            trackReleased = null
            if (player.mediaItemCount <= next) return@launch   // 待っている間に再生破棄された
            shuffleLevel?.apply(player.getMediaItemAt(next))   // 次の曲のやり方(オフロードの有無・音量)にする
            // 次の曲の頭へ(→ onPositionDiscontinuity。いまの曲は閉じてあるので、新しい再生が始まるだけ)
            player.seekTo(next, 0L)
            player.prepare()
            if (resume) quietly { player.play() }
        }
    }

    // シャッフル再生のスキップ(画面下のボタン・通知・イヤホン・曲の情報のカード)。
    // 次の曲とオフロードの有無が違えば、音の出口を閉じてから次の曲へ。同じなら、ふつうに次の曲へ
    private fun skipShuffle(player: ExoPlayer) {
        val next = player.currentMediaItemIndex + 1
        if (next >= player.mediaItemCount) return   // 次の曲がまだ無い(選んでいる途中)
        if (player.pauseAtEndOfMediaItems) {
            endSession(PlayResult.SKIP, player.currentPosition, player.duration)   // 飛ばす前の位置が c
            switchToNext(player, next, resume = player.playWhenReady)   // 一時停止中なら、一時停止のまま
        } else {
            player.seekToNextMediaItem()   // → onPositionDiscontinuity でスキップとして閉じる
        }
    }

    // 自動の切り替え(片方が始まったらもう片方を止める など)を、「人が触った」に数えないで行う
    private inline fun quietly(block: () -> Unit) {
        val before = quiet
        quiet = true
        try {
            block()
        } finally {
            quiet = before
        }
    }

    // 終わった曲(いまの曲より前)をプレイリストから消す。「前の曲へ」は作らないので要らない
    private fun dropPlayed(player: Player) {
        val i = player.currentMediaItemIndex
        if (i > 0) player.removeMediaItems(0, i)
        // プレイリストに残っている曲(いまの曲・次の曲。検索からの再生の曲も)以外は、メモリからも捨てる
        trimMemory()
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
        val level = shuffleLevel
        val effect = level?.enhancer?.let {
            try { "あり(有効=${it.enabled} 目標=${it.targetGain}mB)" } catch (e: Exception) { "あり(読めない: $e)" }
        } ?: "なし"
        return "様子: 再生中=${player.isPlaying} 状態=${player.playbackState} 曲=${player.currentMediaItem?.mediaId} " +
            "位置=${player.currentPosition}ms 長さ=${player.duration}ms 音量=${player.volume} " +
            "端末の音量=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)} " +
            "端末が鳴っていると思っているか=${am.isMusicActive} 効果=$effect 頼んでいるオフロード=${level?.offloadOn} " +
            "セッション=${player.audioSessionId}\n" +
            OffloadStatus.state.value.debugText()
    }

    // ---------- 曲が変わったときの通知(Notifications.kt。docs/通常モード仕様.txt 第4節) ----------

    // 通知設定が「曲名と作者のみ」以上なら、曲名・表示作者(・歌詞・デバッグ情報)の通知を出す。
    // 出さない設定なら、DB も読まずにすぐ戻る(節電)
    private fun notifySongChanged(item: MediaItem) {
        val level = NotifyStore.level(this)
        if (!level.songs) return
        val songId = item.mediaId.toLongOrNull() ?: return
        val from = item.mediaMetadata.extras?.getString(EXTRA_DRAWN_FROM)
        val gainDb = item.mediaMetadata.extras?.getDouble(EXTRA_GAIN_DB, 0.0) ?: 0.0
        val path = item.localConfiguration?.uri?.path
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                val db = AppDatabase.get(this@PlaybackService)
                val song = db.songDao().getById(songId) ?: return@withContext null
                val lines = ArrayList<String>()
                lines += song.displayAuthor.ifBlank { "(作者なし)" }
                if (level.lyrics) {
                    // 歌詞: その曲の歌詞。無ければ、元のボーカル版(オフボーカル版のとき)の歌詞
                    val extra = db.songExtraDao()
                    val lyrics = extra.getLyrics(songId) ?: song.lyricsFromSongId?.let { extra.getLyrics(it) }
                    if (!lyrics.isNullOrBlank()) lines += "\n" + lyrics
                }
                if (level.debug) {
                    lines += "\n曲ID $songId / 選んだところ: ${from ?: "?"} / 足す量 ${"%.2f".format(gainDb)}dB\nファイル: $path"
                }
                song.title.ifBlank { "(無題)" } to lines.joinToString("\n")
            } ?: return@launch
            notifySong(this@PlaybackService, text.first, text.second)
        }
    }

    // ---------- 再生履歴とアツさ(PlayLog.kt) ----------

    // 1回分の再生。logId は書き込み用のスレッドで行を足したあとに入る(0 = まだ・失敗)
    private class PlaySession(val songId: Long) {
        @Volatile var logId: Long = 0
    }

    // この曲の再生を始めたことを記録する(いまの再生が開いていたら、先に行方不明で閉じる)
    private fun beginSession(item: MediaItem?) {
        endSession(PlayResult.LOST, null, null)
        val songId = item?.mediaId?.toLongOrNull() ?: return   // mediaId = 楽曲ID(NextSongPicker.kt)
        val s = PlaySession(songId)
        playing = s
        val db = AppDatabase.get(this)
        val now = System.currentTimeMillis()
        PlayLogRecorder.launch { s.logId = PlayLogRecorder.start(db, songId, PlayRoute.SHUFFLE, now) }
    }

    // いまの再生を閉じる。positionMs = c(スキップの位置)、durationMs = t(分からなければ null。DB の長さを使う)。
    // 完走なら c = t にする
    private fun endSession(result: Int, positionMs: Long?, durationMs: Long?) {
        val s = playing ?: return
        playing = null
        closeSession(s, result, positionMs, durationMs)
    }

    // 1回分の再生を閉じる(シャッフル再生・検索からの再生で共通)。履歴の行に終わり方・c・t を書く
    private fun closeSession(s: PlaySession, result: Int, positionMs: Long?, durationMs: Long?) {
        val t = durationMs?.takeIf { it > 0 && it != C.TIME_UNSET }?.let { it / 1000.0 }
        val c = if (result == PlayResult.COMPLETE) t else positionMs?.takeIf { it >= 0 }?.let { it / 1000.0 }
        val db = AppDatabase.get(this)
        val ctx = this
        PlayLogRecorder.launch {
            val id = s.logId
            if (id <= 0) return@launch
            val change = PlayLogRecorder.finish(db, id, result, c, t)
            // アツさが変わったら、デバッグ用の通知(「ありとあらゆるもの」のときだけ。Notifications.kt)。
            // ほかの設定のときは、曲名も読まずにここで終わる(節電)
            if (change != null && NotifyStore.level(ctx).debug) notifyHotChange(ctx, db, change)
        }
    }

    // アツさの変化のデバッグ用の通知: 「アツさ: 曲名」/ 終わり方・b・前 → 後(差)
    private suspend fun notifyHotChange(ctx: Context, db: AppDatabase, ch: HotChange) {
        val title = db.songDao().nowPlayingInfo(ch.songId)?.title?.ifBlank { "(無題)" } ?: "(曲ID ${ch.songId})"
        val how = when (ch.result) {
            PlayResult.COMPLETE -> "完走"
            PlayResult.SKIP -> "スキップ"
            PlayResult.LOST -> "行方不明"
            PlayResult.START_ONLY -> "開始だけ"
            else -> "?"
        }
        val diff = ch.after - ch.before
        notifyDebug(
            ctx,
            "アツさ: $title",
            "$how  b = ${"%+.4f".format(ch.b)}\n" +
                "${"%.4f".format(ch.before)} → ${"%.4f".format(ch.after)}(${"%+.4f".format(diff)})\n" +
                "曲ID ${ch.songId}"
        )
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
    private inner class PlayerEvents(private val player: ExoPlayer) : Player.Listener {

        // シャッフル再生が始まった(再開も)→ 検索からの再生を一時停止する(干渉その2)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // 曲の終わりで止まった = オフロードの有無が変わる境目(pauseAtEndOfMediaItems)。音の出口を閉じてから次へ
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (!playWhenReady) switchAtEnd(player)
                return
            }
            // 人が切り替えた(再生・一時停止)なら、イヤホンの操作は、こちら(シャッフル再生)に効くようになる
            if (!quiet && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) lastTouched = Touch.SHUFFLE
            if (!playWhenReady) return
            resumeShuffleAfterSearch = false   // 自分で始めた(再開した)ので、検索の曲が終わっても何もしない
            searchPlayer?.let { if (it.playWhenReady) quietly { it.pause() } }
        }

        // 曲が変わった(次の曲に進んだ・最初の曲が入った)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem == null) {
                // 曲が空になった(画面の[再生破棄]など)→ メモリに読み込んだ曲も全部捨てる
                endSession(PlayResult.LOST, null, null)   // 再生破棄 = 行方不明
                trimMemory()   // 検索からの再生の曲は残す
                shuffleLevel?.release()
                return
            }
            shuffleLevel?.apply(mediaItem)   // この曲の音量にする
            notifySongChanged(mediaItem)     // 通知設定によっては、曲名と作者の通知を出す
            // 再生履歴: 自動で進んだ・飛ばしたときは onPositionDiscontinuity で始めてある。
            // それ以外(1曲目を入れた・エラーの曲を外して次になった など)は、ここで始める
            if (playing == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                beginSession(mediaItem)
            }
            dropPlayed(player)
            ensureNextQueued(player)
            updatePauseAtEnd()   // 次の曲がもう入っていたら、境目で止まるかを決め直す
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
                    beginSession(newPosition.mediaItem)
                }
                // 次の曲へ飛ばした = スキップ(飛ばす前の位置が c)
                reason == Player.DISCONTINUITY_REASON_SEEK && changed -> {
                    endSession(PlayResult.SKIP, oldPosition.positionMs, durationOf(player, oldPosition))
                    beginSession(newPosition.mediaItem)
                }
                // 同じ曲の冒頭に巻き戻された = 行方不明で閉じて、新しい再生として数え直す
                reason == Player.DISCONTINUITY_REASON_SEEK &&
                    newPosition.positionMs < REWIND_TO_START_MS &&
                    oldPosition.positionMs >= REWIND_MIN_PLAYED_MS &&
                    newPosition.positionMs < oldPosition.positionMs -> {
                    endSession(PlayResult.LOST, oldPosition.positionMs, durationOf(player, oldPosition))
                    beginSession(newPosition.mediaItem)
                }
            }
        }

        // 最後まで流れきった(次の1曲を足すのが間に合わなかったなど)→ 完走として閉じ、新しく選んで続ける
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && player.mediaItemCount > 0) {
                endSession(PlayResult.COMPLETE, null, player.duration)
                scope.launch { startNew(player, fresh = false) }
            }
        }

        // 再生できなかった(ファイルが無い・壊れているなど)→ その曲を外して次へ。何曲続いても止めない
        override fun onPlayerError(error: PlaybackException) {
            endSession(PlayResult.ERROR, player.currentPosition, player.duration)   // アツさは変えない
            scope.launch {
                delay(ERROR_RETRY_DELAY_MS)
                if (player.mediaItemCount == 0) return@launch   // その間に再生破棄された
                player.removeMediaItem(player.currentMediaItemIndex)
                if (player.mediaItemCount == 0) {
                    startNew(player, fresh = false)   // 次の1曲がまだ無かった → 新しく選ぶ(無ければ止まる)
                } else {
                    player.prepare()       // 次の1曲が「いまの曲」になったので、それを鳴らす
                }
            }
        }
    }

    // ---------- イヤホンなどからの操作の振り分け(docs/再生仕様.txt 第10節) ----------
    // 開発者の決定(2026-12-14):
    //   ・「シャッフル再生」と「その他の再生(検索からの再生)」の最大2つを持ち、
    //     イヤホンの「再生/一時停止」は、直近に再生状態が切り替わった(人が切り替えた)ほうに効く。
    //     その他の再生が無くなったら、シャッフル再生だけ(1択)。シャッフル再生が無く、その他の再生だけなら、そちら。
    //   ・イヤホンの「スキップ」は、直近がその他の再生なら、その他の再生をやめて、シャッフル再生を再生する
    //     (シャッフル再生が直近になる)。直近がシャッフル再生なら、シャッフル再生のスキップ。
    //   ・画面下のボタン・通知(ロック画面も)は、今までどおりシャッフル再生だけを動かす。
    //     画面下のスキップを押したら、シャッフル再生が直近になる。
    //   ・何の再生も無いときにイヤホンの「再生/一時停止」→ シャッフル再生を新しく始める(onPlaybackResumption)。
    // 「イヤホンなど」= このアプリの画面でも通知でもない、外からの操作(Bluetooth・有線イヤホンのボタン・腕時計など)。

    // その頼みが、外(イヤホンなど)からか。このアプリの画面・通知(ロック画面も)からなら false
    @OptIn(UnstableApi::class)
    private fun fromOutside(): Boolean {
        val s = session ?: return false
        val who = s.controllerForCurrentRequest ?: return false   // このクラスの中から呼んだ
        if (s.isMediaNotificationController(who)) return false    // 通知・ロック画面
        return who.packageName != packageName                     // このアプリの画面なら false
    }

    // いま、イヤホンの操作を「その他の再生」に向けるか
    private fun searchIsTarget(): Boolean {
        val sp = searchPlayer ?: return false
        if (sp.mediaItemCount == 0) return false                        // その他の再生が無い → シャッフル再生
        val shuffleEmpty = (shufflePlayer?.mediaItemCount ?: 0) == 0
        return lastTouched == Touch.OTHER || shuffleEmpty
    }

    // その他の再生の 再生/一時停止 を切り替える(人が切り替えたことになるので、直近はその他の再生のまま)
    private fun toggleSearch() {
        val sp = searchPlayer ?: return
        if (sp.playWhenReady) sp.pause() else sp.play()
    }

    // イヤホンのスキップで、その他の再生をやめて、シャッフル再生を再生する
    private fun skipSearchToShuffle() {
        val sp = searchPlayer ?: return
        closeSearchSession(PlayResult.SKIP, sp.currentPosition, sp.duration)
        stopSearch()
        resumeShuffleAfterSearch = false
        lastTouched = Touch.SHUFFLE
        shufflePlayer?.let { if (it.mediaItemCount > 0) it.play() }
    }

    // MediaSession に渡す、包んだシャッフル再生のプレイヤー。外からの 再生/一時停止/スキップ を振り分ける。
    // それ以外の操作は、そのまま中のプレイヤー(exo)に渡す
    @OptIn(UnstableApi::class)
    private inner class SessionPlayer(private val exo: ExoPlayer) : ForwardingPlayer(exo) {
        override fun play() {
            // シャッフル再生に曲が無いときのイヤホンの「再生」: onPlaybackResumption が「曲は返さない」と答えたあと、
            // Media3 は必ずこの play() を呼ぶ。ここで1回だけ、その他の再生を切り替える(二重に切り替えないように、ここだけで行う)
            if (toggleSearchOnNextPlay) {
                toggleSearchOnNextPlay = false
                toggleSearch()
                return
            }
            if (fromOutside() && searchIsTarget()) {
                toggleSearch()
                return
            }
            if (exo.mediaItemCount == 0) return   // 曲が無いのに「再生」だけしても意味が無い(何もしない)
            super.play()
        }

        override fun pause() {
            if (fromOutside() && searchIsTarget()) {
                toggleSearch()
                return
            }
            super.pause()
        }

        // 曲が無いときに準備しても意味が無い(空のまま「終わり」になるだけ)ので、何もしない
        override fun prepare() {
            if (exo.mediaItemCount == 0) return
            super.prepare()
        }

        override fun seekToNext() = skip()
        override fun seekToNextMediaItem() = skip()

        private fun skip() {
            if (fromOutside() && searchIsTarget()) {
                skipSearchToShuffle()
                return
            }
            lastTouched = Touch.SHUFFLE   // シャッフル再生のスキップを触った
            skipShuffle(exo)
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
                .add(SessionCommand(PLAYBACK_CMD_SEARCH_PAUSE, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_SEARCH_RESUME, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_CARD_SEEK, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_CARD_RESTART, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_CARD_SKIP, Bundle.EMPTY))
                .add(SessionCommand(PLAYBACK_CMD_ENCORE, Bundle.EMPTY))
                .build()
            val playerCommands = base.availablePlayerCommands.buildUpon()
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        // 曲が無いときに「再生」を頼まれた(イヤホンの再生/一時停止 など)。
        // ・その他の再生(検索からの再生)があれば、そちらを切り替える(ここでは曲を返さない。
        //   切り替えは、このあと Media3 が必ず呼ぶ SessionPlayer.play() で行う。toggleSearchOnNextPlay)
        // ・何の再生も無ければ、シャッフル再生を新しく始める(再生開始と同じ。A・B を読み直して抽選のしかたを決める)
        // isForPlayback = false(再生はせず、通知に出す曲だけ知りたい)には答えない
        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            val sp = searchPlayer
            if (!isForPlayback || (sp != null && sp.mediaItemCount > 0)) {
                if (isForPlayback) toggleSearchOnNextPlay = true
                result.setException(UnsupportedOperationException("曲は返さない"))
                return result
            }
            scope.launch {
                appendJob?.cancel()
                shuffleSession = withContext(Dispatchers.IO) { NextSongPicker.begin(this@PlaybackService) }
                val item = pickNext(null)
                if (item == null) {
                    shuffleSession = null
                    result.setException(UnsupportedOperationException("流せる曲が無い"))
                } else {
                    lastTouched = Touch.SHUFFLE
                    result.set(MediaSession.MediaItemsWithStartPosition(listOf(item), 0, 0L))
                }
            }
            return result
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
                    val isSearch = customCommand.customAction == PLAYBACK_CMD_PLAY_SONG
                    val songId = args.getLong(PLAYBACK_ARG_SONG_ID, 0L)
                    val record = !args.getBoolean(PLAYBACK_ARG_NO_RECORD, false)   // 試し聴きなら記録しない
                    val result = SettableFuture.create<SessionResult>()
                    scope.launch {
                        val sh = shufflePlayer
                        val started = when {
                            isSearch -> playSearch(songId, record)
                            sh != null -> startNew(sh, fresh = true)
                            else -> false
                        }
                        val extras = Bundle().apply { putBoolean(PLAYBACK_RESULT_STARTED, started) }
                        result.set(SessionResult(SessionResult.RESULT_SUCCESS, extras))
                    }
                    return result
                }
                PLAYBACK_CMD_SEARCH_PAUSE, PLAYBACK_CMD_SEARCH_RESUME -> {
                    val sp = searchPlayer
                    if (sp != null && sp.mediaItemCount > 0) {
                        if (customCommand.customAction == PLAYBACK_CMD_SEARCH_PAUSE) sp.pause() else sp.play()
                    }
                    val done = SettableFuture.create<SessionResult>()
                    done.set(SessionResult(SessionResult.RESULT_SUCCESS))
                    return done
                }
                PLAYBACK_CMD_CARD_SEEK, PLAYBACK_CMD_CARD_RESTART, PLAYBACK_CMD_CARD_SKIP -> {
                    val search = args.getInt(PLAYBACK_ARG_TARGET, CARD_TARGET_SHUFFLE) == CARD_TARGET_SEARCH
                    val sh = shufflePlayer
                    if (sh != null) {
                        when (customCommand.customAction) {
                            PLAYBACK_CMD_CARD_SEEK -> cardSeek(sh, search, args.getLong(PLAYBACK_ARG_POSITION_MS, 0L))
                            PLAYBACK_CMD_CARD_RESTART -> cardRestart(sh, search)
                            else -> cardSkip(sh, search)
                        }
                    }
                    val done = SettableFuture.create<SessionResult>()
                    done.set(SessionResult(SessionResult.RESULT_SUCCESS))
                    return done
                }
                PLAYBACK_CMD_ENCORE -> {
                    val result = SettableFuture.create<SessionResult>()
                    scope.launch {
                        val sh = shufflePlayer
                        val ok = sh != null && encore(sh, args.getLong(PLAYBACK_ARG_SONG_ID, 0L))
                        val extras = Bundle().apply { putBoolean(PLAYBACK_RESULT_STARTED, ok) }
                        result.set(SessionResult(SessionResult.RESULT_SUCCESS, extras))
                    }
                    return result
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
        }
    }
}

