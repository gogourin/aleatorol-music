package com.example.aleatorolmusic
/*
曲の修正画面の「作者」の部分(見た目と操作)。
・AuthorsSection      : 作者の行を並べる部分全体
・LinkRowView         : 作者・コンテンツ共通の1行(役割/関連性欄 + 名前欄 + 🔍 + 別名義/表記揺れ欄)
・RolePickerDialog    : 役割を選ぶダイアログ(末尾に「選択肢を追加」)
・AddChoiceDialog     : 役割の選択肢を追加するダイアログ(関連性でも使い回す予定)
・AuthorSearchDialog  : 🔍の候補を出して1つ選ぶダイアログ
データの箱は SongEditState.kt(AuthorRow)、判定は SongEditCheck.kt にある。
この部分は「状態を持たない」: 状態の持ち主は SongEditScreen.kt で、
ここは受け取った値を描いて、操作を onXxx で知らせるだけ
*/
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 🔍の候補の一番上に出す「新しい作者を作る」の表示文字列(仕様15-8で未定。ここを変えれば全体に反映される)
const val NEW_ARTIST_LABEL = "新規作成さん"

// ============================================================
// 作者の部分全体
// ============================================================
@Composable
fun AuthorsSection(
    rows: List<AuthorRow>,
    issues: List<Issue>,                       // いま表示する(無視していない)問題
    onIgnore: (String) -> Unit,
    onMerge: (Issue) -> Unit,                  // 「統合する」が押された
    onEditNames: (AuthorRow) -> Unit,          // 「誤った名義を削除」が押された
    onSplit: (AuthorRow) -> Unit,              // 「分割」が押された
    onRowChange: (AuthorRow) -> Unit,          // 行の中身が変わった
    onRemoveRow: (Long) -> Unit,               // 行の削除(引数は行の key)
    onAddRow: () -> Unit,
    onSearch: (AuthorRow) -> Unit,             // 🔍が押された
    onPickRole: (Long, Int) -> Unit,           // 役割欄が押された(行の key, 何番目の欄か)
    canUndo: Boolean,                          // 「元に戻す」を出すか
    onUndo: () -> Unit
) {
    FieldLabel("作者")

    // 有効な作者行が1つも無い警告 → 一番上の行全体を赤くする
    val topSeverity = issues.severityOf(IssueField.AuthorTop)

    // 同じ作者が複数の行にいるか(「同じ作者がいます」の表示用)
    val duplicatedIds = rows.mapNotNull { it.artistId }
        .groupingBy { it }.eachCount()
        .filter { it.value >= 2 }.keys

    rows.forEachIndexed { index, row ->
        val id = row.artistId
        LinkRowView(
            row = row,
            labels = authorLabels,
            field = IssueField.AuthorLine(row.key),
            noRolePrefix = ISSUE_KEY_NO_ROLE,
            highlightTop = index == 0 && topSeverity != null,
            sameElsewhere = id != null && id in duplicatedIds,
            issues = issues.forField(IssueField.AuthorLine(row.key)),
            onIgnore = onIgnore,
            onMerge = onMerge,
            onChange = onRowChange,
            onRemove = { onRemoveRow(row.key) },
            onSearch = { onSearch(row) },
            onPickRole = { slot -> onPickRole(row.key, slot) },
            extraButtons = {
                // 実在の作者(「不明」以外)に紐づいていて、統合待ちでないときだけ
                if (row.artistId != null && row.artistId != UNKNOWN_ARTIST_ID && row.mergeIds.isEmpty()) {
                    AppButton("誤った名義を削除", { onEditNames(row) }, compact = true)
                    AppButton("分割", { onSplit(row) }, compact = true)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
    }
    IssueList(issues.forField(IssueField.AuthorTop), onIgnore)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppButton("＋作者自体を追加する", onAddRow, compact = true)
        if (canUndo) {
            AppButton("元に戻す(行を削除しました)", onUndo, compact = true)
        }
    }
}

// ============================================================
// 作者・コンテンツ共通の「1行」(役割/関連性 + 名前 + 🔍 + 別名義/表記揺れ)
// ============================================================

// 作者の行とコンテンツの行で、画面に出す文言が違うところだけを持つ入れ物
internal class LinkLabels(
    val role: String,           // 役割 / 関連性
    val target: String,         // 作者 / コンテンツ
    val alias: String,          // 別名義 / 表記揺れ
    val addAlias: String,       // ＋別名義 / ＋表記揺れ
    val existing: String,       // 既存の作者 / 既存のコンテンツ
    val newNote: String,        // 保存時に新しい作者を作ります / …コンテンツを…
    val sameElsewhere: String   // 同じ作者がいます / 同じコンテンツがあります
)

internal val authorLabels = LinkLabels(
    "役割", "作者", "別名義", "＋別名義", "既存の作者",
    "保存時に新しい作者を作ります", "同じ作者がいます"
)
internal val contentLabels = LinkLabels(
    "関連性", "コンテンツ", "表記揺れ", "＋表記揺れ", "既存のコンテンツ",
    "保存時に新しいコンテンツを作ります", "同じコンテンツがあります"
)

@Composable
internal fun LinkRowView(
    row: AuthorRow,
    labels: LinkLabels,
    field: IssueField,                  // この行の問題が出る場所(AuthorLine / ContentLine)
    noRolePrefix: String,               // 「役割(関連性)が未選択」の問題の key の先頭
    highlightTop: Boolean,
    sameElsewhere: Boolean,
    issues: List<Issue>,
    onIgnore: (String) -> Unit,
    onMerge: (Issue) -> Unit,
    onChange: (AuthorRow) -> Unit,
    onRemove: () -> Unit,
    onSearch: () -> Unit,
    onPickRole: (Int) -> Unit,
    extraButtons: @Composable () -> Unit   // 名前の下に出す追加のボタン(作者: 誤った名義を削除 / コンテンツ: 標準表記・親)
) {
    val cardShape = RoundedCornerShape(8.dp)
    // 目立たせる欄:
    //  ・「役割(関連性)が未選択」の警告 → 役割欄
    //  ・「不明」と別名義の警告 → 別名義欄の、問題のある欄だけ(aliasIsBad)
    //  ・それ以外 → 名前欄
    val noRole = issues.any { it.key.startsWith(noRolePrefix) }
    val aliasSeverity = issues
        .filter { it.key.startsWith(ISSUE_KEY_UNKNOWN_ALIAS) }
        .severityOf(field)
    val nameSeverity = issues
        .filter { !it.key.startsWith(noRolePrefix) && !it.key.startsWith(ISSUE_KEY_UNKNOWN_ALIAS) }
        .severityOf(field)
    val unknownNorm = normalizeName(UNKNOWN_ARTIST_NAME)
    val rowIsUnknown = row.resolvesToUnknown()
    // 別名義欄のうち、問題のある欄か(判定は SongEditCheck.kt の「不明」の警告と同じ)
    //  ・行が「不明」なら: 空欄でない別名義は全部(「不明」には別名義を付けられない)
    //  ・それ以外なら: 「不明」と書いた別名義(「不明」は別名義に使えない)
    fun aliasIsBad(alias: String): Boolean =
        if (rowIsUnknown) !isBlankName(alias) else normalizeName(alias) == unknownNorm

    Column(
        Modifier
            .fillMaxWidth()
            .background(if (highlightTop) AppColors.DarkRed else AppColors.Black, cardShape)
            .border(
                if (highlightTop) 5.dp else 2.dp,
                if (highlightTop) AppColors.Red else AppColors.DarkWhite,
                cardShape
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ---- 役割(関連性)欄(横に並ぶ) と 行の削除 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .then(
                        // 未選択は警告: 赤い5dpの枠 + DarkRed の塗り(入力欄の警告と同じ見た目)
                        if (noRole) Modifier
                            .background(AppColors.DarkRed, RoundedCornerShape(8.dp))
                            .border(5.dp, AppColors.Red, RoundedCornerShape(8.dp))
                        else Modifier
                    )
                    .horizontalScroll(rememberScrollState())
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                row.roles.forEachIndexed { slot, role ->
                    AppButton(role ?: labels.role, { onPickRole(slot) }, compact = true)
                }
                AppButton(
                    "＋",
                    { onChange(row.copy(roles = row.roles + listOf<String?>(null))) },
                    compact = true
                )
            }
            Spacer(Modifier.width(8.dp))
            AppButton("×", onRemove, red = true, compact = true)
        }

        // ---- 名前欄 + 🔍 ----
        Text(labels.target, color = AppColors.White)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EditTextField(
                value = row.name,
                onValueChange = { onChange(row.withTypedName(it)) },
                severity = nameSeverity,
                modifier = Modifier.weight(1f)
            )
            // 🔍
            AppButtonFrame(onSearch, Modifier, enabled = true, red = false, compact = true) {
                Icon(Icons.Default.Search, contentDescription = "候補を探す", tint = AppColors.White)
            }
        }
        Text(linkStatusText(row, labels), color = AppColors.DarkWhite, fontSize = 12.sp)
        extraButtons()
        if (sameElsewhere) {
            Text(labels.sameElsewhere, color = AppColors.White, fontSize = 12.sp)
        }

        // ---- 別名義(表記揺れ)欄(作者の「不明」(ID 0)には付けられないので出さない) ----
        if (row.artistId != UNKNOWN_ARTIST_ID) {
            Text(labels.alias, color = AppColors.White)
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
                        severity = if (aliasSeverity != null && aliasIsBad(alias)) aliasSeverity else null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            AppButton(labels.addAlias, { onChange(row.copy(aliases = row.aliases + "")) }, compact = true)
        }

        IssueList(issues, onIgnore, onMerge)
    }
}

