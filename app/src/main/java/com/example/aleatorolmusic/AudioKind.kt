package com.example.aleatorolmusic
/*
音声ファイルの「中身の形式」を調べる(拡張子を信じない)。
拡張子が中身と違うファイル(例: 名前は「〜.wav.m4a」なのに中身は mp3)があるので、
登録のときは、拡張子ではなくこの結果で「どう処理するか」と「置き場での拡張子」を決める(Registrar.kt の registerSong)。

調べ方は2つを組み合わせる:
  ① ファイルの先頭の数バイト(入れ物の種類): "ID3" や MPEG のフレームの印 → mp3 / 4〜8バイト目が "ftyp" → mp4(m4a)
  ② Android の MediaExtractor が読んだ、音声トラックの形式(MIME): audio/mpeg = mp3 / audio/mp4a-latm = AAC
両方が揃ったときだけ「そのまま使える mp3 / m4a」とし、それ以外で音声として読めるもの
(wav・flac・中身と入れ物が食い違うもの・mp4 に mp3 が入ったもの など)は、全部 AAC(m4a)に変換する。
*/
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** 登録のときの処理の仕方 */
enum class AudioKind(val ext: String) {
    /** mp3 としてそのまま使う(タグ除去は mp3 のやり方) */
    Mp3("mp3"),
    /** m4a(AAC)としてそのまま使う(タグ除去は m4a のやり方) */
    M4a("m4a"),
    /** AAC の m4a に変換する(wav・flac・拡張子と中身が合わないもの など) */
    Transcode("m4a")
}

/** 先頭の 12 バイトを読む(短いファイルは、読めた分だけ) */
private fun readHead(file: File): ByteArray =
    RandomAccessFile(file, "r").use { raf ->
        val n = minOf(12L, raf.length()).toInt()
        val b = ByteArray(n)
        raf.readFully(b)
        b
    }

/** 先頭が mp3 らしいか: "ID3"(タグ)で始まる、または MPEG 音声のフレームの印(レイヤーが 0 でない) */
private fun looksLikeMp3(h: ByteArray): Boolean {
    if (h.size >= 3 && h[0].toInt() == 0x49 && h[1].toInt() == 0x44 && h[2].toInt() == 0x33) return true
    if (h.size >= 2) {
        val b0 = h[0].toInt() and 0xFF
        val b1 = h[1].toInt() and 0xFF
        // 11ビットの同期(0xFFE)と、レイヤー(2ビット)。レイヤー 0 は AAC の ADTS なので mp3 ではない
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && ((b1 shr 1) and 0x03) != 0) return true
    }
    return false
}

/** 先頭が mp4 の入れ物らしいか: 4〜8バイト目が "ftyp" */
private fun looksLikeMp4(h: ByteArray): Boolean =
    h.size >= 8 && String(h, 4, 4, Charsets.US_ASCII) == "ftyp"

/** 最初の音声トラックの MIME。音声が無ければ null */
private fun firstAudioMime(file: File): String? {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return mime
        }
        return null
    } finally {
        extractor.release()
    }
}

/**
 * ファイルの中身から、登録のときの処理の仕方を決める。
 * 音声として読めなければ例外(理由つき)。ファイルを読むので IO スレッドで呼ぶこと。
 */
fun detectAudioKind(file: File): AudioKind {
    val head = readHead(file)
    val mime = try {
        firstAudioMime(file)
    } catch (e: Exception) {
        throw IOException("音声として読めません(${e.message})")
    } ?: throw IOException("音声のトラックが見つかりません")
    return when {
        mime == MediaFormat.MIMETYPE_AUDIO_MPEG && looksLikeMp3(head) -> AudioKind.Mp3
        mime == MediaFormat.MIMETYPE_AUDIO_AAC && looksLikeMp4(head) -> AudioKind.M4a
        else -> AudioKind.Transcode
    }
}
