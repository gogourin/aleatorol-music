package com.example.aleatorolmusic
/*
「お知らせ」の通知(docs/通常モード仕様.txt 第4節)。
再生中に出ている操作つきの通知(▶ や ⏭ のあるもの。Media3 が出す)とは別もの。
こちらは、出たときに画面の上に「ぴょこん」と出て(重要度 高)、消さない限り通知欄に残る
(通常の通知は直近5件だけ。デバッグ用は ぴょこんと出ない。下の「通知は3種類」)。

通知設定(通常モードで選ぶ。NotifyLevel)ごとに、何を出すか:
  皆無                       … 何も出さない(エラーも出さない)
  なし                       … 曲が変わったときの通知は出さない。ファイルが見つからない・再生バッグのエラーなどは出す
  曲名と作者のみ             … ↑ + 曲が変わるたびに「曲名 / 表示作者」
  曲名と作者と歌詞           … ↑ + 歌詞(通知を広げると全部読める)
  ありとあらゆるもの(デバッグ用)… ↑ + 曲ID・ファイルの場所・どのバッグから選んだか(曲の通知の中に)
                                  + デバッグ用の通知(再生開始の抽選のしかた・アツさの変化 など)
節電(前提書「電池の方針」): 設定で出さないことになっている通知は、文字を作る前に(DBを読む前に)やめる。
*/
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 通知設定(5段階)。上ほど出す通知が少ない。並び順(ordinal)で「どこまで出すか」を比べる。
 * 皆無・ありとあらゆるものは、あとで「選びにくく」する(docs/通常モード仕様.txt 第6節「あとでやること」)
 */
enum class NotifyLevel(val label: String) {
    NOTHING("皆無"),
    NONE("なし"),
    TITLE_AUTHOR("曲名と作者のみ"),
    WITH_LYRICS("曲名と作者と歌詞"),
    EVERYTHING("ありとあらゆるもの(デバッグ用)");

    /** エラーなどのお知らせ(ファイルが見つからない・再生バッグのエラー)を出すか。皆無だけ出さない */
    val errors: Boolean get() = this != NOTHING
    /** 曲が変わったときに、曲名と作者の通知を出すか */
    val songs: Boolean get() = ordinal >= TITLE_AUTHOR.ordinal
    /** 曲の通知に歌詞も入れるか */
    val lyrics: Boolean get() = ordinal >= WITH_LYRICS.ordinal
    /** デバッグ用のこまかいこと(曲ID・ファイルの場所など)も入れるか */
    val debug: Boolean get() = this == EVERYTHING
}

/** 通知設定の置き場(SharedPreferences「aleatorol_notify」。DB の外なので、バックアップの対象ではない) */
object NotifyStore {
    private const val PREFS = "aleatorol_notify"
    private const val KEY = "level"
    /** 最初の値(まだ選んでいないとき) */
    private val DEFAULT = NotifyLevel.NONE

    private var flow: MutableStateFlow<NotifyLevel>? = null

    /** 今の通知設定(画面用。変わったら描き直される) */
    fun state(context: Context): StateFlow<NotifyLevel> = ensure(context).asStateFlow()

    /** 今の通知設定(再生の本体用) */
    fun level(context: Context): NotifyLevel = ensure(context).value

    fun set(context: Context, level: NotifyLevel) {
        ensure(context).value = level
        prefs(context).edit().putString(KEY, level.name).apply()
    }

    @Synchronized
    private fun ensure(context: Context): MutableStateFlow<NotifyLevel> =
        flow ?: MutableStateFlow(read(context)).also { flow = it }

