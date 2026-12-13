package com.example.aleatorolmusic
/*
オーディオオフロードの状態を、再生の本体(PlaybackService)から画面へ伝える置き場。デバッグ用(いずれ消す)。
docs/再生仕様.txt 第9節。

オーディオオフロード = 音を作る処理(mp3・AAC のデコードなど)を、CPU ではなく端末の省電力な専用部品に任せる仕組み。
任せている間は CPU が休めるので、電池が長持ちする(はず。実機で比べる)。

「どこで断られているか」が分かるように、次の4つを出す(通常モードの A・B のデバッグ表示の下):
  ① 頼んでいるか(音量を上げる曲・mp3・止まってしまった曲では切っている)
  ② 音の出口(AudioTrack)が、実際にオフロードで作られたか ← 一番確かな「使っているか」
  ③ 曲の形式(再生の部品が読み取った形式)
  ④ 端末の答え: いまの出力先(スピーカー・イヤホンなど)で、mp3 と AAC をオフロードできるか(Android に直接たずねる)
  ④が × なら端末(または端末の音の設定)が断っている。④が ○ なのに②が「普通」なら、再生の部品の側で断っている。

サービスと画面は同じアプリ(同じプロセス)の中で動くので、ただの共有の変数(StateFlow)で渡す。
*/
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.C
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * @param requested ① オフロードを頼んでいるか
 * @param trackText ② 音の出口の説明(「オフロード(mp3 44100Hz)」「普通(PCM16bit 44100Hz)」など)。null = まだ作られていない
 * @param formatText ③ 曲の形式
 * @param deviceText ④ 端末の答え
 * @param sleeping  オフロード中で、再生の部品が CPU を休ませているか
 */
data class OffloadState(
    val requested: Boolean = false,
    val trackText: String? = null,
    val formatText: String? = null,
    val deviceText: String? = null,
    val sleeping: Boolean = false
)

object OffloadStatus {
    private val mutable = MutableStateFlow(OffloadState())
    val state: StateFlow<OffloadState> = mutable

    fun setRequested(on: Boolean) { mutable.value = mutable.value.copy(requested = on) }
    fun setSleeping(on: Boolean) { mutable.value = mutable.value.copy(sleeping = on) }
    fun setFormat(text: String) { mutable.value = mutable.value.copy(formatText = text) }
    fun setDevice(text: String) { mutable.value = mutable.value.copy(deviceText = text) }

    /** 音の出口が作られた。offload = オフロードで作られたか、encoding = 出口に流す形式(C.ENCODING_*) */
    fun setTrack(offload: Boolean, encoding: Int, sampleRate: Int) {
        val kind = if (offload) "オフロード" else "普通"
        mutable.value = mutable.value.copy(trackText = "$kind(${encodingName(encoding)} ${sampleRate}Hz)")
    }

    fun reset() { mutable.value = OffloadState() }
}

/** 出口に流す形式の名前 */
private fun encodingName(encoding: Int): String = when (encoding) {
    C.ENCODING_PCM_16BIT -> "PCM16bit"
    C.ENCODING_PCM_FLOAT -> "PCM小数"
    C.ENCODING_MP3 -> "mp3"
    C.ENCODING_AAC_LC -> "AAC"
    else -> "形式$encoding"
}

/**
 * 端末に「いまの出力先で、mp3 と AAC(44.1kHz ステレオ)をオフロードできるか」をたずねる(④)。
 * Android 12 以上は getPlaybackOffloadSupport(つなぎ目なしの対応も分かる)、11 は isOffloadedPlaybackSupported
 */
fun askDeviceOffload(): String {
    val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    fun ask(encoding: Int): String = try {
        val format = AudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(44100)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (AudioManager.getPlaybackOffloadSupport(format, attrs)) {
                AudioManager.PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED -> "○(つなぎ目なしも○)"
                AudioManager.PLAYBACK_OFFLOAD_SUPPORTED -> "○"
                else -> "×"
            }
        } else {
            if (AudioManager.isOffloadedPlaybackSupported(format, attrs)) "○" else "×"
        }
    } catch (e: Exception) {
        "?(${e.javaClass.simpleName})"
    }
    return "mp3 ${ask(AudioFormat.ENCODING_MP3)} / AAC ${ask(AudioFormat.ENCODING_AAC_LC)}"
}

/** デバッグ表示の文(4行) */
fun OffloadState.debugText(): String {
    val req = if (requested) "頼んでいる" else "切っている(音量を上げる曲・mp3・止まった曲)"
    val track = (trackText ?: "まだ") + if (sleeping) "・CPU 休み中" else ""
    return "オフロード: $req\n" +
        "音の出口: $track\n" +
        "曲の形式: ${formatText ?: "まだ"}\n" +
        "端末の答え(いまの出力先): ${deviceText ?: "まだ"}"
}
