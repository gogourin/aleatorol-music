package com.example.aleatorolmusic
/*
曲の修正画面の「作者の分割」ダイアログ(見た目と操作)。実行は ArtistSplitRun.kt。
作者行の [分割] を押すと開く。分割先の欄(2つ以上・増やせる)を作り、[適用] → 確認 → [実行]。
分割先の欄は AuthorRow を流用する(名前・別名義・🔍で紐づけ)。
 ・新規作成: 🔍で「新規作成さん」を選んだ欄(名前と別名義を入力)
 ・既存の作者: 🔍で選んだ欄(「不明」も選べる)
 ・紐づけていない欄は無視する
この部分は状態を持たない(欄の中身・🔍の候補は SongEditScreen.kt が持つ)。
ただし、確認画面に進んでいるかだけは、このダイアログの中で持つ
*/
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

// 分割先の欄ごとの「[注意] 別の作者にも登録されています」。分割元は、消えるので数えない
private fun splitNotices(row: AuthorRow, sourceId: Long, index: ArtistNameIndex): List<String> {
    val names = when {
        row.createNew -> (listOf(row.name) + row.aliases).filter { !isBlankName(it) }
        row.artistId != null && row.artistId != UNKNOWN_ARTIST_ID -> row.pendingNames()
        else -> emptyList()
    }
    return names.flatMap { v ->
        index.holdersOf(normalizeName(v))
            .filter { it != sourceId && it != row.artistId && it != UNKNOWN_ARTIST_ID }
            .map { y -> "[注意] 「$v」は、作者${index.labelOf(y)}(${index.songCountOf(y)}曲)にも登録されています" }
    }
}

@OptIn(ExperimentalComposeUiApi::class)   // usePlatformDefaultWidth が試験的なAPIのため
@Composable
fun AuthorSplitDialog(
    sourceId: Long,
    sourceNames: List<String>,
    songCount: Int,
    fields: List<AuthorRow>,                 // 分割先の欄(画面が持つ)
    index: ArtistNameIndex,
    working: Boolean,
    errorMessage: String?,
    onChange: (AuthorRow) -> Unit,
    onRemove: (Long) -> Unit,                // 欄の削除(引数は欄の key)
    onAdd: () -> Unit,
    onSearch: (AuthorRow) -> Unit,           // 🔍
    onExecute: () -> Unit,
    onDismiss: () -> Unit
) {
    var confirming by remember { mutableStateOf(false) }
    val problems = splitProblems(sourceId, fields)
    val linked = fields.filter { it.artistId != null || it.createNew }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.75f).dp
    fun show(n: String) = if (n.isEmpty()) "(空欄)" else n
    val sourceLabel = "ID $sourceId(${sourceNames.joinToString(" / ") { show(it) }})"

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = AppColors.Black,
        title = { Text("作者を分割(${songCount}曲)", color = AppColors.White) },
        text = {
            // 外側: 高さの上限だけを決める。「分割元」は、ここに置いてスクロールさせない
            // (分割元を見ながら、分割先の欄に書き写せるように)。その下の内側だけがスクロールする
            Column(
                Modifier.heightIn(max = maxHeight),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!confirming) {
                    // 分割元の名義は、コピーできる文字にする(長押しで選んで、コピー。CopyableText.kt)。
                    // 分割先の欄に名義を書き写すときに使う。
                    // 「分割元: ID 12(」と「)」はコピーしたくないので、ふつうの文字にして左右に分ける。
                    // 名義が長くて折り返したら、「)」は名義の最後の行の右に出る
                    Row {
                        Text("分割元: ID $sourceId(", color = AppColors.White)
                        CopyableText(
                            sourceNames.joinToString(" / ") { show(it) },
                            color = AppColors.White,
                            modifier = Modifier.weight(1f, fill = false)   // 名義の長さぶんだけ(長ければ折り返す)
                        )
                        Text(")", color = AppColors.White, modifier = Modifier.align(Alignment.Bottom))
                    }
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                if (!confirming) {
                    Text(
                        "この作者の${songCount}曲すべてを、下の分割先に置き換えます。" +
                            "各欄は🔍で、新規作成か既存の作者に紐づけてください(入力が無く、紐づけてもいない欄だけ無視されます)。",
                        color = AppColors.DarkWhite, fontSize = 12.sp
                    )
                    fields.forEachIndexed { i, row ->
                        SplitFieldCard(
                            number = i + 1,
                            row = row,
                            notices = splitNotices(row, sourceId, index),
                            canRemove = fields.size > 2,
                            onChange = onChange,
                            onRemove = { onRemove(row.key) },
                            onSearch = { onSearch(row) }
                        )
                    }
                    AppButton("＋分割先を増やす", onAdd, compact = true)
                    problems.forEach { Text("${issueLabel(Severity.Warning)} $it", color = AppColors.White) }
                } else {
                    Text("次の変更を、この作者の${songCount}曲すべてに反映します。", color = AppColors.White)
                    Text("分割元(消えます): $sourceLabel", color = AppColors.White)
                    linked.forEachIndexed { i, r ->
                        val text = when {
                            r.createNew ->
                                "新規作成: " + (listOf(r.name) + r.aliases)
                                    .filter { !isBlankName(it) }.joinToString(" / ")
                            r.artistId == UNKNOWN_ARTIST_ID -> "既存: 不明(ID 0)"
                            else -> {
                                val c = index.candidateOf(r.artistId!!)
                                "既存: ID ${c.artistId}(${c.names.joinToString(" / ") { show(it) }})" +
                                    (r.pendingNames().takeIf { it.isNotEmpty() }
                                        ?.let { " + 名義を追加: ${it.joinToString(" / ")}" } ?: "")
                            }
                        }
                        Text("分割先${i + 1} → $text", color = AppColors.White)
                    }
                    Text("実行前にバックアップを書き出します。取り消せません。", color = AppColors.White)
                    errorMessage?.let { Text(it, color = AppColors.White) }
                }
                }
            }
        },
        confirmButton = {
            if (!confirming) {
                AppButton("適用", { confirming = true }, enabled = problems.isEmpty())
            } else {
                AppButton("実行", onExecute, enabled = !working)
            }
        },
        dismissButton = {
            if (!confirming) AppButton("キャンセル", onDismiss)
            else AppButton("戻る", { confirming = false }, enabled = !working)
        }
    )
}

