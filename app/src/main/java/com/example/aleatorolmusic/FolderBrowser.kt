package com.example.aleatorolmusic
/*
自前のフォルダ・ファイル選択画面。
システムの選択画面(SAF)は、他の場所へファイルを「移動」するのに必要な権限が付かないので使わない。
・Folder モード: フォルダを1つ選ぶ(保存場所を決めるときに使う)
・Files モード : 音声ファイルを複数選ぶ(フォルダをまたいで選べる)。選んだものは、フォルダを移動しても残る
一番上(currentDir = null)は、内部ストレージやSDカードの一覧。
見た目:
・「やめる」は右上の赤い×(押し間違えやすい「↑ 上へ」とは離している)
・フォルダは青いアイコン。選ばれているファイルは、背景を PureBlack にする
*/
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class BrowserMode { Folder, Files }

// 一覧の1行分。フォルダかどうか・選べないかどうかは、読み込みのときに調べておく(描くたびに調べないため)
private class BrowserEntry(val file: File, val isDir: Boolean, val blocked: Boolean)

// dir の中身を一覧にする(フォルダが先、名前順)。読めなければ null
private fun listBrowserEntries(
    dir: File,
    mode: BrowserMode,
    isBlocked: (File) -> Boolean
): List<BrowserEntry>? {
    val all = dir.listFiles() ?: return null
    val visible = all.filter { !it.name.startsWith(".") }
    val folders = visible.filter { it.isDirectory }
        .sortedBy { it.name.lowercase() }
        .map { BrowserEntry(it, true, isBlocked(it)) }
    val files = if (mode == BrowserMode.Files) {
        visible.filter { it.isFile && it.extension.lowercase() in IMPORTABLE_EXTENSIONS }
            .sortedBy { it.name.lowercase() }
            .map { BrowserEntry(it, false, isBlocked(it)) }
    } else {
        emptyList()
    }
    return folders + files
}

// 右上の「やめる」ボタン(赤い丸に×)
@Composable
private fun CloseButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(AppColors.Red)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "やめる",
            tint = AppColors.White
        )
    }
}

@Composable
fun FileBrowser(
    title: String,
    mode: BrowserMode,
    volumeRoots: List<File>,          // 一番上に出す記憶装置
    startDir: File?,                  // 最初に開く場所(null なら一番上)
    contentPadding: PaddingValues,    // 上のバーや再生ボタンに隠れない余白
    onCancel: () -> Unit,
    onPickFolder: (File) -> Unit = {},
    onPickFiles: (List<File>) -> Unit = {},
    isBlocked: (File) -> Boolean = { false },   // true のものは選べない(薄く表示)
    backEnabled: Boolean = true       // false の間は、戻るボタンに反応しない(隠れているとき用)
) {
    var currentDir by remember { mutableStateOf(startDir) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }   // 選んだファイルの絶対パス
    var entries by remember { mutableStateOf<List<BrowserEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var readFailed by remember { mutableStateOf(false) }

    // 開いている場所が変わったら、中身を読み直す
    LaunchedEffect(currentDir) {
        val dir = currentDir
        if (dir == null) {
            entries = emptyList()
            readFailed = false
            return@LaunchedEffect
        }
        loading = true
        readFailed = false
        val list = withContext(Dispatchers.IO) { listBrowserEntries(dir, mode, isBlocked) }
        if (list == null) {
            readFailed = true
            entries = emptyList()
        } else {
            entries = list
        }
        loading = false
    }

    // 1つ上へ。記憶装置の一番上からさらに上へ行くと、記憶装置の一覧に戻る
    fun goUp() {
        val dir = currentDir ?: return
        currentDir = if (volumeRoots.any { it.absolutePath == dir.absolutePath }) null else dir.parentFile
    }

    BackHandler(enabled = backEnabled) {
        if (currentDir == null) onCancel() else goUp()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColors.Black)
            .padding(
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding()
            )
    ) {
        // 見出し(左)と、やめるボタン(右上)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = AppColors.White, fontSize = 18.sp)
                Text(
                    currentDir?.absolutePath ?: "場所を選んでください",
                    color = AppColors.DarkWhite,
                    fontSize = 12.sp
                )
            }
            CloseButton(onCancel)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            AppButton("↑ 上へ", { goUp() }, enabled = currentDir != null, compact = true)
        }

        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val dir = currentDir
            if (dir == null) {
                // 記憶装置の一覧
                items(volumeRoots, key = { it.absolutePath }) { root ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { currentDir = root }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null,
                            tint = AppColors.LightBlue,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            "${volumeLabel(root)}\n${root.absolutePath}",
                            color = AppColors.White,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp)
                        )
                    }
                }
            } else {
                if (readFailed) {
                    item {
                        Text(
                            "このフォルダの中身を読めません",
                            color = AppColors.White,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else if (!loading && entries.isEmpty()) {
                    item {
                        Text("(空です)", color = AppColors.DarkWhite, modifier = Modifier.padding(16.dp))
                    }
                }
                items(entries, key = { it.file.absolutePath }) { e ->
                    val checked = e.file.absolutePath in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // 選ばれている行は、背景を PureBlack にして目立たせる
                            .background(if (checked) AppColors.PureBlack else Color.Transparent)
                            .clickable(enabled = !e.blocked) {
                                if (e.isDir) {
                                    currentDir = e.file
                                } else {
                                    val p = e.file.absolutePath
                                    selected = if (checked) selected - p else selected + p
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (e.isDir) Icons.Default.Folder else Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = when {
                                e.blocked -> AppColors.DarkWhite
                                e.isDir -> AppColors.LightBlue   // フォルダは青
                                else -> AppColors.White
                            },
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            e.file.name + if (e.blocked) "(ここは選べません)" else "",
                            color = if (e.blocked) AppColors.DarkWhite else AppColors.White,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp)
                        )
                        if (checked) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "選択中",
                                tint = AppColors.LightBlue,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            when (mode) {
                BrowserMode.Folder -> AppButton(
                    "このフォルダを選ぶ",
                    { currentDir?.let { onPickFolder(it) } },
                    Modifier.fillMaxWidth(),
                    enabled = currentDir != null
                )
                BrowserMode.Files -> AppButton(
                    "選んだ${selected.size}曲を決定",
                    { onPickFiles(selected.sorted().map { File(it) }) },
                    Modifier.fillMaxWidth(),
                    enabled = selected.isNotEmpty()
                )
            }
        }
    }
}
