package com.example.aleatorolmusic
/*
検索モードの画面(前提書 Q1。docs/検索モード仕様.txt)。MusicPlayerScreen.kt の SearchModeContent から呼ぶ。

上の段: 〔検索の種類の切り替え〕〔入力欄〕〔🔍〕〔並べ順〕
  検索の種類(左のボタンを押すたびに 普通 → コンテンツ → 作者 → 普通…):
    普通(♪)       … 曲名・別名・表示作者・作者・コンテンツで探す(TextSearch.kt)+ 再生バッグ語として読めたら、その曲も足す
    コンテンツ(📁) … まだ作っていない(searchByContent)
    作者(人)       … まだ作っていない(searchByAuthor)
  並べ順 … 再生バッグ語で足した曲だけに使う(普通の検索で当たった曲は、決まった優先順位で並ぶ)

普通の検索の流れ(🔍 またはキーボードの検索キー):
  1. 普通の検索で当たった曲を、優先順位どおりに並べて、すぐ出す(1ページ10曲)
  2. ページ数に「計算中…」と出しながら、入力を再生バッグ語として読んでみる
     読めなければ(構文エラーなど)黙って飛ばす。読めたら評価して、1 に無い曲を並べ順どおりに後ろへ足す
  3. 「計算中…」を消して、ページ数を出す

一覧の1行: カードの左の鉛筆 = 修正画面 / カードの右の ▶ = 検索からの再生(流れている曲なら ⏸ = 一時停止)/
            カード = 曲の情報のカード(InfoCard.kt。通常モードの曲名と同じもの。中身はまだ作っていない)。カードの色は「青い再生バッグ」と同じ(LibraryScreen.kt の BagRow)
検索からの再生は、シャッフル再生とは別のプレイヤー(PlaybackService.kt)。画面下の3つのボタンでは動かない。
状態は、この関数が全部持つ(他のモードへ移っても、組み立てたまま残るので、検索結果は消えない)。
*/
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 1ページの曲数 */
private const val SEARCH_PAGE_SIZE = 10

/** 入力欄の高さの目安(上の段のアイコンを、入力欄の高さの真ん中に置くのに使う) */
private val FIELD_HEIGHT = 46.dp
/** 入力欄の上の余白(ここまで上のアイコンの当たり判定に含める。メニューの1段目には被らない) */
private val FIELD_TOP_GAP = 8.dp
/** 上の段のアイコンの当たり判定を、下の「検索の種類」の文字の真ん中あたりで止めるための余白 */
private val ICON_HIT_BOTTOM_CUT = 12.dp
/** 上の段のアイコン(検索の種類・🔍)の当たり判定の幅 */
private val TOP_ICON_WIDTH = 52.dp

/** 曲のカードの色(「青い再生バッグ」と同じ。LibraryScreen.kt の BagRow) */
private val CardFill = lerp(AppColors.Black, AppColors.DarkBlue, 0.35f)
private val CardLine = AppColors.Blue

/** 並べ順を覚えておく場所(SharedPreferences) */
private const val SEARCH_PREFS = "aleatorol_search"
private const val KEY_SORT = "sortKey"
private const val KEY_ASC = "sortAscending"

/** 検索の種類(左のボタン)。押すたびに、この順に変わる */
private enum class SearchKind(val icon: ImageVector, val label: String) {
    NORMAL(Icons.Default.MusicNote, "普通の検索"),
    CONTENT(Icons.Default.Folder, "コンテンツから探す"),
    AUTHOR(Icons.Default.Person, "作者検索");

    fun next(): SearchKind = values()[(ordinal + 1) % values().size]
}

/** 一覧の1行分。普通の検索で当たった曲か、再生バッグ語で足した曲 */
private sealed class SearchRow(val songId: Long) {
    class Hit(val hit: TextHit) : SearchRow(hit.songId)
    class Bag(val song: BagSong) : SearchRow(song.id)
}

// ---------- まだ作っていない検索(開発者の決定: コンテンツは後で、作者は先延ばし) ----------

/** コンテンツから探す。まだ作っていない(画面に出す文を返す) */
private fun searchByContent(x: String): String = "コンテンツから探す機能は、まだ作っていません"

/** 作者検索。まだ作っていない(画面に出す文を返す) */
private fun searchByAuthor(x: String): String = "作者検索は、まだ作っていません"

// ---------- 並べ順の保存 ----------

