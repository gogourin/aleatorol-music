package com.example.aleatorolmusic
/*
ライブラリモードの画面(前提書の L1。仕様は docs/ライブラリモード仕様.txt)。
保存した再生バッグ(play_bag。PlayBag.kt)の一覧と、1つの再生バッグの編集画面を、この1ファイルで出す。

画面は2つ:
  一覧     左上に[新しいバッグ]、右上に[並べ替え](並べ替え中は右上が[完了])と、再生バッグを開発者が決めた順(sortOrder)に並べたもの。
           青いバッグ = 検査して正当(checked = true)。右に[A][B](押すと、式を1行化して A・B に複製)
           赤いバッグ = 未検査かエラー。[A][B]は出さない
           並べ替えモードでは、[A][B]の場所に[↑][↓]が出る。直前に動かしたもの以外は少し暗くする
  編集画面 [←][複製][削除] / 名前 / 式 / エラーや評価の結果 / [評価][保存]

モードを移っても、この画面は組み立てたまま残る(MusicPlayerScreen.kt の HiddenWhen)。
だから、編集途中の名前・式・結果の表示は、ここの remember の中に残る。
active = いま見えているか(隠れている間は、戻るボタンに反応しない)。
*/
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 編集画面で出しているダイアログ */
private enum class LibraryDialog {
    None,
    /** [←]で変更があるとき: とりあえず保存 / 変更を破棄 / キャンセル */
    Back,
    /** [複製]で変更があるとき: [←]と同じ3択のあと、複製する */
    DuplicateFirst,
    /** [保存]: とりあえず保存 / 評価して保存 / キャンセル */
    Save,
    /** [削除]の確認 */
    Delete
}

/** 並べ替えモードで、直前に動かしたもの以外を暗くするときの不透明度 */
private const val DIM_ALPHA = 0.4f

