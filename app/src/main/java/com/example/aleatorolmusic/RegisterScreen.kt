package com.example.aleatorolmusic
/*
登録モードの画面。
できること:
  ・「すべてのファイルへのアクセス」の許可の確認と、設定画面への案内
  ・保存場所(ルートフォルダ)の決定。入力・置き場/曲・出力 を自動で作る
  ・音声ファイルを選んで、入力フォルダへ「移動」する(元の場所には残らない)
  ・入力フォルダに残っている曲の一覧。タップすると、修正画面(SongEditScreen)が「新しい曲の登録」として開く
      保存を押すまでDBにも置き場にも何も入らない。保存すると、置き場へ移って登録される(Registrar.kt)
  ・開いたとき、前回の登録が途中で止まっていた分(置き場にあるのにDBに無い曲)を入力フォルダへ戻す
active = いま見えているか(許可を待つ確認の繰り返しを、隠れている間は止めるため。戻るボタンの反応にも使う)
*/
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// いま開いている選択画面の種類(null = 開いていない)
private enum class BrowserKind { Root, Files }

// 入力・置き場の読み込み結果
private class ScanResult(
    val error: String?,
    val input: List<File>,
    val libraryCount: Int
)

// 登録できる形式。wav / flac は、登録のときに m4a(AAC)へ変換する
private val REGISTERABLE_EXTENSIONS = IMPORTABLE_EXTENSIONS
private val CONVERTED_EXTENSIONS = listOf("wav", "flac")

