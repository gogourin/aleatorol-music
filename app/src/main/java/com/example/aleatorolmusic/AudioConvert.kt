package com.example.aleatorolmusic
/*
wav / flac を、AAC(m4a)に変換する。Android 標準の MediaExtractor / MediaCodec / MediaMuxer だけを使う(外部ライブラリなし)。
流れ: 読む(MediaExtractor)
      → PCM にする(flac は MediaCodec のデコーダ。wav はもともと PCM なのでそのまま)
      → AAC にする(MediaCodec のエンコーダ。ビットレートは設定の値。初期値 128kbps)
      → m4a に書く(MediaMuxer)
元のファイルのタグ・ジャケットは引き継がれない。変換に成功したら、元のファイルは捨てる(呼び出し側 = Registrar.kt)。
未対応のとき(理由つきの例外にする):
  ・サンプリング周波数が 48kHz を超える音声(ハイレゾ)
  ・モノラル・ステレオ以外
  ・wav で 16bit 以外
  ・端末にデコーダが無い形式
変換には時間がかかる(数分の曲で数秒〜数十秒)ので、IOスレッドで呼ぶこと。
*/
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private const val MAX_SAMPLE_RATE = 48000
private const val TIMEOUT_US = 10_000L

// 16bit の PCM を、順番に取り出す入れ物
private abstract class PcmSource {
    abstract val sampleRate: Int
    abstract val channels: Int

    // 次の PCM(16bit リトルエンディアン、チャンネルが交互に並ぶ)。もう無ければ null
    abstract fun next(): ByteArray?
    abstract fun release()
}

// wav: もともと PCM なので、読んだサンプルをそのまま渡す
private class RawPcmSource(
    private val extractor: MediaExtractor,
    format: MediaFormat
) : PcmSource() {
    override val sampleRate: Int = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    override val channels: Int = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val buffer: ByteBuffer = ByteBuffer.allocate(1 shl 20)

    init {
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
        ) {
            throw IOException("16bit 以外の wav は未対応です")
        }
    }

    override fun next(): ByteArray? {
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) return null
        val out = ByteArray(size)
        buffer.get(out, 0, size)
        extractor.advance()
        return out
    }

    override fun release() {}
}

// flac など: 端末のデコーダで PCM にする
private class DecoderPcmSource(
    private val extractor: MediaExtractor,
    format: MediaFormat
) : PcmSource() {
    override val sampleRate: Int = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    override val channels: Int = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val decoder: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false

    init {
        val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("音声の形式が分かりません")
        val c = MediaCodec.createDecoderByType(mime)
        try {
            c.configure(format, null, null, 0)
            c.start()
        } catch (e: Exception) {
            c.release()
            throw e
        }
        decoder = c
    }

    override fun next(): ByteArray? {
        while (!outputDone) {
            // 入力: 読んだ1サンプルをデコーダへ。最後まで読んだら、終わりの印を送る
            if (!inputDone) {
                val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (inIdx >= 0) {
                    val inBuf = decoder.getInputBuffer(inIdx) ?: throw IOException("デコーダの入力を取得できません")
                    val size = extractor.readSampleData(inBuf, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            // 出力: できあがった PCM を受け取る
            val outIdx = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            if (outIdx >= 0) {
                var chunk: ByteArray? = null
                if (info.size > 0) {
                    val outBuf = decoder.getOutputBuffer(outIdx) ?: throw IOException("デコーダの出力を取得できません")
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size)
                    outBuf.get(bytes)
                    chunk = bytes
                }
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                decoder.releaseOutputBuffer(outIdx, false)
                if (chunk != null) return chunk
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                checkOutputFormat(decoder.outputFormat)
            }
        }
        return null
    }

    // デコーダの出力が、想定(16bit・同じ周波数・同じチャンネル数)かを確かめる
    private fun checkOutputFormat(f: MediaFormat) {
        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            f.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
        ) {
            throw IOException("16bit 以外の PCM に復号される音声は未対応です")
        }
        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE) && f.getInteger(MediaFormat.KEY_SAMPLE_RATE) != sampleRate) {
            throw IOException("サンプリング周波数が途中で変わる音声は未対応です")
        }
        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) && f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != channels) {
            throw IOException("チャンネル数が途中で変わる音声は未対応です")
        }
    }

    override fun release() {
        try {
            decoder.stop()
        } catch (e: Exception) {
        }
        decoder.release()
    }
}