// 分割先の1欄(名前 + 🔍 + 紐づけの状態 + 別名義)
@Composable
private fun SplitFieldCard(
    number: Int,
    row: AuthorRow,
    notices: List<String>,
    canRemove: Boolean,
    onChange: (AuthorRow) -> Unit,
    onRemove: () -> Unit,
    onSearch: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(AppColors.Black, shape)
            .border(2.dp, AppColors.DarkWhite, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("分割先 $number", color = AppColors.White, modifier = Modifier.weight(1f))
            if (canRemove) AppButton("×", onRemove, red = true, compact = true)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EditTextField(
                value = row.name,
                onValueChange = { onChange(row.withTypedName(it)) },
                // 入力があるのに紐づけていない欄は、赤く目立たせる(紐づけ忘れの警告)
                severity = if (row.hasUnlinkedInput()) Severity.Warning else null,
                modifier = Modifier.weight(1f)
            )
            AppButtonFrame(onSearch, Modifier, enabled = true, red = false, compact = true) {
                Icon(Icons.Default.Search, contentDescription = "候補を探す", tint = AppColors.White)
            }
        }
        Text(linkStatusText(row, authorLabels), color = AppColors.DarkWhite, fontSize = 12.sp)

        // 別名義(「不明」には付けられない)
        if (row.artistId != UNKNOWN_ARTIST_ID) {
            Text("別名義", color = AppColors.White)
            row.aliases.forEachIndexed { i, alias ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("└", color = AppColors.White)
                    EditTextField(
                        value = alias,
                        onValueChange = { v ->
                            onChange(row.copy(aliases = row.aliases.toMutableList().also { it[i] = v }))
                        },
                        severity = null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            AppButton("＋別名義", { onChange(row.copy(aliases = row.aliases + "")) }, compact = true)
        }
        notices.forEach { Text(it, color = AppColors.White, fontSize = 12.sp) }
    }
}