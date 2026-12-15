package com.example.aleatorolmusic
/*
通常モード(メインモード)の画面(docs/通常モード仕様.txt。前提書 N1)。MusicPlayerScreen.kt から呼ぶ。
見た目はあとで整える(まず中身だけ。開発者の決定 2026-12-13)。

上から:
  曲名・表示作者(いま流れている曲)… 押すと曲の情報のカード(InfoCard.kt)。
    停止中は文字を出さないが、場所(曲名2行・作者1行ぶんの高さ)は空けておく
    (再生が始まったときに、下の入力欄がずれないように。開発者の決定 2026-12-13)
  A の中身(再生バッグ。1行の入力欄)
  A の出やすさ(0 以上の整数)
  (少し間)
  B の中身・B の出やすさ
  (A・B それぞれの下に[A を簡単に書く]。欄を書くだけで式を作る。SimpleBagPanel.kt・SimpleBag.kt。第7節)
  通知設定(皆無 / なし / 曲名と作者のみ / 曲名と作者と歌詞 / ありとあらゆるもの(デバッグ用))
    … 楽曲情報編集の「音量」と同じ、丸いボタン(ラジオボタン)で1つ選ぶ
  デバッグ用の表示とボタン(オフロードの状態・無音の記録・交互モード。いずれ消す)

A・B の中身と出やすさは、書いたらすぐ保存する(MainBagsStore.kt)。再生に効くのは、次の再生開始から(第5節)。
入力欄は1行だけ。再生バッグはライブラリで書いて送ってくるのが本来の使い方なので、ここでは1行の中でちまちま書く。
*/
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 曲名の文字の大きさ(前は 18sp。もう少し大きく。開発者の決定 2026-12-13) */
private val TITLE_SIZE = 22.sp
/** 表示作者の文字の大きさ */
private val AUTHOR_SIZE = 14.sp

/**
 * 通常モードの画面。他のモードのときも、画面に出さないまま組み立てられ続ける。
 * @param topPad 上のバーの高さ(ここより下に出す)
 * @param bottomPad 真ん中の再生ボタンより上に収める分の余白
 * @param bottomBar 下のバーの高さ(曲の情報のカードで、ここより上を暗くする)
 * @param nowSongId いま流れている曲の ID(停止中は null)
 * @param nowPlaying いま流れている曲の曲名・表示作者(読み込み中・停止中は null)
 * @param player 再生の窓口(曲の情報のカードのシークバー・アンコールで使う)
 * @param active いま見えているか(隠れている間は、戻るボタンに反応しない)
 */