@Composable
fun RegisterScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    active: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val roots = remember { storageVolumeRoots(context) }

    // ---------- 状態 ----------
    var allFiles by remember { mutableStateOf(hasAllFilesAccess()) }       // 全ファイルアクセスが許可されているか
    var dirs by remember { mutableStateOf(loadStorageDirs(context)) }       // 保存場所(未設定なら null)
    var browser by remember { mutableStateOf<BrowserKind?>(null) }          // 開いている選択画面
    var pendingRoot by remember { mutableStateOf<File?>(null) }             // 選んだフォルダの使い方を確認中
    var message by remember { mutableStateOf<String?>(null) }               // 結果の表示
    var inputFiles by remember { mutableStateOf<List<File>>(emptyList()) }  // 入力フォルダの中の音声ファイル
    var libraryCount by remember { mutableStateOf(0) }                      // 置き場の曲の数
    var working by remember { mutableStateOf(false) }                       // 移動中・読み込み中
    var refreshTick by remember { mutableStateOf(0) }                       // 増やすと、一覧を読み直す
    var editingReq by remember { mutableStateOf<RegisterRequest?>(null) }   // 登録(修正画面)を開いている曲
    var batchOpen by remember { mutableStateOf(false) }                     // 一括取り込みの画面を開いているか(BatchImportScreen.kt)

    // 許可がまだなら、1秒ごとに確認する(設定画面で許可して戻ってきたら、自動で切り替わる)
    LaunchedEffect(allFiles, active) {
        while (!allFiles && active) {
            delay(1000)
            allFiles = hasAllFilesAccess()
        }
    }

    // 保存場所が決まっていて許可もあるとき: フォルダを(無ければ)作り、一覧と曲数を読む。
    // 登録モードに切り替えたとき(active)にも読み直す(尋常ならざるモードで、DBにない曲を入力へ戻したあとなど)。
    // DBにない曲(孤児)を入力へ戻すのは、ここでは自動でやらない(尋常ならざるモードのボタンで手動。Registrar.kt)
    LaunchedEffect(dirs, allFiles, refreshTick, active) {
        if (!active) return@LaunchedEffect   // 他のモードにいる間は読まない
        val d = dirs
        if (d == null || !allFiles) {
            inputFiles = emptyList()
            libraryCount = 0
            return@LaunchedEffect
        }
        try {
            val r = withContext(Dispatchers.IO) {
                val err = d.ensureFolders()
                ScanResult(
                    err,
                    listAudioFilesRecursive(d.input),
                    listAudioFilesRecursive(d.librarySongs).size
                )
            }
            if (r.error != null) message = r.error
            inputFiles = r.input
            libraryCount = r.libraryCount
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "読み込みに失敗しました: ${e.message}"
        }
    }

    // 保存場所を決める(フォルダを作って、設定を保存する)
    fun applyRoot(root: File) {
        scope.launch {
            val nd = StorageDirs(root)
            val err = withContext(Dispatchers.IO) { nd.ensureFolders() }
            if (err != null) {
                message = err
            } else {
                saveStorageRoot(context, root)
                dirs = nd
                message = "保存場所を設定しました: ${root.absolutePath}"
            }
        }
    }

    // 選んだファイルを入力フォルダへ移す
    fun moveToInput(files: List<File>) {
        val d = dirs ?: return
        working = true
        message = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { moveFilesToInput(d, files) }
                val sb = StringBuilder("入力フォルダへ移した: ${r.moved.size}件")
                if (r.failures.isNotEmpty()) {
                    sb.append(" / 失敗: ${r.failures.size}件")
                    for (f in r.failures) sb.append("\n・${f.name}: ${f.reason}")
                }
                message = sb.toString()
                refreshTick += 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "移動に失敗しました: ${e.message}"
            } finally {
                working = false
            }
        }
    }

    // 入力フォルダの1曲を、登録の修正画面で開く
    fun openForRegister(file: File) {
        val d = dirs ?: return
        if (file.extension.lowercase() !in REGISTERABLE_EXTENSIONS) {
            message = "この形式は登録できません: .${file.extension}"
            return
        }
        if (working) return
        working = true
        message = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { buildRegisterRequest(context, d, file) }
                editingReq = r
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "ファイルを開けません: ${e.message}"
            } finally {
                working = false
            }
        }
    }

    // ---------- 表示 ----------
    val d = dirs
    val kind = browser
    val req = editingReq
    if (batchOpen && d != null) {
        // 一括取り込みの画面。閉じたら一覧を読み直す(入力の曲が減っているので)
        BatchImportScreen(
            dirs = d,
            contentPadding = contentPadding,
            active = active,
            onClose = {
                batchOpen = false
                refreshTick += 1
            }
        )
    } else if (req != null) {
        // 登録の修正画面。曲が変わったら作り直す(key)。保存に成功しても、保存せず戻っても、一覧に戻る
        key(req.source.absolutePath) {
            SongEditScreen(
                songId = 0L,
                onClose = {
                    editingReq = null
                    refreshTick += 1
                },
                contentPadding = contentPadding,
                // 【調査用】登録にかかった時間も出す(Registrar.kt の RegisterTiming)
                onSaved = {
                    message = "登録しました" +
                        (RegisterTiming.lastText?.let { "\n\n【登録にかかった時間】\n$it" } ?: "")
                },
                backEnabled = active,
                register = req
            )
        }
    } else if (kind != null) {
        when (kind) {
            BrowserKind.Root -> FileBrowser(
                title = "保存場所にするフォルダを選んでください",
                mode = BrowserMode.Folder,
                volumeRoots = roots,
                startDir = d?.root?.parentFile,
                contentPadding = contentPadding,
                onCancel = { browser = null },
                onPickFolder = {
                    pendingRoot = it
                    browser = null
                },
                backEnabled = active
            )
            BrowserKind.Files -> FileBrowser(
                title = "登録する曲を選んでください",
                mode = BrowserMode.Files,
                volumeRoots = roots,
                startDir = null,
                contentPadding = contentPadding,
                onCancel = { browser = null },
                onPickFiles = { files ->
                    browser = null
                    moveToInput(files)
                },
                isBlocked = { f -> d != null && d.isInLibrary(f) },   // 登録済みの曲は選べない
                backEnabled = active
            )
        }
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColors.Black)
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                // 末尾に、下の再生ボタンの分の余白をつける(余白もスクロールの一部)
                contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())
            ) {
                item {
                    Text(
                        "楽曲の登録",
                        color = AppColors.White,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }

                if (!isSupportedAndroid()) {
                    item {
                        Text(
                            "この機能は Android 11 以上で使えます。",
                            color = AppColors.White,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                } else if (!allFiles) {
                    // 許可がまだ
                    item {
                        Column(
                            Modifier.padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "曲のファイルを移動するために、「すべてのファイルへのアクセス」の許可が必要です。" +
                                    "[設定を開く]を押して、このアプリを許可してください。" +
                                    "許可してこの画面に戻ると、自動で切り替わります。",
                                color = AppColors.White
                            )
                            AppButton("設定を開く", { openAllFilesAccessSettings(context) }, Modifier.fillMaxWidth())
                            AppButton(
                                "許可したか確認する",
                                { allFiles = hasAllFilesAccess() },
                                Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else {
                    // 保存場所
                    item {
                        Column(
                            Modifier.padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("保存場所", color = AppColors.White)
                            Text(
                                d?.root?.absolutePath ?: "(まだ決めていません)",
                                color = AppColors.DarkWhite,
                                fontSize = 13.sp
                            )
                            AppButton(
                                if (d == null) "保存場所を選ぶ" else "保存場所を変える",
                                { browser = BrowserKind.Root },
                                Modifier.fillMaxWidth()
                            )
                            if (d != null) {
                                Text(
                                    "(場所を変えても、中のファイルは自動では移動しません)",
                                    color = AppColors.DarkWhite,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    if (d != null) {
                        item {
                            Column(
                                Modifier.padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "入力フォルダ: ${inputFiles.size}曲 / 置き場: ${libraryCount}曲",
                                    color = AppColors.White
                                )
                                AppButton(
                                    "ファイルを選んで入力フォルダへ移す",
                                    { browser = BrowserKind.Files },
                                    Modifier.fillMaxWidth(),
                                    enabled = !working
                                )
                                AppButton(
                                    "一括取り込み(入力の曲をまとめて登録)",
                                    { batchOpen = true },
                                    Modifier.fillMaxWidth(),
                                    enabled = !working
                                )
                                if (working) Text("処理中…", color = AppColors.White)
                            }
                        }
                    }
                    message?.let {
                        item {
                            Text(it, color = AppColors.White, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                    if (d != null) {
                        item {
                            Text(
                                "入力フォルダにある曲(タップすると、登録の画面が開きます)",
                                color = AppColors.DarkWhite,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        items(inputFiles, key = { it.absolutePath }) { f ->
                            val converted = f.extension.lowercase() in CONVERTED_EXTENSIONS
                            Text(
                                f.relativeTo(d.input).path + if (converted) "  (登録するとm4aに変換)" else "",
                                color = AppColors.White,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openForRegister(f) }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }

        // 選んだフォルダの使い方の確認
        pendingRoot?.let { chosen ->
            val isVolumeRoot = roots.any { it.absolutePath == chosen.absolutePath }
            RootChoiceDialog(
                chosen = chosen,
                canUseAsIs = !isVolumeRoot,   // 記憶装置の一番上は、そのままは使わせない(散らかるので)
                onMake = {
                    pendingRoot = null
                    applyRoot(File(chosen, STORAGE_ROOT_NAME))
                },
                onUseAsIs = {
                    pendingRoot = null
                    applyRoot(chosen)
                },
                onCancel = { pendingRoot = null }
            )
        }
    }
}

// 選んだフォルダを、どう使うかの確認
@Composable
private fun RootChoiceDialog(
    chosen: File,
    canUseAsIs: Boolean,
    onMake: () -> Unit,
    onUseAsIs: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = AppColors.Black,
        title = { Text("保存場所の決め方", color = AppColors.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("選んだ場所:\n${chosen.absolutePath}", color = AppColors.White)
                AppButton("この中に $STORAGE_ROOT_NAME フォルダを作って使う", onMake, Modifier.fillMaxWidth())
                if (canUseAsIs) {
                    AppButton("このフォルダをそのまま使う", onUseAsIs, Modifier.fillMaxWidth())
                }
                AppButton("キャンセル", onCancel, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {}
    )
}