@Composable
fun LibraryScreen(contentPadding: PaddingValues = PaddingValues(0.dp), active: Boolean = true) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val dao = remember { db.playBagDao() }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // ---------- 一覧の状態 ----------
    // 保存した再生バッグ(DB が変わるたびに新しい一覧が来る)
    val bags by remember { dao.observeAll() }.collectAsState(initial = emptyList())
    // いまの A・B(押し込みの見た目に使う)
    val mainBags by remember { MainBagsStore.state(context) }.collectAsState()
    var reorderMode by remember { mutableStateOf(false) }   // 並べ替えモード中か
    var lastMovedId by remember { mutableStateOf<Long?>(null) } // 並べ替えで直前に動かしたバッグ

    // ---------- 編集画面の状態 ----------
    var editing by remember { mutableStateOf(false) }        // 編集画面を開いているか
    var editId by remember { mutableStateOf<Long?>(null) }   // 開いているバッグの id(新しいバッグでまだ保存していなければ null)
    var savedName by remember { mutableStateOf("") }         // 最後に保存した名前(変更があるかの判定用)
    var savedExpr by remember { mutableStateOf("") }         // 最後に保存した式
    var savedChecked by remember { mutableStateOf(false) }   // 最後に保存したときの色(true = 青)
    var name by remember { mutableStateOf("") }              // 名前の欄
    var expr by remember { mutableStateOf("") }              // 式の欄
    var resultText by remember { mutableStateOf<String?>(null) } // エラーや評価の結果
    var resultIsError by remember { mutableStateOf(false) }      // 結果がエラーか(欄の枠を赤くする)
    var working by remember { mutableStateOf(false) }        // 評価中・保存中
    var dialog by remember { mutableStateOf(LibraryDialog.None) }

    /** 名前か式が、最後に保存した内容と違うか */
    val changed = name != savedName || expr != savedExpr

    // ---------- 編集画面を開く・閉じる ----------

    /** 編集画面を開く。bag が null なら新しいバッグ(まだ DB には作らない。最初の保存で作る) */
    fun openEditor(bag: PlayBag?) {
        focusManager.clearFocus()
        editId = bag?.id
        savedName = bag?.name ?: ""
        savedExpr = bag?.expression ?: ""
        savedChecked = bag?.checked ?: false
        name = savedName
        expr = savedExpr
        resultText = null
        resultIsError = false
        dialog = LibraryDialog.None
        editing = true
    }

    fun closeEditor() {
        focusManager.clearFocus()
        editing = false
        dialog = LibraryDialog.None
        editId = null
    }

    // ---------- 保存 ----------

    /** 正規表現が時間内に終わらなかったときの文 */
    fun slowRegexText(): String =
        "正規表現に時間がかかりすぎます(全部の曲で試して、合計${regexLimitText(BagRegexLimit.SAVE_MS)}を超えました)。" +
            "書き方を変えてください(例: (a+)+ のような、繰り返しの中の繰り返しを避ける)。"

    /**
     * [評価して保存]のときの検査。正当なら true(青)。結果の文(resultText)も書く。
     * 構文・型の検査に加えて、正規表現があれば、全部の曲で試して時間内(BagRegexLimit.SAVE_MS)に終わるかを見る
     * (BagEvaluator.checkRegexTime。docs/検索言語仕様.txt 第5.3節。開発者の決定 2026-12-14)
     */
    suspend fun checkForBlue(exprNow: String): Boolean {
        val r = bagCheck(exprNow)
        val e = r.error
        val plan = r.plan
        if (e != null || plan == null) {
            resultText = if (e != null) "[エラー ${e.code}] ${e.display()}" else "検査に失敗しました。"
            resultIsError = true
            return false
        }
        val slow = withContext(Dispatchers.IO) {
            try {
                BagEvaluator(RoomBagSource(db.bagDao()), regexLimitMs = BagRegexLimit.SAVE_MS).checkRegexTime(plan)
                null
            } catch (t: BagRegexTimeoutException) {
                t
            }
        }
        if (slow != null) {
            resultText = slowRegexText() + "赤いバッグとして保存しました。"
            resultIsError = true
            return false
        }
        resultText = "正当です。青いバッグとして保存しました。"
        resultIsError = false
        return true
    }


    /**
     * いまの名前と式を保存する。
     * @param checkFirst true = [評価して保存](検査して、正当なら青)/ false = [とりあえず保存]
     * @param after      保存が終わったあとにすること(保存したバッグの id を受け取る)
     */
    fun save(checkFirst: Boolean, after: (Long) -> Unit = {}) {
        focusManager.clearFocus()
        dialog = LibraryDialog.None
        val nameNow = name
        val exprNow = expr
        val wasChanged = changed
        // [とりあえず保存]: 式が変わっていなければ(名前だけの変更なら)、色はそのまま。式が変わったら赤
        val keepColor = if (exprNow == savedExpr && editId != null) savedChecked else false
        working = true
        if (checkFirst) {
            resultText = "検査中…"
            resultIsError = false
        }
        scope.launch {
            try {
                // 色を決める([評価して保存]: 検査して、正当で、正規表現が時間内に終わるなら青)
                val checkedNow = if (checkFirst) checkForBlue(exprNow) else keepColor
                val id = withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val old = editId?.let { dao.get(it) }
                    if (old == null) {
                        // 新しいバッグ: 一番下に作る
                        dao.insert(
                            PlayBag(
                                name = nameNow, expression = exprNow,
                                sortOrder = dao.maxSortOrder() + 1, checked = checkedNow,
                                langVersion = BAG_LANG_VERSION, createdAt = now, updatedAt = now
                            )
                        )
                    } else {
                        dao.update(
                            old.copy(
                                name = nameNow, expression = exprNow, checked = checkedNow,
                                langVersion = BAG_LANG_VERSION, updatedAt = now
                            )
                        )
                        old.id
                    }
                }
                // 変更ありで保存したら、このバッグの[A][B]の押し込みは外れる
                if (wasChanged) MainBagsStore.onBagSaved(context, id)
                editId = id
                savedName = nameNow
                savedExpr = exprNow
                savedChecked = checkedNow
                if (!checkFirst) {
                    resultText = "保存しました(検査はしていません)。"
                    resultIsError = false
                }
                after(id)
            } catch (e: Exception) {
                resultText = "保存に失敗しました: ${e.message}"
                resultIsError = true
            } finally {
                working = false
            }
        }
    }

    /** [保存]を押した。変更が無く、青いバッグ(か保存前の空のバッグ)なら何もしない */
    fun requestSave() {
        if (!changed && (savedChecked || editId == null)) {
            resultText = "変更はありません。"
            resultIsError = false
            return
        }
        dialog = LibraryDialog.Save
    }

    /** [←]を押した(戻るボタンも同じ)。変更が無ければすぐ一覧へ */
    fun requestBack() {
        if (changed) dialog = LibraryDialog.Back else closeEditor()
    }

    // ---------- 評価・削除・複製 ----------

    /** [評価]: 検査して、正当なら評価して曲数と時間を出す。保存はしない */
    fun runEvaluate() {
        focusManager.clearFocus()
        val r = bagCheck(expr)
        val e = r.error
        val plan = r.plan
        if (e != null || plan == null) {
            resultText = if (e != null) "[エラー ${e.code}] ${e.display()}" else "検査に失敗しました。"
            resultIsError = true
            return
        }
        working = true
        resultText = "評価中…"
        resultIsError = false
        scope.launch {
            try {
                val (count, millis) = withContext(Dispatchers.IO) {
                    // 保存のときと同じ厳しめの上限で、まず正規表現を全部の曲で試す(時間切れなら下の catch)。
                    // ここで通れば、[評価して保存]でも青になる
                    val ev = BagEvaluator(RoomBagSource(db.bagDao()), regexLimitMs = BagRegexLimit.SAVE_MS)
                    ev.checkRegexTime(plan)
                    val t0 = System.nanoTime()
                    val r = ev.evaluate(plan)
                    r.ids.size to (System.nanoTime() - t0) / 1_000_000
                }
                resultText = "正当です。${count}曲(${millis}ミリ秒)。" +
                    (if (savedChecked && !changed) "" else "\n青くするには[保存]→[評価して保存]。")
            } catch (ex: BagRegexTimeoutException) {
                resultText = slowRegexText() + "このままでは青いバッグにできません。"
                resultIsError = true
            } catch (ex: Exception) {
                resultText = "評価に失敗しました: ${ex.message}"
                resultIsError = true
            } finally {
                working = false
            }
        }
    }

    /** [削除]の確認のあと: 消して一覧へ戻る(保存前の新しいバッグなら、閉じるだけ) */
    fun deleteNow() {
        val id = editId
        closeEditor()
        if (id != null) scope.launch { withContext(Dispatchers.IO) { dao.delete(id) } }
    }

    /** 保存済みのバッグ id を、元のすぐ下に「名前 のコピー」として複製し、その編集画面を開く */
    fun duplicate(id: Long) {
        working = true
        scope.launch {
            try {
                val copy = withContext(Dispatchers.IO) {
                    db.withTransaction<PlayBag?> {
                        val b = dao.get(id) ?: return@withTransaction null
                        val now = System.currentTimeMillis()
                        dao.shiftDownBelow(b.sortOrder)
                        val c = b.copy(
                            id = 0, name = b.name + " のコピー", sortOrder = b.sortOrder + 1,
                            createdAt = now, updatedAt = now
                        )
                        c.copy(id = dao.insert(c))
                    }
                }
                if (copy != null) openEditor(copy)
            } finally {
                working = false
            }
        }
    }

    /** [複製]を押した。変更があれば、まず3択 */
    fun requestDuplicate() {
        val id = editId
        when {
            changed -> dialog = LibraryDialog.DuplicateFirst
            id != null -> duplicate(id)
            else -> {}  // 保存前の空のバッグ: 複製するものが無い
        }
    }

    // ---------- 並べ替え ----------

    /** bag を1つ上(delta = -1)か下(+1)へ動かす。全部の sortOrder を 0,1,2… に振り直して書く */
    fun move(bag: PlayBag, delta: Int) {
        lastMovedId = bag.id
        scope.launch {
            withContext(Dispatchers.IO) {
                db.withTransaction<Unit> {
                    val list = dao.all().toMutableList()
                    val from = list.indexOfFirst { it.id == bag.id }
                    val to = from + delta
                    if (from < 0 || to !in list.indices) return@withTransaction
                    list.add(to, list.removeAt(from))
                    list.forEachIndexed { i, b -> if (b.sortOrder != i.toLong()) dao.setSortOrder(b.id, i.toLong()) }
                }
            }
        }
    }

    // ---------- 戻るボタン ----------
    BackHandler(enabled = active && editing) { requestBack() }
    BackHandler(enabled = active && !editing && reorderMode) { reorderMode = false; lastMovedId = null }

    // ============================================================
    // 画面
    // ============================================================
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!editing) {
            // ---------- 一覧 ----------
            // 左上に[新しいバッグ]、右上に[並べ替え]。並べ替えモード中は、右上の同じ場所が[完了]になる
            // (左の[新しいバッグ]は、並べ替え中は出さない)
            Row(Modifier.fillMaxWidth()) {
                if (!reorderMode) AppButton("新しいバッグ", { openEditor(null) })
                Spacer(Modifier.weight(1f))   // 間を空けて、右のボタンを右端へ寄せる
                if (reorderMode) {
                    AppButton("完了", { reorderMode = false; lastMovedId = null })
                } else {
                    AppButton("並べ替え", { reorderMode = true; lastMovedId = null }, enabled = bags.size >= 2)
                }
            }
            if (bags.isEmpty()) {
                Text("まだ再生バッグがありません。[新しいバッグ]から作れます。", color = AppColors.DarkWhite, fontSize = 13.sp)
            }
            bags.forEachIndexed { index, bag ->
                // 並べ替えモードで、直前に動かしたもの以外は暗くする(まだ何も動かしていなければ暗くしない)
                val dim = reorderMode && lastMovedId != null && lastMovedId != bag.id
                BagRow(
                    bag = bag,
                    modifier = Modifier.alpha(if (dim) DIM_ALPHA else 1f),
                    onOpen = if (reorderMode) null else ({ openEditor(bag) })
                ) {
                    when {
                        reorderMode -> {
                            SmallSquareButton("↑", pressed = false, enabled = index > 0) { move(bag, -1) }
                            SmallSquareButton("↓", pressed = false, enabled = index < bags.lastIndex) { move(bag, +1) }
                        }
                        bag.checked -> {
                            for (slot in MainSlot.values()) {
                                SmallSquareButton(slot.label, pressed = mainBags.isPressed(slot, bag)) {
                                    MainBagsStore.copyFrom(context, slot, bag)
                                }
                            }
                        }
                        else -> {}
                    }
                }
            }
        } else {
            // ---------- 編集画面 ----------
            // 上の段: [←]は左、[複製]は真ん中、[削除]は右
            Box(Modifier.fillMaxWidth()) {
                AppButton("←", { requestBack() }, Modifier.align(Alignment.CenterStart), enabled = !working)
                AppButton(
                    "複製", { requestDuplicate() }, Modifier.align(Alignment.Center),
                    enabled = !working && (editId != null || changed)
                )
                AppButton(
                    "削除", { dialog = LibraryDialog.Delete }, Modifier.align(Alignment.CenterEnd),
                    enabled = !working, red = true
                )
            }
            Text("名前", color = AppColors.DarkWhite, fontSize = 13.sp)
            EditTextField(value = name, onValueChange = { name = it }, severity = null)
            Text("式", color = AppColors.DarkWhite, fontSize = 13.sp)
            EditTextField(
                value = expr,
                onValueChange = { expr = it; resultText = null; resultIsError = false },
                severity = if (resultIsError) Severity.Notice else null,
                modifier = Modifier.heightIn(min = 160.dp),
                singleLine = false
            )
            // エラーや評価の結果が返ってくる場所
            // コピーできる文字(長押しで選んで、コピー。CopyableText.kt)。エラーの文を人に見せる・メモするため
            resultText?.let { CopyableText(it, color = AppColors.White) }
            // [評価]は左、[保存]は右詰め
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AppButton(if (working) "処理中…" else "評価", { runEvaluate() }, enabled = !working)
                AppButton("保存", { requestSave() }, enabled = !working)
            }
            // 画面下の再生ボタンと重ならないための空白
            Spacer(Modifier.height(48.dp))
        }
    }

    // ---------- ダイアログ ----------
    when (dialog) {
        LibraryDialog.None -> {}
        LibraryDialog.Back, LibraryDialog.DuplicateFirst -> {
            val forDuplicate = dialog == LibraryDialog.DuplicateFirst
            ThreeChoiceDialog(
                title = if (forDuplicate) "複製の前に" else "変更があります",
                texts = listOf(if (forDuplicate) "変更が保存されていません。保存してから複製しますか?" else "変更が保存されていません。"),
                first = "とりあえず保存" to {
                    save(checkFirst = false) { id -> if (forDuplicate) duplicate(id) else closeEditor() }
                },
                second = "変更を破棄" to {
                    dialog = LibraryDialog.None
                    val id = editId
                    if (forDuplicate && id != null) {
                        duplicate(id)    // 保存済みの内容を複製する(編集画面は複製に切り替わる)
                    } else {
                        closeEditor()
                    }
                },
                secondRed = true,
                onCancel = { dialog = LibraryDialog.None }
            )
        }
        LibraryDialog.Save -> ThreeChoiceDialog(
            title = "保存",
            texts = listOf(
                "[とりあえず保存] は検査しません(式が変わっていれば赤いバッグになります)。",
                "[評価して保存] は検査して、正当なら青いバッグになります。"
            ),
            first = "とりあえず保存" to { save(checkFirst = false) },
            second = "評価して保存" to { save(checkFirst = true) },
            secondRed = false,
            onCancel = { dialog = LibraryDialog.None }
        )
        LibraryDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = LibraryDialog.None },
            containerColor = AppColors.Black,
            title = { Text("削除", color = AppColors.White) },
            text = {
                Text(
                    "「${name.ifEmpty { "(無題)" }}」を消します。元に戻せません。",
                    color = AppColors.White
                )
            },
            confirmButton = { AppButton("削除", { deleteNow() }, red = true) },
            dismissButton = { AppButton("キャンセル", { dialog = LibraryDialog.None }) }
        )
    }
}

