package com.example.aleatorolmusic
/*
開発用
フォルダを選んで取り込み、結果の確認ができる開発用の画面
*/
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

fun listFileNames(context: Context, treeUri: Uri): List<String> {
    val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
    val names = mutableListOf<String>()
    context.contentResolver.query(
        childrenUri,
        arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        ),
        null, null, null
    )?.use { c ->
        while (c.moveToNext()) {
            val name = c.getString(0)
            val mime = c.getString(1)
            if (mime != DocumentsContract.Document.MIME_TYPE_DIR) names += name
        }
    }
    return names
}
@Composable
fun ImportCheckScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<ImportPreset?>(null) }
    var message by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<CreditRow>>(emptyList()) }
    var skipped by remember { mutableStateOf<List<String>>(emptyList()) }
    var top by remember { mutableStateOf<List<NameCount>>(emptyList()) }
    var multi by remember { mutableStateOf<List<NameCount>>(emptyList()) }
    var cand by remember { mutableStateOf<List<Pair<ArtistName, ArtistName>>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val preset = pending
        if (uri != null && preset != null) {
            scope.launch {
                val db = AppDatabase.get(context)
                val names = withContext(Dispatchers.IO) { listFileNames(context, uri) }
                val r = withContext(Dispatchers.IO) { importSongs(db, names, preset) }
                val dao = db.artistDao()
                message = "追加${r.added} / 重複${r.duplicate} / 音声以外${r.notAudio} / " +
                "要確認スキップ${r.skippedCheck.size} / 新規作者${r.newArtists} / 新規コンテンツ${r.newContents}\n" +
                "DB合計: 曲${dao.songCount()}件 / 作者${dao.artistCount()}人 / " +
                "コンテンツ${db.contentDao().contentCount()}個"
                skipped = r.skippedCheck
                rows = dao.sampleCredits() + db.contentDao().sampleContents()
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 48.dp, start = 16.dp, end = 16.dp)) {
        Row {
            listOf("A" to presetA, "B" to presetB, "C" to presetC, "D" to presetD).forEach { (label, preset) ->
                Button(onClick = { pending = preset; launcher.launch(null) }) { Text(label) }
            }
        }
        Button(onClick = {
            scope.launch {
                val dao = AppDatabase.get(context).artistDao()
                top = withContext(Dispatchers.IO) { dao.topArtists() }
                multi = withContext(Dispatchers.IO) { dao.maybeMultiple() }
            }
        }) { Text("作者を調べる") }
        Button(onClick = {
        scope.launch {
                val dao = AppDatabase.get(context).artistDao()
                cand = withContext(Dispatchers.IO) { mergeCandidates(dao.allNames()) }
                }
                }) { Text("統合候補を探す") }

        Text(message)
        LazyColumn {
            items(skipped) { Text("要確認: $it") }
            items(rows) { Text("${it.title} / ${it.role} / ${it.name}") }

            if (top.isNotEmpty()) {
                item { Text("\n■曲数の多い作者 上位30") }
                items(top) { Text("${it.cnt}曲: ${it.name}") }
            }
            if (multi.isNotEmpty()) {
                item { Text("\n■複数人かもしれない名義（${multi.size}件・最大100件）") }
                items(multi) { Text(it.name) }
            }
            if (cand.isNotEmpty()) {
                item { Text("\n■統合候補（${cand.size}組）") }
                items(cand) { (a, b) -> Text("${a.name}  ⇔  ${b.name}") }
                }
        }
    }
}