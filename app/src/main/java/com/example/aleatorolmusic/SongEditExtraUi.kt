package com.example.aleatorolmusic
/*
曲の修正画面の「BPM・メモ・歌詞」の見た目と操作。判定・解釈・保存の規則は SongEditExtra.kt。
この部分は状態を持たない: 状態の持ち主は SongEditScreen.kt で、ここは受け取った値を描いて、操作を onXxx で知らせるだけ。
*/
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 問題のリストから、欄の見た目に使う深刻度(警告があれば警告、注意だけなら注意、なければ null)
private fun List<Issue>.severity(): Severity? = when {
    any { it.severity == Severity.Warning } -> Severity.Warning
    isNotEmpty() -> Severity.Notice
    else -> null
}

// ============================================================
// BPM: 単一値 と 下限〜上限
// ============================================================
@Composable
fun BpmSection(
    bpm: BpmInput,
    minBpm: BpmInput,
    maxBpm: BpmInput,
    issues: List<Issue>,
    onIgnore: (String) -> Unit,
    onBpm: (BpmInput) -> Unit,
    onMin: (BpmInput) -> Unit,
    onMax: (BpmInput) -> Unit
) {
    FieldLabel("BPM")
    val single = issues.forField(IssueField.Bpm)
    EditTextField(
        value = bpm.text,
        onValueChange = { onBpm(bpm.copy(text = it)) },
        severity = single.severity()
    )
    IssueList(single, onIgnore)

    Text("下限〜上限", color = AppColors.White, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
    val minIssues = issues.forField(IssueField.BpmMin)
    val maxIssues = issues.forField(IssueField.BpmMax)
    val rangeIssues = issues.forField(IssueField.BpmRange)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EditTextField(
            value = minBpm.text,
            onValueChange = { onMin(minBpm.copy(text = it)) },
            severity = (minIssues + rangeIssues).severity(),
            modifier = Modifier.weight(1f)
        )
        Text("〜", color = AppColors.White)
        EditTextField(
            value = maxBpm.text,
            onValueChange = { onMax(maxBpm.copy(text = it)) },
            severity = (maxIssues + rangeIssues).severity(),
            modifier = Modifier.weight(1f)
        )
    }
    IssueList(minIssues + maxIssues + rangeIssues, onIgnore)
}

// ============================================================
// メモ: 1つの複数行の欄(改行ごとに別のメモ)
// ============================================================
@Composable
fun MemoSection(text: String, onChange: (String) -> Unit) {
    FieldLabel("メモ")
    EditTextField(
        value = text,
        onValueChange = onChange,
        severity = null,
        singleLine = false,
        modifier = Modifier.heightIn(min = 80.dp)
    )
}

// ============================================================
// 歌詞: ラジオ6つ + 下の「詳細エリア」(状態に応じて中身が入れ替わる)
// ============================================================
@Composable
fun LyricsSection(
    form: SongForm,
    lyricsRef: LyricsRefInfo?,            // いま参照している曲(form.lyricsFromSongId と同じ曲。無ければ null)
    issues: List<Issue>,
    onIgnore: (String) -> Unit,
    onMode: (LyricsMode) -> Unit,
    onText: (String) -> Unit,
    onRefInput: (String) -> Unit,
    onApplyRef: () -> Unit
) {
    FieldLabel("歌詞")
    // ラジオの並びは動かさない(LyricsMode の宣言順)
    LyricsMode.values().forEach { m ->
        RadioRow(m.label, form.lyricsMode == m) { onMode(m) }
    }

    // 詳細エリア(1か所だけ)
    when (form.lyricsMode) {
        LyricsMode.Full, LyricsMode.Partial -> {
            EditTextField(
                value = form.lyricsText,
                onValueChange = onText,
                severity = null,
                singleLine = false,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .heightIn(min = 160.dp)
            )
        }
        LyricsMode.Reference -> {
            // 参照先の楽曲ID。※適用ボタンはテスト用。あとで、曲を検索して選ぶ画面に置き換える
            Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("楽曲ID", color = AppColors.White)
                EditTextField(
                    value = form.lyricsRefInput,
                    onValueChange = onRefInput,
                    severity = issues.filter { it.key == "lyrics-ref-unset" }.severity(),
                    modifier = Modifier.weight(1f)
                )
                AppButton("適用", onApplyRef, compact = true)
            }
            if (lyricsRef != null) {
                Text(
                    "ID ${lyricsRef.songId}『${lyricsRef.title}』の歌詞(ここでは編集できません)",
                    color = AppColors.DarkWhite,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
                // 読み取り専用: 入力欄やボタンの形にせず、薄い白の文字だけ。高さに上限を付けて、中でスクロールする
                Column(
                    Modifier
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        if (lyricsRef.lyrics.isEmpty()) "(歌詞なし)" else lyricsRef.lyrics,
                        color = AppColors.DarkWhite
                    )
                }
            }
        }
        else -> {}   // 歌詞なしを確認 / 書き起こし不可 / 不明: 詳細エリアは空(入力済みの本文は保持される)
    }
    IssueList(issues.forField(IssueField.Lyrics), onIgnore)
}
