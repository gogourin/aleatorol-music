package com.example.aleatorolmusic
/*
再生バッグ語を試すための「仮の画面」(前提書の X1・X2)。検索モードに置いている。
  「検査」: 正しい式か、最初のエラー1件(位置・原因・直し方)を出す。
  「評価」: 検査して、通れば DB の曲で評価し、当たった曲数・かかった時間・曲の一覧を出す。
           RAND を含む式は、押すたびに結果が変わる。
一覧には、曲ID・曲名・表示作者・作者IDの全部・コンテンツIDの全部を出す(多いときは最初の200曲だけ)。

本物の検索モード(前提書の Q1)を作るときに、この画面は置き換える。
*/
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一覧に出す曲の数の上限 */
private const val BAG_SHOW_MAX = 200

/** 一覧の1行分 */
private class BagRow(val song: BagSong, val artistIds: List<Long>, val contentIds: List<Long>)

/** 評価の結果(画面に出す分) */
private class BagShown(val count: Int, val millis: Long, val rows: List<BagRow>)

@Composable
fun BagTestScreen(contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // ---------- 状態 ----------
    var expression by remember { mutableStateOf("") }                  // 入力中の式
    var checked by remember { mutableStateOf<BagCheckResult?>(null) }  // 最後に検査した結果(まだなら null)
    var checkedText by remember { mutableStateOf("") }                 // 最後に検査した式(入力を変えたら結果を消すため)
    var shown by remember { mutableStateOf<BagShown?>(null) }          // 最後に評価した結果
    var working by remember { mutableStateOf(false) }                  // 評価中
    var failure by remember { mutableStateOf<String?>(null) }          // 評価中に起きた想定外のエラー

    // 入力を変えたら、前の結果は古くなるので出さない
    val upToDate = checkedText == expression
    val result = checked?.takeIf { upToDate }

    /** 検査だけ */
    fun runCheck(): BagCheckResult {
        focusManager.clearFocus()
        val r = bagCheck(expression)
        checked = r
        checkedText = expression
        shown = null
        failure = null
        return r
    }

    /** 検査して、通れば評価する(DB を読むので裏のスレッドで) */
    fun runEvaluate() {
        val r = runCheck()
        val plan = r.plan ?: return
        working = true
        scope.launch {
            try {
                shown = withContext(Dispatchers.IO) {
                    val dao = db.bagDao()
                    val t0 = System.nanoTime()
                    val ev = BagEvaluator(RoomBagSource(dao)).evaluate(plan)
                    val millis = (System.nanoTime() - t0) / 1_000_000
                    // 一覧に出す分だけ、作者IDとコンテンツIDを読む
                    val head = ev.songs.take(BAG_SHOW_MAX)
                    val ids = head.map { it.id }
                    val artists = dao.creditsOf(ids).groupBy({ it.songId }, { it.artistId })
                    val contents = dao.contentsOf(ids).groupBy({ it.songId }, { it.contentId })
                    val rows = head.map { s ->
                        BagRow(
                            s,
                            artists[s.id].orEmpty().distinct().sorted(),
                            contents[s.id].orEmpty().distinct().sorted()
                        )
                    }
                    BagShown(ev.ids.size, millis, rows)
                }
            } catch (e: Exception) {
                failure = "評価に失敗しました: ${e.message}"
            } finally {
                working = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("再生バッグ語の試し書き(仮の画面)", color = AppColors.White, fontSize = 18.sp)
        Text(
            "例: AND(SRCH(t,5〜200),SRCH(sgnm,'live'))",
            color = AppColors.DarkWhite,
            fontSize = 13.sp
        )

        // エラーがあるときは、入力欄の枠を赤くする
        EditTextField(
            value = expression,
            onValueChange = { expression = it },
            severity = if (result?.error != null) Severity.Notice else null,
            modifier = Modifier.heightIn(min = 120.dp),
            singleLine = false
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("検査", { runCheck() }, enabled = !working)
            AppButton(if (working) "評価中…" else "評価", { runEvaluate() }, enabled = !working)
            AppButton("消す", {
                expression = ""
                checked = null
                shown = null
                failure = null
            }, enabled = !working, red = true)
        }

        // ---------- 検査の結果 ----------
        when {
            result == null -> {}
            result.error != null -> {
                val e = result.error
                Text("[エラー ${e.code}] ${e.display()}", color = AppColors.White)
            }
            else -> {
                val fields = result.usedFields.joinToString(" ") { it.canonical }
                Text("正しい式です。", color = AppColors.White)
                if (fields.isNotEmpty()) {
                    Text("使っている項目: $fields", color = AppColors.DarkWhite, fontSize = 13.sp)
                }
            }
        }

        failure?.let { Text(it, color = AppColors.White) }

        // ---------- 評価の結果 ----------
        val s = shown
        if (s != null && upToDate) {
            val more = if (s.count > s.rows.size) "(最初の${s.rows.size}曲を表示)" else ""
            Text("${s.count}曲です。評価 ${s.millis} ミリ秒$more", color = AppColors.White)
            s.rows.forEach { row -> BagResultRow(row) }
        }
    }
}

/** 一覧の1行。曲ID・曲名、表示作者、作者ID・コンテンツID */
@Composable
private fun BagResultRow(row: BagRow) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text("#${row.song.id}  ${row.song.title}", color = AppColors.White)
        Text(
            "表示作者: ${row.song.displayAuthor.ifEmpty { "(空欄)" }}",
            color = AppColors.DarkWhite,
            fontSize = 13.sp
        )
        Text(
            "作者ID: ${row.artistIds.joinToString(", ").ifEmpty { "なし" }}" +
                "   コンテンツID: ${row.contentIds.joinToString(", ").ifEmpty { "なし" }}",
            color = AppColors.DarkWhite,
            fontSize = 13.sp
        )
    }
}
