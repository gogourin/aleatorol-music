package com.example.aleatorolmusic
/*
曲の修正画面(1曲ぶん)。
曲IDを渡せば開く部品で、検索結果・情報追加モードなど、どこからでも呼べる。
  songId        : 修正する曲のID
  onClose       : 閉じるときに呼ばれる(保存成功・保存せず戻る、のどちらでも)
  contentPadding: 上のバーや再生ボタンに隠れないための余白(MusicPlayerScreen から渡す想定)
  onSaved       : 保存に成功したときだけ、onClose の直前に呼ばれる(省略可)
  register      : 新しい曲の登録のとき(Registrar.kt の RegisterRequest)。渡すと、songId は使わず、
                  まだDBに無い曲として開き、保存で曲の追加と置き場への移動をする(省略可)
  
ファイルの分担:
  SongEditState.kt   … 入力値の箱(SongForm, AuthorRow など)
  SongEditCheck.kt   … 警告・注意の判定
  SongEditSave.kt    … 保存(トランザクション)
  SongEditParts.kt   … 共通の部品(ボタン・入力欄など)
  SongEditAuthors.kt … 作者の部分(行・役割・🔍のダイアログ)
  AuthorSearch.kt    … 作者行のDB読み込みと🔍の候補の並べ方
  SongEditSplit.kt   … 作者の分割ダイアログ(実行は ArtistSplitRun.kt)
  SongEditHelp.kt    … 「?」ボタンの説明の文章とダイアログ
  SongEditExtra.kt   … 歌詞・メモ・BPM の規則(読み込み・解釈・判定・保存)/ SongEditExtraUi.kt … その見た目
  ChoiceStore.kt     … 役割の選択肢のリスト(設定の保存場所)
  このファイル       … 画面全体の組み立てと、状態の持ち主

編集できるのは 曲名 / 別名 / 表示作者 / 作者(行) / コンテンツ(行) / カバー / 曲度 / 音量の好み / BPM / メモ / 歌詞。
アツさはユーザーに触らせない。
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


// 行を削除したあと「元に戻す」を出しておく時間(ミリ秒)
private const val UNDO_MILLIS = 5000L

// ============================================================
// 入口: 曲を読み込んでから本体を出す
// ============================================================
@Composable
fun SongEditScreen(
    songId: Long,
    onClose: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onSaved: () -> Unit = {},   // 保存に成功したとき、onClose の直前に呼ばれる(確認機能が使う)
    backEnabled: Boolean = true, // false の間は、戻るボタンに反応しない(隠れているとき用)
    register: RegisterRequest? = null // 新しい曲の登録のとき(Registrar.kt)。null なら、DBにある曲(songId)の修正
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }

    // songId が変わったら読み込みからやり直す(remember の引数に songId を渡している)
    var data by remember(songId) { mutableStateOf<SongEditData?>(null) }
    var notFound by remember(songId) { mutableStateOf(false) }

    LaunchedEffect(songId) {
        val loaded = withContext(Dispatchers.IO) {
            val dao = db.songDao()
            val s = register?.draft ?: dao.getById(songId)
            if (s == null) {
                null
            } else {
                val authors = register?.initialAuthors ?: loadAuthorRows(db, songId)
                // 役割・関連性の選択肢: 保存済みのリストに、DBで使われているものを足したもの
                val choices = mergeUsedChoices(context, CHOICE_KEY_ROLE, db.artistDao().distinctRoles())
                val relationChoices =
                    mergeUsedChoices(context, CHOICE_KEY_RELATION, db.contentDao().distinctRelations())
                val contentIndex = loadContentIndex(db)
                SongEditData(
                    song = s,
                    authors = authors,
                    // 登録のときは、ファイル名から読めたコンテンツを入れておく(無ければ、いつもの読み込み)
                    contentRows = register?.let { initialContentRows(it.contentNames, contentIndex) }
                        ?.takeIf { it.isNotEmpty() }
                        ?: loadContentRows(db, songId, contentIndex),
                    roleChoices = choices,
                    nameIndex = loadNameIndex(db),
                    aliases = db.songExtraDao().aliasesOf(songId),
                    relationChoices = relationChoices,
                    contentIndex = contentIndex,
                    extra = loadExtra(db, s)
                )
            }
        }
        if (loaded == null) notFound = true else data = loaded
    }

    val d = data
    if (d != null) {
    SongEditBody(d, onClose, contentPadding, onSaved, backEnabled, register)
    } else {
        // 読み込み中、または曲が見つからない
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColors.Black)
                .padding(top = contentPadding.calculateTopPadding())
                .padding(16.dp)
        ) {
            Text(
                if (notFound) "曲が見つかりません(ID $songId)" else "読み込み中…",
                color = AppColors.White
            )
            if (notFound) {
                Spacer(Modifier.height(12.dp))
                AppButton("戻る", onClose)
            }
        }
    }
}

// ============================================================
// 本体(曲を読み込み済みの状態)
// ============================================================
@Composable
private fun SongEditBody(
    data: SongEditData,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
    onSaved: () -> Unit,
    backEnabled: Boolean,
    register: RegisterRequest?
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val scope = rememberCoroutineScope()
    val song = data.song

    // ---------- 状態(GeoGebra の変数にあたる) ----------
    val initialForm = remember(song) { song.toForm(data.authors, data.aliases, data.contentRows, data.extra) }   // 開いた時点の値(変更検知の基準)
    var form by remember { mutableStateOf(initialForm) }             // いま入力中の値
    var nextRowKey by remember { mutableStateOf((data.authors.maxOfOrNull { it.key } ?: 0L) + 1L) } // 次の新しい行の番号
    var ignoredKeys by remember { mutableStateOf<Set<String>>(emptySet()) } // [無視]を押した注意
    var showIssueDialog by remember { mutableStateOf(false) }         // 注意・警告の一覧
    var showConfidenceDialog by remember { mutableStateOf(false) }    // 確度のダイアログ
    var showLeaveDialog by remember { mutableStateOf(false) }         // 変更ありで戻るときの確認
    var showHelp by remember { mutableStateOf(false) }                // 「?」の説明
    var saving by remember { mutableStateOf(false) }                  // 保存中
    var errorMessage by remember { mutableStateOf<String?>(null) }    // 保存失敗の表示

    // 作者まわりの状態
    var roleChoices by remember { mutableStateOf(data.roleChoices) }  // 役割の選択肢リスト
    var rolePickTarget by remember { mutableStateOf<Pair<Long, Int>?>(null) } // 役割を選んでいる欄(行の key, 何番目)
    var showAddRole by remember { mutableStateOf(false) }             // 役割の選択肢の追加ダイアログ
    var searchTargetKey by remember { mutableStateOf<Long?>(null) }   // 🔍の候補を出している行の key
    var searchResult by remember { mutableStateOf<List<ArtistCandidate>>(emptyList()) } // 🔍の候補
    var removedRow by remember { mutableStateOf<Pair<Int, AuthorRow>?>(null) } // 直前に削除した行(元に戻す用)
    var nameIndex by remember { mutableStateOf(data.nameIndex) }       // 全作者の名義の索引(統合後に作り直す)
    var mergeRequest by remember { mutableStateOf<MergeRequest?>(null) } // 統合の確認待ち
    var merging by remember { mutableStateOf(false) }                  // 統合の実行中
    var mergeError by remember { mutableStateOf<String?>(null) }       // 統合の失敗の表示
    var nameEditRowKey by remember { mutableStateOf<Long?>(null) }     // 名義を編集している作者行の key
    var nameEditWorking by remember { mutableStateOf(false) }          // 名義の編集の実行中
    var nameEditError by remember { mutableStateOf<String?>(null) }    // 名義の編集の失敗の表示

    // 歌詞の参照先(楽曲ID入力の[適用]で読む。form.lyricsFromSongId と同じ曲の情報)
    var lyricsRef by remember { mutableStateOf(data.extra.lyricsRef) }

    // 作者の分割まわりの状態
    var splitRowKey by remember { mutableStateOf<Long?>(null) }        // 分割する作者行の key(null = ダイアログなし)
    var splitSourceId by remember { mutableStateOf<Long?>(null) }      // 分割元の作者ID(開いた時点で固定)
    var splitFields by remember { mutableStateOf<List<AuthorRow>>(emptyList()) } // 分割先の欄
    var nextSplitKey by remember { mutableStateOf(1L) }
    var splitSearchKey by remember { mutableStateOf<Long?>(null) }     // 🔍の候補を出している分割先の欄の key
    var splitSearchResult by remember { mutableStateOf<List<ArtistCandidate>>(emptyList()) }
    var splitWorking by remember { mutableStateOf(false) }
    var splitError by remember { mutableStateOf<String?>(null) }

    // コンテンツまわりの状態
    var contentIndex by remember { mutableStateOf(data.contentIndex) }  // 全コンテンツの索引(統合・設定のあとに作り直す)
    var relationChoices by remember { mutableStateOf(data.relationChoices) } // 関連性の選択肢リスト
    var nextContentKey by remember { mutableStateOf((data.contentRows.maxOfOrNull { it.key } ?: 0L) + 1L) }
    var relationPickTarget by remember { mutableStateOf<Pair<Long, Int>?>(null) } // 関連性を選んでいる欄
    var showAddRelation by remember { mutableStateOf(false) }          // 関連性の選択肢の追加ダイアログ
    var contentSearchKey by remember { mutableStateOf<Long?>(null) }   // 🔍の候補を出しているコンテンツ行の key
    var contentSearchResult by remember { mutableStateOf<List<ArtistCandidate>>(emptyList()) }
    var removedContentRow by remember { mutableStateOf<Pair<Int, AuthorRow>?>(null) } // 直前に削除したコンテンツ行
    var settingsRowKey by remember { mutableStateOf<Long?>(null) }     // 標準表記・親の設定を開いているコンテンツ行の key
    var contentNameEditKey by remember { mutableStateOf<Long?>(null) } // 誤った表記を削除しているコンテンツ行の key
    var contentNameEditWorking by remember { mutableStateOf(false) }
    var contentNameEditError by remember { mutableStateOf<String?>(null) }
    var settingsMessage by remember { mutableStateOf<String?>(null) }  // その設定の失敗の表示

    // 削除した行の「元に戻す」は、数秒たったら消す
    LaunchedEffect(removedRow) {
        if (removedRow != null) {
            delay(UNDO_MILLIS)
            removedRow = null
        }
    }
    LaunchedEffect(removedContentRow) {
        if (removedContentRow != null) {
            delay(UNDO_MILLIS)
            removedContentRow = null
        }
    }

    // 重複の疑い: 作者が全員一致して、曲名か別名が1つ以上一致する「ほかの曲」があるか(DuplicateCheck.kt)。
    // 登録でも修正でも調べる。曲名・別名・作者の行を書き換えるたびに、少し待ってから調べ直す。
    // 作者が1人もいない・まだDBの作者に紐づいていない(新規作成さんなど)ときは、調べない
    val dupAuthorRows = form.authors.filter { !it.isBlankRow() }
    val dupAuthorIds: Set<Long>? =
        if (dupAuthorRows.isNotEmpty() && dupAuthorRows.all { it.artistId != null }) {
            dupAuthorRows.mapNotNull { it.artistId }.toSet()
        } else {
            null
        }
    var sameSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(form.title, form.aliases, dupAuthorIds) {
        if (dupAuthorIds == null) {
            sameSongs = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        // 曲名は保存される文字のまま(前後の空白ありと、なしの両方)、別名は前後の空白を除いたもの
        val names = (listOf(form.title, form.title.trim()) + form.aliases.map { it.trim() })
            .filter { it.isNotEmpty() }
            .distinct()
        sameSongs = withContext(Dispatchers.IO) { findLikelyDuplicates(db, song.id, dupAuthorIds, names) }
    }

    // ---------- 注意・警告の計算 ----------
    val allIssues = checkSong(form, nameIndex, contentIndex, lyricsRef, sameSongs)
    val issueKeys = allIssues.map { it.key }.toSet()
    // 条件が解消された問題は「無視した」記録も消す(また同じ状態になったら、改めて注意を出す)
    LaunchedEffect(issueKeys) { ignoredKeys = ignoredKeys.intersect(issueKeys) }
    val visibleIssues = allIssues.filter { it.key !in ignoredKeys }
    val ignore: (String) -> Unit = { key -> ignoredKeys = ignoredKeys + key }

    // ---------- 作者行の操作 ----------
    // 行を key で探して書き換える
    fun updateRow(newRow: AuthorRow) {
        form = form.copy(authors = form.authors.map { if (it.key == newRow.key) newRow else it })
    }

    fun addRow() {
        form = form.copy(authors = form.authors + emptyAuthorRow(nextRowKey))
        nextRowKey += 1
    }

    fun removeRow(key: Long) {
        val index = form.authors.indexOfFirst { it.key == key }
        if (index < 0) return
        removedRow = index to form.authors[index]
        form = form.copy(authors = form.authors.filter { it.key != key })
    }

    fun undoRemove() {
        val r = removedRow ?: return
        val list = form.authors.toMutableList()
        list.add(r.first.coerceIn(0, list.size), r.second)
        form = form.copy(authors = list)
        removedRow = null
    }

    // 🔍: 候補を探す。0人なら、新規作成さんを選んだ状態にして、ダイアログは出さない。
    // 作者欄が「不明」なら、候補を出さずに「不明」(ID 0)に紐づける(「不明」は ID 0 にしか付かないため)
    fun startSearch(row: AuthorRow) {
        if (row.namedUnknown()) {
            updateRow(row.asUnknownArtist())
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                searchArtistCandidates(db, row.name, row.aliases)
            }
            if (result.isEmpty()) {
                updateRow(row.asNewArtist())
            } else {
                searchResult = result
                searchTargetKey = row.key
            }
        }
    }

    // ---------- コンテンツ行の操作(作者行と同じ作り) ----------
    fun updateContentRow(newRow: AuthorRow) {
        form = form.copy(contents = form.contents.map { if (it.key == newRow.key) newRow else it })
    }

    fun addContentRow() {
        form = form.copy(contents = form.contents + emptyAuthorRow(nextContentKey))
        nextContentKey += 1
    }

    fun removeContentRow(key: Long) {
        val index = form.contents.indexOfFirst { it.key == key }
        if (index < 0) return
        removedContentRow = index to form.contents[index]
        form = form.copy(contents = form.contents.filter { it.key != key })
    }

    fun undoRemoveContent() {
        val r = removedContentRow ?: return
        val list = form.contents.toMutableList()
        list.add(r.first.coerceIn(0, list.size), r.second)
        form = form.copy(contents = list)
        removedContentRow = null
    }

    // 🔍: 候補を探す(索引はメモリにあるのでDBは読まない)。0件なら、新規作成さんを選んだ状態にする
    fun startContentSearch(row: AuthorRow) {
        val result = rankContentCandidates(row.name, row.aliases, contentIndex)
        if (result.isEmpty()) {
            updateContentRow(row.asNewArtist())
        } else {
            contentSearchResult = result
            contentSearchKey = row.key
        }
    }

    // 標準表記・親コンテンツの設定(押した時点ですぐ反映する。他の曲にも効く)
    fun applyContentSetting(work: suspend () -> Unit) {
        settingsMessage = null
        scope.launch {
            try {
                val newIndex = withContext(Dispatchers.IO) {
                    work()
                    loadContentIndex(db)
                }
                contentIndex = newIndex
                // 画面内の、同じコンテンツの行の名前を最新にする(標準表記が先頭に来る)
                form = form.copy(contents = form.contents.map { r ->
                    val id = r.artistId
                    if (id == null) r else r.withNamesFrom(newIndex.candidateOf(id))
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                settingsMessage = "設定に失敗しました: ${e.message}"
            }
        }
    }

    fun setContentPrimary(contentId: Long, name: String) {
        // 未登録の名前なら、登録してから標準にする(1回のトランザクション)
        applyContentSetting { setContentPrimaryName(db, contentId, name) }
    }

    // 誤った表記の削除の[実行]。成功したら、画面内の同じコンテンツの行を最新の名前に更新する
    fun executeContentNameEdit(contentId: Long, remove: List<String>, add: List<String>) {
        contentNameEditWorking = true
        contentNameEditError = null
        scope.launch {
            try {
                val newIndex = withContext(Dispatchers.IO) {
                    runContentNameEdit(context, db, contentId, remove, add)
                    loadContentIndex(db)
                }
                contentIndex = newIndex
                form = form.copy(contents = form.contents.map { r ->
                    if (r.artistId != contentId) r else r.withNamesFrom(newIndex.candidateOf(contentId))
                })
                contentNameEditKey = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                contentNameEditError = "表記の削除に失敗しました(何も変更していません): ${e.message}"
            } finally {
                contentNameEditWorking = false
            }
        }
    }

    fun setContentParent(contentId: Long, parentId: Long?) {
        // 循環の防止: 自分自身と、自分の子孫は、親にできない
        if (parentId != null && (parentId == contentId || parentId in contentIndex.descendantsOf(contentId))) {
            settingsMessage = "このコンテンツは親にできません(自分自身か、自分の子孫です)"
            return
        }
        applyContentSetting { db.contentDao().setParent(contentId, parentId) }
    }

    // ---------- 統合 ----------
    // 統合の確認ダイアログを出す準備。残すのはIDの小さいほう。
    // 作者では「不明」(ID 0)は統合に加えない。isContent = true ならコンテンツの統合
    fun requestMerge(rowKey: Long, ids: List<Long>, isContent: Boolean = false) {
        val all = ids.distinct().filter { isContent || it != UNKNOWN_ARTIST_ID }.sorted()
        if (all.size < 2) return
        scope.launch {
            val infos = withContext(Dispatchers.IO) {
                if (isContent) loadContentMergeInfo(db, all) else loadMergeInfo(db, all)
            }
            mergeError = null
            mergeRequest = MergeRequest(rowKey, all.first(), all.drop(1), infos, isContent)
        }
    }

    // コンテンツの「統合する」ボタン(複数選択の警告、または「別のコンテンツにも登録されています」の注意)
    fun onMergeContentIssue(issue: Issue) {
        val rowKey = (issue.field as? IssueField.ContentLine)?.rowKey ?: return
        val row = form.contents.firstOrNull { it.key == rowKey } ?: return
        val others = issue.mergeIds ?: return
        if (row.createNew) {
            // まだコンテンツが存在しない行(新規作成さん)は、統合ではなく、そのコンテンツに紐づけ直すだけ
            updateContentRow(row.linkedTo(contentIndex.candidateOf(others.first())))
        } else {
            requestMerge(rowKey, listOfNotNull(row.artistId) + others, isContent = true)
        }
    }

    // 「統合する」ボタン(複数選択の警告、または「別の作者にも登録されています」の注意)
    fun onMergeIssue(issue: Issue) {
        val rowKey = (issue.field as? IssueField.AuthorLine)?.rowKey ?: return
        val row = form.authors.firstOrNull { it.key == rowKey } ?: return
        val others = issue.mergeIds ?: return
        if (row.createNew) {
            // まだ作者が存在しない行(新規作成さん)は、統合ではなく、その作者に紐づけ直すだけ
            updateRow(row.linkedTo(nameIndex.candidateOf(others.first())))
        } else {
            requestMerge(rowKey, listOfNotNull(row.artistId) + others)
        }
    }

    // 確認ダイアログの[実行]。成功したら、画面内の行を残った作者に付け替える
    fun executeMerge() {
        val req = mergeRequest ?: return
        merging = true
        mergeError = null
        scope.launch {
            try {
                // 消える側のIDを、残る側のIDに付け替える(画面内の行を更新するのに使う)
                fun remapRows(rows: List<AuthorRow>, keepNorms: Set<String>): List<AuthorRow> = rows.map { r ->
                    fun remap(id: Long) = if (id in req.dropIds) req.keepId else id
                    val newId = r.artistId?.let { remap(it) }
                    val newMerge = r.mergeIds.map { remap(it) }.distinct().filter { it != newId }
                    r.copy(
                        artistId = newId,
                        mergeIds = newMerge,
                        // 新規作成さんの行で親に選んでいたコンテンツが統合で消えたら、残る側を親にする
                        newParentId = r.newParentId?.let { remap(it) },
                        registeredNorms = if (newId == req.keepId) r.registeredNorms + keepNorms else r.registeredNorms
                    )
                }
                if (req.isContent) {
                    val newIndex = withContext(Dispatchers.IO) {
                        runContentMerge(context, db, req.keepId, req.dropIds)
                        loadContentIndex(db)
                    }
                    contentIndex = newIndex
                    form = form.copy(contents = remapRows(form.contents, newIndex.candidateOf(req.keepId).norms))
                } else {
                    val newIndex = withContext(Dispatchers.IO) {
                        runArtistMerge(context, db, req.keepId, req.dropIds)
                        loadNameIndex(db)
                    }
                    nameIndex = newIndex
                    form = form.copy(authors = remapRows(form.authors, newIndex.candidateOf(req.keepId).norms))
                }
                mergeRequest = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mergeError = "統合に失敗しました(何も変更していません): ${e.message}"
            } finally {
                merging = false
            }
        }
    }

    // ---------- 名義の編集 ----------
    // [実行]: 名義を変更して、画面内の同じ作者の行を最新の名義に更新する
    fun executeNameEdit(artistId: Long, remove: List<String>, add: List<String>) {
        nameEditWorking = true
        nameEditError = null
        scope.launch {
            try {
                val newIndex = withContext(Dispatchers.IO) {
                    runArtistNameEdit(context, db, artistId, remove, add)
                    loadNameIndex(db)
                }
                nameIndex = newIndex
                val cand = newIndex.candidateOf(artistId)
                form = form.copy(authors = form.authors.map { r ->
                    if (r.artistId != artistId) r else {
                        // 保存前に入力していた(まだ登録されていない)別名義は残す
                        val pending = r.aliases.filter {
                            !isBlankName(it) && normalizeName(it) !in r.registeredNorms &&
                                normalizeName(it) !in cand.norms
                        }
                        val first = cand.names.firstOrNull() ?: ""
                        r.copy(
                            name = first,
                            aliases = cand.names.drop(1) + pending + "",
                            registeredNorms = cand.norms
                        )
                    }
                })
                nameEditRowKey = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                nameEditError = "名義の編集に失敗しました(何も変更していません): ${e.message}"
            } finally {
                nameEditWorking = false
            }
        }
    }

    // ---------- 歌詞の参照先 ----------
    // 楽曲IDの[適用](テスト用。あとで検索に置き換える)。曲があれば参照先に採用する。
    // 曲が無い・自分自身・数字でないときは、何もしない(警告も出さない)
    fun applyLyricsRef() {
        val id = java.text.Normalizer.normalize(form.lyricsRefInput, java.text.Normalizer.Form.NFKC)
            .trim().toLongOrNull() ?: return
        if (id == song.id) return
        scope.launch {
            val info = withContext(Dispatchers.IO) { loadLyricsRef(db, id, song.id) } ?: return@launch
            lyricsRef = info
            form = form.copy(lyricsFromSongId = info.songId)
        }
    }

    // ---------- 作者の分割 ----------
    // [分割]が押された: 分割先の欄を2つ用意してダイアログを開く
    fun openSplit(row: AuthorRow) {
        val id = row.artistId ?: return
        splitSourceId = id
        splitRowKey = row.key
        splitFields = listOf(emptyAuthorRow(1L), emptyAuthorRow(2L))
        nextSplitKey = 3L
        splitError = null
    }

    fun closeSplit() {
        splitRowKey = null
        splitSourceId = null
        splitFields = emptyList()
        splitSearchKey = null
    }

    fun updateSplitField(newRow: AuthorRow) {
        splitFields = splitFields.map { if (it.key == newRow.key) newRow else it }
    }

    // 分割先の🔍: 分割元自身は候補に出さない。0件なら、新規作成さんを選んだ状態にする。
    // 作者欄が「不明」なら、候補を出さずに「不明」(ID 0)に紐づける(作者の行の🔍と同じ)
    fun startSplitSearch(row: AuthorRow) {
        val source = splitSourceId ?: return
        if (row.namedUnknown()) {
            updateSplitField(row.asUnknownArtist())
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                searchArtistCandidates(db, row.name, row.aliases)
            }.filter { it.artistId != source }
            if (result.isEmpty()) {
                updateSplitField(row.asNewArtist())
            } else {
                splitSearchResult = result
                splitSearchKey = row.key
            }
        }
    }

    // 分割の[実行]。成功したら、画面内の分割元の行を、分割先の行(欄の順)に置き換える。
    // 置き換わった各行は、元の行の役割を引き継ぐ。他の行の編集はそのまま残す
    fun executeSplit() {
        val source = splitSourceId ?: return
        val targetRows = splitFields.filter { it.toSplitTarget() != null }
        val targets = targetRows.mapNotNull { it.toSplitTarget() }
        splitWorking = true
        splitError = null
        scope.launch {
            try {
                val (ids, newIndex) = withContext(Dispatchers.IO) {
                    val ids = runArtistSplit(context, db, source, targets)
                    ids to loadNameIndex(db)
                }
                nameIndex = newIndex
                var key = nextRowKey
                val newForm = mutableListOf<AuthorRow>()
                for (r in form.authors) {
                    if (r.artistId == source) {
                        // 分割元の行 → 分割先の行たち(役割は、その行のものを引き継ぐ)
                        for (id in ids) {
                            newForm += emptyAuthorRow(key++)
                                .copy(roles = r.roles)
                                .linkedTo(newIndex.candidateOf(id))
                        }
                    } else {
                        newForm += r.copy(
                            // 分割元と「同じ人」として統合待ちだった行は、その印だけ外す
                            mergeIds = r.mergeIds.filter { it != source },
                            // 名義が増えた既存の作者に紐づく他の行は、登録済みの名義を最新にする
                            registeredNorms = if (r.artistId != null && r.artistId in ids)
                                r.registeredNorms + newIndex.candidateOf(r.artistId).norms
                            else r.registeredNorms
                        )
                    }
                }
                nextRowKey = key
                form = form.copy(authors = newForm)
                removedRow = null
                closeSplit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                splitError = "分割に失敗しました(何も変更していません): ${e.message}"
            } finally {
                splitWorking = false
            }
        }
    }

    // ---------- 保存・戻る ----------
    // 保存ボタン: まず注意・警告を調べ、あれば一覧、なければ確度のダイアログ
    fun startSave() {
        if (saving) return
        errorMessage = null
        if (visibleIssues.isEmpty()) showConfidenceDialog = true else showIssueDialog = true
    }

    // 確度が決まったあとの実際の保存。成功したら閉じる。失敗したら画面に残る(入力は保持)
    fun doSave(confidence: Double) {
        showConfidenceDialog = false
        saving = true
        scope.launch {
            try {
            withContext(Dispatchers.IO) {
                    if (register != null) {
                        registerSong(db, register, form, confidence, System.currentTimeMillis())
                    } else {
                        saveSong(db, song.id, form, confidence, System.currentTimeMillis())
                    }
                }
                // 新しく登録した曲は、裏で音量を測る(AutoLoudness.kt。保存は待たせない)
                if (register != null) AutoLoudness.kick(context)
                onSaved()
                onClose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = "保存に失敗しました: ${e.message}"
            } finally {
                saving = false
            }
        }
    }

    // 戻る: 変更なしなら確認なしで戻る。変更ありなら確認を出す
    fun requestClose() {
        if (saving) return
        if (form == initialForm) onClose() else showLeaveDialog = true
    }
    BackHandler(enabled = backEnabled) { requestClose() }
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColors.Black)
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            // ---------- 上に固定(スクロールしない) ----------
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable { requestClose() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "戻る", tint = AppColors.White)
                }
                Text(
                    if (register != null) "新しい曲の登録" else "曲の修正 (ID ${song.id})",
                    color = AppColors.White,
                    modifier = Modifier.weight(1f)
                )
                // 説明(ヘルプ)。文章は SongEditHelp.kt
                AppButton("?", { showHelp = true }, compact = true)
            }
            // 試し聴き(▶ とシークバー)。DBにある曲の修正のときだけ(SongEditPreview.kt)。
            // 記録しない再生なので、アツさ・再生回数は変わらない(仮決定 2026-12-15)
            if (register == null) SongPreviewBar(song.id)

            // ---------- スクロールする部分 ----------
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                // 曲名
                FieldLabel("曲名")
                EditTextField(
                    value = form.title,
                    onValueChange = { form = form.copy(title = it) },
                    severity = visibleIssues.severityOf(IssueField.Title)
                )
                IssueList(visibleIssues.forField(IssueField.Title), ignore)

                // 曲名の別名(欄を空にして保存すると消える。曲名と同じものは、保存時にまとまる)
                form.aliases.forEachIndexed { i, alias ->
                    Row(
                        Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("└別名", color = AppColors.White)
                        EditTextField(
                            value = alias,
                            onValueChange = { v ->
                                form = form.copy(aliases = form.aliases.toMutableList().also { it[i] = v })
                            },
                            severity = null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AppButton("＋別名", { form = form.copy(aliases = form.aliases + "") }, compact = true)

                // 表示作者
                FieldLabel("表示作者")
                EditTextField(
                    value = form.displayAuthor,
                    onValueChange = { form = form.copy(displayAuthor = it) },
                    severity = visibleIssues.severityOf(IssueField.DisplayAuthor)
                )
                IssueList(visibleIssues.forField(IssueField.DisplayAuthor), ignore)

                // 作者(行・役割・🔍)
                AuthorsSection(
                    rows = form.authors,
                    issues = visibleIssues,
                    onIgnore = ignore,
                    onMerge = { onMergeIssue(it) },
                    onEditNames = { row ->
                        nameEditError = null
                        nameEditRowKey = row.key
                    },
                    onSplit = { openSplit(it) },
                    onRowChange = { updateRow(it) },
                    onRemoveRow = { removeRow(it) },
                    onAddRow = { addRow() },
                    onSearch = { startSearch(it) },
                    onPickRole = { rowKey, slot -> rolePickTarget = rowKey to slot },
                    canUndo = removedRow != null,
                    onUndo = { undoRemove() }
                )

                // コンテンツ(行・関連性・🔍。0個でも保存できる)
                ContentsSection(
                    rows = form.contents,
                    issues = visibleIssues,
                    onIgnore = ignore,
                    onMerge = { onMergeContentIssue(it) },
                    onOpenSettings = { row ->
                        settingsMessage = null
                        settingsRowKey = row.key
                    },
                    onEditNames = { row ->
                        contentNameEditError = null
                        contentNameEditKey = row.key
                    },
                    onRowChange = { updateContentRow(it) },
                    onRemoveRow = { removeContentRow(it) },
                    onAddRow = { addContentRow() },
                    onSearch = { startContentSearch(it) },
                    onPickRelation = { rowKey, slot -> relationPickTarget = rowKey to slot },
                    canUndo = removedContentRow != null,
                    onUndo = { undoRemoveContent() }
                )

                // カバー
                FieldLabel("カバー?")
                val coverSeverity = visibleIssues.severityOf(IssueField.Cover)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (coverSeverity != null)
                                Modifier.border(5.dp, AppColors.Red, RoundedCornerShape(4.dp))
                            else Modifier
                        )
                        .padding(4.dp)
                ) {
                    RadioRow("はい", form.isCover) { form = form.copy(isCover = true) }
                    RadioRow("いいえ", !form.isCover) { form = form.copy(isCover = false) }
                }
                IssueList(visibleIssues.forField(IssueField.Cover), ignore)

                // 曲度(NULL の選択肢は無い。未選択のまま保存すると、元の値がそのまま残る)
                FieldLabel("曲度")
                listOf(3, 2, 1, 0).forEach { v ->
                    // 説明の文章は SongnessText.kt(一括取り込みの画面と共通)
                    RadioRow(songnessHead(v), form.songness == v, detail = songnessDetail(v)) {
                        form = form.copy(songness = v)
                    }
                }

                // 音量の好み(VolumeLevel.kt)。-16 LUFS に揃えたうえで、さらに足す量を選ぶ。
                // 上げる側は「ピークの余裕」の分までしか上がらない(音割れを防ぐため)
                FieldLabel("音量")
                VolumeChoice.entries.forEach { c ->
                    RadioRow(c.label, form.volumeChoice == c.value) {
                        form = form.copy(volumeChoice = c.value)
                    }
                }
                Text(loudnessInfoText(song), color = AppColors.White)

                // BPM・メモ・歌詞
                BpmSection(
                    bpm = form.bpm,
                    minBpm = form.minBpm,
                    maxBpm = form.maxBpm,
                    issues = visibleIssues,
                    onIgnore = ignore,
                    onBpm = { form = form.copy(bpm = it) },
                    onMin = { form = form.copy(minBpm = it) },
                    onMax = { form = form.copy(maxBpm = it) }
                )
                MemoSection(form.memoText) { form = form.copy(memoText = it) }
                LyricsSection(
                    form = form,
                    lyricsRef = lyricsRef?.takeIf { it.songId == form.lyricsFromSongId },
                    issues = visibleIssues,
                    onIgnore = ignore,
                    onMode = { form = form.copy(lyricsMode = it) },
                    onText = { form = form.copy(lyricsText = it) },
                    onRefInput = { form = form.copy(lyricsRefInput = it) },
                    onApplyRef = { applyLyricsRef() }
                )

                // 保存
                Spacer(Modifier.height(24.dp))
                AppButton("保存", { startSave() }, Modifier.fillMaxWidth(), enabled = !saving)
                if (saving) {
                    Spacer(Modifier.height(8.dp))
                    Text("保存中…(wav / flac の変換には時間がかかります)", color = AppColors.White)
                }
                errorMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = AppColors.White)
                }
                // 下の再生ボタンに隠れない分の余白
                Spacer(Modifier.height(contentPadding.calculateBottomPadding() + 24.dp))
            }
        }

        // ---------- ダイアログ ----------
        if (showHelp) SongEditHelpDialog(onDismiss = { showHelp = false })
        if (showIssueDialog) {
            IssueDialog(
                issues = visibleIssues,
                onBack = { showIssueDialog = false },
                onIgnoreAll = {
                    showIssueDialog = false
                    showConfidenceDialog = true
                }
            )
        }
        if (showConfidenceDialog) {
            ConfidenceDialog(
                onPick = { doSave(it) },
                onBack = { showConfidenceDialog = false }
            )
        }
        if (showLeaveDialog) {
            LeaveDialog(
                onSaveAndClose = {
                    showLeaveDialog = false
                    startSave()
                },
                onDiscard = {
                    showLeaveDialog = false
                    onClose()
                },
                onCancel = { showLeaveDialog = false }
            )
        }

        // 役割を選ぶ(行の key と、その行の何番目の役割欄か)
        rolePickTarget?.let { (rowKey, slot) ->
            val current = form.authors.firstOrNull { it.key == rowKey }?.roles?.getOrNull(slot)
            RolePickerDialog(
                choices = roleChoices,
                selected = current,
                onPick = { role ->
                    form.authors.firstOrNull { it.key == rowKey }?.let { r ->
                        updateRow(r.copy(roles = r.roles.mapIndexed { i, v -> if (i == slot) role else v }))
                    }
                    rolePickTarget = null
                },
                onAddChoice = { showAddRole = true },
                onDismiss = { rolePickTarget = null }
            )
        }
        // 役割の選択肢を追加する
        if (showAddRole) {
            AddChoiceDialog(
                title = "役割の選択肢を追加",
                onAdd = { text ->
                    val r = addChoice(context, CHOICE_KEY_ROLE, text)
                    if (r == AddChoiceResult.Added) roleChoices = loadChoices(context, CHOICE_KEY_ROLE)
                    r
                },
                onDismiss = { showAddRole = false }
            )
        }
        // 🔍の候補
        val targetRow = form.authors.firstOrNull { it.key == searchTargetKey }
        if (targetRow != null) {
            AuthorSearchDialog(
                candidates = searchResult,
                initialIds = (listOfNotNull(targetRow.artistId) + targetRow.mergeIds).toSet(),
                initialNew = targetRow.createNew,
                onConfirm = { newSelected, picked ->
                    when {
                        newSelected -> updateRow(targetRow.asNewArtist())
                        picked.size == 1 -> updateRow(targetRow.linkedTo(picked.first()))
                        picked.size >= 2 -> updateRow(targetRow.linkedToMany(picked))
                    }
                    searchTargetKey = null
                },
                onDismiss = { searchTargetKey = null }
            )
        }
        // 名義の編集
        val nameEditRow = form.authors.firstOrNull { it.key == nameEditRowKey }
        val nameEditId = nameEditRow?.artistId
        if (nameEditId != null) {
            NameEditDialog(
                artistId = nameEditId,
                currentNames = nameIndex.candidateOf(nameEditId).names,
                // 行の欄に入力済みで、まだ登録していない名義(削除と一緒に登録する)
                pendingAdds = nameEditRow?.let { r ->
                    (listOf(r.name) + r.aliases)
                        .filter { !isBlankName(it) && normalizeName(it) !in r.registeredNorms }
                        .map { it.trim() }
                        .distinctBy { normalizeName(it) }
                } ?: emptyList(),
                songCount = nameIndex.songCountOf(nameEditId),
                othersNotice = { v ->
                    nameIndex.holdersOf(normalizeName(v))
                        .filter { it != nameEditId && it != UNKNOWN_ARTIST_ID }
                        .map { y -> "[注意] 作者${nameIndex.labelOf(y)}(${nameIndex.songCountOf(y)}曲)にも登録されています" }
                },
                working = nameEditWorking,
                errorMessage = nameEditError,
                onApply = { remove, add -> executeNameEdit(nameEditId, remove, add) },
                onDismiss = { nameEditRowKey = null }
            )
        }
        // 作者の分割(実行すると、バックアップを書き出してから分割する。取り消せない)
        val splitId = splitSourceId
        if (splitRowKey != null && splitId != null) {
            AuthorSplitDialog(
                sourceId = splitId,
                sourceNames = nameIndex.candidateOf(splitId).names,
                songCount = nameIndex.songCountOf(splitId),
                fields = splitFields,
                index = nameIndex,
                working = splitWorking,
                errorMessage = splitError,
                onChange = { updateSplitField(it) },
                onRemove = { key -> splitFields = splitFields.filter { it.key != key } },
                onAdd = {
                    splitFields = splitFields + emptyAuthorRow(nextSplitKey)
                    nextSplitKey += 1
                },
                onSearch = { startSplitSearch(it) },
                onExecute = { executeSplit() },
                onDismiss = { closeSplit() }
            )
        }
        // 分割先の🔍の候補(1人だけ選べる)
        val splitSearchRow = splitFields.firstOrNull { it.key == splitSearchKey }
        if (splitSearchRow != null) {
            AuthorSearchDialog(
                candidates = splitSearchResult,
                initialIds = listOfNotNull(splitSearchRow.artistId).toSet(),
                initialNew = splitSearchRow.createNew,
                onConfirm = { newSelected, picked ->
                    when {
                        newSelected -> updateSplitField(splitSearchRow.asNewArtist())
                        picked.isNotEmpty() -> updateSplitField(splitSearchRow.linkedTo(picked.first()))
                    }
                    splitSearchKey = null
                },
                onDismiss = { splitSearchKey = null },
                title = "分割先の候補",
                multi = false
            )
        }
        // 関連性を選ぶ(行の key と、その行の何番目の関連性欄か)
        relationPickTarget?.let { (rowKey, slot) ->
            val current = form.contents.firstOrNull { it.key == rowKey }?.roles?.getOrNull(slot)
            RolePickerDialog(
                choices = relationChoices,
                selected = current,
                onPick = { rel ->
                    form.contents.firstOrNull { it.key == rowKey }?.let { r ->
                        updateContentRow(r.copy(roles = r.roles.mapIndexed { i, v -> if (i == slot) rel else v }))
                    }
                    relationPickTarget = null
                },
                onAddChoice = { showAddRelation = true },
                onDismiss = { relationPickTarget = null },
                title = "関連性を選ぶ"
            )
        }
        // 関連性の選択肢を追加する
        if (showAddRelation) {
            AddChoiceDialog(
                title = "関連性の選択肢を追加",
                onAdd = { text ->
                    val r = addChoice(context, CHOICE_KEY_RELATION, text)
                    if (r == AddChoiceResult.Added) relationChoices = loadChoices(context, CHOICE_KEY_RELATION)
                    r
                },
                onDismiss = { showAddRelation = false }
            )
        }
        // コンテンツの🔍の候補
        val contentTarget = form.contents.firstOrNull { it.key == contentSearchKey }
        if (contentTarget != null) {
            AuthorSearchDialog(
                candidates = contentSearchResult,
                initialIds = (listOfNotNull(contentTarget.artistId) + contentTarget.mergeIds).toSet(),
                initialNew = contentTarget.createNew,
                onConfirm = { newSelected, picked ->
                    when {
                        newSelected -> updateContentRow(contentTarget.asNewArtist())
                        picked.size == 1 -> updateContentRow(contentTarget.linkedTo(picked.first()))
                        picked.size >= 2 -> updateContentRow(contentTarget.linkedToMany(picked))
                    }
                    contentSearchKey = null
                },
                onDismiss = { contentSearchKey = null },
                title = "コンテンツの候補",
                newDetail = "保存時に新しいコンテンツを作ります"
            )
        }
        // 標準表記・親コンテンツの設定
        val settingsRow = form.contents.firstOrNull { it.key == settingsRowKey }
        val settingsId = settingsRow?.artistId
        if (settingsRow != null && settingsId != null) {
            // 既存のコンテンツ: 押した時点ですぐDBに反映する
            ContentSettingsDialog(
                contentId = settingsId,
                parentId = contentIndex.parentOf(settingsId),
                index = contentIndex,
                // 行に入力済みで、まだ登録していない名前(標準表記の候補に出す)
                pendingNames = settingsRow.pendingNames(),
                message = settingsMessage,
                onSetPrimary = { setContentPrimary(settingsId, it) },
                onSetParent = { setContentParent(settingsId, it) },
                onDismiss = { settingsRowKey = null }
            )
        } else if (settingsRow != null && settingsRow.createNew) {
            // 新規作成さん: 親は行に覚えるだけ。DBに書くのは曲の保存のとき(SongEditSave.kt)
            ContentSettingsDialog(
                contentId = null,
                parentId = settingsRow.newParentId,
                index = contentIndex,
                pendingNames = emptyList(),
                message = null,
                onSetPrimary = {},
                onSetParent = { p -> updateContentRow(settingsRow.copy(newParentId = p)) },
                onDismiss = { settingsRowKey = null }
            )
        }
        // コンテンツの「誤った表記を削除」(作者の「誤った名義を削除」と共通のダイアログ)
        val cNameEditRow = form.contents.firstOrNull { it.key == contentNameEditKey }
        val cNameEditId = cNameEditRow?.artistId
        if (cNameEditId != null) {
            NameEditDialog(
                artistId = cNameEditId,
                currentNames = contentIndex.namesOf(cNameEditId),
                pendingAdds = cNameEditRow.pendingNames(),
                songCount = contentIndex.songCountOf(cNameEditId),
                othersNotice = { v ->
                    contentIndex.holdersOf(normalizeName(v)).filter { it != cNameEditId }.map { y ->
                        "[注意] コンテンツ${contentIndex.labelOf(y)}(${contentIndex.songCountOf(y)}曲)にも登録されています"
                    }
                },
                working = contentNameEditWorking,
                errorMessage = contentNameEditError,
                onApply = { remove, add -> executeContentNameEdit(cNameEditId, remove, add) },
                onDismiss = { contentNameEditKey = null },
                kind = "表記",
                aliasField = "表記揺れ欄",
                owner = "コンテンツ"
            )
        }
        // 統合の確認(実行すると、バックアップを書き出してから統合する。取り消せない)
        mergeRequest?.let { req ->
            MergeConfirmDialog(
                request = req,
                working = merging,
                errorMessage = mergeError,
                onExecute = { executeMerge() },
                onCancel = { mergeRequest = null }
            )
        }
    }
}

// ============================================================
// ダイアログ
// ============================================================

// 保存を押したときに出る、注意・警告の一覧。
// 注意だけ: [戻る][全て無視] / 警告もある: [戻る]のみ
@Composable
private fun IssueDialog(issues: List<Issue>, onBack: () -> Unit, onIgnoreAll: () -> Unit) {
    val hasWarning = issues.any { it.severity == Severity.Warning }
    AlertDialog(
        onDismissRequest = onBack,
        containerColor = AppColors.Black,
        title = {
            Text(if (hasWarning) "保存できません" else "確認してください", color = AppColors.White)
        },
        text = {
            Column {
                issues.forEach {
                    Text(
                        "${issueLabel(it.severity)} ${it.message}",
                        color = AppColors.White,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        },
        confirmButton = { if (!hasWarning) AppButton("全て無視", onIgnoreAll) },
        dismissButton = { AppButton("戻る", onBack) }
    )
}

// 確度のダイアログ。ボタン4つ + 手入力
@Composable
private fun ConfidenceDialog(onPick: (Double) -> Unit, onBack: () -> Unit) {
    var manualText by remember { mutableStateOf("") }
    val manual = parseConfidence(manualText) // 0〜1でなければ null

    AlertDialog(
        onDismissRequest = onBack,
        containerColor = AppColors.Black,
        title = { Text("どのくらい確認できましたか?", color = AppColors.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 左に文字、右に数字。数字は小数2桁にそろえて、右端で縦に揃うようにしている
                ConfidenceButton("自信なし", "0.01") { onPick(0.01) }
                ConfidenceButton("ちょい自信", "0.40") { onPick(0.4) }
                ConfidenceButton("大体OK", "0.80") { onPick(0.8) }
                ConfidenceButton("完璧", "1.00") { onPick(1.0) }
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EditTextField(
                        value = manualText,
                        onValueChange = { manualText = it },
                        severity = null,
                        modifier = Modifier.weight(1f)
                    )
                    AppButton(
                        "適用して保存",
                        { if (manual != null) onPick(manual) },
                        enabled = manual != null
                    )
                }
                if (manualText.isNotBlank() && manual == null) {
                    Text("0〜1で選んでください", color = AppColors.White)
                }
            }
        },
        confirmButton = {},
        dismissButton = { AppButton("戻る", onBack) }
    )
}

// 確度のボタン。左に文字、右に数字を置く(文字と数字の間は最低 24dp あける)
@Composable
private fun ConfidenceButton(label: String, number: String, onClick: () -> Unit) {
    AppButtonFrame(onClick, Modifier.fillMaxWidth(), enabled = true, red = false) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = AppColors.White, modifier = Modifier.padding(end = 24.dp))
            // "tnum" = 数字の幅をそろえる設定
            Text(number, color = AppColors.White, style = TextStyle(fontFeatureSettings = "tnum"))
        }
    }
}

// 変更ありで戻ろうとしたときの確認
@Composable
private fun LeaveDialog(onSaveAndClose: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = AppColors.Black,
        title = { Text("変更があります", color = AppColors.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("保存して戻る", onSaveAndClose, Modifier.fillMaxWidth())
                AppButton("保存せず戻る", onDiscard, Modifier.fillMaxWidth(), red = true)
                AppButton("キャンセル", onCancel, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {}
    )
}

// 修正画面の「音量」欄の下に出す、測った値の説明。
// trackPeak が null なら未測定([バックアップ]画面の[音量を測る]で測れる)
private fun loudnessInfoText(song: Song): String {
    val peak = song.trackPeak ?: return "まだ音量を測っていません(バックアップ画面の[音量を測る]で測れます)"
    val lufs = song.loudnessLufs?.let { "%.1f LUFS".format(it) } ?: "ほぼ無音"
    val peakDb = if (peak > 0.0) "%.1f dBFS".format(20 * kotlin.math.log10(peak)) else "-∞ dBFS"
    val gain = playbackGainDb(song.loudnessLufs, song.trackPeak, song.volumeChoice)
    return "測った大きさ: $lufs / ピーク: $peakDb\n(保存済みの好みで再生すると %+.1f dB)".format(gain)
}
