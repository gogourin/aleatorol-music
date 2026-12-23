package com.example.aleatorolmusic
/*
一括取り込みの画面(前提書の I1。仕様は docs/一括取り込み仕様.txt)。登録モードの[一括取り込み]から開く。
中身(ルール・1曲分の決定・実行)は BatchImport.kt。

画面の流れ:
  ① 対象のフォルダ(入力の中から1つ。下のフォルダも全部見る)
  ② ルール(曲度・カバー・歌詞・コンテンツの個数ごとの関係性・■もタグも無いとき・追加の作者・追加のコンテンツ)
     追加の作者・コンテンツは、修正画面の作者行と同じく「名前を書いて🔍 → 候補から選ぶ」(2026-12-23。
     前は名前の欄をダイアログの中に置いていた)。選んだあとで役割・関係性を選ぶ
  ③ [下見] … 何も変えずに、1曲ずつ「登録する/出力へ送る(理由)」を出す
  ④ [実行] … 1曲ずつ登録する。進み具合と[中断]。実行中は画面を消さない(keepScreenOn)
  ⑤ 結果   … 登録した曲数、出力へ送った曲数(理由ごと)、入力に残った曲

開いたときに、置き場に DB にない曲(前の取り込みが途中で落ちた跡かもしれない)があれば、入力へ戻すかを聞く。
勝手には戻さない(尋常ならざるモードの「DBにない曲を入力へ吐き出す」と同じ処理を、[戻す]を押したときだけ)。

active = いま見えているか(隠れている間は、戻るボタンに反応しない)。
*/
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 下見の1行 */
private class PreviewRow(val file: File, val plan: BatchPlan)

/** 下見の結果。作ったときのフォルダとルールも持つ(変わったら、下見はやり直し) */
private class Preview(val folder: File, val rules: BatchRules, val rows: List<PreviewRow>)

/** 実行の結果(途中経過も、これで出す) */
private data class RunState(
    val total: Int,
    val done: Int = 0,
    val registered: Int = 0,
    val skipped: Map<BatchSkipReason, Int> = emptyMap(),
    val stuck: List<String> = emptyList(),   // 入力に残った曲(名前と理由)
    val current: String = "",
    val finished: Boolean = false,
    val message: String? = null,             // 止まった理由など
    val logFolder: String = ""
)

/** 開いているダイアログ */
private sealed class BatchDialog {
    /** 関係性を選ぶ(many = true なら「2個以上」の欄) */
    class Relation(val many: Boolean) : BatchDialog()
    /** 追加の作者の候補(🔍で探した結果。修正画面と同じ AuthorSearchDialog で選ぶ) */
    class AuthorCandidates(val list: List<ArtistCandidate>) : BatchDialog()
    /** 選んだ作者の役割を選ぶ */
    class Role(val candidate: ArtistCandidate) : BatchDialog()
    /** 追加のコンテンツの候補(🔍で探した結果) */
    class ContentCandidates(val list: List<ArtistCandidate>) : BatchDialog()
    /** 選んだコンテンツの関係性を選ぶ(candidate.artistId にコンテンツのIDが入っている) */
    class ContentRelation(val candidate: ArtistCandidate) : BatchDialog()
}

