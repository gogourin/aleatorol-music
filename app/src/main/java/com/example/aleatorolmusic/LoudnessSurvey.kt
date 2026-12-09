package com.example.aleatorolmusic
/*
曲の音の大きさ(LUFS)とピークを測って、DB(song.loudnessLufs・song.trackPeak)に入れる(docs/音量仕様.txt)。
再生のときは、この値で音量を揃える(VolumeLevel.kt・PlaybackService.kt)。

・measureLoudnessOfFile: 1曲を端末のデコーダで PCM にしながら、LoudnessMeter.kt で測る。
・measureAndSaveSong: 1曲を測って DB に書く。単曲の登録のあとに、裏で呼ぶ(RegisterScreen.kt)。
・runLoudnessMeasure: まだ測っていない曲(trackPeak が null)を全部測って DB に書く(尋常ならざるモードの[音量を測る])。
    出力フォルダに下調べのときの CSV(出力/音量測定_*.csv の一番新しいもの)があれば、まずそこから値を取り込む
    (2546曲を測り直すと半日かかるため)。CSV で測れなかった行(error あり)は、測り直す。
    何曲かを同時に測る(LOUDNESS_WORKERS)。1曲ずつだと実機で1曲あたり十数秒かかった
    (端末のデコーダとのやりとりが、音声の小さな塊ごとに起きるためと見られる)。
一括取り込みでは測らない(数百曲だと長くかかるため)。取り込んだあとに[音量を測る]で測る。
全曲を一度デコードするので時間がかかる。IO スレッドで呼ぶこと。

下調べのときの CSV の列: id, title, lufs, samplePeakDb, durationSec, sampleRate, channels, ext, error
  lufs が空 = ほぼ無音で測れなかった。error が入っている行は、測れなかった曲。
(CSV を書き出す機能は、DB に書くようにしたので外した)
*/
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                val inIdx = codec.dequeueInputBuffer(0L)   // 空きが無ければ待たない(出力のほうで待つ)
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

/** 何曲を同時に測るか。多すぎると端末が熱くなる・デコーダが足りなくなるので控えめに */
const val LOUDNESS_WORKERS = 3

/** 1曲を測って DB に書く。測れなかったら false(DB は変えない = 未測定のまま)。IO スレッドで呼ぶこと */
suspend fun measureAndSaveSong(db: AppDatabase, dirs: StorageDirs, songId: Long, filePath: String): Boolean {
    return try {
        val r = measureLoudnessOfFile(dirs.fromRelativePath(filePath)).result
        db.songDao().setLoudness(songId, r.lufs, peakLinearOf(r.samplePeakDb))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}

/** 出力フォルダの中の、一番新しい「音量測定_*.csv」(下調べのときのもの)。無ければ null */
private fun latestSurveyFile(dirs: StorageDirs): File? =
    dirs.output.listFiles { f -> f.isFile && f.name.startsWith("音量測定_") && f.name.endsWith(".csv") }
        ?.maxByOrNull { it.lastModified() }

/** CSV の1行を列に分ける("" で囲まれた列の中のカンマと "" に対応) */
private fun splitCsvLine(line: String): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
            c == '"' -> quoted = !quoted
            !quoted && c == ',' -> { out += sb.toString(); sb.setLength(0) }
            else -> sb.append(c)
        }
        i++
    }
    out += sb.toString()
    return out
}

/** 下調べの CSV から読めた1曲分。lufs が null = 無音に近くて測れなかった */
private class SurveyRow(val lufs: Double?, val peakDb: Double)

/** 下調べの CSV を読む。測れなかった行(error あり・ピークが無い)は入れない */
private fun readSurvey(file: File): Map<Long, SurveyRow> {
    val map = HashMap<Long, SurveyRow>()
    for (line in file.readLines(Charsets.UTF_8)) {
        val cols = splitCsvLine(line)
        if (cols.size < 9) continue
        val id = cols[0].trim().toLongOrNull() ?: continue   // 見出しの行は数字でないので飛ぶ
        if (cols[8].isNotBlank()) continue                    // error あり → 測り直す
        val peak = cols[3].trim().toDoubleOrNull() ?: continue
        map[id] = SurveyRow(cols[2].trim().toDoubleOrNull(), peak)
    }
    return map
}

/** 進み具合。imported = CSV から取り込んだ曲数 */
class LoudnessProgress(val done: Int, val total: Int, val failed: Int, val imported: Int)

/**
 * まだ測っていない曲を全部測って DB に書く。下調べの CSV があれば、先にそこから取り込む。
 * @param isCancelled true を返したら、測っている曲が終わったところで止める
 * @param onProgress  1曲終わるごとに呼ぶ(メインスレッドで)
 * @return 最後の進み具合
 */
suspend fun runLoudnessMeasure(
    db: AppDatabase,
    dirs: StorageDirs,
    isCancelled: () -> Boolean,
    onProgress: (LoudnessProgress) -> Unit
): LoudnessProgress {
    val dao = db.songDao()
    // ① 下調べの CSV から取り込む
    val imported = withContext(Dispatchers.IO) {
        val survey = latestSurveyFile(dirs)?.let { readSurvey(it) } ?: emptyMap()
        var n = 0
        if (survey.isNotEmpty()) {
            for (s in dao.unmeasuredPlayable()) {
                val row = survey[s.id] ?: continue
                dao.setLoudness(s.id, row.lufs, peakLinearOf(row.peakDb))
                n++
            }
        }
        n
    }
    // ② 残りを測る
    val todo = withContext(Dispatchers.IO) { dao.unmeasuredPlayable() }
    val next = AtomicInteger(0)
    val done = AtomicInteger(0)
    val failed = AtomicInteger(0)
    fun progress() = LoudnessProgress(done.get(), todo.size, failed.get(), imported)
    onProgress(progress())

    coroutineScope {
        repeat(LOUDNESS_WORKERS) {
            launch(Dispatchers.IO) {
                while (!isCancelled()) {
                    val i = next.getAndIncrement()
                    if (i >= todo.size) break
                    val s = todo[i]
                    if (!measureAndSaveSong(db, dirs, s.id, s.filePath)) failed.incrementAndGet()
                    done.incrementAndGet()
                    val p = progress()
                    withContext(Dispatchers.Main) { onProgress(p) }
                }
            }
        }
    }
    return progress()
}
