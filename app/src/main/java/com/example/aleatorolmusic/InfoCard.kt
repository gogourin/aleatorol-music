package com.example.aleatorolmusic
/*
曲の情報のカード(楽曲情報表示画面。docs/通常モード仕様.txt 第2節・docs/再生仕様.txt 第5節)。
通常モードの曲名と、検索モードの曲のカードを押すと出る。

外側:
  ・上のバーと下のバーの間の場所を暗くして、その上に、青い枠・黒い中身のカードを出す。
    カードの下の端は、真ん中の再生ボタンより上(cardBottom)。中身の量で大きさは変わらない
  ・カードの右上の赤い × で引っ込む(端末の戻るボタンでも引っ込む。カードの外を押しても引っ込まない)
  ・× の左の鉛筆(マークだけ。検索モードの一覧の鉛筆と同じ形)で、この曲の修正画面を開く(onEdit)。
    修正画面を閉じると、カードに戻る(開いていた状態は、呼ぶ側が覚えている)
  ・そのモードが隠れている間は、描かない(位置も読まない。開いていた状態は覚えておく)

中身(開発者の決定 2026-12-14。案A をもとに、実物を見て直した):
  ┌────────────────────┐
  │ No.123                    ✎  × │ ← 曲ID は左上におとなしく。✎ = 修正画面へ(マークだけ。2026-12-14)
  │ ┌──────────────┐ │ ↑
  │ │   ジャケット(ある曲だけ)  │ │ │ ここはスクロールする
  │ └──────────────┘ │ │ ジャケットは、ほかの物を置いて残った高さいっぱい
  │ 曲名(22sp・純白)                │ │ (歌詞・メモを広げる前の高さで決める)
  │ 表示作者                          │ │
  │ BPM(登録してある曲だけ)          │ │
  │ アツさ 0.123 / 再生回数 12        │ │
  │ [歌詞を見る] [メモを見る]          │ ↓ 広げた歌詞・メモはこの下
  │ ●━━━━━○──────── │ ← シークバー(この曲が流れているときだけ)
  │ 1:23 / 3:45          [アンコール] │ ← ここから下はカードの底に固定(開いたときの位置がいつも同じ)
  └────────────────────┘
  曲名・表示作者・歌詞・メモはコピーできる(CopyableText.kt)。
  出さないもの: 作者(表示作者があるので)・コンテンツ(一旦なし)・音量・ファイルの場所。

シークバー(CardSeekBar):
  ・どのプレイヤーのシークバーか:
      通常モードのカード(forShuffle = true) … いつもシャッフル再生(その曲がシャッフル再生の今の曲なら)
      検索モードのカード … 検索からの再生の今の曲ならそちら、シャッフル再生の今の曲ならそちら、どちらでもなければ出さない
  ・カードを開いている間だけ、毎秒、位置を読む(PlayerPositions。プレイヤーを直接読む)。
  ・指で動かしている間は、なめらかに動く(位置の表示だけ)。指を離したときに1回だけ頼む:
      最初の CARD_EDGE(3%)で離す → 最初から再生し直す(いまの再生を行方不明で閉じ、同じ曲の新しい再生として始める)
      最後の CARD_EDGE(3%)で離す → スキップ
      それ以外                   → その位置へ動かす
    押しただけ(動かさない)では何もしない(うっかり押してスキップしないように)。
  ・両端の「最初から」「スキップ」の範囲は、赤っぽく塗っておく。動かしている間は、離すと何が起きるかを出す。

アンコール: シャッフル再生の次の曲を、この曲にする(すでに選んであった次の曲は捨てる)。
  シャッフル再生をしていないときは押せない。

情報は、カードを開いたとき・曲が変わったときに DB から読む(小さいので毎回読む。アツさなども新しい値になる)。
ジャケットは、ファイルから読むので重い。最後に読んだ1曲分だけ覚えておく(JacketCache)。

置き方: 画面(モードの中身)の一番最後に置く。後に書いたものほど上に描かれるので、ほかの部品の上に重なる。
*/
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** シークバーの両端の「最初から」「スキップ」の範囲(曲の長さに対する割合)。3% */
private const val CARD_EDGE = 0.03f