private fun loadSort(context: Context): Pair<SearchSortKey, Boolean> {
    val p = context.getSharedPreferences(SEARCH_PREFS, Context.MODE_PRIVATE)
    val key = SearchSortKey.values().firstOrNull { it.name == p.getString(KEY_SORT, null) } ?: SearchSortKey.ID
    return key to p.getBoolean(KEY_ASC, true)
}

private fun saveSort(context: Context, key: SearchSortKey, ascending: Boolean) {
    context.getSharedPreferences(SEARCH_PREFS, Context.MODE_PRIVATE).edit()
        .putString(KEY_SORT, key.name)
        .putBoolean(KEY_ASC, ascending)
        .apply()
}

@Composable
fun SearchScreen(
    contentPadding: PaddingValues,
    bottomBar: Dp,   // 下のバーの高さ(曲の情報のカードで、ここより上を暗くする)
    player: PlayerConnection,
    active: Boolean
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    // 「検索の種類: …」の文字に使える幅(入力欄の左端から、画面の右端の少し手前まで。🔍の下にはみ出してよい)
    val kindTextMaxWidth = LocalConfiguration.current.screenWidthDp.dp - TOP_ICON_WIDTH - 8.dp

    // ---------- 状態 ----------
    var kind by remember { mutableStateOf(SearchKind.NORMAL) }
    var query by remember { mutableStateOf("") }                         // 入力欄
    var searchedText by remember { mutableStateOf<String?>(null) }       // 最後に検索した語(まだなら null)
    var textHits by remember { mutableStateOf<List<TextHit>>(emptyList()) }
    var bagSongs by remember { mutableStateOf<List<BagSong>>(emptyList()) }   // 再生バッグ語で足した曲(並べ替え前)
    var bagSorted by remember { mutableStateOf<List<BagSong>>(emptyList()) }  // 並べ替えたもの
    var computing by remember { mutableStateOf(false) }                  // 再生バッグ語を計算中
    var pageIndex by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<Long?>(null) }            // 修正画面を開いている曲
    var savedInEdit by remember { mutableStateOf(false) }                // 修正画面で保存したか(閉じたら検索し直す)
    var sortOpen by remember { mutableStateOf(false) }                   // 並べ順の選択を開いているか
    var infoSongId by remember { mutableStateOf<Long?>(null) }           // 曲の情報のカードを出している曲(出していなければ null)
    val initialSort = remember { loadSort(context) }
    var sortKey by remember { mutableStateOf(initialSort.first) }
    var sortAsc by remember { mutableStateOf(initialSort.second) }
    var job by remember { mutableStateOf<Job?>(null) }
    // 何回目の検索か。止めた古い検索が、あとから新しい検索の状態を書き換えないように見分ける
    val runCounter = remember { intArrayOf(0) }
    // ページを変えたら、一覧を先頭から出す
    val listState = remember(pageIndex, searchedText) { LazyListState() }
    // 検索からの再生の今の様子(PlaybackService が入れる。PlayerConnection.kt の SearchPlayback)
    val searchNow by SearchPlayback.now.collectAsState()

    // 一覧に出す全部(普通の検索 → 再生バッグ語の順)
    val textIds = remember(textHits) { textHits.map { it.songId }.toHashSet() }
    val rows: List<SearchRow> = remember(textHits, bagSorted) {
        textHits.map { SearchRow.Hit(it) } + bagSorted.filter { it.id !in textIds }.map { SearchRow.Bag(it) }
    }
    val pageCount = (rows.size + SEARCH_PAGE_SIZE - 1) / SEARCH_PAGE_SIZE

    /** 普通の検索をする。keepPage = 修正画面から戻ったときの検索し直し(見ていたページのまま) */
    fun runNormal(x: String, keepPage: Boolean) {
        job?.cancel()
        val myRun = ++runCounter[0]
        searchedText = x
        message = null
        if (!keepPage) pageIndex = 0
        computing = true
        job = scope.launch {
            try {
                // 1. 普通の検索(すぐ出す)
                val hits = withContext(Dispatchers.IO) { textSearch(RoomBagSource(db.bagDao()), x) }
                textHits = hits
                bagSongs = emptyList()
                bagSorted = emptyList()
                // 2. 再生バッグ語として読めたら、評価して足す(読めなければ黙って飛ばす)。
                //    正規表現は、合計 BagRegexLimit.PLAY_MS(優しめ)で時間切れにする。時間切れなら、普通の検索の結果だけ出す
                var slow = false
                val found = withContext(Dispatchers.IO) {
                    val plan = bagCheck(x).plan ?: return@withContext emptyList<BagSong>()
                    try {
                        BagEvaluator(RoomBagSource(db.bagDao()), regexLimitMs = BagRegexLimit.PLAY_MS).evaluate(plan).songs
                    } catch (e: BagRegexTimeoutException) {
                        slow = true
                        emptyList()
                    }
                }
                val ids = hits.map { it.songId }.toHashSet()
                bagSongs = found.filter { it.id !in ids }
                bagSorted = sortBagSongs(bagSongs, sortKey, sortAsc)
                message = when {
                    slow -> "正規表現に時間がかかりすぎたので(合計${regexLimitText(BagRegexLimit.PLAY_MS)}を超えた)、" +
                        "再生バッグ語としての結果は出していません"
                    hits.isEmpty() && bagSongs.isEmpty() -> "見つかりませんでした"
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "検索に失敗しました: ${e.message}"
            } finally {
                if (myRun == runCounter[0]) {   // 新しい検索が始まっていたら、何もしない
                    computing = false
                    val pages = (textHits.size + bagSorted.size + SEARCH_PAGE_SIZE - 1) / SEARCH_PAGE_SIZE
                    if (pageIndex >= pages) pageIndex = maxOf(0, pages - 1)
                }
            }
        }
    }

    /** 🔍 を押した */
    fun runSearch() {
        focusManager.clearFocus()
        sortOpen = false
        val x = query
        if (x.isBlank()) return
        when (kind) {
            SearchKind.NORMAL -> runNormal(x, keepPage = false)
            SearchKind.CONTENT -> message = searchByContent(x)
            SearchKind.AUTHOR -> message = searchByAuthor(x)
        }
    }

    /** 並べ順を変えた(再生バッグ語で足した曲だけを並べ直す。同じ値どうしは、また混ぜ直す) */
    fun changeSort(key: SearchSortKey, ascending: Boolean) {
        sortKey = key
        sortAsc = ascending
        saveSort(context, key, ascending)
        bagSorted = sortBagSongs(bagSongs, key, ascending)
    }

    // ---------- 表示 ----------
    val editing = editingId
    if (editing != null) {
        key(editing) {
            SongEditScreen(
                songId = editing,
                onClose = {
                    editingId = null
                    // 保存したら、名前などが変わっているかもしれないので、同じ語で検索し直す(見ていたページのまま)
                    val again = searchedText
                    if (savedInEdit && again != null) runNormal(again, keepPage = true)
                    savedInEdit = false
                },
                contentPadding = contentPadding,
                onSaved = { savedInEdit = true },
                backEnabled = active
            )
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColors.Black)
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            // ---------- 上の段: 切り替え・入力欄・🔍・並べ順 ----------
            // 切り替えと🔍は、ボタンの形にしないアイコンだけ。当たり判定は四角で、
            // 左右は隣と被らないところまで、上はメニューの1段目の下まで、下は「検索の種類」の文字の真ん中あたりまで
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                TopIcon(kind.icon, kind.label) {
                    kind = kind.next()
                    message = null
                }
                Column(Modifier.weight(1f)) {
                    Spacer(Modifier.height(FIELD_TOP_GAP))
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        onSearch = { runSearch() },
                        // 高さを FIELD_HEIGHT にそろえる(左右のアイコンが、入力欄の真ん中に来るように。文字が大きい設定なら伸びる)
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = FIELD_HEIGHT)
                    )
                    // 入力欄の幅では折り返さず、右の🔍の下まで1行で出す(🔍の当たり判定が上に重なるが、この文字は押さないので構わない)。
                    // wrapContentWidth(unbounded = true) = 入力欄の列の幅を超えてよい / widthIn = ただし画面の右端の手前まで
                    Text(
                        "検索の種類: ${kind.label}(左のアイコンで切り替え)",
                        color = AppColors.DarkWhite,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .wrapContentWidth(Alignment.Start, unbounded = true)
                            .widthIn(max = kindTextMaxWidth)
                            .padding(vertical = 4.dp)
                    )
                }
                TopIcon(Icons.Default.Search, "検索") { runSearch() }
                Column(Modifier.padding(end = 8.dp)) {
                    Spacer(Modifier.height(FIELD_TOP_GAP))
                    Box(Modifier.height(FIELD_HEIGHT), contentAlignment = Alignment.Center) {
                        AppButton(
                            "${sortKey.label}${if (sortKey == SearchSortKey.RANDOM) "" else if (sortAsc) "↑" else "↓"}",
                            { sortOpen = !sortOpen },
                            compact = true
                        )
                    }
                }
            }

            // ---------- 並べ順の選択(右上のボタンで開く) ----------
            if (sortOpen) {
                SortPanel(
                    current = sortKey,
                    ascending = sortAsc,
                    onPick = { k -> changeSort(k, sortAsc) },
                    onToggleDirection = { changeSort(sortKey, !sortAsc) },
                    onClose = { sortOpen = false }
                )
            }

            // ---------- ページ送り ----------
            if (searchedText != null && (rows.isNotEmpty() || computing)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppButton("前へ", { if (pageIndex > 0) pageIndex -= 1 }, enabled = pageIndex > 0)
                    Text(
                        "ページ ${pageIndex + 1} / ${if (computing) "計算中…" else maxOf(pageCount, 1).toString()}",
                        color = AppColors.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    val hasNext = pageIndex + 1 < pageCount
                    AppButton("次へ", { if (hasNext) pageIndex += 1 }, enabled = hasNext)
                }
            }
            message?.let {
                Text(it, color = AppColors.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }

            // ---------- 一覧 ----------
            val pageRows = rows.drop(pageIndex * SEARCH_PAGE_SIZE).take(SEARCH_PAGE_SIZE)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),   // 左右の余白なし(鉛筆と ▶ / ⏸ の当たり判定が、画面の端まで使えるように)
                // 一覧の末尾に、下の再生ボタンの分の余白をつける(曲がボタンの裏まで動ける)
                contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())
            ) {
                items(pageRows, key = { it.songId }) { row ->
                    // ▶ / ⏸ は、検索からの再生だけを見る(シャッフル再生の曲とは関係ない)
                    val isCurrent = searchNow.songId == row.songId
                    val isPlaying = isCurrent && searchNow.playWhenReady
                    SearchSongCard(
                        row = row,
                        playing = isPlaying,
                        onEdit = { editingId = row.songId },
                        onOpen = { infoSongId = row.songId },   // 曲の情報のカード(InfoCard.kt)
                        onPlayPause = {
                            when {
                                isPlaying -> player.searchPause()
                                isCurrent -> player.searchResume()
                                else -> player.playSong(row.songId) {
                                    Toast.makeText(context, "この曲は再生できません", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                }
            }
        }
        // 曲の情報のカード(一番上に重ねる。通常モードの曲名を押したときと同じもの)
        InfoCardOverlay(
            open = infoSongId != null,
            topBar = contentPadding.calculateTopPadding(),
            bottomBar = bottomBar,
            cardBottom = contentPadding.calculateBottomPadding(),   // 真ん中の再生ボタンより上でカードを終える
            songId = infoSongId,
            forShuffle = false,   // 検索モードのカード: 検索からの再生で流れていれば、そちらのシークバー
            player = player,
            backEnabled = active,
            onEdit = { editingId = it },   // 修正画面を開く(閉じると、カードに戻る)
            onClose = { infoSongId = null }
        )
    }
}

// ============================================================
// 部品
// ============================================================

/**
 * 上の段のアイコン(検索の種類の切り替え・🔍)。ボタンの形にしない。
 * 当たり判定は四角で、上の段の高さいっぱい(下だけ「検索の種類」の文字の真ん中あたりで止める)。
 * アイコンは入力欄の高さの真ん中に置く
 */
@Composable
private fun TopIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .width(TOP_ICON_WIDTH)
            .fillMaxHeight()
            .padding(bottom = ICON_HIT_BOTTOM_CUT)
            .clickable { onClick() }
    ) {
        Column(Modifier.align(Alignment.TopCenter)) {
            Spacer(Modifier.height(FIELD_TOP_GAP))
            Box(Modifier.height(FIELD_HEIGHT), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = description, tint = AppColors.White)
            }
        }
    }
}

