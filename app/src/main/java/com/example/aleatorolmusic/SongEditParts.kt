package com.example.aleatorolmusic
/*
曲の修正画面で共通に使う部品(ボタン・入力欄・ラジオ・注意の表示)。
見た目のルール: 黒・白・赤・青のみ。
  「塗りつぶし + カプセル型(両端が丸い)」ならボタン、
  「黒塗り + 枠線 + 控えめな角丸」なら入力欄
前は SongEditScreen.kt の中にあったものを、作者の部分(SongEditAuthors.kt)からも使うために移した。
*/
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// グレーアウトしたボタンの暗さ。0 に近いほど背景(黒)に溶け、1 に近いほど通常のボタンに近づく。
// 実機で見て調整する
internal const val DISABLED_MIX = 0.4f

internal fun issueLabel(severity: Severity): String =
    if (severity == Severity.Warning) "[警告]" else "[注意]"

// 欄の名前
@Composable
internal fun FieldLabel(text: String) {
    Text(text, color = AppColors.White, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

// 欄の下に出す注意・警告の文。注意には[無視]ボタンを付ける
@Composable
internal fun IssueList(
    issues: List<Issue>,
    onIgnore: (String) -> Unit,
    onMerge: ((Issue) -> Unit)? = null   // 渡すと、統合の相手がいる問題に「統合する」ボタンが出る
) {
    issues.forEach { issue ->
        Row(
            Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "${issueLabel(issue.severity)} ${issue.message}",
                color = AppColors.White,
                modifier = Modifier.weight(1f)
            )
            if (issue.mergeIds != null && onMerge != null) {
                AppButton("統合する", { onMerge(issue) }, compact = true)
            }
            if (issue.severity == Severity.Notice) {
                // 統合が出ている注意では、「無視」= 統合しない
                AppButton(if (issue.mergeIds != null) "統合しない" else "無視", { onIgnore(issue.key) }, compact = true)
            }
        }
    }
}

// 文字入力欄。
//   通常: DarkWhite の2dp枠線 + Black で塗り
//   注意: Red の5dp枠線 + Black で塗り
//   警告: Red の5dp枠線 + DarkRed で塗り
@Composable
internal fun EditTextField(
    value: String,
    onValueChange: (String) -> Unit,
    severity: Severity?,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true
) {
    val shape = RoundedCornerShape(4.dp)
    val borderColor = if (severity == null) AppColors.DarkWhite else AppColors.Red
    val borderWidth = if (severity == null) 2.dp else 5.dp
    val fill = if (severity == Severity.Warning) AppColors.DarkRed else AppColors.Black
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = TextStyle(color = AppColors.White, fontSize = 16.sp),
        cursorBrush = SolidColor(AppColors.White),
        modifier = modifier
            .fillMaxWidth()
            .background(fill, shape)
            .border(borderWidth, borderColor, shape)
            .padding(12.dp)
    )
}

// ボタンの外枠(形と色だけを決める。中身は呼び出し側が入れる)。
//   基本: DarkBlue で塗りつぶし + Blue の2dp枠線(文字は White)
//   グレーアウト(enabled=false): 塗りと枠を黒に寄せた暗い青(DISABLED_MIX で濃さを調整)、文字は DarkWhite
//   red=true: 赤いボタン(「保存せず戻る」「行の削除」用)
//   compact=true: 小さいボタン(＋ や × など)
@Composable
internal fun AppButtonFrame(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    red: Boolean,
    compact: Boolean = false,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(percent = 50)
    val fill = if (red) AppColors.Red else AppColors.DarkBlue
    val line = if (red) AppColors.Red else AppColors.Blue
    val shownFill = if (enabled) fill else lerp(AppColors.Black, fill, DISABLED_MIX)
    val shownLine = if (enabled) line else lerp(AppColors.Black, line, DISABLED_MIX)
    Box(
        modifier = modifier
            .clip(shape)
            .background(shownFill)
            .border(2.dp, shownLine, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = if (compact) 14.dp else 20.dp,
                vertical = if (compact) 6.dp else 10.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

// 文字だけのボタン
@Composable
internal fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    red: Boolean = false,
    compact: Boolean = false
) {
    AppButtonFrame(onClick, modifier, enabled, red, compact) {
        Text(text, color = if (enabled) AppColors.White else AppColors.DarkWhite)
    }
}

// ラジオボタン1行(行のどこを押しても選べる)。
// detail を渡すと、label の下に少し暗い色(DarkWhite)の小さめの字で説明を出す(曲度の説明など)
@Composable
internal fun RadioRow(label: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(
                selectedColor = AppColors.Blue,
                unselectedColor = AppColors.White
            )
        )
        Column {
            Text(label, color = AppColors.White)
            if (!detail.isNullOrEmpty()) {
                Text(detail, color = AppColors.DarkWhite, fontSize = 13.sp)
            }
        }
    }
}
