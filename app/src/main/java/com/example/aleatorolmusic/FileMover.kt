package com.example.aleatorolmusic
/*
ファイルの移動と、ファイル名まわりの道具。
・同じ記憶装置の中の移動は File.renameTo = 中身はコピーせず「置いてある場所の記録」だけを書き換える(一瞬)
・別の記憶装置(内部ストレージ → SDカードなど)へは renameTo が使えないので、
  コピー → 大きさを確認 → 元を削除 の順で行う。途中で失敗したら、コピーを消して元を残す
・ファイル名は UTF-8 で 255 バイトまで(日本語は1文字3バイト)。超える分は後ろから削る
*/
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

const val MAX_FILE_NAME_BYTES = 255

fun utf8Size(s: String): Int = s.toByteArray(Charsets.UTF_8).size

// s を UTF-8 で maxBytes バイト以内になるまで、後ろから削る(文字の途中では切らない)
fun truncateUtf8(s: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    val sb = StringBuilder()
    var bytes = 0
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val size = when {
            cp < 0x80 -> 1
            cp < 0x800 -> 2
            cp < 0x10000 -> 3
            else -> 4
        }
        if (bytes + size > maxBytes) break
        sb.appendCodePoint(cp)
        bytes += size
        i += Character.charCount(cp)
    }
    return sb.toString()
}

// 末尾が「.」や空白だと、FAT系のSDカードやWindowsで扱えないので、末尾に続くそれらを「_」に置き換える
fun replaceTrailingDotsAndSpaces(s: String): String {
    val sb = StringBuilder(s)
    var i = sb.length - 1
    while (i >= 0 && (sb[i] == '.' || sb[i] == ' ')) {
        sb.setCharAt(i, '_')
        i--
    }
    return sb.toString()
}

// ファイル名に使えない文字(FAT系のSDカードでも使えない文字と、制御文字)を「_」にする。
// 末尾が「.」や空白になる場合も「_」にする
fun sanitizeFileName(s: String): String {
    val sb = StringBuilder()
    for (ch in s) {
        sb.append(if (ch in "\\/:*?\"<>|" || ch.code < 0x20 || ch.code == 0x7F) '_' else ch)
    }
    return replaceTrailingDotsAndSpaces(sb.toString())
}

// "abc.mp3" → ("abc", ".mp3")。拡張子が無ければ ext は ""
fun splitExtension(name: String): Pair<String, String> {
    val i = name.lastIndexOf('.')
    return if (i <= 0) name to "" else name.substring(0, i) to name.substring(i)
}

// dir の中で、まだ無いファイル名を返す。
// stem が重なっていたら「 (2)」「 (3)」…を付ける。255 バイトを超えるときは、stem の後ろを削って収める
fun availableName(dir: File, stem: String, ext: String): String {
    val base = if (stem.isBlank()) "名無し" else stem
    val extBytes = utf8Size(ext)
    var n = 1
    while (n <= 10000) {
        val suffix = if (n == 1) "" else " ($n)"
        val room = MAX_FILE_NAME_BYTES - extBytes - utf8Size(suffix)
        val name = truncateUtf8(base, room) + suffix + ext
        if (!File(dir, name).exists()) return name
        n++
    }
    throw IOException("重複しない名前を作れません: $base")
}

// 置き場のファイル名(拡張子をのぞく部分)を作る。
// 形: 楽曲ID.曲名.表示作者.コンテンツ代表名.コンテンツ代表名…(拡張子は呼び出し側で付ける)
//  ・空のもの(曲名が無題、表示作者が空欄など)は飛ばす
//  ・使えない文字は「_」にする。長すぎるときは、後ろ(コンテンツ側)から容赦なく削る
//  ・削った結果、末尾が「.」や空白になったら「_」にする
// extWithDot は拡張子(例 ".m4a")。255 バイトに収めるために、その分を引いて削る
fun buildLibraryStem(
    id: Long,
    title: String,
    displayAuthor: String,
    contentNames: List<String>,
    extWithDot: String
): String {
    val parts = mutableListOf(id.toString())
    for (p in listOf(title, displayAuthor) + contentNames) {
        val s = sanitizeFileName(p.trim())
        if (s.isNotEmpty()) parts += s
    }
    val joined = parts.joinToString(".")
    return replaceTrailingDotsAndSpaces(truncateUtf8(joined, MAX_FILE_NAME_BYTES - utf8Size(extWithDot)))
}

