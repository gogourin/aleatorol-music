package com.example.aleatorolmusic
/*
曲の表。
タイトル、表示する作者、カバーか、曲度、元のファイル名など、
1曲につき1個の情報
*/
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// 好感度(affinity)の範囲。書き込む側で value.coerceIn(AFFINITY_MIN, AFFINITY_MAX) を使うこと
const val AFFINITY_MIN = -2.0
const val AFFINITY_MAX = 2.0

@Entity(tableName = "song", indices = [Index(value = ["rawFileName"], unique = true)])
data class Song(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val displayAuthor: String,
    val durationSec: Int? = null,
    val isCover: Boolean,
    val filePath: String? = null,
    val playCount: Int = 0,
    val lastCheckedAt: Long = 0,
    val songness: Int? = null,
    // 取り込み元のファイル名。手動取り込みでは null にすること
    // (unique 制約は null 同士を別物として扱うので、重複で弾かれない)
    val rawFileName: String? = null,
    val lyricsStatus: Int? = null,
    val lyricsFromSongId: Long? = null,   // オフボーカル版 → 元のボーカル版の曲ID

    // ---- version 13 で追加 ----
    val bpm: Double? = null,          // 代表のBPM。null=不明
    val minBpm: Double? = null,       // 変速曲の最小BPM
    val maxBpm: Double? = null,       // 変速曲の最大BPM
    val trackGainDb: Double? = null,  // 音量補正(dB)。ReplayGain の track gain
    val trackPeak: Double? = null,    // 最大振幅。1.0 が最大。ReplayGain の track peak
    // 好感度 -2.0〜2.0。DBの初期値0は、マイグレーションのSQLと必ず一致させる
    @ColumnInfo(defaultValue = "0") val affinity: Double = 0.0
)