package com.example.aleatorolmusic
/*
DBの version を上げるときの「変換手順」置き場。
ルール:
 ・Entity を変えたら、version を +1 し、ここに Migration を1個足し、
   AppDatabase の addMigrations(...) に登録する(3点セット)
 ・配布した版の Migration は、あとから書き換えない
 ・SQL の型・NULL可否・DEFAULT・索引名(index_表名_列名)は、Entity と完全に一致させる
*/
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// 12 → 13: 曲のBPM・音量・好感度、コンテンツの標準表記・親コンテンツを追加
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // --- song: 列の追加(NULL可は何も付けない / 非NULLは DEFAULT が必須) ---
        db.execSQL("ALTER TABLE song ADD COLUMN bpm REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN minBpm REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN maxBpm REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN trackGainDb REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN trackPeak REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN affinity REAL NOT NULL DEFAULT 0")

        // --- content_name: 標準表記 ---
        db.execSQL("ALTER TABLE content_name ADD COLUMN isPrimary INTEGER NOT NULL DEFAULT 0")
        // 既存データ: 各コンテンツの「名前順で最小の名前」を標準にする
        // (今までの表示 MIN(name) と同じ結果になるので、見た目は変わらない)
        db.execSQL(
            "UPDATE content_name SET isPrimary = 1 WHERE name = " +
            "(SELECT MIN(n2.name) FROM content_name n2 WHERE n2.contentId = content_name.contentId)"
        )

        // --- content: 親コンテンツ ---
        db.execSQL(
            "ALTER TABLE content ADD COLUMN parentId INTEGER " +
            "REFERENCES content(id) ON DELETE SET NULL"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_content_parentId ON content(parentId)")
    }
}

// 13 → 14: 「不明」の作者を ID 0 に固定する(表の形は変わらない。データの移動だけ)
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 今ある「不明」(ID 0 以外)を探すための条件。以下で何度も使う
        val oldUnknown =
            "(SELECT artistId FROM artist_name WHERE normName = '不明' AND artistId <> 0)"

        // ① ID 0 の作者と、名義「不明」を作る
        db.execSQL("INSERT OR IGNORE INTO artist(id) VALUES (0)")
        db.execSQL("INSERT OR IGNORE INTO artist_name(artistId, name, normName) VALUES (0, '不明', '不明')")

        // ② 古い「不明」の名義と、曲との関連を ID 0 にコピーする(重複は無視)
        db.execSQL(
            "INSERT OR IGNORE INTO artist_name(artistId, name, normName) " +
            "SELECT 0, name, normName FROM artist_name WHERE artistId IN $oldUnknown"
        )
        db.execSQL(
            "INSERT OR IGNORE INTO song_credit(songId, artistId, role) " +
            "SELECT songId, 0, role FROM song_credit WHERE artistId IN $oldUnknown"
        )

        // ③ 古い「不明」を消す(参照している行から順に。名義は最後に残りを掃除)
        db.execSQL("DELETE FROM song_credit WHERE artistId IN $oldUnknown")
        db.execSQL("DELETE FROM artist WHERE id IN $oldUnknown")
        db.execSQL("DELETE FROM artist_name WHERE normName = '不明' AND artistId <> 0")
    }
}

// 14 → 15: 保存した再生バッグの表 play_bag を追加(PlayBag.kt。既存のデータには触らない)
// 列の型・NULL可否は PlayBag と完全に一致させる(Boolean は INTEGER。DEFAULT は無し)
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS play_bag (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "name TEXT NOT NULL, " +
                "expression TEXT NOT NULL, " +
                "sortOrder INTEGER NOT NULL, " +
                "checked INTEGER NOT NULL, " +
                "langVersion INTEGER NOT NULL, " +
                "createdAt INTEGER NOT NULL, " +
                "updatedAt INTEGER NOT NULL)"
        )
    }
}

// 15 → 16: 音量を揃えるための列を song に追加(Song.kt。docs/音量仕様.txt)。既存の曲は「未測定・標準」になる
//   loudnessLufs: 測った音の大きさ(NULL 可)/ volumeChoice: 大きめ 1・標準 0・小さめ -1(NOT NULL DEFAULT 0)
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE song ADD COLUMN loudnessLufs REAL")
        db.execSQL("ALTER TABLE song ADD COLUMN volumeChoice INTEGER NOT NULL DEFAULT 0")
    }
}

// 16 → 17: 再生履歴(play_log)とユーザー(app_user)の表を追加(docs/アツさ仕様.txt)。
// app_user の1行目(持ち主)は、ここでは入れない。DB を開くたびに AppDatabase の onOpen で「無ければ作る」
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS play_log (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "songId INTEGER NOT NULL, " +
                "startedAt INTEGER NOT NULL, " +
                "route INTEGER NOT NULL, " +
                "result INTEGER, " +
                "positionSec REAL, " +
                "durationSec REAL, " +
                "FOREIGN KEY(songId) REFERENCES song(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_play_log_songId ON play_log(songId)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS app_user (" +
                "id INTEGER NOT NULL, " +
                "uuid TEXT NOT NULL, " +
                "name TEXT, " +
                "PRIMARY KEY(id))"
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_app_user_uuid ON app_user(uuid)")
    }
}

// 登録する Migration の一覧。Migration を新しく作ったら、ここにも足す(足し忘れるとクラッシュする)
val ALL_MIGRATIONS = arrayOf(MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)

// バックアップを戻せる一番古い version。Migration の出発点のうち一番小さいもの
// (これより古いファイルは、変換手順がないので開けない)
val OLDEST_RESTORABLE_VERSION: Int
    get() = ALL_MIGRATIONS.minOf { it.startVersion }