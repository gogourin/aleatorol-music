package com.example.aleatorolmusic
/*
曲の情報のカード(楽曲情報表示画面。docs/通常モード仕様.txt 第2節・docs/再生仕様.txt 第5節)。
通常モードの曲名と、検索モードの曲のカードを押すと出る。

外側:
  ・上のバーと下のバーの間の場所を暗くして、その上に、青い枠・黒い中身のカードを出す
    (カードは、その場所いっぱいの大きさ。中身が少なくても大きさは変わらない)
  ・カードの右上の赤い × で引っ込む(端末の戻るボタンでも引っ込む。カードの外を押しても引っ込まない)

中身(開発者の決定 2026-12-14。案A をもとに。「まず作って、実物を見て考える」):
  ┌────────────────────┐
  │ No.123                       [×] │ ← 曲ID は左上におとなしく
  │ ┌──────────────┐ │ ↑
  │ │   ジャケット(ある曲だけ)  │ │ │ ここはスクロールする
  │ └──────────────┘ │ │
  │ 曲名(22sp・純白)                │ │ 曲名・表示作者・ファイル・歌詞は
  │ 表示作者                          │ │ コピーできる(CopyableText.kt)
  │ BPM(登録してある曲だけ)・アツさ・再生回数│ │
  │ ファイル / [歌詞を見る]            │ ↓
  │ ●━━━━━○──────── │ ← シークバー(この曲が流れているときだけ)
  │ 1:23 / 3:45                       │
  │ [アンコール]                      │ ← ここから下はカードの底に固定(開いたときの位置がいつも同じ)
  └────────────────────┘
  表示作者があるので、作者(クレジット)は出さない。コンテンツ・音量も出さない(開発者の決定 2026-12-14)。

シークバー(CardSeekBar):
  ・この曲が「検索からの再生」か「シャッフル再生」で流れている(一時停止中も)ときだけ出す。流れていない曲のカードでは出さない。
  ・カードを開いている間だけ、位置を読む。「1秒」と「曲の長さの 1/100」の長いほうごとに1回(節電。再生仕様 第5節)。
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
 * @param songId どの曲か(通常モードなら、いま流れている曲。変わったら、カードも次の曲に変わる)
 * @param player 再生の窓口(シークバー・アンコールで使う)
 * @param backEnabled 端末の戻るボタンで引っ込めてよいか(隠れているモードの中なら false)
 * @param onClose 赤い × を押した(または戻るボタン)
 */
@Composable
fun InfoCardOverlay(
    open: Boolean,
    topBar: Dp,
    bottomBar: Dp,
    songId: Long?,
    player: PlayerConnection,
    backEnabled: Boolean,
    onClose: () -> Unit
) {
    BackHandler(enabled = open && backEnabled) { onClose() }
    if (!open) return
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
        BoxWithConstraints(
            Modifier
                .fillMaxSize()   // カードは、上下のバーの間いっぱい(中身の量で大きさが変わらない)
                .padding(16.dp)
                .clip(shape)
                .background(AppColors.Black)
                .border(2.dp, AppColors.Blue, shape)
                // カードの中を押しても、暗くした所の「押した」にならないように
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
        ) {
            // ジャケットの大きさ: カードの中の幅と、カードの高さの 45% の小さいほう(正方形)
            val jacketSize = minOf(maxWidth - 32.dp, maxHeight * 0.45f)
            Column(Modifier.fillMaxSize()) {
                // ---------- いちばん上: 曲ID(左)と × (右) ----------
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (songId != null) "No.$songId" else "",
                        color = AppColors.DarkWhite,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f).padding(start = 16.dp)
                    )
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
                    // ---------- まん中: スクロールする所(ジャケット・曲名・情報・歌詞) ----------
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CardBody(songId, jacketSize)
                    }
                    // ---------- いちばん下: シークバーとアンコール(カードの底に固定) ----------
                    CardBottom(songId, player)
                }
            }
        }
    }
}

// ============================================================
// まん中(スクロールする所)
// ============================================================

/** カードに出す、曲の情報(DB から読んだもの) */
private class CardInfo(val song: Song, val lyrics: String?)

