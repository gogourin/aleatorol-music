package com.example.aleatorolmusic
/*
「お知らせ」の通知(docs/通常モード仕様.txt 第4節)。
再生中に出ている操作つきの通知(▶ や ⏭ のあるもの。Media3 が出す)とは別もの。
こちらは、出たときに画面の上に「ぴょこん」と出て(重要度 高)、消さない限り通知欄に残る。

通知設定(通常モードで選ぶ。NotifyLevel)ごとに、何を出すか:
  皆無                       … 何も出さない(エラーも出さない)
  なし                       … 曲が変わったときの通知は出さない。ファイルが見つからない・再生バッグのエラーなどは出す
  曲名と作者のみ             … ↑ + 曲が変わるたびに「曲名 / 表示作者」
  曲名と作者と歌詞           … ↑ + 歌詞(通知を広げると全部読める)
  ありとあらゆるもの(デバッグ用)… ↑ + 曲ID・ファイルの場所・どのバッグから選んだか・抽選の様子 など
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
import java.util.concurrent.atomic.AtomicInteger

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

private const val CHANNEL_ID = "aleatorol_music"

/** 曲が変わったときの通知の番号。いつも同じ番号で出し直す(何百曲ぶんも溜まらないように。出し直すたびに、また「ぴょこん」と出る) */
private const val SONG_NOTE_ID = 1

/** それ以外のお知らせ(エラーなど)の番号。1つずつ別の番号にして、消すまで全部残す */
private val nextNoteId = AtomicInteger(1000)

/** 通知チャンネルを作る。何度呼んでもよい(画面と再生の本体の両方から呼ぶ) */
fun createNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "お知らせ",
            NotificationManager.IMPORTANCE_HIGH,   // 高 = 画面の上に「ぴょこん」と出る
        )
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }
}

/** エラーなどのお知らせを出す(設定が「皆無」なら出さない)。消すまで残る */
fun notifyError(context: Context, title: String, text: String) {
    if (!NotifyStore.level(context).errors) return
    post(context, nextNoteId.getAndIncrement(), title, text)
}

/** 曲が変わったときの通知を出す(出すかどうかは、呼ぶ側が NotifyLevel.songs で先に決めること) */
fun notifySong(context: Context, title: String, text: String) {
    post(context, SONG_NOTE_ID, title, text)
}

/** 通知を組み立てて出す。長い文(歌詞など)は、通知を広げると全部読める(BigTextStyle) */
private fun post(context: Context, id: Int, title: String, text: String) {
    // 権限がなければ出せない(Android 13以降)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED
    ) return
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher) // 後でちゃんとした通知用アイコンに差し替える
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setPriority(NotificationCompat.PRIORITY_HIGH)   // Android 7 以前用(8 以降はチャンネルの重要度)
        .setAutoCancel(true)   // 押したら消える(押さなければ、消すまで残る)
        .build()
    NotificationManagerCompat.from(context).notify(id, notification)
}
