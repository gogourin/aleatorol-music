package com.example.aleatorolmusic
/*
保存場所(aleatorolmusic フォルダ)の設定と、その中の各フォルダの場所。

フォルダの構成(ルートはユーザーが選ぶ。SDカードでもよい):
  aleatorolmusic/
    入力/      … これから登録する曲を置く。一括取り込みは、この中の音声ファイルを(サブフォルダも含めて)全部対象にする
    置き場/
      曲/      … 登録済みの曲の実体。ファイラーアプリで aleatorolmusic を開いたときに、
                 置き場の中身(数千ファイル)を数えさせて重くならないよう、1段下げている
      作業場(ファイルを入れないで)/
               … 登録のときの書き直し・変換の途中のファイル(.tmp-)を置く。ふだんは空。
                 曲/ の中で作業すると、SDカードでは曲が多いほど書き込みがとても遅くなったため(2026-12-10)。
                 同じ記憶装置の中なので、できあがったら 曲/ へ名前の付け替えだけで移せる
    出力/      … 削除した曲の音声やDBのバックアップなど、アプリが外へ出すもの

DB の song.filePath には、ルートからの相対パス(例: 置き場/曲/12.曲名.m4a)を入れる予定。
ルートを移動しても、別の端末へ引っ越しても、ルートの設定さえ直せば壊れない。

ルートの場所は SharedPreferences「aleatorol_storage」に保存する。
DB の外なので、DBのバックアップ・復元の対象ではない。

GeoGebra で例えると、ここは「基準点の座標」。他の点(各フォルダ)は、基準点からの相対位置で決まる。
*/
import android.content.Context
import android.os.Environment
import java.io.File

const val STORAGE_ROOT_NAME = "aleatorolmusic"   // 「この中に作る」を選んだときのフォルダ名
const val DIR_INPUT = "入力"
const val DIR_LIBRARY = "置き場"
const val DIR_LIBRARY_SONGS = "曲"
const val DIR_LIBRARY_WORK = "作業場(ファイルを入れないで)"
const val DIR_OUTPUT = "出力"

// 取り込める音声の拡張子(小文字)。wav と flac は、登録のときに m4a へ変換する(段階3で作る)
val IMPORTABLE_EXTENSIONS = listOf("mp3", "m4a", "wav", "flac")

private const val PREFS_NAME = "aleatorol_storage"
private const val KEY_ROOT = "root"

// ルートと、その下の各フォルダ
class StorageDirs(val root: File) {
    val input = File(root, DIR_INPUT)
    val library = File(root, DIR_LIBRARY)
    val librarySongs = File(library, DIR_LIBRARY_SONGS)
    val libraryWork = File(library, DIR_LIBRARY_WORK)   // 登録の作業用(ふだんは空)
    val output = File(root, DIR_OUTPUT)

    // file が dir の中(dir 自身も含む)にあるか。.. やリンクを解決した本当の場所で比べる
    private fun isInside(file: File, dir: File): Boolean {
        val d = dir.canonicalPath
        val f = file.canonicalPath
        return f == d || f.startsWith(d + File.separator)
    }

    fun isInInput(file: File): Boolean = isInside(file, input)
    fun isInLibrary(file: File): Boolean = isInside(file, library)

    // ルートからの相対パス("/" 区切り)。ルートの外なら null。DB の filePath に入れる形
    fun toRelativePath(file: File): String? {
        if (!isInside(file, root)) return null
        return file.canonicalFile.relativeTo(root.canonicalFile).invariantSeparatorsPath
    }

    // 相対パス → ファイル
    fun fromRelativePath(relative: String): File = File(root, relative)

    // 入力・置き場/曲・置き場/作業場・出力を(無ければ)作る。成功なら null、失敗なら理由の文
    fun ensureFolders(): String? {
        try {
            for (d in listOf(input, librarySongs, libraryWork, output)) {
                if (!d.isDirectory && !d.mkdirs() && !d.isDirectory) {
                    return "フォルダを作れません: ${d.absolutePath}"
                }
            }
        } catch (e: Exception) {
            return "フォルダを作れません: ${e.message}"
        }
        return null
    }
}

// 保存してあるルートを読む。まだ決めていなければ null
fun loadStorageDirs(context: Context): StorageDirs? {
    val path = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_ROOT, null) ?: return null
    return StorageDirs(File(path))
}

fun saveStorageRoot(context: Context, root: File) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit().putString(KEY_ROOT, root.absolutePath).apply()
}

// ---------- 記憶装置の一覧 ----------

@Suppress("DEPRECATION")
private fun primaryStorageRoot(): File = Environment.getExternalStorageDirectory()

// 内部ストレージと、SDカードなどの一番上のフォルダ。
// アプリ専用の場所(…/Android/data/…)の位置から、記憶装置の一番上を割り出している
fun storageVolumeRoots(context: Context): List<File> {
    val roots = LinkedHashSet<String>()
    for (d in context.getExternalFilesDirs(null)) {
        val p = d?.absolutePath ?: continue
        val i = p.indexOf("/Android/data")
        if (i > 0) roots.add(p.substring(0, i))
    }
    if (roots.isEmpty()) roots.add(primaryStorageRoot().absolutePath)
    return roots.map { File(it) }
}

fun volumeLabel(root: File): String =
    if (root.absolutePath == primaryStorageRoot().absolutePath) "内部ストレージ"
    else "SDカードなど(${root.name})"

// ---------- 音声ファイルの一覧 ----------

// dir の中(サブフォルダも含む)の、取り込める音声ファイルをパス順で返す。「.」で始まるファイルは除く
fun listAudioFilesRecursive(dir: File): List<File> {
    if (!dir.isDirectory) return emptyList()
    return dir.walkTopDown()
        .filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in IMPORTABLE_EXTENSIONS }
        .sortedBy { it.path }
        .toList()
}