@Composable
private fun CardBody(songId: Long, jacketSize: Dp) {
    val context = LocalContext.current
    // 曲の情報(曲が変わったら読み直す)
    val info by produceState<CardInfo?>(initialValue = null, songId) {
        value = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(context)
            val song = db.songDao().getById(songId) ?: return@withContext null
            // 歌詞: その曲の歌詞。無ければ、元のボーカル版(オフボーカル版のとき)の歌詞
            val extra = db.songExtraDao()
            val lyrics = extra.getLyrics(songId) ?: song.lyricsFromSongId?.let { extra.getLyrics(it) }
            CardInfo(song, lyrics)
        }
    }
    // ジャケット(ファイルから読む。無ければ null)
    val jacket by produceState<ImageBitmap?>(initialValue = null, songId) {
        value = JacketCache.get(context, songId)
    }
    var lyricsOpen by remember(songId) { mutableStateOf(false) }

    val i = info ?: return   // 読み込み中
    val s = i.song

    // ジャケット(ある曲だけ。無い曲では場所も取らない。シークバーはカードの底に固定なので、位置は変わらない)
    jacket?.let { img ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                bitmap = img,
                contentDescription = "ジャケット",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(jacketSize)
            )
        }
    }
    // 曲名・表示作者(コピーできる)
    CopyableText(s.title.ifEmpty { "(無題)" }, color = AppColors.PureWhite, fontSize = 22.sp)
    CopyableText(s.displayAuthor.ifEmpty { "(作者なし)" }, color = AppColors.White, fontSize = 14.sp)

    // 情報(BPM は登録してある曲だけ)
    val small = 13.sp
    bpmText(s)?.let { Text(it, color = AppColors.DarkWhite, fontSize = small) }
    Text("アツさ ${"%.3f".format(s.affinity)}", color = AppColors.DarkWhite, fontSize = small)
    Text("再生回数 ${countText(s.playCount)}", color = AppColors.DarkWhite, fontSize = small)
    s.filePath?.let { path ->
        // 「ファイル 」はコピーしない。場所(置き場からの相対パス)だけコピーできる
        Row {
            Text("ファイル ", color = AppColors.DarkWhite, fontSize = small)
            CopyableText(path, color = AppColors.DarkWhite, fontSize = small, modifier = Modifier.weight(1f))
        }
    }

    // 歌詞(ある曲だけ。最初は閉じておき、押すと広がる)
    val lyrics = i.lyrics
    if (!lyrics.isNullOrBlank()) {
        AppButton(if (lyricsOpen) "歌詞を閉じる ▲" else "歌詞を見る ▼", { lyricsOpen = !lyricsOpen }, compact = true)
        if (lyricsOpen) CopyableText(lyrics, color = AppColors.White, fontSize = 14.sp)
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
private fun CardBottom(songId: Long, player: PlayerConnection) {
    val context = LocalContext.current
    val searchNow by SearchPlayback.now.collectAsState()
    // この曲は、どちらのプレイヤーで流れているか(検索からの再生を先に見る)。どちらでもなければ null
    val search: Boolean? = when (songId) {
        searchNow.songId -> true
        player.songId -> false
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // シークバー(この曲が流れているときだけ)。key で、曲やプレイヤーが変わったら作り直す
        if (search != null) {
            key(songId, search) { CardSeekBar(search, player) }
        }
        AppButton(
            "アンコール(次にこの曲を流す)",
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
}

/**
 * シークバー。search = 検索からの再生のほうか。
 * 描き方(再生仕様 第5節のメモ): 位置は描くとき(graphicsLayer の中)だけで読み、塗りの棒は横に伸ばし(scaleX)、
 * つまみは横にずらす(translationX)。組み立て直しが起きないので軽い
 */
@Composable
private fun CardSeekBar(search: Boolean, player: PlayerConnection) {
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }   // 指で動かしている間の位置(割合)。動かしていなければ null

    // 位置を読む(カードを開いている間だけ。「1秒」と「曲の長さの 1/100」の長いほうごと)
    LaunchedEffect(search) {
        while (true) {
            val pd = if (search) SearchPlayback.position?.invoke() else player.shufflePosition()
            if (pd != null) {
                positionMs = pd.first
                if (pd.second > 0) durationMs = pd.second   // 分からない(C.TIME_UNSET は負の数)ときは前の値のまま
            }
            delay(maxOf(1_000L, durationMs / 100))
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
            .height(40.dp)   // 指で触れる高さ(棒そのものは細い)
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
    // 時間(動かしている間は、離すと何が起きるか)
    val d = drag
    val label = when {
        d == null -> "${timeText(positionMs)} / ${timeText(durationMs)}"
        d <= CARD_EDGE -> "離すと: 最初から再生し直す"
        d >= 1f - CARD_EDGE -> "離すと: スキップ"
        else -> "${timeText((d * durationMs).toLong())} / ${timeText(durationMs)}"
    }
    Text(label, color = AppColors.White, fontSize = 13.sp)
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