/** 検索の入力欄。キーボードの「検索」キーでも検索する */
@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier
) {
    val shape = RoundedCornerShape(4.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = AppColors.White, fontSize = 16.sp),
        cursorBrush = SolidColor(AppColors.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier
            .background(AppColors.Black, shape)
            .border(2.dp, AppColors.DarkWhite, shape)
            .padding(12.dp)
    )
}

/** 並べ順の選択。項目のボタンと、向き(小さい順・大きい順)の切り替え */
@Composable
private fun SortPanel(
    current: SearchSortKey,
    ascending: Boolean,
    onPick: (SearchSortKey) -> Unit,
    onToggleDirection: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .border(2.dp, AppColors.Blue, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("再生バッグ語で足した曲の並べ順(同じ値どうしはランダム)", color = AppColors.DarkWhite, fontSize = 12.sp)
        SearchSortKey.values().toList().chunked(3).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { k ->
                    AppButton(if (k == current) "● ${k.label}" else k.label, { onPick(k) }, compact = true)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppButton(
                if (ascending) "向き: 小さい順(押すと大きい順)" else "向き: 大きい順(押すと小さい順)",
                onToggleDirection,
                enabled = current != SearchSortKey.RANDOM,
                compact = true
            )
            AppButton("閉じる", onClose, compact = true)
        }
    }
}

