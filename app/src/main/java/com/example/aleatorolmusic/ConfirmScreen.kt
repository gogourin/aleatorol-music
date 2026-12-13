package com.example.aleatorolmusic
/*
確認機能の画面。情報追加モードの中身になる(MusicPlayerScreen.kt の AddInfoModeContent から呼ぶ)。
・今日の10曲(ページ)を一覧で出し、押すと SongEditScreen を開く
・[次へ]で次のページ。まだ無いページなら、その場で抽選して保存する(その日のうちは同じ内容)
・修正画面で「保存」したら、その曲を今日の「確認済み」に記録する(保存せず戻ったら記録しない)
・「確認済み」を lastCheckedAt から判定しないのは、確度が低いと lastCheckedAt が変わらないことがあるため
状態は、この関数が全部持つ(部品に分けていないので、読むのはこのファイルだけでよい)
*/
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalFocusManager

// 新しいページを抽選したあと、次の抽選ができるようになるまでの時間(連打で抽選を連発させない)
private const val PAGE_COOLDOWN_MILLIS = 400L

// 行の色。ふつうの行は「青い再生バッグ」と同じ(LibraryScreen.kt の BagRow。2026-12-13 から。
// 広いボタンが並ぶと目に悪いため)。確認済みの行は、それをさらに黒に寄せてグレーアウトする
private val CardFill = lerp(AppColors.Black, AppColors.DarkBlue, 0.35f)
private val CardLine = AppColors.Blue
private val DoneFill = lerp(AppColors.Black, AppColors.DarkBlue, 0.15f)
private val DoneBorder = lerp(AppColors.Black, AppColors.Blue, 0.4f)

// ============================================================
// DBとの受け渡し(画面の外に出してある)
// ============================================================

private class ConfirmLoad(val state: ConfirmState, val songs: Map<Long, Song>, val total: Int)
private class DrawResult(val pages: List<List<Long>>, val songs: Map<Long, Song>)

// ページに出てくる曲を、まとめてDBから読む(IDをキーにした表にする)
private suspend fun fetchSongs(dao: SongDao, pages: List<List<Long>>): Map<Long, Song> {
    val ids = pages.flatten().distinct()
    if (ids.isEmpty()) return emptyMap()
    return dao.getByIds(ids).associateBy { it.id }
}

// 画面を開いたときの読み込み。今日の分がまだ無い(または曲が全部消えている)なら、1ページ目を抽選して保存する
private suspend fun loadConfirm(context: Context, db: AppDatabase, dayKey: String): ConfirmLoad {
    val dao = db.songDao()
    val ids = dao.idsByCheckedAt()
    var state = loadConfirmState(context, dayKey)
    var songs = fetchSongs(dao, state.pages)
    if (ids.isNotEmpty() && (state.pages.isEmpty() || songs.isEmpty())) {
        state = ConfirmState(dayKey, listOf(pickPage(ids)), emptySet())
        saveConfirmState(context, state)
        songs = fetchSongs(dao, state.pages)
    }
    return ConfirmLoad(state, songs, ids.size)
}

// 次のページを抽選して保存する。出せる曲が無ければ null
// 前のページに出た曲は候補から外す(同じ曲が別のページに出ないように)
private suspend fun drawNextPage(
    context: Context,
    db: AppDatabase,
    dayKey: String,
    pages: List<List<Long>>,
    done: Set<Long>
): DrawResult? {
    val dao = db.songDao()
    val shown = pages.flatten().toHashSet()
    val candidates = dao.idsByCheckedAt().filter { it !in shown }
    val page = pickPage(candidates)
    if (page.isEmpty()) return null
    val newPages = pages + listOf(page)
    saveConfirmState(context, ConfirmState(dayKey, newPages, done))
    return DrawResult(newPages, fetchSongs(dao, newPages))
}

// ============================================================
// 画面
// ============================================================

