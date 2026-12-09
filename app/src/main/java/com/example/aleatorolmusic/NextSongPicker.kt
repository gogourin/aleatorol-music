package com.example.aleatorolmusic
/*
「次に流す1曲」を決める係(docs/再生仕様.txt 第4節)。
P1 では仮の選び方: ファイルのある全曲から、完全にランダムに1曲(直前の曲も避けない)。
P2 で、バッグA・B・排出率を読む抽選に、ここだけを差し替える予定。
再生の本体(PlaybackService.kt)から呼ばれる。画面からは呼ばない。
*/
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

// MediaItem の extras に入れる「再生のときに足す音量(dB)」の名前(PlaybackService.kt が読む)
const val EXTRA_GAIN_DB = "gainDb"

object NextSongPicker {

    // 次の1曲を、そのまま再生できる形(MediaItem)で返す。
    // 流せる曲が1曲も無い(DBが空、または保存場所が決まっていない)ときは null。
    // DBを読むので、IOスレッドで呼ぶこと
    suspend fun pick(context: Context): MediaItem? {
        val dirs = loadStorageDirs(context) ?: return null   // 保存場所が未設定なら、ファイルの場所が分からない
        val song = AppDatabase.get(context).songDao().pickRandomPlayable() ?: return null
        val file = dirs.fromRelativePath(song.filePath)
        return MediaItem.Builder()
            .setMediaId(song.id.toString())   // 楽曲ID(画面側は、これで「いまの曲」を知る)
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(
                // 通知・ロック画面に出す情報。P1 では曲名だけ。
                // extras に、再生のときに足す音量(dB)を入れておく(選んだ時点の値。VolumeLevel.kt)
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setExtras(Bundle().apply {
                        putDouble(EXTRA_GAIN_DB, playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice))
                    })
                    .build()
            )
            .build()
    }
}
