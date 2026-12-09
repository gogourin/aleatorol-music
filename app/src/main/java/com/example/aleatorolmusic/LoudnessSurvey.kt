package com.example.aleatorolmusic
/*
音の大きさ(LUFS)の下調べ(仮の機能。尋常ならざるモードの[音量を測る]から)。
音量を揃える機能の「基準の音量」を決めるために、置き場の全曲を測って、出力フォルダに CSV で書き出す。
DB には何も書かない(DB の version も変えない)。

・measureLoudnessOfFile: 1曲を端末のデコーダで PCM にしながら、LoudnessMeter.kt で測る。
  これは本番(音量を揃える機能)でも、そのまま使うつもり。
・LoudnessSurveyLog: 出力/音量測定_日時.csv。1曲測るごとに1行書き足し、すぐ記憶装置へ書き出す
  (途中でアプリが落ちても、そこまでの分は残る)。

CSV の列: id, title, lufs, samplePeakDb, durationSec, sampleRate, channels, ext, error
  lufs が空 = ほぼ無音で測れなかった。error が入っている行は、測れなかった曲(理由つき)。
全曲を一度デコードするので時間がかかる(1曲1〜3秒くらいの見込み)。IO スレッドで呼ぶこと。
*/
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 1曲を測った結果 */
class LoudnessFileResult(
    val result: LoudnessResult,
    val sampleRate: Int,
    val channels: Int,
    val durationSec: Double
)

private const val LOUDNESS_TIMEOUT_US = 10_000L

/**
 * 1曲の音の大きさを測る。読めない・デコードできないときは例外(理由つき)。
 * デコーダが出す PCM の形(周波数・チャンネル数)は、デコーダが教えてくれた値を使う
 * (HE-AAC などは、ファイルに書いてある周波数と、デコードしたあとの周波数が違うことがあるため)。
 */
fun measureLoudnessOfFile(file: File): LoudnessFileResult {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(file.absolutePath)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                track = i
                format = f
                break
            }
        }
        if (track < 0 || format == null) throw IOException("音声のトラックが見つかりません")
        extractor.selectTrack(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("音声の形式が分かりません")

        val codec = MediaCodec.createDecoderByType(mime)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()

        // デコーダの出力の形(最初に教えてもらうまでは、ファイルに書いてある値を仮に使う)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var meter: LoudnessMeter? = null   // 最初の PCM が来たときに作る(形が決まってから)
        var frames = 0L                    // 入れたフレーム数(長さの計算用)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var buf = ByteArray(0)

        while (!outputDone) {
            // 入力: 読んだ1サンプルをデコーダへ。最後まで読んだら、終わりの印を送る
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(LOUDNESS_TIMEOUT_US)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx) ?: throw IOException("デコーダの入力を取得できません")
                    val size = extractor.readSampleData(inBuf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            // 出力: できあがった PCM を測る
            val outIdx = codec.dequeueOutputBuffer(info, LOUDNESS_TIMEOUT_US)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                ) {
                    throw IOException("16bit 以外の PCM に復号される音声は未対応です")
                }
                val newRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val newChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (meter != null && (newRate != rate || newChannels != channels)) {
                    throw IOException("途中で音声の形が変わりました")
                }
                rate = newRate
                channels = newChannels
            } else if (outIdx >= 0) {
                if (info.size > 0) {
                    if (channels !in 1..2) throw IOException("モノラル・ステレオ以外は未対応です(${channels}ch)")
                    val m = meter ?: LoudnessMeter(rate, channels).also { meter = it }
                    val outBuf = codec.getOutputBuffer(outIdx) ?: throw IOException("デコーダの出力を取得できません")
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    if (buf.size < info.size) buf = ByteArray(info.size)   // 入れ物は使い回す(毎回作らない)
                    outBuf.get(buf, 0, info.size)
                    m.addPcm16(buf, info.size)
                    frames += info.size / (2 * channels)
                }
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                codec.releaseOutputBuffer(outIdx, false)
            }
        }
        val m = meter ?: throw IOException("音声が空です")
        return LoudnessFileResult(m.result(), rate, channels, frames.toDouble() / rate)
    } finally {
        try {
            decoder?.stop()
        } catch (e: Exception) {
        }
        decoder?.release()
        extractor.release()
    }
}

/** 出力/音量測定_日時.csv。1行ずつ書き足す */
class LoudnessSurveyLog(dirs: StorageDirs) {
    val file: File

    init {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        dirs.output.mkdirs()
        file = File(dirs.output, availableName(dirs.output, "音量測定_$stamp", ".csv"))
        write("id,title,lufs,samplePeakDb,durationSec,sampleRate,channels,ext,error")
    }

    fun write(line: String) {
        FileOutputStream(file, true).use { out ->
            val w = OutputStreamWriter(out, Charsets.UTF_8)
            w.write(line + "\n")
            w.flush()
            out.fd.sync()
        }
    }

    /** 1曲分の行。曲名や理由にカンマ・引用符・改行があっても崩れないように、"" で囲む */
    fun writeSong(id: Long, title: String, ext: String, r: LoudnessFileResult?, error: String?) {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\""
        fun n(v: Double?, digits: Int) =
            if (v == null || v.isNaN() || v.isInfinite()) "" else String.format(Locale.US, "%.${digits}f", v)
        write(
            listOf(
                id.toString(),
                q(title),
                n(r?.result?.lufs, 2),
                n(r?.result?.samplePeakDb, 2),
                n(r?.durationSec, 1),
                r?.sampleRate?.toString() ?: "",
                r?.channels?.toString() ?: "",
                ext,
                q(error ?: "")
            ).joinToString(",")
        )
    }
}