@Composable
fun BatchImportScreen(
    dirs: StorageDirs,
    contentPadding: PaddingValues,
    active: Boolean,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    // ---------- 状態 ----------
    var rules by remember { mutableStateOf(loadBatchRules(context)) }
    var folder by remember { mutableStateOf(dirs.input) }
    var browsing by remember { mutableStateOf(false) }                  // フォルダ選びの画面を開いているか
    var preview by remember { mutableStateOf<Preview?>(null) }
    var previewing by remember { mutableStateOf(false) }                // 下見の最中
    var previewCount by remember { mutableStateOf(0) }                  // 下見で読んだ曲数(進み具合)
    var runState by remember { mutableStateOf<RunState?>(null) }        // 実行中・実行後
    var cancelRequested by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<BatchDialog?>(null) }
    // 追加の作者・コンテンツを探す欄(修正画面・情報追加モードの作者行・コンテンツ行と同じ: 名前を書いて🔍)
    var authorQuery by remember { mutableStateOf("") }
    var authorNote by remember { mutableStateOf<String?>(null) }    // 🔍の結果のお知らせ(見つからない など)
    var contentQuery by remember { mutableStateOf("") }
    var contentNote by remember { mutableStateOf<String?>(null) }
    var orphans by remember { mutableStateOf<OrphanScan?>(null) }       // 開いたときに見つかった、DB にない曲
    var relationChoices by remember { mutableStateOf<List<String>>(emptyList()) }
    var roleChoices by remember { mutableStateOf<List<String>>(emptyList()) }

    val running = runState?.let { !it.finished } ?: false

    /**
     * 選択肢のリストに新しい値を足す(修正画面の「追加」と同じリストに入る)。
     * 足せた、またはもう同じものがあれば、リストの中の表記を返す。空なら null
     */
    fun addNewChoice(key: String, text: String): String? {
        val r = addChoice(context, key, text)
        if (r == AddChoiceResult.Empty) return null
        val list = loadChoices(context, key)
        if (key == CHOICE_KEY_RELATION) {
            relationChoices = (list + relationChoices + "不明").distinctBy { normalizeName(it) }
        } else {
            roleChoices = (list + roleChoices).distinctBy { normalizeName(it) }
        }
        return list.firstOrNull { normalizeName(it) == normalizeName(text) } ?: text.trim()
    }

    /** ルールを変えたら、すぐ覚えておく(次に開いたときも同じルール) */
    fun changeRules(r: BatchRules) {
        rules = r
        saveBatchRules(context, r)
    }

    // 開いたとき: 選択肢を読み、置き場の DB にない曲を数える(数えるだけ。戻すのは[戻す]を押したとき)
    LaunchedEffect(Unit) {
        try {
            // 選択肢は、修正画面と同じく「保存してあるリスト+DB で実際に使われている値」。
            // (以前は保存してあるリストだけを読んでいたので、「ゲームに収録」などが出てこないことがあった)
            // 関係性の選択肢には「不明」も入れる(2個以上のときなどに使う)
            val usedRelations = withContext(Dispatchers.IO) { db.contentDao().distinctRelations() }
            val usedRoles = withContext(Dispatchers.IO) { db.artistDao().distinctRoles() }
            relationChoices = (mergeUsedChoices(context, CHOICE_KEY_RELATION, usedRelations) + "不明")
                .distinctBy { normalizeName(it) }
            roleChoices = mergeUsedChoices(context, CHOICE_KEY_ROLE, usedRoles)
            val scan = withContext(Dispatchers.IO) { scanOrphans(db, dirs) }
            if (scan.orphans.isNotEmpty() || scan.temps.isNotEmpty()) orphans = scan
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "読み込みに失敗しました: ${e.message}"
        }
    }

    // 実行中は画面を消さない(消えるとアプリが止められて、取り込みも止まるため)
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }

    // 戻るボタン: フォルダ選びは FileBrowser が受け持つ。実行中は何もしない
    BackHandler(enabled = active && !browsing && dialog == null) {
        if (!running && !previewing) onClose()
    }

    // ---------- 下見 ----------
    fun startPreview() {
        val f = folder
        val r = rules
        previewing = true
        previewCount = 0
        message = null
        runState = null
        scope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    val files = listAudioFilesRecursive(f)
                    files.map { file ->
                        val plan = try {
                            planBatchSong(db, file, r)
                        } catch (e: BatchRuleException) {
                            throw e
                        } catch (e: Exception) {
                            BatchPlan.Skip(BatchSkipReason.Failed, "読み取れません: ${e.message}")
                        }
                        previewCount += 1
                        PreviewRow(file, plan)
                    }
                }
                preview = Preview(f, r, rows)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "下見できません: ${e.message}"
            } finally {
                previewing = false
            }
        }
    }

    // ---------- 実行 ----------
    fun startRun() {
        val p = preview ?: return
        cancelRequested = false
        message = null
        scope.launch {
            val files = withContext(Dispatchers.IO) { listAudioFilesRecursive(p.folder) }
            val log = BatchLog(dirs, System.currentTimeMillis())
            var st = RunState(total = files.size, logFolder = dirs.toRelativePath(log.folder) ?: log.folder.path)
            runState = st
            try {
                for (file in files) {
                    if (cancelRequested) {
                        st = st.copy(current = "", finished = true, message = "中断しました(残りは入力に残っています)")
                        break
                    }
                    st = st.copy(current = file.name)
                    runState = st
                    val o = withContext(Dispatchers.IO) { runBatchSong(context, db, dirs, file, p.rules, log) }
                    st = when (o) {
                        BatchOutcome.Registered -> st.copy(done = st.done + 1, registered = st.registered + 1)
                        is BatchOutcome.Skipped -> st.copy(
                            done = st.done + 1,
                            skipped = st.skipped + (o.reason to ((st.skipped[o.reason] ?: 0) + 1))
                        )
                        is BatchOutcome.Stuck -> st.copy(done = st.done + 1, stuck = st.stuck + "${file.name}: ${o.detail}")
                    }
                    runState = st
                }
                if (!st.finished) st = st.copy(current = "", finished = true, message = "終わりました")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                st = st.copy(current = "", finished = true, message = "止まりました: ${e.message}(残りは入力に残っています)")
            }
            runState = st
            preview = null   // 入力の中身が変わったので、下見はやり直し
            // 登録した曲の音量を、裏で測る(AutoLoudness.kt。中断・失敗のときも、登録できた分は測る)
            if (st.registered > 0) AutoLoudness.kick(context)
        }
    }

    // ============================================================
    // 表示
    // ============================================================
    if (browsing) {
        FileBrowser(
            title = "取り込むフォルダを選んでください(入力の中)",
            mode = BrowserMode.Folder,
            volumeRoots = storageVolumeRoots(context),
            startDir = dirs.input,
            contentPadding = contentPadding,
            onCancel = { browsing = false },
            onPickFolder = { f ->
                browsing = false
                if (dirs.isInInput(f)) {
                    folder = f
                    preview = null
                } else {
                    message = "入力フォルダの中から選んでください"
                }
            },
            backEnabled = active
        )
        return
    }

    val p = preview
    // 下見を作ったあとにフォルダかルールを変えたら、その下見は使えない
    val previewValid = p != null && p.folder == folder && p.rules == rules
    val locked = running || previewing   // 実行中・下見中は、ルールを変えられない

    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(AppColors.Black)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("←", { onClose() }, enabled = !locked)
                Text("一括取り込み", color = AppColors.White, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }

        // ---------- ① 対象のフォルダ ----------
        item {
            Column {
                FieldLabel("取り込むフォルダ(下のフォルダも全部)")
                Text(
                    folder.relativeToOrNull(dirs.root)?.path ?: folder.path,
                    color = AppColors.DarkWhite, fontSize = 13.sp
                )
                AppButton("フォルダを選ぶ", { browsing = true }, enabled = !locked)
            }
        }

        // ---------- ② ルール ----------
        item {
            Column {
                // 曲度: ほかのルールと同じ縦並びの丸ボタン。並びは修正画面と同じ 3→0、最後に NULL(例4: NULL も見えるように)
                FieldLabel("曲度")
                for (v in listOf<Int?>(3, 2, 1, 0, null)) {
                    // 説明の文章は SongnessText.kt(修正画面と共通)
                    RadioRow(songnessHead(v), rules.songness == v, detail = songnessDetail(v)) {
                        if (!locked) changeRules(rules.copy(songness = v))
                    }
                }
            }
        }
        item {
            Column {
                FieldLabel("カバーかどうか")
                for (c in BatchCover.values()) {
                    RadioRow(c.label, rules.cover == c) { if (!locked) changeRules(rules.copy(cover = c)) }
                }
            }
        }
        item {
            Column {
                FieldLabel("歌詞の状態")
                RadioRow("不明(未確認)に固定", !rules.lyricsNone) { if (!locked) changeRules(rules.copy(lyricsNone = false)) }
                RadioRow("なし(歌詞が存在しない)に固定", rules.lyricsNone) { if (!locked) changeRules(rules.copy(lyricsNone = true)) }
            }
        }
        item {
            Column {
                FieldLabel("コンテンツ(ファイル名から読めた個数ごと)")
                Text("0個のとき", color = AppColors.DarkWhite, fontSize = 13.sp)
                RadioRow("そのまま登録", rules.zeroContentOk) { if (!locked) changeRules(rules.copy(zeroContentOk = true)) }
                RadioRow("登録せず出力へ", !rules.zeroContentOk) { if (!locked) changeRules(rules.copy(zeroContentOk = false)) }
                RelationLine("1個のとき", rules.oneRelation, !locked) { dialog = BatchDialog.Relation(many = false) }
                RelationLine("2個以上のとき(全部に同じ関係性)", rules.manyRelation, !locked) {
                    dialog = BatchDialog.Relation(many = true)
                }
            }
        }
        item {
            Column {
                FieldLabel("■が無く、タグにアーティストも無いとき")
                for (n in BatchNoAuthor.values()) {
                    RadioRow(n.label, rules.noAuthor == n) { if (!locked) changeRules(rules.copy(noAuthor = n)) }
                }
            }
        }
        item {
            Column {
                FieldLabel("追加の作者(全部の曲に付ける)")
                if (rules.extraAuthors.isEmpty()) {
                    Text("なし", color = AppColors.DarkWhite, fontSize = 13.sp)
                }
                for (e in rules.extraAuthors) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${e.label}(${e.role})",
                            color = AppColors.White,
                            modifier = Modifier.weight(1f).padding(top = 8.dp)
                        )
                        AppButton("外す", {
                            changeRules(rules.copy(extraAuthors = rules.extraAuthors - e))
                        }, enabled = !locked, red = true, compact = true)
                    }
                }
                // 名前を書いて🔍(修正画面の作者行と同じ並べ方。AuthorSearch.kt の searchArtistCandidates)
                SearchLine(authorQuery, { authorQuery = it; authorNote = null }, enabled = !locked) {
                    if (normalizeName(authorQuery) == normalizeName(UNKNOWN_ARTIST_NAME)) {
                        authorNote = "「不明」は追加の作者にできません"
                        return@SearchLine
                    }
                    val q = authorQuery
                    scope.launch {
                        val found = withContext(Dispatchers.IO) {
                            searchArtistCandidates(db, q, emptyList())
                                .filter { it.artistId != UNKNOWN_ARTIST_ID }   // 「不明」は追加の作者にしない
                                .take(CANDIDATE_LIMIT)
                        }
                        if (found.isEmpty()) {
                            authorNote = "見つかりませんでした(一括取り込みでは新しい作者は作れません。修正画面で作ってから選んでください)"
                        } else {
                            authorNote = null
                            dialog = BatchDialog.AuthorCandidates(found)
                        }
                    }
                }
                authorNote?.let { Text(it, color = AppColors.DarkWhite, fontSize = 12.sp) }
            }
        }
        item {
            Column {
                FieldLabel("追加のコンテンツ(全部の曲に付ける)")
                Text(
                    "上の「個数ごと」は、ファイル名から読めたコンテンツだけを数えます。\n" +
                        "ファイル名にも同じコンテンツがあれば、ここで選んだ関係性になります。",
                    color = AppColors.DarkWhite,
                    fontSize = 12.sp
                )
                if (rules.extraContents.isEmpty()) {
                    Text("なし", color = AppColors.DarkWhite, fontSize = 13.sp)
                }
                for (e in rules.extraContents) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${e.label}[${e.relation}]",
                            color = AppColors.White,
                            modifier = Modifier.weight(1f).padding(top = 8.dp)
                        )
                        AppButton("外す", {
                            changeRules(rules.copy(extraContents = rules.extraContents - e))
                        }, enabled = !locked, red = true, compact = true)
                    }
                }
                // 名前を書いて🔍(修正画面のコンテンツ行と同じ並べ方。全コンテンツの索引から名前の近いもの)
                SearchLine(contentQuery, { contentQuery = it; contentNote = null }, enabled = !locked) {
                    val q = contentQuery
                    scope.launch {
                        val found = withContext(Dispatchers.IO) {
                            rankContentCandidates(q, emptyList(), loadContentIndex(db)).take(CANDIDATE_LIMIT)
                        }
                        if (found.isEmpty()) {
                            contentNote = "見つかりませんでした(一括取り込みでは新しいコンテンツは作れません。修正画面で作ってから選んでください)"
                        } else {
                            contentNote = null
                            dialog = BatchDialog.ContentCandidates(found)
                        }
                    }
                }
                contentNote?.let { Text(it, color = AppColors.DarkWhite, fontSize = 12.sp) }
            }
        }

        // ---------- ③ 下見 と ④ 実行 ----------
        item {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AppButton(if (previewing) "下見中… $previewCount" else "下見", { startPreview() }, enabled = !locked)
                    AppButton("実行", { startRun() }, enabled = !locked && previewValid)
                }
                message?.let { Text(it, color = AppColors.White, modifier = Modifier.padding(top = 8.dp)) }
            }
        }

        // 実行中・実行後
        runState?.let { st ->
            item {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (st.finished) (st.message ?: "終わりました") else "実行中… ${st.done} / ${st.total}",
                        color = AppColors.White
                    )
                    if (!st.finished && st.current.isNotEmpty()) {
                        Text(st.current, color = AppColors.DarkWhite, fontSize = 13.sp)
                    }
                    Text("登録した: ${st.registered}曲", color = AppColors.White)
                    for ((reason, n) in st.skipped) {
                        Text("出力へ(${reason.folder}): ${n}曲", color = AppColors.White)
                    }
                    if (st.stuck.isNotEmpty()) {
                        Text("入力に残った: ${st.stuck.size}曲", color = AppColors.White)
                        // ファイル名はコピーできる(ファイル管理アプリで探すため)。「・」はコピーしない
                        for (s in st.stuck) {
                            Row {
                                Text("・", color = AppColors.DarkWhite, fontSize = 13.sp)
                                CopyableText(s, color = AppColors.DarkWhite, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    // 記録の場所はコピーできる。「記録: 」はコピーしない
                    Row {
                        Text("記録: ", color = AppColors.DarkWhite, fontSize = 12.sp)
                        CopyableText("${st.logFolder}/記録.txt", color = AppColors.DarkWhite, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    }
                    if (!st.finished) {
                        AppButton(
                            if (cancelRequested) "この曲が終わったら止めます" else "中断",
                            { cancelRequested = true },
                            enabled = !cancelRequested,
                            red = true
                        )
                    }
                }
            }
        }

        // 下見の結果
        if (p != null && runState == null) {
            val regs = p.rows.count { it.plan is BatchPlan.Register }
            val skips = p.rows.mapNotNull { (it.plan as? BatchPlan.Skip)?.reason }.groupingBy { it }.eachCount()
            item {
                Column(Modifier.padding(top = 8.dp)) {
                    if (!previewValid) {
                        Text("フォルダかルールが変わりました。もう一度[下見]してください。", color = AppColors.White)
                    }
                    Text("全部で ${p.rows.size}曲 / 登録する: ${regs}曲", color = AppColors.White)
                    for ((reason, n) in skips) Text("出力へ(${reason.folder}): ${n}曲", color = AppColors.White)
                }
            }
            items(p.rows, key = { it.file.absolutePath }) { row ->
                val rel = row.file.relativeToOrNull(p.folder)?.path ?: row.file.name
                val text = when (val plan = row.plan) {
                    is BatchPlan.Register -> "→ 登録: " + plan.summary
                    is BatchPlan.Skip -> "→ 出力へ(${plan.reason.folder}): ${plan.detail}"
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    CopyableText(rel, color = AppColors.White, fontSize = 13.sp)   // ファイル名はコピーできる
                    Text(text, color = AppColors.DarkWhite, fontSize = 12.sp)
                }
            }
        }
    }

    // ---------- ダイアログ ----------
    when (val d = dialog) {
        null -> {}
        is BatchDialog.Relation -> PickDialog(
            title = if (d.many) "2個以上のときの関係性" else "1個のときの関係性",
            options = listOf<String?>(null) + relationChoices,
            label = { it ?: "登録せず出力へ" },
            onPick = { v ->
                changeRules(if (d.many) rules.copy(manyRelation = v) else rules.copy(oneRelation = v))
                dialog = null
            },
            onAdd = { text ->
                addNewChoice(CHOICE_KEY_RELATION, text)?.let { v ->
                    changeRules(if (d.many) rules.copy(manyRelation = v) else rules.copy(oneRelation = v))
                    dialog = null
                }
            },
            onCancel = { dialog = null }
        )
        // 🔍の候補(修正画面と同じダイアログ。1つだけ選ぶ。新規作成さんは出さない)。決定のあと、役割・関係性を選ぶ
        is BatchDialog.AuthorCandidates -> AuthorSearchDialog(
            candidates = d.list,
            initialIds = emptySet(),
            initialNew = false,
            onConfirm = { _, picked ->
                dialog = picked.firstOrNull()?.let { BatchDialog.Role(it) }
                if (picked.isNotEmpty()) authorQuery = ""
            },
            onDismiss = { dialog = null },
            multi = false,
            allowNew = false
        )
        is BatchDialog.ContentCandidates -> AuthorSearchDialog(
            candidates = d.list,
            initialIds = emptySet(),
            initialNew = false,
            onConfirm = { _, picked ->
                dialog = picked.firstOrNull()?.let { BatchDialog.ContentRelation(it) }
                if (picked.isNotEmpty()) contentQuery = ""
            },
            onDismiss = { dialog = null },
            title = "コンテンツの候補",
            multi = false,
            allowNew = false
        )
        is BatchDialog.ContentRelation -> {
            fun pick(relation: String) {
                val e = BatchExtraContent(d.candidate.artistId, d.candidate.names.firstOrNull() ?: "", relation)
                if (e !in rules.extraContents) changeRules(rules.copy(extraContents = rules.extraContents + e))
                dialog = null
            }
            PickDialog(
                title = "「${d.candidate.names.firstOrNull() ?: ""}」の関係性",
                options = relationChoices,
                label = { it },
                onPick = { pick(it) },
                onAdd = { text -> addNewChoice(CHOICE_KEY_RELATION, text)?.let { pick(it) } },
                onCancel = { dialog = null }
            )
        }
        is BatchDialog.Role -> PickDialog(
            title = "「${d.candidate.names.firstOrNull() ?: ""}」の役割",
            options = roleChoices,
            label = { it },
            onPick = { role ->
                val e = BatchExtraAuthor(d.candidate.artistId, d.candidate.names.firstOrNull() ?: "", role)
                if (e !in rules.extraAuthors) changeRules(rules.copy(extraAuthors = rules.extraAuthors + e))
                dialog = null
            },
            onAdd = { text ->
                addNewChoice(CHOICE_KEY_ROLE, text)?.let { role ->
                    val e = BatchExtraAuthor(d.candidate.artistId, d.candidate.names.firstOrNull() ?: "", role)
                    if (e !in rules.extraAuthors) changeRules(rules.copy(extraAuthors = rules.extraAuthors + e))
                    dialog = null
                }
            },
            onCancel = { dialog = null }
        )
    }

    // 開いたときに見つかった、置き場の DB にない曲
    orphans?.let { scan ->
        AlertDialog(
            onDismissRequest = { orphans = null },
            containerColor = AppColors.Black,
            title = { Text("DBにない曲があります", color = AppColors.White) },
            text = {
                Text(
                    "置き場に、DBにない曲が ${scan.orphans.size}個 あります" +
                        (if (scan.temps.isNotEmpty()) "(途中のファイル ${scan.temps.size}個も)" else "") + "。\n" +
                        "前の取り込みが途中で止まったのかもしれません。入力へ戻してから始めますか?\n" +
                        "(バックアップを戻す予定などで、そのままにしたいときは[そのまま])",
                    color = AppColors.White
                )
            },
            confirmButton = {
                AppButton("戻す", {
                    orphans = null
                    scope.launch {
                        message = try {
                            val r = withContext(Dispatchers.IO) { releaseOrphans(db, dirs) }
                            "入力へ戻しました: ${r.released}曲" + (if (r.failed > 0) " / 戻せなかった: ${r.failed}曲" else "")
                        } catch (e: Exception) {
                            "戻せませんでした: ${e.message}"
                        }
                    }
                })
            },
            dismissButton = { AppButton("そのまま", { orphans = null }) }
        )
    }
}

/** コンテンツの個数ごとの関係性の1行。押すと選ぶダイアログ */
@Composable
private fun RelationLine(title: String, relation: String?, enabled: Boolean, onClick: () -> Unit) {
    Text(title, color = AppColors.DarkWhite, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            relation?.let { "関係性「$it」で登録" } ?: "登録せず出力へ",
            color = AppColors.White,
            modifier = Modifier.weight(1f).padding(top = 8.dp)
        )
        AppButton("変える", onClick, enabled = enabled, compact = true)
    }
}