/** ジャケットを読むときの、縦横の大きいほうの上限(ピクセル)。大きな画像はここまで縮めてから持つ(メモリの節約) */
private const val JACKET_MAX_PX = 1024

/**
 * 曲の情報のカード。open が true のときだけ出す。
 * @param topBar 上のバーの高さ(ここより下を暗くする)
 * @param bottomBar 下のバーの高さ(ここより上を暗くする)
 * @param cardBottom 画面の下からカードの下の端までの高さ(真ん中の再生ボタンに隠れないように)
 * @param songId どの曲か(通常モードなら、いま流れている曲。変わったら、カードも次の曲に変わる)
 * @param forShuffle 通常モードのカードか(true = シークバーはいつもシャッフル再生)
 * @param player 再生の窓口(シークバー・アンコールで使う)
 * @param backEnabled そのモードが見えているか(隠れている間は描かない・戻るボタンにも反応しない)
 * @param onEdit 鉛筆を押した(この曲の修正画面を開く。受け取るのは曲ID)
 * @param onClose 赤い × を押した(または戻るボタン)
 */
@Composable
fun InfoCardOverlay(
    open: Boolean,
    topBar: Dp,
    bottomBar: Dp,
    cardBottom: Dp,
    songId: Long?,
    forShuffle: Boolean,
    player: PlayerConnection,
    backEnabled: Boolean,
    onEdit: (Long) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(enabled = open && backEnabled) { onClose() }
    // 閉じている・そのモードが隠れている → 描かない(隠れている間に位置を読み続けないように)
    if (!open || !backEnabled) return
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .fillMaxSize()
            .padding(top = topBar, bottom = bottomBar)
            .background(Color.Black.copy(alpha = 0.6f))
            // 暗くした所を押しても、下の部品に届かないようにする(何も起きない)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { }
    ) {
        // カードの下の端: 真ん中の再生ボタンより上(バーより上に出っ張っている分をよける)
        val below = maxOf(16.dp, cardBottom - bottomBar + 4.dp)
        Box(
            Modifier
                .fillMaxSize()   // カードは、上下のバーの間いっぱい(中身の量で大きさが変わらない)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = below)
                .clip(shape)
                .background(AppColors.Black)
                .border(2.dp, AppColors.Blue, shape)
                // カードの中を押しても、暗くした所の「押した」にならないように
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
        ) {
            Column(Modifier.fillMaxSize()) {
                // ---------- いちばん上: 曲ID(左)と 鉛筆・×(右) ----------
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (songId != null) "No.$songId" else "",
                        color = AppColors.DarkWhite,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f).padding(start = 16.dp)
                    )
                    // 鉛筆(修正画面へ。ボタンの形にしないマークだけ。当たり判定は 48dp 四方)。再生していないときは出さない
                    if (songId != null) {
                        Box(
                            Modifier.size(48.dp).clickable { onEdit(songId) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "修正", tint = AppColors.White)
                        }
                    }
                    // 赤い ×(当たり判定は 48dp 四方)
                    Box(
                        Modifier.size(48.dp).clickable { onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "閉じる", tint = AppColors.Red)
                    }
                }
                if (songId == null) {
                    // 通常モードで、開いている間に再生破棄された
                    Text("再生していません", color = AppColors.White, modifier = Modifier.padding(16.dp))
                } else {
                    // ---------- まん中: スクロールする所(ジャケット・曲名・情報・歌詞・メモ) ----------
                    // 見えている高さ(viewHeight)を知るために BoxWithConstraints で包む(ジャケットの大きさを決めるのに使う)
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val viewHeight = maxHeight
                        val viewWidth = maxWidth - 32.dp
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CardBody(songId, viewWidth, viewHeight)
                        }
                    }
                    // ---------- いちばん下: シークバーと時間・アンコール(カードの底に固定) ----------
                    CardBottom(songId, forShuffle, player)
                }
            }
        }
    }
}

// ============================================================
// まん中(スクロールする所)
// ============================================================

