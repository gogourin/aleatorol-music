package com.example.aleatorolmusic
/*
ファイル名を、曲名、コンテンツ、作者、カバーかどうかに切り分ける。
DBには触れず、文字列を読み解くだけ
*/
import java.text.Normalizer

data class ParsedAuthor(val name: String, val role: String)

data class ParsedSong(
    val title: String,
    val contents: List<String>,
    val authors: List<ParsedAuthor>,
    val displayAuthor: String,
    val isCover: Boolean,
    val needsCheck: Boolean
)

private val markerMap = mapOf(
    "⦑1⦒" to "\\", "⦑2⦒" to "/", "⦑3⦒" to ":", "⦑4⦒" to "*", "⦑5⦒" to "?",
    "⦑6⦒" to "\"", "⦑7⦒" to "<", "⦑8⦒" to ">", "⦑9⦒" to "|", "⦑0⦒" to "."
)

private fun decodeMarkers(s: String): String {
    var r = s
    for ((k, v) in markerMap) r = r.replace(k, v)
    return r
}

val knownExt = listOf(".m4a", ".mp3", ".aac", ".flac", ".wav", ".ogg")

// ".mp3.m4a" のように重なっていても全部外す
private fun stripExtensions(name: String): String {
    var s = name
    while (true) {
        val ext = knownExt.firstOrNull { s.endsWith(it, ignoreCase = true) } ?: return s
        s = s.dropLast(ext.length)
    }
}

private val trailingParen = Regex("[(（]([^()（）]*)[)）]\\s*$")

private fun isCoverMark(s: String): Boolean {
    val n = Normalizer.normalize(s, Normalizer.Form.NFKC)   // 半角カナ・全角半角を統一
        .replace(Regex("\\s"), "")
        .replace(Regex("[ーｰ―‐‑–—−-]"), "ー")            // 長音に見える記号を統一
    return n == "カバー"
}
private val authorCoverRegex = Regex("^(.*?)\\s*cover\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE)

fun parseFileName(raw: String): ParsedSong {
    val base = stripExtensions(raw)
    var needsCheck = base.count { it == '■' } != 1

    val idx = base.indexOf('■')
    val left = if (idx >= 0) base.substring(0, idx) else base
    val right = decodeMarkers(if (idx >= 0) base.substring(idx + 1) else "").trim()

    // 先に ⦑1⦒ で分けてから、各部分の記号を戻す
    val leftParts = left.split("⦑1⦒").map { decodeMarkers(it).trim() }
    var title = leftParts[0]
    val contents = leftParts.drop(1).filter { it.isNotEmpty() }

    val authorMatch = authorCoverRegex.find(right)
    val tp = trailingParen.find(title)
    val titleHasCover = tp != null && isCoverMark(tp.groupValues[1])
    val isCover = titleHasCover || authorMatch != null
    if (titleHasCover && tp != null) title = title.removeRange(tp.range).trim()

    val authors = mutableListOf<ParsedAuthor>()
    if (authorMatch != null) {
        // カバー: 原曲の作者は「原作」、カバーした人は「歌唱」(カバーかどうかは isCover で分かる)
        authors += ParsedAuthor(authorMatch.groupValues[1].trim(), ROLE_ORIGINAL)
        authors += ParsedAuthor(authorMatch.groupValues[2].trim(), ROLE_VOCAL)
    } else {
        authors += ParsedAuthor(right, ROLE_COMPOSE)
        if (isCover) needsCheck = true   // カバーなのに作者を分けられなかった
    }

    return ParsedSong(title, contents, authors, right, isCover, needsCheck)
}