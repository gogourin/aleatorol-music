package com.example.aleatorolmusic
/*
尋常ならざるモードの画面(仮)。
・DBのバックアップの書き出し・戻す
・DBにない曲を入力へ吐き出す(置き場にあるのに、DBの曲から指されていないファイルを、入力フォルダへ戻す)
  中身は Registrar.kt の scanOrphans / releaseOrphans。
  押す → 数えて確認ダイアログ → [実行]で戻す、の2段階。自動ではやらない
*/

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues

@Composable
fun BackupScreen(contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }

    // ---- DBにない曲の吐き出し ----
    var orphanWorking by remember { mutableStateOf(false) }          // 数えている・戻している最中
    var orphanConfirm by remember { mutableStateOf<OrphanScan?>(null) } // 確認ダイアログに出す数(null = 出さない)
    var orphanMessage by remember { mutableStateOf("") }

    // 押したとき: 保存場所と許可を確かめて、数を数える(まだ何も動かさない)
    fun startOrphanScan() {
        val dirs = loadStorageDirs(context)
        if (dirs == null) {
            orphanMessage = "保存場所が決まっていません(登録モードで決めてください)"
            return
        }
        if (!hasAllFilesAccess()) {
            orphanMessage = "全ファイルへのアクセスが許可されていません(登録モードで許可してください)"
            return
        }
        orphanWorking = true
        orphanMessage = ""
        scope.launch {
            try {
                val scan = withContext(Dispatchers.IO) { scanOrphans(AppDatabase.get(context), dirs) }
                if (scan.orphans.isEmpty() && scan.temps.isEmpty()) {
                    orphanMessage = "DBにない曲はありません"
                } else {
                    orphanConfirm = scan
                }
            } catch (e: Exception) {
                orphanMessage = "調べられませんでした: ${e.message}"
            } finally {
                orphanWorking = false
            }
        }
    }

    // 確認ダイアログの[実行]
    fun runOrphanRelease() {
        val dirs = loadStorageDirs(context) ?: return
        orphanConfirm = null
        orphanWorking = true
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { releaseOrphans(AppDatabase.get(context), dirs) }
                val sb = StringBuilder("入力フォルダへ戻しました: ${r.released}曲")
                if (r.failed > 0) sb.append(" / 戻せなかった: ${r.failed}曲(置き場に残っています)")
                if (r.tempsDeleted > 0) sb.append(" / 中途半端なファイルを消しました: ${r.tempsDeleted}個")
                orphanMessage = sb.toString()
            } catch (e: Exception) {
                orphanMessage = "失敗: ${e.message}"
            } finally {
                orphanWorking = false
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                message = try {
                    withContext(Dispatchers.IO) { exportDatabase(context, uri) }
                    "書き出しました"
                } catch (e: Exception) {
                    "失敗: ${e.message}"
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                message = try {
                    val ok = withContext(Dispatchers.IO) { stageRestore(context, uri) }
                    if (ok) "予約しました。アプリを完全に閉じて（履歴から消して）開き直すと反映されます"
                    else "SQLiteのファイルではないようです。何も変更していません"
                } catch (e: Exception) {
                    "失敗: ${e.message}"
                }
            }
        }
    }

Column(
    Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())   // 先にスクロール
        .padding(contentPadding)                 // その内側に余白
        .padding(16.dp)
) {
        Button(onClick = { exportLauncher.launch(backupFileName()) }) { Text("バックアップを書き出す") }
        Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("バックアップから戻す") }
        Text(message)

        // ---- DBにない曲を入力へ吐き出す ----
        Button(onClick = { startOrphanScan() }, enabled = !orphanWorking) {
            Text(if (orphanWorking) "調べています…" else "DBにない曲を入力へ吐き出す")
        }
        Text(orphanMessage)
        repeat(30) { Text("テスト行 $it") }
        Text(
            "\n・書き出し先は、アプリを消しても残る場所（Download、クラウドなど）にしてください。\n" +
            "・戻すのは、書き出したときと同じ版のアプリでだけ使えます。"
        )
    }

    // 確認ダイアログ(数を見てから実行する)
    orphanConfirm?.let { scan ->
        AlertDialog(
            onDismissRequest = { orphanConfirm = null },
            title = { Text("DBにない曲を入力へ吐き出す") },
            text = {
                Text(
                    "置き場にあるのに、DBの曲から指されていないファイルが ${scan.orphans.size}個 あります。\n" +
                        "入力フォルダへ戻します(名前は置き場の形のまま)。" +
                        (if (scan.temps.isNotEmpty()) "\n登録の途中で止まった中途半端なファイル ${scan.temps.size}個 は消します。" else "") +
                        "\n\nこれからバックアップを戻す予定なら、戻したあとに実行してください" +
                        "(戻すと、DBから指される曲が変わるため)。"
                )
            },
            confirmButton = { Button(onClick = { runOrphanRelease() }) { Text("実行") } },
            dismissButton = { Button(onClick = { orphanConfirm = null }) { Text("やめる") } }
        )
    }
}