/**
 * 一覧から1つ選ぶダイアログ。
 * onAdd を渡すと、下に入力欄と[追加して選ぶ]が出る(一覧に無い関係性・役割を、その場で足して選ぶ)
 */
@Composable
private fun <T> PickDialog(
    title: String,
    options: List<T>,
    label: (T) -> String,
    onPick: (T) -> Unit,
    onCancel: () -> Unit,
    onAdd: ((String) -> Unit)? = null
) {
    var newText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = AppColors.Black,
        title = { Text(title, color = AppColors.White) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                if (onAdd != null) {
                    // 入力欄は一覧の上に置く(一覧が長くても、スクロールせずに使えるように)
                    Text("一覧に無いものを足す", color = AppColors.DarkWhite, fontSize = 12.sp)
                    EditTextField(value = newText, onValueChange = { newText = it }, severity = null)
                    AppButton("追加して選ぶ", { onAdd(newText) }, enabled = !isBlankName(newText), compact = true)
                }
                for (o in options) {
                    Text(
                        label(o),
                        color = AppColors.White,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(o) }.padding(vertical = 10.dp)
                    )
                }
            }
        },
        confirmButton = { AppButton("キャンセル", onCancel) }
    )
}

/**
 * 名前の欄と🔍(修正画面・情報追加モードの作者行・コンテンツ行と同じ形。SongEditAuthors.kt の LinkRowView)。
 * 欄はダイアログの中ではなく画面に置く。🔍を押すと onSearch(候補は AuthorSearchDialog で出す)。
 * 空欄のまま🔍も押せる(修正画面と同じ。作者なら、空欄名義の作者が先に出る)
 */
@Composable
private fun SearchLine(value: String, onChange: (String) -> Unit, enabled: Boolean, onSearch: () -> Unit) {
    Row(
        Modifier.padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EditTextField(value = value, onValueChange = onChange, severity = null, modifier = Modifier.weight(1f))
        AppButtonFrame(onSearch, Modifier, enabled = enabled, red = false, compact = true) {
            Icon(Icons.Default.Search, contentDescription = "候補を探す", tint = AppColors.White)
        }
    }
}