// PCM を受け取って AAC にし、m4a に書く
private class AacWriter(
    out: File,
    private val sampleRate: Int,
    channels: Int,
    bitrate: Int
) {
    private val frameBytes = channels * 2        // 1サンプル(全チャンネル)のバイト数
    private val encoder: MediaCodec
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    private var muxerStopped = false
    private var outputDone = false
    private var totalFrames = 0L                 // ここまでにエンコーダへ渡したサンプル数

    init {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
        } catch (e: Exception) {
            enc.release()
            throw e
        }
        encoder = enc
        muxer = try {
            MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Exception) {
            enc.release()
            throw e
        }
    }

    // 時刻(マイクロ秒)は、渡したサンプル数から計算する(ずれが溜まらない)
    private fun ptsUs(): Long = totalFrames * 1_000_000L / sampleRate

    fun write(pcm: ByteArray) {
        var offset = 0
        while (pcm.size - offset >= frameBytes) {
            val inIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
            if (inIdx < 0) {
                drain(0L)   // 入力の空きが無いときは、先に出力を受け取る
                continue
            }
            val buf = encoder.getInputBuffer(inIdx) ?: throw IOException("エンコーダの入力を取得できません")
            buf.clear()
            var n = minOf(buf.capacity(), pcm.size - offset)
            n -= n % frameBytes
            if (n <= 0) throw IOException("エンコーダの入力バッファが小さすぎます")
            buf.put(pcm, offset, n)
            encoder.queueInputBuffer(inIdx, 0, n, ptsUs(), 0)
            totalFrames += n / frameBytes
            offset += n
            drain(0L)
        }
    }

    // 入力の終わりを伝えて、残りを全部書き出し、m4a を完成させる
    fun finish() {
        var queued = false
        var guard = 0
        while (!queued) {
            val inIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
            if (inIdx >= 0) {
                encoder.queueInputBuffer(inIdx, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                queued = true
            } else {
                drain(0L)
                guard++
                if (guard > 3000) throw IOException("変換が終わりません")
            }
        }
        guard = 0
        while (!outputDone) {
            drain(TIMEOUT_US)
            guard++
            if (guard > 6000) throw IOException("変換が終わりません")
        }
        if (!muxerStarted) throw IOException("変換の結果が空です")
        muxer.stop()
        muxerStopped = true
    }

    // エンコーダの出力を受け取って、m4a に書く。timeoutUs 待っても出なければ戻る
    private fun drain(timeoutUs: Long) {
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(info, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (muxerStarted) throw IOException("出力の形式が途中で変わりました")
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                outIdx >= 0 -> {
                    val buf = encoder.getOutputBuffer(outIdx) ?: throw IOException("エンコーダの出力を取得できません")
                    // 設定情報(CODEC_CONFIG)は、出力の形式に入っているので、サンプルとしては書かない
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isConfig && info.size > 0 && muxerStarted) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    encoder.releaseOutputBuffer(outIdx, false)
                    if (eos) {
                        outputDone = true
                        return
                    }
                }
            }
        }
    }

    fun release() {
        try {
            encoder.stop()
        } catch (e: Exception) {
        }
        encoder.release()
        try {
            if (muxerStarted && !muxerStopped) muxer.stop()
        } catch (e: Exception) {
        }
        try {
            muxer.release()
        } catch (e: Exception) {
        }
    }
}

// src(wav / flac)を、AAC の m4a にして tmp に書く。失敗したら例外(tmp は呼び出し側で消す)
fun transcodeToM4a(src: File, tmp: File, bitrateKbps: Int) {
    val extractor = MediaExtractor()
    var source: PcmSource? = null
    var writer: AacWriter? = null
    try {
        extractor.setDataSource(src.absolutePath)

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) throw IOException("音声のトラックが見つかりません")
        extractor.selectTrack(trackIndex)

        val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
        val s: PcmSource = if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            RawPcmSource(extractor, format)
        } else {
            DecoderPcmSource(extractor, format)
        }
        source = s
        if (s.sampleRate > MAX_SAMPLE_RATE) {
            throw IOException("48kHz を超える音声は未対応です(${s.sampleRate}Hz)")
        }
        if (s.channels < 1 || s.channels > 2) {
            throw IOException("モノラル・ステレオ以外は未対応です(${s.channels}ch)")
        }

        val w = AacWriter(tmp, s.sampleRate, s.channels, bitrateKbps * 1000)
        writer = w
        while (true) {
            val pcm = s.next() ?: break
            w.write(pcm)
        }
        w.finish()
    } finally {
        writer?.release()
        source?.release()
        extractor.release()
    }
}