/** カードに出す、曲の情報(DB から読んだもの) */
private class CardInfo(val song: Song, val lyrics: String?, val memo: String?)

/** ジャケットの小さいほうの限度(残りの高さがこれより少なくても、ここまでは大きくする。そのぶんスクロールする) */
private val JACKET_MIN = 120.dp

@Composable
private fun CardBody(songId: Long, viewWidth: Dp, viewHeight: Dp) {
    val context = LocalContext.current
    val density = LocalDensity.current
    // 曲の情報(曲が変わったら読み直す)
    val info by produceState<CardInfo?>(initialValue = null, songId) {
        value = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(context)
            val song = db.songDao().getById(songId) ?: return@withContext null
            // 歌詞: その曲の歌詞。無ければ、元のボーカル版(オフボーカル版のとき)の歌詞
            val extra = db.songExtraDao()
            val lyrics = extra.getLyrics(songId) ?: song.lyricsFromSongId?.let { extra.getLyrics(it) }
            // メモ: 1つずつ別の行に(修正画面と同じ並べ順)
            val memo = extra.memosOf(songId).sorted().joinToString("\n").ifBlank { null }
            CardInfo(song, lyrics, memo)
        }
    }
    // ジャケット(ファイルから読む。無ければ null)
    val jacket by produceState<ImageBitmap?>(initialValue = null, songId) {
        value = JacketCache.get(context, songId)
    }
    var lyricsOpen by remember(songId) { mutableStateOf(false) }
    var memoOpen by remember(songId) { mutableStateOf(false) }
    // ジャケットの下に並ぶ物(曲名〜ボタン)の高さ。測るまでは 0(測るまでジャケットは出さない)
    var infoHeightPx by remember(songId) { mutableStateOf(0) }

    val i = info ?: return   // 読み込み中
    val s = i.song

    // ジャケット(ある曲だけ。無い曲では場所も取らない。シークバーはカードの底に固定なので、位置は変わらない)。
    // 大きさ: 見えている高さから、下に並ぶ物の高さを引いた残り全部(歌詞・メモを広げる前の高さで決める)。
    // ただし幅より大きくしない・JACKET_MIN より小さくしない
    val img = jacket
    if (img != null && infoHeightPx > 0) {
        val infoHeight = with(density) { infoHeightPx.toDp() }
        val size = minOf(viewWidth, maxOf(JACKET_MIN, viewHeight - infoHeight - 12.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                bitmap = img,
                contentDescription = "ジャケット",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size)
            )
        }
    }
    // ジャケットの下に並ぶ物(この Column の高さを測る)
    Column(
        Modifier.fillMaxWidth().onSizeChanged { infoHeightPx = it.height },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 曲名・表示作者(コピーできる)
        CopyableText(s.title.ifEmpty { "(無題)" }, color = AppColors.PureWhite, fontSize = 22.sp)
        CopyableText(s.displayAuthor.ifEmpty { "(作者なし)" }, color = AppColors.White, fontSize = 14.sp)
        // 情報(BPM は登録してある曲だけ。アツさと再生回数は1行に)
        val small = 13.sp
        bpmText(s)?.let { Text(it, color = AppColors.DarkWhite, fontSize = small) }
        Text(
            "アツさ ${"%.3f".format(s.affinity)} / 再生回数 ${countText(s.playCount)}",
            color = AppColors.DarkWhite,
            fontSize = small
        )
        // 歌詞・メモのボタン(あるものだけ。横に並べて、高さを節約する)
        val hasLyrics = !i.lyrics.isNullOrBlank()
        val hasMemo = i.memo != null
        if (hasLyrics || hasMemo) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasLyrics) {
                    AppButton(if (lyricsOpen) "歌詞を閉じる ▲" else "歌詞を見る ▼", { lyricsOpen = !lyricsOpen }, compact = true)
                }
                if (hasMemo) {
                    AppButton(if (memoOpen) "メモを閉じる ▲" else "メモを見る ▼", { memoOpen = !memoOpen }, compact = true)
                }
            }
        }
    }
    // 広げた歌詞・メモ(コピーできる)。ジャケットの大きさには影響しない(測る Column の外)
    val lyrics = i.lyrics
    if (lyricsOpen && !lyrics.isNullOrBlank()) {
        Text("歌詞", color = AppColors.DarkWhite, fontSize = 12.sp)
        CopyableText(lyrics, color = AppColors.White, fontSize = 14.sp)
    }
    val memo = i.memo
    if (memoOpen && memo != null) {
        Text("メモ", color = AppColors.DarkWhite, fontSize = 12.sp)
        CopyableText(memo, color = AppColors.White, fontSize = 14.sp)
    }
}

