package com.example.aleatorolmusic
/*
ラウドネスの計算(LoudnessMeter.kt)のテスト。開発のときに GitHub Actions で毎回動く。

確かめること(規格 EBU Tech 3341 の考え方に沿った、作りやすい音で):
  ・左右とも -23 dBFS の 1kHz の正弦波 → -23.0 LUFS(48kHz でも 44.1kHz でも)
  ・モノラルの -20 dBFS の 1kHz → -23.0 LUFS(片チャンネル分なので、ステレオより 3 小さい)
  ・無音 → 測れない(null)
  ・大きい部分と、ずっと静かな部分がある曲 → 静かな部分は相対ゲートで捨てられ、大きい部分の値になる
  ・16bit の PCM のバイト列で入れても、同じ値になる
  ・サンプルピーク(振幅 0.5 → 約 -6.02 dB)
*/
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class LoudnessMeterTest {

    /** dBFS(振幅のピーク)を、振幅の倍率にする */
    private fun amp(dbfs: Double) = 10.0.pow(dbfs / 20.0)

    /** 1kHz の正弦波を、全チャンネル同じ値で入れる */
    private fun feedSine(m: LoudnessMeter, rate: Int, channels: Int, dbfs: Double, seconds: Double, start: Int = 0) {
        val a = amp(dbfs)
        val n = (rate * seconds).toInt()
        val frame = DoubleArray(channels)
        for (i in start until start + n) {
            val v = a * sin(2 * PI * 1000.0 * i / rate)
            for (c in 0 until channels) frame[c] = v
            m.addFrame(frame)
        }
    }

    @Test
    fun stereoSineAt48k() {
        val m = LoudnessMeter(48000, 2)
        feedSine(m, 48000, 2, -23.0, 20.0)
        assertEquals(-23.0, m.result().lufs!!, 0.1)
    }

    @Test
    fun stereoSineAt44k() {
        val m = LoudnessMeter(44100, 2)
        feedSine(m, 44100, 2, -23.0, 20.0)
        assertEquals(-23.0, m.result().lufs!!, 0.1)
    }

    @Test
    fun monoSine() {
        val m = LoudnessMeter(44100, 1)
        feedSine(m, 44100, 1, -20.0, 20.0)
        assertEquals(-23.0, m.result().lufs!!, 0.1)
    }

    @Test
    fun silenceIsNull() {
        val m = LoudnessMeter(44100, 2)
        val zero = DoubleArray(2)
        repeat(44100 * 5) { m.addFrame(zero) }
        assertNull(m.result().lufs)
    }

    @Test
    fun quietPartIsGatedOut() {
        // 10秒は -20 LUFS 相当(左右 -20 dBFS)、残り10秒は -40 LUFS 相当。後半は相対ゲートで捨てられる
        val m = LoudnessMeter(48000, 2)
        feedSine(m, 48000, 2, -20.0, 10.0)
        feedSine(m, 48000, 2, -40.0, 10.0, start = 480000)
        assertEquals(-20.0, m.result().lufs!!, 0.2)
    }

    @Test
    fun pcm16GivesSameResult() {
        val rate = 44100
        val a = amp(-23.0)
        val n = rate * 10
        val bytes = ByteArray(n * 4)
        for (i in 0 until n) {
            val s = (a * sin(2 * PI * 1000.0 * i / rate) * 32767).toInt()
            for (c in 0 until 2) {
                val p = (i * 2 + c) * 2
                bytes[p] = (s and 0xFF).toByte()
                bytes[p + 1] = ((s shr 8) and 0xFF).toByte()
            }
        }
        val m = LoudnessMeter(rate, 2)
        m.addPcm16(bytes)
        assertEquals(-23.0, m.result().lufs!!, 0.1)
    }

    @Test
    fun samplePeak() {
        val m = LoudnessMeter(44100, 2)
        m.addFrame(doubleArrayOf(0.5, -0.25))
        assertEquals(-6.02, m.result().samplePeakDb, 0.01)
    }
}
