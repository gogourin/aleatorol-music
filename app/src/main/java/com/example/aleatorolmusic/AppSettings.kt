package com.example.aleatorolmusic
/*
アプリの設定。設定画面は今後の課題なので、今は「保存と読み出し」だけ。
画面ができるまでは、初期値のまま動く。
SharedPreferences「aleatorol_settings」に保存する。DB の外なので、DBのバックアップ・復元の対象ではない。

・stripArtwork   : 登録のときに、ジャケット(埋め込みの画像)を剥ぎ取るか。初期値 true。
                   true  = 音声以外のタグ(ジャケット・アルバム・曲名・アーティスト等)を全部剥ぎ取る
                           (剥ぎ取る前に読めた曲名・アーティストは、登録画面の初期値に入れる)
                   false = ファイルを加工せず、そのまま置き場へ移す(ジャケット以外のタグも残る)
・aacBitrateKbps : wav / flac を m4a(AAC)へ変換するときのビットレート。初期値 128。段階3で使う
*/
import android.content.Context

private const val PREFS_NAME = "aleatorol_settings"
private const val KEY_STRIP_ARTWORK = "strip_artwork"
private const val KEY_AAC_BITRATE = "aac_bitrate_kbps"

const val DEFAULT_AAC_BITRATE_KBPS = 128

fun loadStripArtwork(context: Context): Boolean =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_STRIP_ARTWORK, true)

fun saveStripArtwork(context: Context, value: Boolean) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putBoolean(KEY_STRIP_ARTWORK, value).apply()
}

fun loadAacBitrateKbps(context: Context): Int =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getInt(KEY_AAC_BITRATE, DEFAULT_AAC_BITRATE_KBPS)

fun saveAacBitrateKbps(context: Context, value: Int) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putInt(KEY_AAC_BITRATE, value).apply()
}