// 紐づけの状態を説明する1行
internal fun linkStatusText(row: AuthorRow, labels: LinkLabels): String = when {
    row.artistId != null && row.mergeIds.isNotEmpty() ->
        "紐づけ: ${labels.existing}(ID ${(listOf(row.artistId) + row.mergeIds).joinToString("・")}。統合待ち)"
    row.artistId != null -> "紐づけ: ${labels.existing}(ID ${row.artistId})"
    row.createNew -> "紐づけ: $NEW_ARTIST_LABEL(${labels.newNote})"
    else -> "紐づけ: なし(🔍で選んでください)"
}

// ============================================================
// ダイアログ
// ============================================================

// 役割を選ぶ。選択肢のリストは設定の保存場所から来る(ChoiceStore.kt)
@Composable
fun RolePickerDialog(
    choices: List<String>,
    selected: String?,
    onPick: (String?) -> Unit,   // null = 未選択に戻す
    onAddChoice: () -> Unit,
    onDismiss: () -> Unit,
    title: String = "役割を選ぶ"      // 関連性のときは「関連性を選ぶ」を渡す
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.Black,
        title = { Text(title, color = AppColors.White) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RadioRow("(未選択)", selected == null) { onPick(null) }
                choices.forEach { c -> RadioRow(c, c == selected) { onPick(c) } }
                Spacer(Modifier.height(8.dp))
                AppButton("＋選択肢を追加", onAddChoice, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {},
        dismissButton = { AppButton("閉じる", onDismiss) }
    )
}

// 選択肢を追加する(役割・関連性で共通)。
// 入力が空欄・空白だけなら追加ボタンをグレーアウト。
// 正規化して既存と一致したら「その選択肢はすでにあります」で拒否。追加できたら閉じる
@Composable
fun AddChoiceDialog(
    title: String,
    onAdd: (String) -> AddChoiceResult,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val blank = isBlankName(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.Black,
        title = { Text(title, color = AppColors.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EditTextField(
                    value = text,
                    onValueChange = { text = it; message = null },
                    severity = null
                )
                message?.let { Text(it, color = AppColors.White) }
            }
        },
        confirmButton = {
            AppButton(
                "追加",
                {
                    val r = onAdd(text)
                    if (r == AddChoiceResult.Added) {
                        onDismiss()
                    } else if (r == AddChoiceResult.Duplicate) {
                        message = "その選択肢はすでにあります"
                    }
                },
                enabled = !blank
            )
        },
        dismissButton = { AppButton("キャンセル", onDismiss) }
    )
}

// 🔍の候補。一番上は新規作成さん。複数の作者を選べる(複数選ぶと「同じ人」として統合することになる)。
// 排他: 新規作成さん / 「不明」(ID 0) / 普通の作者たち。どれかを選ぶと、他の種類は外れる
@Composable
fun AuthorSearchDialog(
    candidates: List<ArtistCandidate>,
    initialIds: Set<Long>,        // 行がいま紐づいている作者(選択済みの印の初期値)
    initialNew: Boolean,
    onConfirm: (newSelected: Boolean, picked: List<ArtistCandidate>) -> Unit,
    onDismiss: () -> Unit,
    title: String = "作者の候補",                       // コンテンツのときは「コンテンツの候補」
    newDetail: String = "保存時に新しい作者を作ります",
    multi: Boolean = true,                              // false なら1人しか選べない(分割先の選択用・一括取り込み)
    allowNew: Boolean = true                            // false なら新規作成さんを出さない(一括取り込み。既存の作者・コンテンツだけ選べる)
) {
    var ids by remember { mutableStateOf(initialIds.filter { id -> candidates.any { it.artistId == id } }.toSet()) }
    var newSel by remember { mutableStateOf(initialNew) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.Black,
        title = { Text(title, color = AppColors.White) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (allowNew) {
                    CandidateBox(
                        title = NEW_ARTIST_LABEL,
                        detail = newDetail,
                        selected = newSel,
                        onClick = { newSel = true; ids = emptySet() }
                    )
                }
                candidates.forEach { c ->
                    CandidateBox(
                        title = c.names.joinToString(" / ") { if (it.isEmpty()) "(空欄)" else it },
                        detail = "ID ${c.artistId}・${c.songCount}曲",
                        selected = c.artistId in ids,
                        onClick = {
                            newSel = false
                            ids = when {
                                c.artistId == UNKNOWN_ARTIST_ID -> setOf(c.artistId)   // 「不明」は単独
                                !multi -> if (c.artistId in ids) emptySet() else setOf(c.artistId)
                                c.artistId in ids -> ids - c.artistId
                                else -> (ids - UNKNOWN_ARTIST_ID) + c.artistId
                            }
                        }
                    )
                }
                if (candidates.size >= CANDIDATE_LIMIT) {
                    Text("上位${CANDIDATE_LIMIT}人までを表示しています", color = AppColors.DarkWhite, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            AppButton(
                "決定",
                { onConfirm(newSel, candidates.filter { it.artistId in ids }) },
                enabled = newSel || ids.isNotEmpty()
            )
        },
        dismissButton = { AppButton("閉じる", onDismiss) }
    )
}

// 「A(B)」の形の名義を、AとBに分けるための判定(補助ボタン用)
private val nameSplitRegex = Regex("^(.*?)\\s*[(（]([^()（）]*)[)）]\\s*$")

// 作者の「誤った名義」を消す。名義を足す場所は、作者行の別名義欄(保存時に登録)で、ここでは足さない。
// ただし、行の欄に入力済みの(まだ登録していない)名義 pendingAdds は、この操作と一緒に登録する
// (「誤った名義しか持たない作者」でも、新しい名義を入れてから誤った名義を消せるように)。
// 現在の名義には×(押すと取り消し線。もう一度押すと戻る)。「A(B)」には、AとBに分ける補助が出る。
// [適用]で確認に進み、[実行]で、バックアップを書いてから変更する(その作者の全曲に効く)
@OptIn(ExperimentalComposeUiApi::class)   // usePlatformDefaultWidth が試験的なAPIのため
@Composable
fun NameEditDialog(
    artistId: Long,
    currentNames: List<String>,
    pendingAdds: List<String>,
    songCount: Int,
    othersNotice: (String) -> List<String>,   // その名前を、別の作者(コンテンツ)も持っているときの注意文
    working: Boolean,
    errorMessage: String?,
    onApply: (remove: List<String>, add: List<String>) -> Unit,
    onDismiss: () -> Unit,
    kind: String = "名義",              // コンテンツのときは「表記」
    aliasField: String = "別名義欄",    // コンテンツのときは「表記揺れ欄」
    owner: String = "作者"             // コンテンツのときは「コンテンツ」
) {
    var removed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var splitAdds by remember { mutableStateOf<List<String>>(emptyList()) }   // 「分ける」で増えた名義
    var confirming by remember { mutableStateOf(false) }

    val addNames = (pendingAdds + splitAdds).distinctBy { normalizeName(it) }
    val remaining = currentNames.filter { it !in removed }
    val problem: String? = when {
        removed.isEmpty() -> "消す${kind}を選んでください"
        remaining.isEmpty() && addNames.isEmpty() ->
            "${kind}が残りません。先に、${aliasField}へ新しい${kind}を入れてください"
        else -> null
    }
    fun show(n: String) = if (n.isEmpty()) "(空欄)" else n
    // 画面の高さの75%まで広げる(ふつうは、スクロールしなくても全部読める大きさ)
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.75f).dp

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        // 横幅も、画面の端に16dpの余白を残して広げる
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = AppColors.Black,
        title = { Text("${kind}を削除(ID $artistId・${songCount}曲)", color = AppColors.White) },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!confirming) {
                    Text(problem ?: "消す${kind}を選んでください", color = AppColors.White)
                    currentNames.forEach { n ->
                        val isRemoved = n in removed
                        val parts = nameSplitRegex.find(n)?.let {
                            listOf(it.groupValues[1].trim(), it.groupValues[2].trim())
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // 名義(表記)は、コピーできる文字にする(長押しで選んで、コピー。CopyableText.kt)。
                                // 空欄の名義は「(空欄)」と出すだけなので、コピーできないふつうの文字
                                if (n.isEmpty()) {
                                    Text(show(n), color = AppColors.DarkWhite, modifier = Modifier.weight(1f))
                                } else {
                                    CopyableText(
                                        n,
                                        color = if (isRemoved) AppColors.DarkWhite else AppColors.White,
                                        textDecoration = if (isRemoved) TextDecoration.LineThrough else null,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                AppButton(
                                    if (isRemoved) "戻す" else "×",
                                    { removed = if (isRemoved) removed - n else removed + n },
                                    red = !isRemoved,
                                    compact = true
                                )
                            }
                            // 「A(B)」なら、AとBの2つの名義に分ける補助(元の名義を消し、AとBを登録する)
                            if (parts != null && parts.all { it.isNotEmpty() } && !isRemoved) {
                                AppButton(
                                    "「${parts[0]}」と「${parts[1]}」に分ける",
                                    {
                                        removed = removed + n
                                        val have = (currentNames + splitAdds).map { normalizeName(it) }.toSet()
                                        splitAdds = splitAdds + parts.filter { normalizeName(it) !in have }
                                    },
                                    compact = true
                                )
                            }
                        }
                    }
                    if (addNames.isNotEmpty()) {
                        Text("一緒に登録する$kind", color = AppColors.White)
                        addNames.forEach { v ->
                            // 「＋ 」の印はコピーしない。名義(表記)だけコピーできる
                            Row {
                                Text("＋ ", color = AppColors.White)
                                CopyableText(v, color = AppColors.White, modifier = Modifier.weight(1f))
                            }
                            // 別の作者(コンテンツ)にも登録されている名前は知らせる(同じものなら、🔍で複数選んで統合する)
                            othersNotice(v).forEach { t ->
                                Text(t, color = AppColors.White, fontSize = 12.sp)
                            }
                        }
                    }
                } else {
                    Text("次の変更を、この${owner}の${songCount}曲すべてに反映します。", color = AppColors.White)
                    currentNames.filter { it in removed }.forEach { Text("削除: ${show(it)}", color = AppColors.White) }
                    addNames.forEach { Text("追加: $it", color = AppColors.White) }
                    Text("実行前にバックアップを書き出します。取り消せません。", color = AppColors.White)
                    errorMessage?.let { Text(it, color = AppColors.White) }
                }
            }
        },
        confirmButton = {
            if (!confirming) {
                AppButton("適用", { confirming = true }, enabled = problem == null)
            } else {
                AppButton("実行", { onApply(removed.toList(), addNames) }, enabled = !working)
            }
        },
        dismissButton = {
            if (!confirming) AppButton("キャンセル", onDismiss)
            else AppButton("戻る", { confirming = false }, enabled = !working)
        }
    )
}

