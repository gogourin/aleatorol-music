package com.example.aleatorolmusic
/*
曲の情報を出すカード(docs/通常モード仕様.txt 第2節)。通常モードの曲名と、検索モードの曲のカードを押すと出る。
  ・上のバーと下のバーの間の場所を暗くして、その上に、青い枠・黒い中身のカードを出す
  ・カードの右上の赤い × で引っ込む(端末の戻るボタンでも引っ込む。カードの外を押しても引っ込まない)
  ・カードの中身は、まだ作っていない(notYetText が「まだ作っていません」の文を返す)。
    あとで、ここを「曲の情報を見る」中身(docs/再生仕様.txt 第5節)に差し替える
置き方: 画面(モードの中身)の一番最後に置く。後に書いたものほど上に描かれるので、ほかの部品の上に重なる。
*/
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** まだ作っていない所に出す文。songId = どの曲のカードか(いまは使わない。あとで中身を作るときに使う) */
fun notYetText(songId: Long?): String = "楽曲情報表示画面は、まだ作っていません"

/**
 * 曲の情報のカード。open が true のときだけ出す。
 * @param topBar 上のバーの高さ(ここより下を暗くする)
 * @param bottomBar 下のバーの高さ(ここより上を暗くする)
 * @param songId どの曲か
 * @param backEnabled 端末の戻るボタンで引っ込めてよいか(隠れているモードの中なら false)
 * @param onClose 赤い × を押した(または戻るボタン)
 */
@Composable
fun InfoCardOverlay(
    open: Boolean,
    topBar: Dp,
    bottomBar: Dp,
    songId: Long?,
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
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxWidth()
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
            Column(Modifier.padding(start = 16.dp, end = 56.dp, top = 20.dp, bottom = 20.dp)) {
                Text(notYetText(songId), color = AppColors.White, fontSize = 16.sp)
            }
            // 右上の赤い ×(当たり判定は 48dp 四方)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clickable { onClose() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = "閉じる", tint = AppColors.Red)
            }
        }
    }
}