/** 光らせる場所つきの文字を、Compose の文字にする(一致した所は 背景 白・文字 暗い青) */
private fun marked(m: MarkedText): AnnotatedString = buildAnnotatedString {
    append(m.text)
    for (r in m.marks) {
        val start = r.first.coerceIn(0, m.text.length)
        val end = (r.last + 1).coerceIn(start, m.text.length)
        addStyle(SpanStyle(background = AppColors.White, color = AppColors.DarkBlue), start, end)
    }
}

/**
 * 空欄なら代わりの文字。空欄の検索("" か '')で当たった名前なら、代わりの文字ごと光らせる
 * (TextSearch.kt の BLANK_HIT。空欄なので光らせる文字が無いため)
 */
private fun markedOr(m: MarkedText, blank: String): AnnotatedString {
    if (!isBlankName(m.text)) return marked(m)
    if (m.marks.isEmpty()) return AnnotatedString(blank)
    return buildAnnotatedString {
        append(blank)
        addStyle(SpanStyle(background = AppColors.White, color = AppColors.DarkBlue), 0, blank.length)
    }
}

/** 3行目「別名: … / 作者: … / コンテンツ: …」(当たったものだけ。開発者の決定 D5) */
private fun extraLine(hit: TextHit): AnnotatedString? {
    val parts = listOf("別名" to hit.aliases, "作者" to hit.authors, "コンテンツ" to hit.contents)
        .filter { it.second.isNotEmpty() }
    if (parts.isEmpty()) return null
    return buildAnnotatedString {
        parts.forEachIndexed { i, (label, names) ->
            if (i > 0) append(" / ")
            append("$label: ")
            names.forEachIndexed { j, n ->
                if (j > 0) append("、")
                append(markedOr(n, "(空欄)"))   // 空欄の名前(空欄の検索で当たったもの)は「(空欄)」
            }
        }
    }
}

