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

// アツさ(列名は affinity。最近は飽きていないっぽい度。AffinityRule.kt)の範囲。
// 書き込む側で value.coerceIn(AFFINITY_MIN, AFFINITY_MAX) を使うこと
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
    val trackGainDb: Double? = null,  // 音量補正(dB)。ReplayGain の track gain。今は使っていない(P3 は loudnessLufs と volumeChoice で行う)
    val trackPeak: Double? = null,    // 最大振幅(サンプルピーク)。1.0 が最大。音量の測定(LoudnessSurvey.kt)が入れる。null = まだ測っていない
    // アツさ -2.0〜2.0(列名は以前の呼び名「好感度」の affinity のまま)。再生のたびに AffinityRule.kt の式で変わる。
    // DBの初期値0は、マイグレーションのSQLと必ず一致させる
    @ColumnInfo(defaultValue = "0") val affinity: Double = 0.0,

    // ---- version 16 で追加(音量を揃える。docs/音量仕様.txt) ----
    // 測った音の大きさ(積分ラウドネス。LUFS)。null = まだ測っていない、またはほぼ無音で測れなかった
    // (測ったかどうかは trackPeak が null かどうかで見る)
    val loudnessLufs: Double? = null,
    // 曲ごとの音量の好み。1 = 大きめ / 0 = 標準 / -1 = 小さめ(VolumeLevel.kt の VolumeChoice)。
    // 選んだ項目を入れる(dB の値は入れない。値はあとで変えられるように)。DBの初期値0は、マイグレーションのSQLと一致させる
    @ColumnInfo(defaultValue = "0") val volumeChoice: Int = 0
)