/** BPM の文。登録していない曲は null(書かない) */
private fun bpmText(s: Song): String? {
    fun f(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(v)
    val bpm = s.bpm
    val lo = s.minBpm
    val hi = s.maxBpm
    val range = if (lo != null && hi != null) "${f(lo)}〜${f(hi)}" else null
    return when {
        bpm != null && range != null -> "BPM ${f(bpm)}(変速 $range)"
        bpm != null -> "BPM ${f(bpm)}"
        range != null -> "BPM $range"
        else -> null
    }
}

/** 再生回数。DB の playCount は「始めて +1・完走で +1」なので、その半分(検索言語仕様 count。0.5 刻み) */
private fun countText(playCount: Int): String =
    if (playCount % 2 == 0) (playCount / 2).toString() else "%.1f".format(playCount / 2.0)

// ============================================================
// いちばん下(シークバーとアンコール。カードの底に固定)
// ============================================================

@Composable
private fun CardBottom(songId: Long, forShuffle: Boolean, player: PlayerConnection) {
    val context = LocalContext.current
    val searchNow by SearchPlayback.now.collectAsState()
    // この曲は、どちらのプレイヤーのシークバーを出すか。出さなければ null
    //   通常モードのカード: シャッフル再生の今の曲なら、シャッフル再生(検索からの再生で同じ曲を流していても)
    //   検索モードのカード: 検索からの再生の今の曲なら検索、シャッフル再生の今の曲ならシャッフル再生
    val search: Boolean? = when {
        forShuffle -> if (player.songId == songId) false else null
        searchNow.songId == songId -> true
        player.songId == songId -> false
        else -> null
    }
    // アンコールのボタン(時間の右に、同じくらいの高さで置く)
    val encore: @Composable () -> Unit = {
        AppButton(
            "アンコール",
            {
                player.encore(songId) { ok ->
                    val msg = if (ok) "次にこの曲を流します" else "アンコールできませんでした(ファイルが無いかもしれません)"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            enabled = player.hasSong,   // シャッフル再生をしていないときは押せない
            compact = true
        )
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
    ) {
        if (search != null) {
            // key: 曲やプレイヤーが変わったら、シークバーを作り直す(前の曲の位置や長さを持ち越さない)
            key(songId, search) { CardSeekBar(songId, search, player, encore) }
        } else {
            // シークバーが無いとき(この曲が流れていない): アンコールだけ、同じ場所(右下)に
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { encore() }
        }
    }
}

/**
 * シークバーと、その下の「時間 / アンコール」の行。search = 検索からの再生のほうか。
 * 描き方(再生仕様 第5節のメモ): 位置は描くとき(graphicsLayer の中)だけで読み、塗りの棒は横に伸ばし(scaleX)、
 * つまみは横にずらす(translationX)。組み立て直しが起きないので軽い
 */
@Composable
private fun CardSeekBar(songId: Long, search: Boolean, player: PlayerConnection, trailing: @Composable () -> Unit) {
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }   // 指で動かしている間の位置(割合)。動かしていなければ null

    // 位置を読む(カードを開いている間だけ、毎秒。開発者の決定 2026-12-14)。
    // プレイヤーを直接読む(PlayerPositions)。別の曲になっていたら(切り替わった直後など)読まない
    LaunchedEffect(songId, search) {
        while (true) {
            val p = (if (search) PlayerPositions.search else PlayerPositions.shuffle)?.invoke()
            if (p != null && p.songId == songId) {
                positionMs = p.positionMs
                if (p.durationMs > 0) durationMs = p.durationMs   // 分からない(C.TIME_UNSET は負の数)ときは前の値のまま
            }
            delay(1_000L)
        }
    }
    // いま描く割合(動かしている間は指の位置)。graphicsLayer の中で読む
    val fraction = remember {
        derivedStateOf {
            drag ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }
    }

    // 指を離したとき: 範囲によって、最初から / スキップ / その位置へ
    fun release() {
        val f = drag ?: return
        drag = null
        when {
            f <= CARD_EDGE -> player.cardRestart(search)
            f >= 1f - CARD_EDGE -> player.cardSkip(search)
            else -> {
                val to = (f * durationMs).toLong()
                player.cardSeek(search, to)
                positionMs = to   // 次に読むまでの間も、離した位置に出しておく
            }
        }
    }

    val density = LocalDensity.current
    val thumb = 14.dp
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(36.dp)   // 指で触れる高さ(棒そのものは細い)
            .pointerInput(durationMs) {
                if (durationMs <= 0) return@pointerInput   // 長さが分からない間は動かせない
                // 押しただけでは何もしない(少し動かしてから、動かす扱いになる)
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { release() },
                    onDragCancel = { drag = null }
                ) { change, _ ->
                    drag = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val thumbPx = with(density) { thumb.toPx() }
        // 下地(まだ流れていない所)と、両端の「最初から」「スキップ」の範囲
        Canvas(Modifier.fillMaxWidth().height(4.dp)) {
            drawRect(AppColors.DarkWhite)
            val edge = size.width * CARD_EDGE
            drawRect(AppColors.Red, topLeft = Offset.Zero, size = Size(edge, size.height))
            drawRect(AppColors.Red, topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height))
        }
        // 流れた所(青い棒。左端を基準に横に伸ばす)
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
        // つまみ(横にずらす)
        Box(
            Modifier
                .size(thumb)
                .graphicsLayer { translationX = fraction.value * widthPx - thumbPx / 2 }
                .background(AppColors.PureWhite, CircleShape)
        )
    }
    // 時間(動かしている間は、離すと何が起きるか)と、右にアンコール
    val d = drag
    val label = when {
        d == null -> "${timeText(positionMs)} / ${timeText(durationMs)}"
        d <= CARD_EDGE -> "離すと: 最初から再生し直す"
        d >= 1f - CARD_EDGE -> "離すと: スキップ"
        else -> "${timeText((d * durationMs).toLong())} / ${timeText(durationMs)}"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AppColors.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** ミリ秒を「分:秒」(1時間以上なら「時:分:秒」)にする */
private fun timeText(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

// ============================================================
// ジャケット(ファイルに埋め込まれた画像)
// ============================================================

/**
 * ジャケットの置き場。最後に読んだ1曲分だけ覚えておく(閉じて開き直しても、同じ曲なら読み直さない)。
 * 曲が変わると、次の曲のものに入れ替わる
 */
private object JacketCache {
    private var songId: Long? = null
    private var image: ImageBitmap? = null

    /** この曲のジャケット。無ければ null。ファイルを読むので IO スレッドで */
    suspend fun get(context: Context, id: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        val cached = synchronized(this@JacketCache) { if (songId == id) image to true else null to false }
        if (cached.second) return@withContext cached.first
        val img = load(context, id)
        synchronized(this@JacketCache) {
            songId = id
            image = img
        }
        img
    }

    private suspend fun load(context: Context, id: Long): ImageBitmap? {
        val song = AppDatabase.get(context).songDao().getById(id) ?: return null
        val path = song.filePath ?: return null
        val dirs = loadStorageDirs(context) ?: return null
        val file: File = dirs.fromRelativePath(path)
        if (!file.exists()) return null
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            val bytes = r.embeddedPicture
            if (bytes == null) {
                null   // 埋め込みの画像が無い
            } else {
                // まず大きさだけ読んで、JACKET_MAX_PX に収まるまで縮める割合(2の累乗)を決める
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= JACKET_MAX_PX) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
            }
        } catch (e: Exception) {
            null   // 読めないファイル・壊れた画像 → ジャケットなし
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
                // 片づけに失敗しても、何もしない
            }
        }
    }
}
