package com.example.aleatorolmusic
/*
再生する曲のファイルを、まるごとメモリに読み込んでおく置き場(docs/再生仕様.txt 第8節「案C」)。
節電のため(前提書 第5節): SD カードなどの記憶装置を、1曲につき1回だけ一気に読んで、あとは次の曲まで休ませる。
再生の部品(ExoPlayer)は、少しずつ何度も読み足すので、ファイルから直接読ませると記憶装置が何度も起きる。

流れ:
  ・次の曲を選んだら(PlaybackService.kt の pickNext)、すぐにそのファイルを全部読んで、ここに置く(load)。
    曲は「いまの曲」が始まったときに選ぶので、記憶装置を読むのは、曲の切り替わりのときにまとめて1回になる。
  ・再生の部品がファイルを開くとき(MemoryFirstDataSource)、ここにあればメモリから、無ければふつうにファイルから読む。
  ・プレイリストから外れた曲は、ここからも外す(retainOnly)。停止したら全部捨てる(clear)。
大きすぎるファイル(MAX_BYTES 超)と、メモリが足りないときは読み込まず、ファイルから読む。
そのときは案B(PlaybackService.kt の読み込みの設定 LoadControl)で、まとめて読む。
メモリに持つのは、多くて「いまの曲」と「次の曲」の2曲分。
*/
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object SongMemoryCache {
    /**
     * メモリに読み込む上限(1曲)。これより大きいファイルは、ファイルから読む(案B の読み込みの設定で、まとめて読む)。
     * 50MB: 開発者の手元の長い曲(179.5MB / 47MB / 44.3MB / 26.6MB)のうち、1位だけがファイルから読む形になる。
     * 2曲分(最大 100MB)をメモリに持つことがある
     */
    const val MAX_BYTES = 50L * 1024 * 1024

    // ファイルの場所(Uri の文字列)→ 中身。再生の部品の読み込み用の別スレッドからも読むので、ConcurrentHashMap
    private val files = ConcurrentHashMap<String, ByteArray>()

    // 最後に読み込んだもの。retainOnly で、プレイリストに足す直前のものを消してしまわないように残す
    @Volatile
    private var lastLoaded: String? = null

    /**
     * ファイルをまるごと読んで置いておく。読み込めたら true。
     * 大きすぎる・メモリが足りない・読めないときは false(そのときは、再生の部品がファイルから直接読む)。
     * 記憶装置を読むので、IO スレッドで呼ぶこと。
     */
    fun load(uri: Uri): Boolean {
        val key = uri.toString()
        if (files.containsKey(key)) {
            lastLoaded = key
            return true
        }
        val path = uri.path ?: return false
        val file = File(path)
        val size = file.length()
        if (size <= 0L || size > MAX_BYTES) return false
        // 残りのメモリに余裕があるときだけ(アプリが使えるメモリの、空きの半分まで)
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        if (size > free / 2) return false
        return try {
            val bytes = file.readBytes()   // 一気に全部読む(記憶装置を読むのは、ここの1回だけ)
            files[key] = bytes
            lastLoaded = key
            true
        } catch (e: OutOfMemoryError) {
            false
        } catch (e: Exception) {
            false   // 読めなければ、再生の部品にファイルから読ませる(そこで失敗すれば、ふつうの「再生できない曲」の扱い)
        }
    }

    /** 置いてある中身。無ければ null */
    fun get(key: String): ByteArray? = files[key]

    /** keys(プレイリストに残っている曲)と、最後に読み込んだもの以外を捨てる */
    fun retainOnly(keys: Set<String>) {
        val keep = keys + listOfNotNull(lastLoaded)
        files.keys.retainAll(keep)
    }

    /** 全部捨てる(停止したとき) */
    fun clear() {
        files.clear()
        lastLoaded = null
    }
}

/**
 * 再生の部品(ExoPlayer)がファイルを開くときの窓口。
 * SongMemoryCache に中身があればメモリから(ByteArrayDataSource)、無ければ fallback(ふつうのファイル読み)から読む。
 */
@OptIn(UnstableApi::class)
class MemoryFirstDataSource(private val fallback: DataSource) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        fallback.addTransferListener(transferListener)
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        val bytes = SongMemoryCache.get(dataSpec.uri.toString())
        val source = if (bytes != null) {
            ByteArrayDataSource(bytes).also { s -> listeners.forEach { s.addTransferListener(it) } }
        } else {
            fallback
        }
        current = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        current?.read(buffer, offset, length) ?: throw IllegalStateException("開いていません")

    override fun getUri(): Uri? = current?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        val c = current
        current = null
        c?.close()
    }

    /** 再生の部品に渡す「窓口を作る係」 */
    class Factory(private val fallbackFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = MemoryFirstDataSource(fallbackFactory.createDataSource())
    }
}