    private fun read(context: Context): NotifyLevel {
        val name = prefs(context).getString(KEY, null)
        return NotifyLevel.values().firstOrNull { it.name == name } ?: DEFAULT
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/*
通知は3種類に分ける(チャンネルを分ける。開発者の決定 2026-12-13)。
Android の「設定 → アプリ → Aleatorol Music → 通知」で、種類ごとに 音・ぴょこん・オンオフ を変えられる。
  通常の通知(曲名など)… 曲が変わったときの「曲名 / 表示作者」。溜めていって、直近 SONG_KEEP 件だけ残す
  エラーの通知         … ファイルが見つからない・再生バッグのエラー など。消すまで全部残す
  デバッグ用の通知     … 「ありとあらゆるもの」のときだけ出す(再生開始の抽選のしかた・アツさの変化 など)。
                          直近 DEBUG_KEEP 件だけ残す。ぴょこんと出ない・音も鳴らない(重要度 低)
※ Android には「1つのアプリが同時に出せる通知は 50 件まで」という上限があり、超えると新しい通知が出なくなる。
  通常とデバッグを件数で区切っているのは、溜まりすぎてエラーの通知が出せなくならないようにするため
*/
private const val CH_SONG = "aleatorol_song"
private const val CH_ERROR = "aleatorol_error"
private const val CH_DEBUG = "aleatorol_debug"
/** 前に使っていた、1つだけのチャンネル(2026-12-13 まで)。残っていたら消す */
private const val OLD_CHANNEL = "aleatorol_music"

/** 通常の通知を何件まで残すか */
private const val SONG_KEEP = 5
/** デバッグ用の通知を何件まで残すか */
private const val DEBUG_KEEP = 20

/*
通知の番号(id)の決め方。同じ番号で出し直すと、前の通知が置き換わる(= 消える)。
  通常の通知   … 1 〜 SONG_KEEP を順に使い回す。6件目は 1 番を置き換える → いちばん古いものが消える
  デバッグ用   … 100 〜 (100 + DEBUG_KEEP - 1) を順に使い回す
  エラー       … 1000 から 1つずつ別の番号(消すまで全部残す)
次に使う番号は SharedPreferences に覚えておく(アプリを開き直しても、続きから。
覚えていないと、開き直すたびに 1 番から使い直して、新しい通知のほうを置き換えてしまう)
*/
private const val SONG_ID_BASE = 1
private const val DEBUG_ID_BASE = 100
private const val ERROR_ID_BASE = 1000
private const val ERROR_ID_SPAN = 100_000   // エラーの番号は 1000 〜 100999 を一周する(実際には一周しない)

/** 「何番目か」の数を1つ進めて、進める前の値を返す(種類ごとに別の数。key で区別) */
@Synchronized
private fun nextSeq(context: Context, key: String): Int {
    val prefs = context.applicationContext.getSharedPreferences("aleatorol_notify", Context.MODE_PRIVATE)
    val n = prefs.getInt(key, 0)
    prefs.edit().putInt(key, if (n == Int.MAX_VALUE) 0 else n + 1).apply()
    return n
}

/** 通知チャンネル(3種類)を作る。何度呼んでもよい(画面と再生の本体の両方から呼ぶ) */
fun createNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            // 高 = 画面の上に「ぴょこん」と出る
            NotificationChannel(CH_SONG, "通常の通知(曲名など)", NotificationManager.IMPORTANCE_HIGH)
        )
        manager.createNotificationChannel(
            NotificationChannel(CH_ERROR, "エラーの通知", NotificationManager.IMPORTANCE_HIGH)
        )
        manager.createNotificationChannel(
            // 低 = 通知欄には出るが、ぴょこんと出ないし音も鳴らない(曲の通知と一緒に何度も出るので、うるさくないように)
            NotificationChannel(CH_DEBUG, "デバッグ用の通知", NotificationManager.IMPORTANCE_LOW)
        )
        // 前のチャンネル「お知らせ」は使わなくなったので消す(無ければ何もしない)
        manager.deleteNotificationChannel(OLD_CHANNEL)
    }
}

/** エラーの通知を出す(設定が「皆無」なら出さない)。消すまで残る */
fun notifyError(context: Context, title: String, text: String) {
    if (!NotifyStore.level(context).errors) return
    val id = ERROR_ID_BASE + nextSeq(context, "error_seq") % ERROR_ID_SPAN
    post(context, CH_ERROR, id, title, text)
}

/** 曲が変わったときの通常の通知を出す(出すかどうかは、呼ぶ側が NotifyLevel.songs で先に決めること)。直近 SONG_KEEP 件だけ残る */
fun notifySong(context: Context, title: String, text: String) {
    val id = SONG_ID_BASE + nextSeq(context, "song_seq") % SONG_KEEP
    post(context, CH_SONG, id, title, text)
}

/** デバッグ用の通知を出す(設定が「ありとあらゆるもの」のときだけ)。直近 DEBUG_KEEP 件だけ残る */
fun notifyDebug(context: Context, title: String, text: String) {
    if (!NotifyStore.level(context).debug) return
    val id = DEBUG_ID_BASE + nextSeq(context, "debug_seq") % DEBUG_KEEP
    post(context, CH_DEBUG, id, title, text)
}

/** 通知を組み立てて出す。長い文(歌詞など)は、通知を広げると全部読める(BigTextStyle) */
private fun post(context: Context, channel: String, id: Int, title: String, text: String) {
    // 権限がなければ出せない(Android 13以降)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED
    ) return
    val notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.mipmap.ic_launcher) // 後でちゃんとした通知用アイコンに差し替える
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        // Android 7 以前用(8 以降はチャンネルの重要度で決まる)
        .setPriority(if (channel == CH_DEBUG) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)   // 押したら消える(押さなければ、消すまで残る)
        .build()
    NotificationManagerCompat.from(context).notify(id, notification)
}
