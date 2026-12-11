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

// MediaItem の extras に入れる「再生の経路」(PlayRoute)の名前。無ければシャッフル。
// 検索モードからの単曲再生の曲(itemForSong)にだけ PlayRoute.OTHER を入れる(PlaybackService.kt が読む)
const val EXTRA_ROUTE = "route"

object NextSongPicker {

    // 次の1曲を、そのまま再生できる形(MediaItem)で返す。
    // 流せる曲が1曲も無い(DBが空、または保存場所が決まっていない)ときは null。
    // DBを読むので、IOスレッドで呼ぶこと
    suspend fun pick(context: Context): MediaItem? {
        val dirs = loadStorageDirs(context) ?: return null   // 保存場所が未設定なら、ファイルの場所が分からない
        val dao = AppDatabase.get(context).songDao()
        val song = (if (DebugAlternate.enabled.value) pickAlternate(dao) else dao.pickRandomPlayable()) ?: return null
        return itemOf(
            dirs, song.id, song.title, song.filePath,
            playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice), PlayRoute.SHUFFLE
        )
    }

    // 検索モードの単曲再生用: 曲IDで指定した1曲を、再生できる形にする(経路は OTHER)。
    // 曲が無い・ファイルの場所が決まっていない・保存場所が未設定なら null。DBを読むので、IOスレッドで呼ぶこと
    suspend fun itemForSong(context: Context, songId: Long): MediaItem? {
        val dirs = loadStorageDirs(context) ?: return null
        val song = AppDatabase.get(context).songDao().getById(songId) ?: return null
        val path = song.filePath ?: return null
        return itemOf(
            dirs, song.id, song.title, path,
            playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice), PlayRoute.OTHER
        )
    }

    // 1曲分の MediaItem を作る
    private fun itemOf(dirs: StorageDirs, id: Long, title: String, filePath: String, gainDb: Double, route: Int): MediaItem {
        val file = dirs.fromRelativePath(filePath)
        return MediaItem.Builder()
            .setMediaId(id.toString())   // 楽曲ID(画面側は、これで「いまの曲」を知る)
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(
                // 通知・ロック画面に出す情報。P1 では曲名だけ。
                // extras に、再生のときに足す音量(dB)を入れておく(選んだ時点の値。VolumeLevel.kt)と、再生の経路
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setExtras(Bundle().apply {
                        putDouble(EXTRA_GAIN_DB, gainDb)
                        putInt(EXTRA_ROUTE, route)
                    })
                    .build()
            )
            .build()
    }

    // デバッグ用(無音の件。原因が分かったら消す): 上げる曲と普通の曲を交互に選ぶ。
    // ランダムに 60 曲引いて、その中から「次に欲しい種類」の最初の1曲。無ければ、種類は気にせず最初の1曲
    private suspend fun pickAlternate(dao: SongDao): PlayPickLevel? {
        val candidates = dao.pickRandomPlayableMany(ALTERNATE_CANDIDATES)
        if (candidates.isEmpty()) return null
        val wantBoost = DebugAlternate.nextBoost
        val hit = candidates.firstOrNull {
            (playbackGainDb(it.loudnessLufs, it.trackPeak, it.volumeChoice) > 0.0) == wantBoost
        }
        if (hit != null) DebugAlternate.nextBoost = !wantBoost
        PlaybackDebugLog.add("交互モード: ${if (wantBoost) "上げる曲" else "普通の曲"}を選ぶ → ${if (hit != null) "曲${hit.id}" else "見つからず、種類を気にせず選ぶ"}")
        return hit ?: candidates.first()
    }
}

private const val ALTERNATE_CANDIDATES = 60
