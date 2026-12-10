package com.example.aleatorolmusic
/*
再生の出来事の記録(デバッグ用。原因が分かったら消す)。docs/再生仕様.txt 第9節「無音になる件」。

調べたいこと: 「音量を上げる曲(オフロードを切る)→ 普通の曲(オフロードに戻す)」の切り替わりで、
まれに無音になる(再生位置は進む。曲の頭へ戻すか、次の曲へ進むと直る)。

しくみ:
・再生の本体(PlaybackService)が、出来事を1行ずつここに書く(最新 600 行だけ覚えておく。ファイルには書かない)。
  書くもの: 曲の切り替わり、音量(足す量・効果の付け外し・オフロードの切り替え)、
            音の出口(AudioTrack)が作られた・捨てられた(オフロードか、そのときの再生位置)、音の部品の異常など。
・無音になったら、通常モードの[無音の記録を保存]を押す。そのときの様子(スナップショット)を足して、
  出力フォルダに 再生記録_日時.txt として書き出す。
・覚えておくのはメモリの中だけなので、アプリが終わると消える。
*/
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * デバッグ用(無音の件。原因が分かったら消す): 「上げる曲と普通の曲を交互に流す」のオン・オフ。
 * 無音は「上げる曲 → 普通の曲」の切り替わりで起きるので、その切り替わりを増やして、起きやすくする。
 * 初期値はオフ。アプリを終えるとオフに戻る(どこにも保存しない)。通常モードのボタンで切り替える
 */
object DebugAlternate {
    val enabled = MutableStateFlow(false)
    @Volatile var nextBoost = true   // 次に選ぶのが上げる曲か
}

object PlaybackDebugLog {
    private const val MAX_LINES = 600
    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** そのときの様子を文にする関数(PlaybackService が動いている間だけ入っている。メインスレッドで呼ぶ) */
    @Volatile var snapshotProvider: (() -> String)? = null

    /** 1行書く(どのスレッドからでもよい) */
    fun add(text: String) {
        synchronized(lines) {
            // 日時の書式は複数のスレッドから同時に使えないので、鍵の中で使う
            val line = timeFormat.format(Date()) + " " + text
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    /**
     * いまの様子を足して、出力フォルダに書き出す。書いたファイルを返す(保存場所が未設定なら null)。
     * 画面のボタンから呼ぶ(メインスレッドで呼び始めること。スナップショットが再生の部品を読むため)
     */
    suspend fun save(context: Context): File? {
        val snapshot = try {
            snapshotProvider?.invoke() ?: "(再生の本体が動いていない)"
        } catch (e: Exception) {
            "(スナップショットの失敗: $e)"
        }
        add("==== [無音の記録を保存] が押された ====")
        add(snapshot)
        val text = synchronized(lines) { lines.joinToString("\n") }
        val dirs = loadStorageDirs(context) ?: return null
        return withContext(Dispatchers.IO) {
            dirs.output.mkdirs()
            val name = "再生記録_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
            File(dirs.output, name).also { it.writeText(text + "\n") }
        }
    }
}
