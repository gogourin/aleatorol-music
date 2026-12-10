package com.example.aleatorolmusic
/*
オーディオオフロードの状態を、再生の本体(PlaybackService)から画面へ伝える置き場。デバッグ用(いずれ消す)。
docs/再生仕様.txt 第9節。

オーディオオフロード = 音を作る処理(mp3・AAC のデコードなど)を、CPU ではなく端末の省電力な専用部品に任せる仕組み。
任せている間は CPU が休めるので、電池が長持ちする(はず。実機で比べる)。

サービスと画面は同じアプリ(同じプロセス)の中で動くので、ただの共有の変数(StateFlow)で渡す。
通常モードの A・B のデバッグ表示の下に出す(MusicPlayerScreen.kt の NormalModeContent)。
*/
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * @param requested オフロードを頼んでいるか(上げる曲では false にしている)
 * @param active    実際にオフロードで流れているか(再生の部品が教えてくれる)
 * @param sleeping  オフロード中で、再生の部品が CPU を休ませているか
 */
data class OffloadState(
    val requested: Boolean = false,
    val active: Boolean = false,
    val sleeping: Boolean = false
)

object OffloadStatus {
    private val mutable = MutableStateFlow(OffloadState())
    val state: StateFlow<OffloadState> = mutable

    fun setRequested(on: Boolean) { mutable.value = mutable.value.copy(requested = on) }
    fun setActive(on: Boolean) { mutable.value = mutable.value.copy(active = on) }
    fun setSleeping(on: Boolean) { mutable.value = mutable.value.copy(sleeping = on) }
    fun reset() { mutable.value = OffloadState() }
}

/** デバッグ表示の1行 */
fun OffloadState.debugText(): String {
    val req = if (requested) "頼んでいる" else "切っている(音量を上げる曲)"
    val act = when {
        active && sleeping -> "使用中・CPU 休み中"
        active -> "使用中"
        else -> "使っていない"
    }
    return "オフロード: $req / 実際: $act"
}
