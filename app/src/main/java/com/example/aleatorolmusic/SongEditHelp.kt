package com.example.aleatorolmusic
/*
曲の修正画面の「?」ボタンで開く説明(ヘルプ)。
文章はすべてこのファイルの HELP_SECTIONS にある。機能を足したり変えたりしたら、ここの文も直すこと
(節は「見出し」と「箇条書きの文」の組。迷いやすいところだけを書き、見れば分かる欄は書かない)。
画面は SongEditScreen.kt の上部バーの「?」から開く。この部分は状態を持たない
*/
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

// 説明の1節
private class HelpSection(val title: String, val lines: List<String>)

private val HELP_SECTIONS = listOf(
    HelpSection(
        "注意と警告",
        listOf(
            "赤い枠は「注意」です。[無視]すれば保存できます。",
            "赤い枠で中が暗い赤になっているのは「警告」です。直さないと保存できません。"
        )
    ),
    HelpSection(
        "すぐ実行して、取り消せない操作",
        listOf(
            "作者の[統合]・[誤った名義を削除]・[分割]と、コンテンツの[統合]・[誤った表記を削除]は、保存を待たず、その場で実行します。",
            "実行前に自動バックアップを取ります(最新3つを保存)。"
        )
    ),
    HelpSection(
        "作者",
        listOf(
            "1行が1人で、役割は横に複数付けられます。",
            "🔍で既存の作者に紐づけます。「新規作成さん」は、保存時に新しい作者を作ります。",
            "別名義欄に入れた名義は、保存時に登録します。",
            "複数の作者を選ぶと、「同じ人」として統合できます。",
            "「不明」(ID 0)には別名義を付けられません。作者欄に「不明」と書いて🔍を押すと、候補を出さずに「不明」に紐づけます。",
            "ファイル名やタグから自動で入る役割は「作曲」、カバーなら「原作」と「歌唱」です。"
        )
    ),
    HelpSection(
        "表示作者",
        listOf("この曲だけに付く表示用の文字で、作者とは関係ありません。")
    ),
    HelpSection(
        "コンテンツ",
        listOf(
            "関連性は、その曲とコンテンツの関係です。",
            "楽曲情報では、標準表記が表示されます。",
            "コンテンツがさらに他のコンテンツに属している場合、親コンテンツを設定できます。" +
                "例: Final Verdict の親コンテンツが Arcaea など",
            "既存のコンテンツの親は、選んだ時点ですぐ反映します(他の曲にも効きます)。" +
                "新規作成するコンテンツにも、既存のコンテンツを親に選べます。こちらは曲を保存したときに反映します"
        )
    ),
    HelpSection(
        "BPM",
        listOf(
            "空欄・?・null は不明です。",
            "365/3 のように、割り算も書けます。",
            "∞・inf も使えます。",
            "範囲は、下限と上限の両方を入れます。"
        )
    ),
    HelpSection(
        "メモ",
        listOf(
            "改行ごとに別のメモです。",
            "メモの中で改行したいときは、\\n と書きます(¥n も使えます)。"
        )
    ),
    HelpSection(
        "歌詞",
        listOf(
            "「参照」は、カバーやオフボーカルなどで、元曲の歌詞を借りる機能です。",
            "状態と合わない本文は、保存すると消えます。"
        )
    )
)

@OptIn(ExperimentalComposeUiApi::class)   // usePlatformDefaultWidth が試験的なAPIのため
@Composable
fun SongEditHelpDialog(onDismiss: () -> Unit) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.75f).dp
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = AppColors.Black,
        title = { Text("この画面の説明", color = AppColors.White) },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HELP_SECTIONS.forEach { sec ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(sec.title, color = AppColors.White)
                        sec.lines.forEach { Text("・$it", color = AppColors.DarkWhite) }
                    }
                }
            }
        },
        confirmButton = { AppButton("閉じる", onDismiss) }
    )
}
