package com.example.aleatorolmusic
/*
再生のときの音量の決め方(VolumeLevel.kt)のテスト。開発のときに GitHub Actions で毎回動く。
*/
import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeLevelTest {
    private val loud = VolumeChoice.Loud.value
    private val normal = VolumeChoice.Normal.value
    private val quiet = VolumeChoice.Quiet.value

    @Test
    fun louderSongIsLowered() {
        // -8 LUFS の曲は、-16 に揃えるので 8 dB 下げる。ピークは関係ない
        assertEquals(-8.0, playbackGainDb(-8.0, 1.0, normal), 1e-9)
        assertEquals(-5.5, playbackGainDb(-8.0, 1.0, loud), 1e-9)
        assertEquals(-12.0, playbackGainDb(-8.0, 1.0, quiet), 1e-9)
    }

    @Test
    fun quieterSongIsRaisedOnlyUpToHeadroom() {
        // -20 LUFS・ピーク 0.5(余裕 約6.02 dB)→ 4 dB 上げたいので、4 dB 上げられる
        assertEquals(4.0, playbackGainDb(-20.0, 0.5, normal), 1e-9)
        // 大きめなら 6.5 dB 上げたいが、余裕の 6.02 dB まで
        assertEquals(6.0206, playbackGainDb(-20.0, 0.5, loud), 1e-3)
        // ピークが上限の曲は上げない
        assertEquals(0.0, playbackGainDb(-20.0, 1.0, normal), 1e-9)
    }

    @Test
    fun quietChoiceCanLowerAQuietSong() {
        // -18 LUFS で小さめ: 2 - 4 = -2 dB(下げる)
        assertEquals(-2.0, playbackGainDb(-18.0, 1.0, quiet), 1e-9)
    }

    @Test
    fun unmeasuredSongUsesOnlyTheChoice() {
        assertEquals(0.0, playbackGainDb(null, null, normal), 1e-9)
        assertEquals(-4.0, playbackGainDb(null, null, quiet), 1e-9)
        // 測っていないので余裕が分からず、上げない
        assertEquals(0.0, playbackGainDb(null, null, loud), 1e-9)
    }

    @Test
    fun unknownChoiceIsNormal() {
        assertEquals(VolumeChoice.Normal, VolumeChoice.of(99))
        assertEquals(-8.0, playbackGainDb(-8.0, 1.0, 99), 1e-9)
    }

    @Test
    fun volumeAndPeakConversion() {
        assertEquals(1.0f, volumeOfGain(3.0), 1e-6f)
        assertEquals(0.5012f, volumeOfGain(-6.0), 1e-3f)
        assertEquals(0.5, peakLinearOf(-6.0206), 1e-4)
        assertEquals(0.0, peakLinearOf(Double.NEGATIVE_INFINITY), 1e-9)
    }
}