// 統合の確認(作者・コンテンツ共通)。双方の名義・曲数・曲名の例を出し、「取り消せません」と知らせてから実行する。
// 大きさは、必要な分だけ広がる(上限は画面の高さの75%、横幅は端に16dpの余白)
@OptIn(ExperimentalComposeUiApi::class)   // usePlatformDefaultWidth が試験的なAPIのため
@Composable
fun MergeConfirmDialog(
    request: MergeRequest,
    working: Boolean,
    errorMessage: String?,
    onExecute: () -> Unit,
    onCancel: () -> Unit
) {
    val kind = if (request.isContent) "コンテンツ" else "作者"
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.75f).dp
    AlertDialog(
        onDismissRequest = { if (!working) onCancel() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = AppColors.Black,
        title = { Text("${kind}を統合します", color = AppColors.White) },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                request.infos.forEach { info ->
                    val role = if (info.artistId == request.keepId) "残る" else "統合される"
                    CandidateBox(
                        title = info.names.joinToString(" / ") { if (it.isEmpty()) "(空欄)" else it },
                        detail = "ID ${info.artistId}($role)・${info.songCount}曲" +
                            (if (info.sampleTitles.isEmpty()) "" else "\n例: " + info.sampleTitles.joinToString(" / ")),
                        selected = info.artistId == request.keepId,
                        onClick = {}
                    )
                }
                Text(
                    if (request.isContent) "名前はすべて、残るコンテンツにまとまります。(標準表記は、残る側のものです)"
                    else "名義はすべて、残る作者にまとまります。",
                    color = AppColors.White
                )
                Text("統合前にバックアップを書き出します。統合は取り消せません。", color = AppColors.White)
                errorMessage?.let { Text(it, color = AppColors.White) }
            }
        },
        confirmButton = { AppButton("実行", onExecute, enabled = !working) },
        dismissButton = { AppButton("キャンセル", onCancel, enabled = !working) }
    )
}

// 候補1人分の枠。選択済みなら青い枠と「選択済み」の印
@Composable
internal fun CandidateBox(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(
                if (selected) 3.dp else 2.dp,
                if (selected) AppColors.Blue else AppColors.DarkWhite,
                shape
            )
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Text(title, color = AppColors.White)
        Text(
            detail + if (selected) "・選択済み" else "",
            color = AppColors.DarkWhite,
            fontSize = 12.sp
        )
    }
}
