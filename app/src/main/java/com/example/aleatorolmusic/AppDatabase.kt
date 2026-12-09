package com.example.aleatorolmusic
/*
どの表を使うか、version、DAOの取得口を決める入口。
versionを上げるときは、
 ①下の DB_VERSION を +1
 ②Migrations.kt に Migration を足す
 ③Migrations.kt の ALL_MIGRATIONS にも足す
の3点セット。足し忘れると起動時にクラッシュする(黙ってデータが消えるよりそのほうが安全)。
開発中にDBを初期化したいときは、端末のアプリ設定から「データを消去」する
*/
import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// DBの version。Backup.kt のバックアップ判定でも使う
const val DB_VERSION = 16

@Database(
    entities = [Song::class, Artist::class, ArtistName::class, SongCredit::class,
                Content::class, ContentName::class, SongContent::class,
                SongAlias::class, SongMemo::class, SongLyrics::class,
                PlayBag::class],
    version = DB_VERSION,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun artistDao(): ArtistDao
    abstract fun contentDao(): ContentDao
    abstract fun songExtraDao(): SongExtraDao
    // 再生バッグ語の評価用(読むだけ。表は増やしていないので version はそのまま)
    abstract fun bagDao(): BagDao
    // 保存した再生バッグ(play_bag。version 15 で追加。PlayBag.kt)
    abstract fun playBagDao(): PlayBagDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
        instance ?: synchronized(this) {
            instance ?: run {
                applyPendingRestore(context.applicationContext)
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
            }.also { instance = it }
        }
    }
}