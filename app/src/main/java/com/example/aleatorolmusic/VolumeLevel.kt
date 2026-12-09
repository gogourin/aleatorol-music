package com.example.aleatorolmusic
/*
再生するときの音量の決め方(docs/音量仕様.txt 第5節)。計算だけで、Android の部品は使わない(PC のテストでも動く)。

  基準の音の大きさ TARGET_LUFS(-16 LUFS)に揃える。曲ごとに「大きめ / 標準 / 小さめ」を選べる(song.volumeChoice)。
  足す量(dB) = 基準 - その曲の LUFS + 好みの分(大きめ +2.5 / 標準 0 / 小さめ -4)
  ・足す量が 0 以下 → 下げる(再生の部品の setVolume。上限 1 なので、下げるのはこれでできる)
  ・足す量が 0 より大きい → 上げる。ただし「余裕」の分まで(開発者の決定 2026-12-10)。
      余裕 = ピークを上限(0 dBFS)まで上げられる量 = -20*log10(trackPeak)。ピークが上限の曲は、上げない。
      (割れないように抑える処理 = リミッターは作らない。上げると割れる曲は、少し小さいまま流れる)
  ・まだ測っていない曲(trackPeak が null): 好みの分だけ。ただし上げる側は余裕が分からないので、上げない(0 で止める)。
  ・測ったが無音に近くて LUFS が出なかった曲(loudnessLufs が null): 同じく好みの分だけ(上げるのは余裕まで)。
*/
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

/** 揃える基準の音の大きさ(LUFS)。2546曲の分布から決めた(docs/音量仕様.txt 第3A節) */
const val TARGET_LUFS = -16.0

/** 曲ごとの音量の好み。value が DB(song.volumeChoice)に入る値。offsetDb は足す量 */
enum class VolumeChoice(val value: Int, val label: String, val offsetDb: Double) {
    Loud(1, "大きめ(+2.5dB)", 2.5),
    Normal(0, "標準", 0.0),
    Quiet(-1, "小さめ(-4dB)", -4.0);

    companion object {
        /** DB の値から。知らない値は「標準」 */
        fun of(value: Int): VolumeChoice = values().firstOrNull { it.value == value } ?: Normal
    }
}

/**
 * 再生のときに足す量(dB)。正なら上げる、負なら下げる。
 * @param loudnessLufs 測った音の大きさ。null = 測れていない
 * @param trackPeak    サンプルピーク(1.0 が上限)。null = まだ測っていない
 * @param choice       曲ごとの好み(song.volumeChoice の値)
 */
fun playbackGainDb(loudnessLufs: Double?, trackPeak: Double?, choice: Int): Double {
    val offset = VolumeChoice.of(choice).offsetDb
    val wanted = if (loudnessLufs != null) TARGET_LUFS - loudnessLufs + offset else offset
    if (wanted <= 0.0) return wanted
    // 上げる: 余裕の分まで
    val headroom = when {
        trackPeak == null -> 0.0                       // 測っていない → 余裕が分からないので上げない
        trackPeak <= 0.0 -> 0.0                        // 完全な無音 → 上げても意味が無い
        else -> maxOf(0.0, -20.0 * log10(trackPeak))   // ピークが上限なら 0
    }
    return min(wanted, headroom)
}

/** dB を、setVolume に渡す倍率(0〜1。上げる分は 1 で頭打ち)にする */
fun volumeOfGain(gainDb: Double): Float = min(1.0, 10.0.pow(gainDb / 20.0)).toFloat()

/** サンプルピーク(dBFS)を、trackPeak の倍率(1.0 が上限)にする。無音(-∞)は 0 */
fun peakLinearOf(samplePeakDb: Double): Double =
    if (samplePeakDb.isInfinite() || samplePeakDb.isNaN()) 0.0 else 10.0.pow(samplePeakDb / 20.0)
