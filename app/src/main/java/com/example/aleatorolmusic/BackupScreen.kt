package com.example.aleatorolmusic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
        repeat(30) { Text("テスト行 $it") }
        Text(
            "\n・書き出し先は、アプリを消しても残る場所（Download、クラウドなど）にしてください。\n" +
            "・戻すのは、書き出したときと同じ版のアプリでだけ使えます。"
        )
    }
}