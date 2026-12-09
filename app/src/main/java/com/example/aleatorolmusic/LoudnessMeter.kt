package com.example.aleatorolmusic
/*
曲の「音の大きさ」(ラウドネス。単位 LUFS)を測る計算だけの部品。Android の部品は使わない(PC のテストでも動く)。
音量を揃える機能(まだ設計中)の下調べと、将来の本番の両方で使う。

測り方は国際規格 ITU-R BS.1770-4(EBU R128 と同じ)の「積分ラウドネス」:
  ① K 特性のフィルタを通す(人の耳の感じ方に寄せる。低音を少し削り、高音を少し持ち上げる。2段の双2次フィルタ)
  ② 100ミリ秒ごとに、各チャンネルの「2乗の合計」を記録する
  ③ 400ミリ秒の区間(100ミリ秒ずつずらす = 75% 重ねる)ごとに、大きさ  -0.691 + 10*log10(各チャンネルの2乗平均の和)
  ④ -70 LUFS 以下の区間は捨てる(絶対ゲート。ほぼ無音のところ)
  ⑤ 残りの平均より 10 下の値を出し、それ以下の区間も捨てる(相対ゲート。静かな部分に引っ張られすぎないように)
  ⑥ 残った区間の平均が、その曲の LUFS
チャンネルの重みは、左右とも 1(モノラルは1チャンネルを重み1で)。5.1ch などは登録の時点で扱っていない。

あわせて「サンプルピーク」(一番大きい瞬間の値。dBFS。0 が上限)も測る。
音量を上げるとき、どこまで上げると音が割れるかの目安になる。
(本当のピークは、サンプルとサンプルのあいだで少し大きくなることがある = トゥルーピーク。ここでは測らない)
*/
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/** 測った結果。lufs が null = ほぼ無音で測れなかった。samplePeakDb は 0 が上限(-∞ になりうる) */
data class LoudnessResult(val lufs: Double?, val samplePeakDb: Double)

/** 双2次フィルタ1段(b0..b2, a1, a2。a0 は 1 にそろえてある)。チャンネルごとに状態を持つ */
private class Biquad(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double
) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x
        y2 = y1; y1 = y
        return y
    }
}

/**
 * 1曲分を測る入れ物。サンプルを順に入れて(addPcm16 / addFrame)、最後に result() を呼ぶ。
 * @param sampleRate サンプリング周波数(44100 など)
 * @param channels   チャンネル数(1 か 2)
 */
class LoudnessMeter(private val sampleRate: Int, private val channels: Int) {
    // K 特性のフィルタ(チャンネルごとに2段)。係数はサンプリング周波数から計算する(48kHz 以外にも使えるように)
    private val stage1: Array<Biquad>
    private val stage2: Array<Biquad>

    private val subBlockLen = sampleRate / 10       // 100ミリ秒のサンプル数(1チャンネルあたり)
    private var subBlockCount = 0                    // 今の100ミリ秒に入れたサンプル数
    private var subBlockSum = 0.0                    // 今の100ミリ秒の、全チャンネルの2乗の合計
    private val subBlocks = ArrayList<Double>()      // 100ミリ秒ごとの2乗の合計(できあがった分)
    private var peak = 0.0                           // 一番大きい瞬間の絶対値(1.0 が上限)

    init {
        require(sampleRate > 0 && channels >= 1) { "サンプリング周波数かチャンネル数がおかしい" }
        // ① 高い音を持ち上げる段(シェルビング)。値は BS.1770 の 48kHz の係数を作る元の値
        val f0 = 1681.974450955533
        val g = 3.999843853973347
        val q = 0.7071752369554196
        val k = tan(PI * f0 / sampleRate)
        val vh = 10.0.pow(g / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + k / q + k * k
        val s1 = { Biquad(
            (vh + vb * k / q + k * k) / a0,
            2.0 * (k * k - vh) / a0,
            (vh - vb * k / q + k * k) / a0,
            2.0 * (k * k - 1.0) / a0,
            (1.0 - k / q + k * k) / a0
        ) }
        // ② 低い音を削る段(ハイパス)
        val f1 = 38.13547087602444
        val q1 = 0.5003270373238773
        val k1 = tan(PI * f1 / sampleRate)
        val d = 1.0 + k1 / q1 + k1 * k1
        val s2 = { Biquad(
            1.0, -2.0, 1.0,
            2.0 * (k1 * k1 - 1.0) / d,
            (1.0 - k1 / q1 + k1 * k1) / d
        ) }
        stage1 = Array(channels) { s1() }
        stage2 = Array(channels) { s2() }
    }

    /** 1フレーム(全チャンネルの1サンプルずつ。値は -1.0〜1.0)を入れる */
    fun addFrame(samples: DoubleArray) {
        var sum = 0.0
        for (c in 0 until channels) {
            val x = samples[c]
            val a = abs(x)
            if (a > peak) peak = a
            val y = stage2[c].process(stage1[c].process(x))
            sum += y * y
        }
        subBlockSum += sum
        subBlockCount++
        if (subBlockCount == subBlockLen) {
            subBlocks += subBlockSum
            subBlockSum = 0.0
            subBlockCount = 0
        }
    }

    private val frame = DoubleArray(channels)

    /**
     * 16bit・リトルエンディアン・チャンネルが交互に並んだ PCM を入れる(Android のデコーダの出力の形)。
     * 半端なバイト(フレームの途中で切れた分)は無いものとする。
     */
    fun addPcm16(bytes: ByteArray, length: Int = bytes.size) {
        val frameBytes = 2 * channels
        var i = 0
        while (i + frameBytes <= length) {
            for (c in 0 until channels) {
                val lo = bytes[i].toInt() and 0xFF
                val hi = bytes[i + 1].toInt()          // 符号つき
                frame[c] = ((hi shl 8) or lo) / 32768.0
                i += 2
            }
            addFrame(frame)
        }
    }

    /** 測った結果。入れ終わってから呼ぶ */
    fun result(): LoudnessResult {
        val peakDb = if (peak > 0.0) 20.0 * log10(peak) else Double.NEGATIVE_INFINITY
        // 400ミリ秒 = 100ミリ秒の4つ分。1つずつずらしながら区間を作る
        val blockLen = 4.0 * subBlockLen               // 1チャンネルあたりのサンプル数
        val powers = ArrayList<Double>()               // 区間ごとの「各チャンネルの2乗平均の和」
        for (i in 0..subBlocks.size - 4) {
            val s = subBlocks[i] + subBlocks[i + 1] + subBlocks[i + 2] + subBlocks[i + 3]
            powers += s / blockLen
        }
        fun loudnessOf(power: Double): Double = -0.691 + 10.0 * log10(power)

        // ④ 絶対ゲート(-70 LUFS)
        val absGated = powers.filter { it > 0.0 && loudnessOf(it) > -70.0 }
        if (absGated.isEmpty()) return LoudnessResult(null, peakDb)
        // ⑤ 相対ゲート(絶対ゲートを通った区間の平均より 10 下)
        val relThreshold = loudnessOf(absGated.average()) - 10.0
        val gated = absGated.filter { loudnessOf(it) > relThreshold }
        if (gated.isEmpty()) return LoudnessResult(null, peakDb)
        // ⑥ 残った区間の平均
        return LoudnessResult(loudnessOf(gated.average()), peakDb)
    }
}
