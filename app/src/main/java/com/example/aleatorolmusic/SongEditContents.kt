package com.example.aleatorolmusic
/*
曲の修正画面の「コンテンツ」の部分(見た目と操作)。作者の部分(SongEditAuthors.kt)と同じ作り。
・ContentsSection       : コンテンツの行を並べる部分全体。行そのものは共通の LinkRowView
・ContentSettingsDialog : コンテンツの「標準表記」と「親コンテンツ」を設定するダイアログ
                          (新規作成さんの行では「親コンテンツ」だけ。保存のときにDBへ書く)
行のデータは AuthorRow を流用している(roles = 関連性、artistId = コンテンツID、aliases = 表記揺れ)。
この部分は「状態を持たない」: 状態の持ち主は SongEditScreen.kt
*/
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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

// 親コンテンツの検索結果の表示数の上限
private const val PARENT_SEARCH_LIMIT = 20

// ============================================================
// コンテンツの部分全体
// ============================================================
@Composable
fun ContentsSection(
    rows: List<AuthorRow>,
    issues: List<Issue>,                       // いま表示する(無視していない)問題
    onIgnore: (String) -> Unit,
    onMerge: (Issue) -> Unit,                  // 「統合する」が押された
    onOpenSettings: (AuthorRow) -> Unit,       // 「標準表記・親コンテンツ」が押された
    onEditNames: (AuthorRow) -> Unit,          // 「誤った表記を削除」が押された
    onRowChange: (AuthorRow) -> Unit,
    onRemoveRow: (Long) -> Unit,               // 行の削除(引数は行の key)
    onAddRow: () -> Unit,
    onSearch: (AuthorRow) -> Unit,             // 🔍が押された
    onPickRelation: (Long, Int) -> Unit,       // 関連性欄が押された(行の key, 何番目の欄か)
    canUndo: Boolean,
    onUndo: () -> Unit
) {
    FieldLabel("コンテンツ")
    if (rows.isEmpty()) {
        Text("なし(コンテンツ0個でも保存できます)", color = AppColors.DarkWhite, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
    }

    // 同じコンテンツが複数の行にいるか(「同じコンテンツがあります」の表示用)
    val duplicatedIds = rows.mapNotNull { it.artistId }
        .groupingBy { it }.eachCount()
        .filter { it.value >= 2 }.keys

    rows.forEach { row ->
        val id = row.artistId
        LinkRowView(
            row = row,
            labels = contentLabels,
            field = IssueField.ContentLine(row.key),
            noRolePrefix = ISSUE_KEY_NO_RELATION,
            highlightTop = false,
            sameElsewhere = id != null && id in duplicatedIds,
            issues = issues.forField(IssueField.ContentLine(row.key)),
            onIgnore = onIgnore,
            onMerge = onMerge,
            onChange = onRowChange,
            onRemove = { onRemoveRow(row.key) },
            onSearch = { onSearch(row) },
            onPickRole = { slot -> onPickRelation(row.key, slot) },
            extraButtons = {
                // 実在のコンテンツに紐づいていて、統合待ちでないときだけ
                if (row.artistId != null && row.mergeIds.isEmpty()) {
                    AppButton("標準表記・親コンテンツ", { onOpenSettings(row) }, compact = true)
                    AppButton("誤った表記を削除", { onEditNames(row) }, compact = true)
                }
                // 新規作成さんの行: 親コンテンツだけ選べる(保存のときに設定する)
                if (row.createNew) {
                    AppButton("親コンテンツ", { onOpenSettings(row) }, compact = true)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppButton("＋コンテンツ自体を追加する", onAddRow, compact = true)
        if (canUndo) {
            AppButton("元に戻す(行を削除しました)", onUndo, compact = true)
        }
    }
}

// ============================================================
// 標準表記と親コンテンツの設定
// ============================================================
// このコンテンツ自体の設定なので、曲の保存を待たず、押した時点ですぐ反映する
// (他の曲にも効く。ただし、いつでも設定し直せるので、バックアップは書かない)。
// ・標準表記: 名前のどれか1つを選ぶ。行に入力済みで、まだ登録していない名前(pendingNames)も選べる
//   (選ぶと、その名前を登録して標準にする。選ばなかった名前は、これまでどおり保存時に登録される)
// ・親コンテンツ: 名前で探して選ぶ。自分自身と、自分の子孫は選べない(循環を防ぐ)
//
// contentId が null のときは「新規作成さん」の行(まだDBに無いコンテンツ)の設定。
// このときは親コンテンツだけを出し、選んだ親は行(AuthorRow.newParentId)に覚えるだけで、
// DBに書くのは曲の保存のとき(書き方は SongEditSave.kt の resolveContentId)。
// まだ子がいないので、既存のコンテンツならどれでも親にできる。新規作成さんどうしを親子にはできない
@OptIn(ExperimentalComposeUiApi::class)   // usePlatformDefaultWidth が試験的なAPIのため
@Composable
fun ContentSettingsDialog(
    contentId: Long?,                // null = 新規作成さんの行
    parentId: Long?,                 // いまの親(既存なら索引の値、新規作成さんなら行に覚えている値)
    index: ContentIndex,
    pendingNames: List<String>,      // 行に入力済みで、まだ登録していない名前
    message: String?,
    onSetPrimary: (String) -> Unit,
    onSetParent: (Long?) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.75f).dp
    val isNew = contentId == null
    // 親にできない(自分と子孫)。新規作成さんには、まだ子がいないので無い
    val blocked = if (contentId == null) emptySet() else index.descendantsOf(contentId) + contentId
    val found = index.search(query, PARENT_SEARCH_LIMIT + blocked.size).filter { it !in blocked }.take(PARENT_SEARCH_LIMIT)

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = AppColors.Black,
        title = {
            val t = if (contentId == null) "新しいコンテンツの親(保存時に設定)"
                    else "コンテンツの設定(ID $contentId・${index.songCountOf(contentId)}曲)"
            Text(t, color = AppColors.White)
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // ---- 標準表記(既存のコンテンツだけ。新規作成さんは、最初の名前が標準になる) ----
                if (contentId != null) {
                    val primary = index.primaryOf(contentId)
                    Text("標準表記(画面などに出す名前)", color = AppColors.White)
                    index.namesOf(contentId).forEach { n ->
                        RadioRow(if (n.isEmpty()) "(空欄)" else n, n == primary) { onSetPrimary(n) }
                    }
                    pendingNames.forEach { n ->
                        RadioRow("$n(未登録。選ぶと登録します)", false) { onSetPrimary(n) }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // ---- 親コンテンツ ----
                Text("親コンテンツ", color = AppColors.White)
                Text(
                    "現在: " + (if (parentId == null) "なし" else "${index.labelOf(parentId)}(ID $parentId)"),
                    color = AppColors.White
                )
                AppButton("親なしにする", { onSetParent(null) }, enabled = parentId != null, compact = true)
                Text(
                    if (isNew) "名前で探して選びます(既存のコンテンツだけ。曲を保存するまでDBは変わりません)"
                    else "名前で探して選びます(自分自身と、自分の子孫は選べません)",
                    color = AppColors.DarkWhite, fontSize = 12.sp
                )
                EditTextField(value = query, onValueChange = { query = it }, severity = null)
                found.forEach { id ->
                    CandidateBox(
                        title = index.candidateOf(id).names.joinToString(" / ") { if (it.isEmpty()) "(空欄)" else it },
                        detail = "ID $id・${index.songCountOf(id)}曲",
                        selected = id == parentId,
                        onClick = { onSetParent(id) }
                    )
                }
                if (query.isNotBlank() && found.isEmpty()) {
                    Text("見つかりません", color = AppColors.DarkWhite, fontSize = 12.sp)
                }
                message?.let { Text(it, color = AppColors.White) }
            }
        },
        confirmButton = {},
        dismissButton = { AppButton("閉じる", onDismiss) }
    )
}