@Composable
fun NormalModeScreen(
    topPad: Dp,
    bottomPad: Dp,
    bottomBar: Dp,
    nowSongId: Long?,
    nowPlaying: NowPlayingInfo?,
    player: PlayerConnection,
    active: Boolean
) {
    val context = LocalContext.current
    val mainBags by remember { MainBagsStore.state(context) }.collectAsState()
    val notifyLevel by remember { NotifyStore.state(context) }.collectAsState()
    var cardOpen by remember { mutableStateOf(false) }   // 曲の情報のカードを出しているか
    var editingId by remember { mutableStateOf<Long?>(null) }   // カードの鉛筆から開いた修正画面の曲(開いていなければ null)

    // 修正画面(カードの鉛筆から)。開いている間は、通常モードの代わりに出す。閉じると、カードに戻る。
    // 開いたときの曲のまま(その間に次の曲へ進んでも、修正画面の曲は変わらない)
    val editing = editingId
    if (editing != null) {
        key(editing) {
            SongEditScreen(
                songId = editing,
                onClose = { editingId = null },
                contentPadding = PaddingValues(top = topPad, bottom = bottomPad),
                backEnabled = active
            )
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = topPad, bottom = bottomPad)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // ---------- 曲名・表示作者(押すと曲の情報のカード) ----------
            // 停止中も、この場所は空けておく。やり方: 見えない「見本の文字」(曲名2行・作者1行)を
            // いつも置いて高さを決め、その上に本物の文字を重ねる。
            // 曲名がもっと短くても、場所はいつも「2行+1行」ぶん(曲が変わるたびにずれないように)
            val playing = nowSongId != null && nowPlaying != null
            Box(
                Modifier
                    .fillMaxWidth()
                    // 曲が流れているときだけ押せる(停止中は何もない場所なので押せない)
                    .then(if (playing) Modifier.clickable { cardOpen = true } else Modifier)
                    .padding(vertical = 4.dp)
            ) {
                // 見えない見本(色を透明にした、2行の曲名と1行の作者)。高さを決めるだけ
                Column {
                    Text("\n", color = Color.Transparent, fontSize = TITLE_SIZE, maxLines = 2)
                    Text("", color = Color.Transparent, fontSize = AUTHOR_SIZE, maxLines = 1)
                }
                if (nowSongId != null && nowPlaying != null) {   // = playing(こう書くと nowPlaying を null でないものとして使える)
                    Column {
                        Text(
                            nowPlaying.title.ifEmpty { "(無題)" },
                            color = AppColors.PureWhite,   // 曲名は純白(試し。開発者の決定 2026-12-13。戻すかも)
                            fontSize = TITLE_SIZE,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            nowPlaying.displayAuthor.ifEmpty { "(作者なし)" },
                            color = AppColors.White,
                            fontSize = AUTHOR_SIZE,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ---------- A ----------
            BagSlotFields(MainSlot.A, mainBags.a)
            Spacer(Modifier.height(20.dp))   // A と B の間を少しあける
            // ---------- B ----------
            BagSlotFields(MainSlot.B, mainBags.b)

            // ---------- 通知設定 ----------
            Text("通知設定", color = AppColors.White, fontSize = 14.sp, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
            // 楽曲情報編集の「音量」と同じ丸いボタン(RadioRow。SongEditParts.kt)で1つ選ぶ。
            // 皆無・ありとあらゆるものは、あとで「選びにくく」する(docs/通常モード仕様.txt 第6節)
            for (level in NotifyLevel.values()) {
                RadioRow(level.label, level == notifyLevel) { NotifyStore.set(context, level) }
            }

            // ---------- デバッグ用(いずれ消す) ----------
            DebugTools()
        }

        // 曲の情報のカード(一番上に重ねる)
        InfoCardOverlay(
            open = cardOpen,
            topBar = topPad,
            bottomBar = bottomBar,
            cardBottom = bottomPad,   // 真ん中の再生ボタンより上でカードを終える
            songId = nowSongId,
            forShuffle = true,   // 通常モードのカード: いつもシャッフル再生の曲(シークバーもシャッフル再生)
            player = player,
            backEnabled = active,
            onEdit = { editingId = it },
            onClose = { cardOpen = false }
        )
    }
}

/** A(か B)の入力欄2つ: 中身(再生バッグ)と出やすさ */
@Composable
private fun BagSlotFields(slot: MainSlot, bag: MainBag) {
    val context = LocalContext.current
    Text("${slot.label} の中身", color = AppColors.White, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    OneLineField(
        value = bag.text,
        onValueChange = { t ->
            // 1行だけ。貼り付けた文に改行があっても取り除く(再生バッグ語では、改行は意味を持たない)
            MainBagsStore.setText(context, slot, t.replace("\r", "").replace("\n", ""))
        },
        keyboardType = KeyboardType.Text
    )
    Text("${slot.label} の出やすさ", color = AppColors.White, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
    // 入力途中の文字(空欄も許す)。保存してある値と食い違ったら(ほかから変わったら)、保存してある値に合わせる
    var weightText by remember(slot) { mutableStateOf(bag.weight.toString()) }
    val shown = if ((weightText.toIntOrNull() ?: 0) == bag.weight) weightText else bag.weight.toString()
    OneLineField(
        value = shown,
        onValueChange = { t ->
            val digits = t.filter { it in '0'..'9' }
            // Int の上限(2147483647)を超えたら、上限にそろえる(出やすさの足し算は Long でするので溢れない。ShuffleDraw.kt)
            val n = digits.toLongOrNull()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
            weightText = if (digits.isEmpty()) "" else n.toString()
            MainBagsStore.setWeight(context, slot, n)   // 空欄は 0
        },
        keyboardType = KeyboardType.Number
    )
    // 「簡単に書く」(欄を書くだけで式を作る。SimpleBagPanel.kt。開発者の依頼 2026-12-15)
    var simpleOpen by remember(slot) { mutableStateOf(false) }
    if (simpleOpen) {
        SimpleBagPanel(slot, bag.text, onClose = { simpleOpen = false })
    } else {
        AppButton("${slot.label} を簡単に書く", { simpleOpen = true }, compact = true, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * 1行の入力欄。
 * キーボードの「完了」を押したら、フォーカスを外す(キーボードが閉じて、カーソルも消える)。
 * 戻るボタンなどでキーボードを閉じたときは、KeyboardFocus.kt がフォーカスを外す
 */
@Composable
private fun OneLineField(value: String, onValueChange: (String) -> Unit, keyboardType: KeyboardType) {
    val shape = RoundedCornerShape(4.dp)
    val focusManager = LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = AppColors.White, fontSize = 16.sp),
        cursorBrush = SolidColor(AppColors.White),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Black, shape)
            .border(2.dp, AppColors.DarkWhite, shape)
            .padding(12.dp)
    )
}

/** デバッグ用の表示とボタン(いずれ消す)。前は通常モードの本体にあったもの */
@Composable
private fun DebugTools() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Text("―― デバッグ用 ――", color = AppColors.DarkWhite, fontSize = 13.sp, modifier = Modifier.padding(top = 24.dp))
    // オーディオオフロードの状態(OffloadStatus.kt。電池の比較のときに見る)
    val offload by OffloadStatus.state.collectAsState()
    Text(
        offload.debugText(),
        color = AppColors.DarkWhite,
        fontSize = 13.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
    // 無音になったときに押す。直前の再生の出来事を 出力/再生記録_日時.txt に書き出す
    // (PlaybackDebugLog.kt。docs/再生仕様.txt 第9節「無音になる件」)
    AppButton(
        "無音の記録を保存",
        {
            scope.launch {
                val file = try {
                    PlaybackDebugLog.save(context)
                } catch (e: Exception) {
                    Toast.makeText(context, "保存できませんでした: ${e.message}", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val msg = if (file == null) "保存場所が未設定です" else "出力/${file.name} に保存しました"
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        },
        Modifier.padding(top = 8.dp),
        compact = true
    )
    // 上げる曲と普通の曲を交互に流す(PlaybackDebugLog.kt の DebugAlternate)。
    // 切り替えたあと、次に選ばれる曲から効く。オンの間は A・B を見ない
    val alternate by DebugAlternate.enabled.collectAsState()
    AppButton(
        if (alternate) "交互モード: オン(押すとオフ)" else "交互モード: オフ(押すとオン)",
        {
            DebugAlternate.enabled.value = !alternate
            PlaybackDebugLog.add("交互モードを ${if (!alternate) "オン" else "オフ"} にした")
        },
        Modifier.padding(top = 8.dp),
        compact = true
    )
}
