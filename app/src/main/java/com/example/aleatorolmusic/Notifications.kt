package com.example.aleatorolmusic

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** 通知まわりの設定と状態。設定画面ができたら、ここを書き換える形にする。 */
object NotificationSettings {
    /** 通知の受け取りレベル(0〜3)。0=全部受け取る、3=何も受け取らない。 */
    var receiveLevel: Int = 0

    /** 通知をしたかどうか。今後いじる予定なので、とりあえず var で置いておく。 */
    var hasNotified: Boolean = false
}

private const val CHANNEL_ID = "aleatorol_music"

/** 通知チャンネルを作る。Application か MainActivity の onCreate で1回呼ぶ。 */
fun createNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "お知らせ",
            NotificationManager.IMPORTANCE_HIGH,
        )
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }
}

/**
 * 通知の強さ(1〜3)が受け取りレベルに勝ったときだけ通知を作って出す。
 * 負けたときは通知オブジェクトを一切作らずに false を返す。
 *
 * @return 通知を出したら true
 */
fun notifyIfWins(
    context: Context,
    strength: Int,
    title: String,
    text: String,
    notificationId: Int,
): Boolean {
    // ① まず勝負。負けたら何も作らない(ここが電池節約のポイント)
    if (strength.coerceIn(1, 3) <= NotificationSettings.receiveLevel) return false

    // ② 権限がなければ出せない(Android 13以降)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED
    ) return false

    // ③ 勝ったときだけ、ここで初めて通知を組み立てる
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher) // 後でちゃんとした通知用アイコンに差し替える
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .build()

    NotificationManagerCompat.from(context).notify(notificationId, notification)
    NotificationSettings.hasNotified = true
    return true
}