// ファイル名に書くコンテンツの並び(buildLibraryStem の contentNames の順番を決める)。
// directIds: 曲に直接紐づけたコンテンツのID / parents: コンテンツID → 親のID(親なしは null)。
// 戻り値の並び:
//   1. 直接紐づけたコンテンツ(ID の小さい順。重複は1回だけ)
//   2. その祖先(親、祖父母、…)で、1に入っていないもの。
//      直接のものに近い順(親 → 祖父母 → …)。同じ近さどうしは ID の小さい順
// 親子が循環していても止まる(一度見たIDは、もう見ない)
fun fileNameContentIds(directIds: List<Long>, parents: Map<Long, Long?>): List<Long> {
    val direct = directIds.distinct().sorted()
    val seen = LinkedHashSet<Long>(direct)
    val result = direct.toMutableList()
    var level = direct
    while (level.isNotEmpty()) {
        // 1つ上の世代(まだ見ていないものだけ)
        val next = level.mapNotNull { parents[it] }.distinct().sorted().filter { seen.add(it) }
        result += next
        level = next
    }
    return result
}

// src を dest へ移す(dest は、まだ無いファイルの場所)。失敗したら例外。失敗時は src が残る
fun moveFileTo(src: File, dest: File) {
    if (dest.exists()) throw IOException("移し先にすでに同じ名前のファイルがあります")
    dest.parentFile?.mkdirs()
    if (src.renameTo(dest)) return   // 同じ記憶装置なら、これで終わり

    // 別の記憶装置など: コピーして、大きさを確認して、元を消す
    try {
        FileOutputStream(dest).use { out ->
            src.inputStream().use { input -> input.copyTo(out) }
            out.fd.sync()   // 書き込みを確実に記憶装置へ出す
        }
        if (dest.length() != src.length()) throw IOException("コピーしたファイルの大きさが元と合いません")
    } catch (e: Exception) {
        dest.delete()
        throw e
    }
    if (!src.delete()) {
        dest.delete()
        throw IOException("元のファイルを消せませんでした(コピーは取り消しました)")
    }
}

class MoveFailure(val name: String, val reason: String)
class MoveResult(val moved: List<File>, val failures: List<MoveFailure>)

// 選んだファイルを、全部まとめて入力フォルダへ移す(1つ失敗しても、残りは続ける)。
// ・すでに入力フォルダの中にあるものは、移さずに成功扱い
// ・置き場の中のもの(登録済みの曲)は失敗扱い
// 名前が重なるときは「 (2)」を付ける。移した先は入力フォルダの直下
fun moveFilesToInput(dirs: StorageDirs, files: List<File>): MoveResult {
    val moved = mutableListOf<File>()
    val failures = mutableListOf<MoveFailure>()
    for (src in files) {
        try {
            if (!src.isFile) throw IOException("ファイルが見つかりません")
            if (dirs.isInLibrary(src)) throw IOException("登録済みの曲です(置き場の中のファイルは移せません)")
            if (dirs.isInInput(src)) {
                moved += src
                continue
            }
            val (stem, ext) = splitExtension(src.name)
            val dest = File(dirs.input, availableName(dirs.input, stem, ext))
            moveFileTo(src, dest)
            moved += dest
        } catch (e: Exception) {
            failures += MoveFailure(src.name, e.message ?: e.toString())
        }
    }
    return MoveResult(moved, failures)
}
