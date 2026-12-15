package com.example.aleatorolmusic
/*
楽曲情報修正画面(SongEditScreen.kt)の「試し聴き」の帯。画面の上(戻るボタンの行の下)に固定で出る。
  ・▶ / ⏸ ボタンと、シークバー(と「位置 / 長さ」の表示)
  ・流すのは「その他の再生」のプレイヤー(検索からの再生と同じもの)。流し始めると、シャッフル再生は一時停止する
  ・記録しない: 再生履歴の行を作らないので、アツさも再生回数も変わらない。
    「アツさを動かさない」は 仮決定(2026-12-15 開発者)。「本来動くが今は止めている」でも「動かさないと確定」でもない。
    docs/再生仕様.txt 第11節
  ・画面を閉じたら、試し聴きは止める(止めていたシャッフル再生は再開する)。
    ただし、試し聴きのあとで検索から別の曲を流していたら、それは止めない(PlaybackService の stopPreview)
  ・シークバーは、曲の情報のカード(InfoCard.kt)のものを簡単にしたもの。
    両端の「最初から」「スキップ」の範囲は無く、どこで離してもその位置へ動かすだけ

新しい曲の登録(まだDBに無い曲)のときは出さない(曲IDが無く、本体が曲を探せないため)。
*/
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** 試し聴きの帯。songId = 修正している曲 */
@Composable
fun SongPreviewBar(songId: Long) {
    val player = rememberPlayerConnection()
    // その他の再生の、いまの曲と「再生中か」(PlaybackService が書く)
    val now by SearchPlayback.now.collectAsState()
    val mine = now.songId == songId                 // その他の再生で、この曲が入っている(一時停止中も)
    val playing = mine && now.playWhenReady         // この曲が鳴っている
    var failed by remember { mutableStateOf(false) } // 流せなかった(ファイルが無いなど)

    // 画面を閉じたら、試し聴きを止める(本体を直接呼ぶ。PlayerConnection.kt の PreviewControl)
    DisposableEffect(songId) {
        onDispose { PreviewControl.stop?.invoke() }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // ▶ / ⏸
        Box(
            Modifier
                .size(48.dp)
                .clickable {
                    failed = false
                    when {
                        playing -> player.searchPause()
                        mine -> player.searchResume()
                        else -> player.playSong(songId, onFail = { failed = true }, noRecord = true)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (playing) "一時停止" else "試し聴き",
                tint = AppColors.White
            )
        }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            when {
                failed -> Text("流せませんでした(ファイルが見つからないなど)", color = AppColors.Red, fontSize = 13.sp)
                mine -> PreviewSeekBar(songId, player)
                else -> Text("▶で試し聴き(アツさ・再生回数は変わりません)", color = AppColors.DarkWhite, fontSize = 13.sp)
            }
        }
    }
}

/**
 * 試し聴きのシークバー。位置は、その他の再生のプレイヤーを毎秒直接読む(PlayerPositions.search)。
 * 指で動かして離すか、タップした位置へ動かす。描き方は InfoCard.kt の CardSeekBar と同じ(位置は graphicsLayer の中で読む)
 */
@Composable
private fun PreviewSeekBar(songId: Long, player: PlayerConnection) {
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }   // 指で動かしている間の位置(割合)

    LaunchedEffect(songId) {
        while (true) {
            val p = PlayerPositions.search?.invoke()
            if (p != null && p.songId == songId) {
                positionMs = p.positionMs
                if (p.durationMs > 0) durationMs = p.durationMs   // 分からない間は前の値のまま
            }
            delay(1_000L)
        }
    }
    val fraction = remember {
        derivedStateOf {
            drag ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }
    }

    // この割合の位置へ動かす
    fun seekTo(f: Float) {
        if (durationMs <= 0) return
        val to = (f.coerceIn(0f, 1f) * durationMs).toLong()
        player.cardSeek(search = true, positionMs = to)
        positionMs = to   // 次に読むまでの間も、動かした位置に出しておく
    }

    val density = LocalDensity.current
    val thumb = 14.dp
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(32.dp)   // 指で触れる高さ(棒そのものは細い)
            .pointerInput(durationMs) {
                if (durationMs <= 0) return@pointerInput
                detectTapGestures { o -> seekTo(o.x / size.width) }
            }
            .pointerInput(durationMs) {
                if (durationMs <= 0) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        drag?.let { seekTo(it) }
                        drag = null
                    },
                    onDragCancel = { drag = null }
                ) { change, _ ->
                    drag = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val thumbPx = with(density) { thumb.toPx() }
        // 下地
        Canvas(Modifier.fillMaxWidth().height(4.dp)) { drawRect(AppColors.DarkWhite) }
        // 流れた所(青い棒)
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    scaleX = fraction.value
                }
                .background(AppColors.Blue)
        )
        // つまみ
        Box(
            Modifier
                .size(thumb)
                .graphicsLayer { translationX = fraction.value * widthPx - thumbPx / 2 }
                .background(AppColors.PureWhite, CircleShape)
        )
    }
    val d = drag
    val shown = if (d != null) (d * durationMs).toLong() else positionMs
    Text("${previewTime(shown)} / ${previewTime(durationMs)}", color = AppColors.White, fontSize = 13.sp)
}

/** ミリ秒を「分:秒」(1時間以上なら「時:分:秒」)にする(InfoCard.kt の timeText と同じ) */
private fun previewTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
