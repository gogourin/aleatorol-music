package com.example.aleatorolmusic

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.nio.ByteBuffer

const val DB_NAME = "songs.db"

fun backupFileName(): String =
    "songs_backup_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".db"

// 書き出し: DBの中身を1つのファイルにコピーする
fun exportDatabase(context: Context, dest: Uri) {
    val db = AppDatabase.get(context)
    // WAL（書き込みの一時置き場）に残っている変更を、DB本体に反映してからコピーする
    db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    val src = context.getDatabasePath(DB_NAME)
    val out = context.contentResolver.openOutputStream(dest) ?: error("書き出し先を開けません")
    out.use { o -> src.inputStream().use { it.copyTo(o) } }
}

// ---- 自動バックアップ(統合など、取り消せない操作の直前に使う) ----
// 置き場はアプリ専用の領域(filesDir/auto_backup)。アプリを消すと一緒に消えるので、
// 長期保管用ではなく「操作に失敗したときの安全網」。長期保管は、上の exportDatabase(BackupScreen)の役目
private const val AUTO_BACKUP_DIR = "auto_backup"
private const val AUTO_BACKUP_PREFIX = "songs_auto_"
private const val AUTO_BACKUP_KEEP = 3 // 新しい順にこの個数だけ残す

// DBを auto_backup にコピーして、そのファイルを返す。失敗したら例外を投げる
// (呼び出し側は、失敗したら取り消せない操作を行わないこと)。
// トランザクションの外で、IOスレッドから呼ぶこと
fun autoBackupDatabase(context: Context): File {
    val db = AppDatabase.get(context)
    // WAL に残っている変更を、DB本体に反映してからコピーする(exportDatabase と同じ手順)
    db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }

    val dir = File(context.filesDir, AUTO_BACKUP_DIR)
    if (!dir.exists() && !dir.mkdirs()) error("自動バックアップの置き場を作れません")
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val dest = File(dir, "$AUTO_BACKUP_PREFIX$stamp.db")
    context.getDatabasePath(DB_NAME).copyTo(dest, overwrite = true)

    // 古いものを消す。名前が日時なので、名前順 = 古い順
    dir.listFiles()
        ?.filter { it.name.startsWith(AUTO_BACKUP_PREFIX) && it.name.endsWith(".db") }
        ?.sortedByDescending { it.name }
        ?.drop(AUTO_BACKUP_KEEP)
        ?.forEach { it.delete() }
    return dest
}

// 書き戻し（予約）: 選んだファイルを一時置き場にコピーするだけ。反映は次回の起動時
// 次のどれかなら false を返し、予約を取り消す:
//  ・SQLiteファイルではない
//  ・version がアプリより新しい(アプリが古くて開けない)
//  ・version が古すぎる(変換手順がなくて開けない)
fun stageRestore(context: Context, src: Uri): Boolean {
    val pending = File(context.filesDir, "restore_pending.db")
    val input = context.contentResolver.openInputStream(src) ?: return false
    input.use { i -> pending.outputStream().use { i.copyTo(it) } }

    // SQLiteファイルの先頭64バイトを読む。
    //  0〜15バイト目: "SQLite format 3" という目印
    // 60〜63バイト目: user_version(Room の version がここに入っている。4バイトの整数)
    val header = ByteArray(64)
    val readOk = pending.inputStream().use { it.read(header) == 64 }
    val isSqlite = readOk &&
        String(header, 0, 16, Charsets.US_ASCII).startsWith("SQLite format 3")
    val version = if (isSqlite) ByteBuffer.wrap(header, 60, 4).int else -1
    val ok = isSqlite && version in OLDEST_RESTORABLE_VERSION..DB_VERSION

    if (!ok) pending.delete()
    return ok
}

// DBを開く直前に呼ぶ。予約があれば、今のDBと入れ替える
fun applyPendingRestore(context: Context) {
    val pending = File(context.filesDir, "restore_pending.db")
    if (!pending.exists()) return
    val db = context.getDatabasePath(DB_NAME)
    if (db.exists()) db.copyTo(File(context.filesDir, "before_restore.db"), overwrite = true)
    File(db.path + "-wal").delete()
    File(db.path + "-shm").delete()
    pending.copyTo(db, overwrite = true)
    pending.delete()
}
