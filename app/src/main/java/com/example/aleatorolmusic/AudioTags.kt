package com.example.aleatorolmusic
/*
音声ファイルのタグまわり(ファイルの中身を読む・加工する部分)。
・readTagInfo      : 曲名・アーティストのタグを読む(登録画面の初期値に使う。ファイルは変更しない)
・readDurationSec  : 長さ(秒)を読む
・stripTagsToTemp  : タグ・ジャケットを全部剥ぎ取った音声を、tmp に書き出す(元のファイルは変更しない)
    mp3 … 先頭の ID3v2 と、末尾の ID3v1 / APEv2 を切り落として、残りをそのままコピーする(音は劣化しない)
    m4a … 標準の MediaExtractor / MediaMuxer で、音声のトラックだけを詰め直す(再エンコードしないので劣化しない)
外部ライブラリは使わない(Android に入っているものだけ)。
*/
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

// タグから読めた曲名・アーティスト(読めなかったものは null)
class TagInfo(val title: String?, val artist: String?)

fun readTagInfo(file: File): TagInfo {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(file.absolutePath)
        val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
        val artist = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))?.trim()
        TagInfo(
            title = if (title.isNullOrEmpty()) null else title,
            artist = if (artist.isNullOrEmpty()) null else artist
        )
    } catch (e: Exception) {
        TagInfo(null, null)
    } finally {
        r.release()
    }
}

// 長さ(秒、四捨五入)。読めなければ null
fun readDurationSec(file: File): Int? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(file.absolutePath)
        val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        if (ms == null) null else ((ms + 500L) / 1000L).toInt()
    } catch (e: Exception) {
        null
    } finally {
        r.release()
    }
}

// src からタグを剥ぎ取った音声を tmp に書く。
// 戻り値: true = tmp を書いた / false = src にもともとタグが無かったので何もしていない(src をそのまま使える)
// 失敗したら例外(tmp が中途半端に残ることがあるので、呼び出し側で消すこと)
// lap: 【調査用・一時的】m4a の書き直しの途中で、段階の区切りごとに呼ぶ(登録が遅い件。Registrar.kt の RegisterTimer)
fun stripTagsToTemp(src: File, ext: String, tmp: File, lap: (String) -> Unit = {}): Boolean = when (ext) {
    "mp3" -> stripMp3Tags(src, tmp)
    "m4a" -> {
        remuxM4a(src, tmp, lap)
        true
    }
    else -> throw IOException("この形式は、まだ対応していません: .$ext")
}

// リトルエンディアンの4バイトを数にする
private fun leUInt32(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xFF) or
        ((b[off + 1].toLong() and 0xFF) shl 8) or
        ((b[off + 2].toLong() and 0xFF) shl 16) or
        ((b[off + 3].toLong() and 0xFF) shl 24)

// mp3: 先頭の ID3v2(続けて何個あっても全部)と、末尾の ID3v1(128バイト)・APEv2 を取り除く
private fun stripMp3Tags(src: File, tmp: File): Boolean {
    return RandomAccessFile(src, "r").use { raf ->
        val total = raf.length()

        // ---- 先頭: ID3v2 ----
        // 10バイトのヘッダ "ID3" + バージョン2 + フラグ1 + 大きさ4(1バイトに7ビットずつ使う)
        var start = 0L
        val head = ByteArray(10)
        while (start + 10 <= total) {
            raf.seek(start)
            raf.readFully(head)
            if (head[0].toInt() != 0x49 || head[1].toInt() != 0x44 || head[2].toInt() != 0x33) break
            val size = ((head[6].toInt() and 0x7F) shl 21) or
                ((head[7].toInt() and 0x7F) shl 14) or
                ((head[8].toInt() and 0x7F) shl 7) or
                (head[9].toInt() and 0x7F)
            val footer = if ((head[5].toInt() and 0x10) != 0) 10 else 0   // フラグ: フッタあり
            start += 10L + size + footer
        }
        if (start > total) throw IOException("ID3タグの大きさが不正です")

        // ---- 末尾: ID3v1(最後の128バイトが "TAG" で始まる) ----
        var end = total
        if (end - start >= 128) {
            val t = ByteArray(3)
            raf.seek(end - 128)
            raf.readFully(t)
            if (t[0].toInt() == 0x54 && t[1].toInt() == 0x41 && t[2].toInt() == 0x47) end -= 128
        }

        // ---- 末尾: APEv2(32バイトのフッタ "APETAGEX") ----
        if (end - start >= 32) {
            val f = ByteArray(32)
            raf.seek(end - 32)
            raf.readFully(f)
            if (String(f, 0, 8, Charsets.US_ASCII) == "APETAGEX") {
                val tagSize = leUInt32(f, 12)                 // 中身+フッタの大きさ(ヘッダは含まない)
                val hasHeader = (leUInt32(f, 20) and 0x80000000L) != 0L
                val remove = tagSize + (if (hasHeader) 32L else 0L)
                if (remove in 32L..(end - start)) end -= remove
            }
        }

        if (start == 0L && end == total) return@use false   // 何も付いていない

        // [start, end) だけを tmp にコピーする
        raf.seek(start)
        FileOutputStream(tmp).use { out ->
            val buf = ByteArray(64 * 1024)
            var remaining = end - start
            while (remaining > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) throw IOException("読み込みが途中で終わりました")
                out.write(buf, 0, n)
                remaining -= n
            }
            out.fd.sync()
        }
        true
    }
}

// m4a: 音声のトラックだけを読んで、新しい m4a に書き直す(タグ・ジャケットは引き継がれない)
private fun remuxM4a(src: File, tmp: File, lap: (String) -> Unit) {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var started = false
    try {
        extractor.setDataSource(src.absolutePath)
        lap("書き直し: 元を開く")

        var audioTrack = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioTrack = i
                format = f
                break
            }
        }
        if (audioTrack < 0 || format == null) throw IOException("音声のトラックが見つかりません")
        extractor.selectTrack(audioTrack)

        val m = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = m
        val outTrack = m.addTrack(format)
        m.start()
        started = true
        lap("書き直し: 書き込み先を作る")

        // 1サンプルの最大の大きさ(分かっていればそれ、分からなければ 1MB)
        val maxSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        } else {
            0
        }
        val buffer = ByteBuffer.allocate(maxOf(maxSize, 1 shl 20))
        val info = MediaCodec.BufferInfo()
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.set(0, size, extractor.sampleTime, extractor.sampleFlags)
            m.writeSampleData(outTrack, buffer, info)
            extractor.advance()
        }
        lap("書き直し: 中身を写す")
        m.stop()
        started = false
        lap("書き直し: 書き終わり(stop)")
    } finally {
        try {
            if (started) muxer?.stop()
        } catch (e: Exception) {
            // 失敗の本体は、上で投げた例外のほう
        }
        try {
            muxer?.release()
        } catch (e: Exception) {
        }
        extractor.release()
    }
}