/**
 * 一覧の1行。カードの左に鉛筆(修正画面)、カードの右に ▶ / ⏸(どちらもカードの外)、カードを押すと楽曲情報表示画面(まだ無い)。
 * 鉛筆と ▶ / ⏸ の当たり判定は、行の高さいっぱい(上下に少し外れても押せるように)
 */
@Composable
private fun SearchSongCard(
    row: SearchRow,
    playing: Boolean,
    onEdit: () -> Unit,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit
) {
    val shape = RoundedCornerShape(6.dp)
    val title: AnnotatedString
    val author: AnnotatedString
    val extra: AnnotatedString?
    when (row) {
        is SearchRow.Hit -> {
            title = markedOr(row.hit.title, "(無題)")
            author = markedOr(row.hit.displayAuthor, "(作者なし)")
            extra = extraLine(row.hit)
        }
        is SearchRow.Bag -> {
            title = AnnotatedString(row.song.title.ifBlank { "(無題)" })
            author = AnnotatedString(row.song.displayAuthor.ifBlank { "(作者なし)" })
            extra = null
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        // 鉛筆(情報追加モードのアイコンと同じ形)。カードの外の左。当たり判定は、行の高さいっぱい(カードの間のすき間も)
        Box(
            Modifier
                .width(48.dp)
                .fillMaxHeight()
                .clickable { onEdit() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Edit, contentDescription = "修正", tint = AppColors.White)
        }
        // カード(青い再生バッグの色)
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 4.dp)
                .clip(shape)
                .background(CardFill)
                .border(2.dp, CardLine, shape)
                .clickable { onOpen() }
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(title, color = AppColors.White, fontSize = 16.sp)
                Text(author, color = AppColors.White, fontSize = 13.sp)
                if (extra != null) Text(extra, color = AppColors.DarkWhite, fontSize = 12.sp)
            }
        }
        // ▶ / ⏸。カードの外の右。当たり判定は、行の高さいっぱい(カードの間のすき間も)
        Box(
            Modifier
                .width(48.dp)
                .fillMaxHeight()
                .clickable { onPlayPause() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (playing) "一時停止" else "この曲を流す",
                tint = AppColors.White
            )
        }
    }
}
