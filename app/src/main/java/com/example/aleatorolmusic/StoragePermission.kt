package com.example.aleatorolmusic
/*
「すべてのファイルへのアクセス」の許可まわり。
この許可があると、aleatorolmusic フォルダの中でファイルを自由に移動できる(Android 11 以上)。
許可は、端末の設定画面でユーザーが切り替える(ダイアログでは出せない)。
*/
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

// この機能を使える Android か(11 以上)
fun isSupportedAndroid(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

// 許可されているか
fun hasAllFilesAccess(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

// このアプリ用の許可画面を開く。開けなければ、全アプリの一覧の画面を開く
fun openAllFilesAccessSettings(context: Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        )
    } catch (e: Exception) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}