@Composable
fun ConfirmScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    active: Boolean = true   // いま画面に見えているか(隠れている間は false)
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // ---------- 状態 ----------
    var loaded by remember { mutableStateOf(false) }                       // 最初の読み込みが終わったか
    var dayKey by remember { mutableStateOf("") }                          // 画面を開いた時点の「今日」
    var pages by remember { mutableStateOf<List<List<Long>>>(emptyList()) } // ページごとの曲ID(重複あり)
    var done by remember { mutableStateOf<Set<Long>>(emptySet()) }         // 今日、保存した曲ID
    var songs by remember { mutableStateOf<Map<Long, Song>>(emptyMap()) } // 表示用の曲の中身
    var totalSongs by remember { mutableStateOf(0) }                       // 全曲数
    var pageIndex by remember { mutableStateOf(0) }                        // いま見ているページ(0始まり)
    // 一覧のスクロール位置。ページごとに作り直すので、ページを送る(戻る)と先頭から表示される。
    // 修正画面から戻ったときはページが同じなので、位置はそのまま残る
    val listState = remember(pageIndex) { LazyListState() }
    var editingId by remember { mutableStateOf<Long?>(null) }              // 修正画面を開いている曲(null=一覧)
    var drawing by remember { mutableStateOf(false) }                      // 抽選中(と、その直後の待ち時間)
    var message by remember { mutableStateOf<String?>(null) }              // 一覧の下に出す文

    // 最初の読み込み
    LaunchedEffect(Unit) {
        try {
            val r = withContext(Dispatchers.IO) {
                loadConfirm(context, db, confirmDayKey(System.currentTimeMillis()))
            }
            dayKey = r.state.dayKey
            pages = r.state.pages
            done = r.state.done
            songs = r.songs
            totalSongs = r.total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "読み込みに失敗しました: ${e.message}"
        }
        loaded = true
    }
    
    // 見えるかどうかが変わったとき。
    // ・隠れるとき: 入力欄のフォーカスを外す(キーボードが出たままにならないように)
    // ・また見えるとき: 日付が変わっていた(2:30 をまたいだ)なら、今日の分を読み直す。
    //   修正画面を開いている間は触らない
    LaunchedEffect(active) {
        if (!active) {
            focusManager.clearFocus()
            return@LaunchedEffect
        }
        if (!loaded || editingId != null) return@LaunchedEffect
        val nowKey = confirmDayKey(System.currentTimeMillis())
        if (nowKey == dayKey) return@LaunchedEffect
        try {
            val r = withContext(Dispatchers.IO) { loadConfirm(context, db, nowKey) }
            dayKey = r.state.dayKey
            pages = r.state.pages
            done = r.state.done
            songs = r.songs
            totalSongs = r.total
            pageIndex = 0
            message = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "読み込みに失敗しました: ${e.message}"
        }
    }
    // 修正画面から戻ったとき、曲名などの表示を最新にする
    fun refreshSongs() {
        scope.launch {
            try {
                songs = withContext(Dispatchers.IO) { fetchSongs(db.songDao(), pages) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 表示が古いだけなので、何もしない
            }
        }
    }

    // 修正画面で保存に成功した曲を、今日の「確認済み」に足す
    fun markSongDone(id: Long) {
        done = done + id
        markConfirmDone(context, dayKey, id)
    }
    // [前へ]。すでに決まっているページなので、待たずにすぐ動く
    fun goPrev() {
        if (pageIndex <= 0) return
        message = null
        pageIndex -= 1
    }

    // [次へ]。すでにあるページなら、待たずにすぐ動く。
    // まだ無いページのときだけ抽選する。抽選が終わるまでと、その後しばらくは、次の抽選を受け付けない
    fun goNext() {
        if (pageIndex + 1 < pages.size) {
            message = null
            pageIndex += 1
            return
        }
        if (drawing) return
        drawing = true
        message = null
        scope.launch {
            try {
                val drawn = withContext(Dispatchers.IO) {
                    drawNextPage(context, db, dayKey, pages, done)
                }
                if (drawn == null) {
                    message = "これ以上、出せる曲がありません"
                } else {
                    pages = drawn.pages
                    songs = drawn.songs
                    pageIndex = drawn.pages.size - 1
                }
                delay(PAGE_COOLDOWN_MILLIS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "ページの作成に失敗しました: ${e.message}"
            } finally {
                drawing = false
            }
        }
    }
    
    
    // ---------- 表示 ----------
    val editing = editingId
    if (editing != null) {
        // 修正画面。保存に成功したら確認済みにする。閉じたら一覧に戻る
        key(editing) {
            SongEditScreen(
                songId = editing,
                onClose = {
                    editingId = null
                    refreshSongs()
                },
                contentPadding = contentPadding,
                onSaved = { markSongDone(editing) },
                backEnabled = active
            )
        }
    } else {
        val shownCount = pages.flatten().toSet().size
        val hasNext = pageIndex + 1 < pages.size || shownCount < totalSongs
        // 同じ曲が複数回当たっていても、1行にまとめる
        val pageSongs = pages.getOrNull(pageIndex).orEmpty().distinct().mapNotNull { songs[it] }
        val pageDoneCount = pageSongs.count { it.id in done }

        Column(
            Modifier
                .fillMaxSize()
                .background(AppColors.Black)
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            // 見出し
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("今日の確認", color = AppColors.White, fontSize = 18.sp)
                Text(
                    "毎日 ${CONFIRM_DAY_START_HOUR}:${"%02d".format(CONFIRM_DAY_START_MINUTE)} に入れ替わります " +
                        "/ 今日の確認済み ${done.size}曲",
                    color = AppColors.DarkWhite,
                    fontSize = 12.sp
                )
                if (pageSongs.isNotEmpty()) {
                    Text(
                        "このページ $pageDoneCount / ${pageSongs.size}",
                        color = AppColors.White,
                        fontSize = 14.sp
                    )
                }
            }
            
            // ページ送り(曲の一覧の上)。メッセージもここに出す
            if (loaded && pages.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppButton("前へ", { goPrev() }, enabled = pageIndex > 0)
                    Text(
                        "ページ ${pageIndex + 1} / ${pages.size}",
                        color = AppColors.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    AppButton("次へ", { goNext() }, enabled = hasNext)
                }
            }
            message?.let {
                Text(it, color = AppColors.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            
            // 一覧
            if (!loaded) {
                Text("読み込み中…", color = AppColors.White, modifier = Modifier.padding(16.dp))
            } else if (pageSongs.isEmpty()) {
                Text(
                    "曲がありません。先に曲を取り込んでください",
                    color = AppColors.White,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    // 一覧の末尾に、下の再生ボタンの分の余白をつける。
                    // 余白もスクロールの一部になるので、曲がボタンの裏まで動ける
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())
                ) {
                    items(pageSongs, key = { it.id }) { s ->
                        ConfirmSongCard(
                            song = s,
                            isDone = s.id in done,
                            onClick = { editingId = s.id }
                        )
                    }
                }
            }
        }
    }
}

// 一覧の1行。確認済みは暗い青でグレーアウトして「✓ 確認済み」。押すと修正画面が開く(確認済みでも開ける)
@Composable
private fun ConfirmSongCard(song: Song, isDone: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val textColor = if (isDone) AppColors.DarkWhite else AppColors.White
    // lastCheckedAt は「時刻×確度」なので、日付としては読めない。0(未確認)かどうかだけ出す
    val status = when {
        isDone -> "✓ 確認済み"
        song.lastCheckedAt == 0L -> "未確認"
        else -> ""
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(shape)
            .background(if (isDone) DoneFill else CardFill)
            .border(2.dp, if (isDone) DoneBorder else CardLine, shape)
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (song.title.isBlank()) "(無題)" else song.title,
                color = textColor,
                fontSize = 16.sp
            )
            Text(
                if (song.displayAuthor.isBlank()) "(作者なし)" else song.displayAuthor,
                color = textColor,
                fontSize = 13.sp
            )
        }
        if (status.isNotEmpty()) {
            Text(status, color = textColor, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
        }
    }
}