/**
 * 一覧の再生バッグ1つ。左に名前と1行化した本文、右に buttons([A][B] か [↑][↓])。
 * 青いバッグは青い枠、赤いバッグは赤い枠。onOpen が null なら、押しても何もしない(並べ替え中)。
 */
@Composable
private fun BagRow(
    bag: PlayBag,
    modifier: Modifier,
    onOpen: (() -> Unit)?,
    buttons: @Composable () -> Unit
) {
    val line = if (bag.checked) AppColors.Blue else AppColors.Red
    val fill = lerp(AppColors.Black, if (bag.checked) AppColors.DarkBlue else AppColors.Red, 0.35f)
    val shape = RoundedCornerShape(6.dp)
    // 1行化は式が変わったときだけやり直す
    val oneLine = remember(bag.expression) { bagOneLine(bag.expression) }
    Row(
        modifier
            .fillMaxWidth()
            .border(2.dp, line, shape)
            .background(fill, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            Modifier
                .weight(1f)
                .then(if (onOpen != null) Modifier.clickable { onOpen() } else Modifier)
        ) {
            Text(
                bag.name.ifEmpty { "(無題)" },
                color = AppColors.White,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                oneLine.ifEmpty { "(式が空です)" },
                color = AppColors.DarkWhite,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        buttons()
    }
}

/**
 * 小さい四角のボタン([A][B][↑][↓])。
 * pressed = 押し込まれっぱなしの見た目(青く塗りつぶす)。そうでなければ、枠だけ。
 */
@Composable
private fun SmallSquareButton(
    label: String,
    pressed: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(4.dp)
    val line = if (enabled) AppColors.Blue else AppColors.DarkWhite
    Box(
        Modifier
            .size(40.dp)
            .background(if (pressed) AppColors.Blue else AppColors.Black, shape)
            .border(2.dp, line, shape)
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> AppColors.DarkWhite
                pressed -> AppColors.PureBlack
                else -> AppColors.White
            },
            fontSize = 16.sp
        )
    }
}

/** ボタン3つのダイアログ(1つ目 / 2つ目 / キャンセル)。texts は説明の段落(段落のあいだを少しあける) */
@Composable
private fun ThreeChoiceDialog(
    title: String,
    texts: List<String>,
    first: Pair<String, () -> Unit>,
    second: Pair<String, () -> Unit>,
    secondRed: Boolean,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = AppColors.Black,
        title = { Text(title, color = AppColors.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                texts.forEach { Text(it, color = AppColors.White) }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
                AppButton(first.first, first.second)
                AppButton(second.first, second.second, red = secondRed)
                AppButton("キャンセル", onCancel)
            }
        }
    )
}
