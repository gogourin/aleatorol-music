package com.example.aleatorolmusic
/*
曲の修正画面の「警告・注意」の判定。
画面を使わない、ただの計算(入力値 → 問題のリスト)だけを書く。
仕様:
  [警告] 無視して保存できない / [注意] 無視して保存できる
*/
import java.text.Normalizer

enum class Severity { Warning, Notice }

// 問題が出る場所(どの欄を目立つ色にするか)。欄が増えたらここに足す
sealed class IssueField {
    object Title : IssueField()
    object DisplayAuthor : IssueField()
    object Cover : IssueField()
    object AuthorTop : IssueField()                       // 作者全体(有効な行が1つも無い)
    data class AuthorLine(val rowKey: Long) : IssueField() // 作者の特定の1行
    data class ContentLine(val rowKey: Long) : IssueField() // コンテンツの特定の1行
    object Lyrics : IssueField()                          // 歌詞
    object Bpm : IssueField()                             // BPM(単一値)
    object BpmMin : IssueField()                          // BPMの下限
    object BpmMax : IssueField()                          // BPMの上限
    object BpmRange : IssueField()                        // BPMの範囲(下限と上限の関係)
}

// 問題1件。
// key: 「無視した」を覚えるための名前(同じ問題には同じ key になるようにする)
data class Issue(
    val key: String,
    val field: IssueField,
    val severity: Severity,
    val message: String,
    // 「統合する」ボタンを出す問題のとき、統合の相手になる作者のID(それ以外は null)
    val mergeIds: List<Long>? = null
)

// 作者行の問題の key の先頭部分(画面側で「役割が未選択」だけ別の場所を赤くするために共有する)
const val ISSUE_KEY_NO_ROLE = "author-no-role-"
const val ISSUE_KEY_NO_RELATION = "content-no-relation-"
private const val ISSUE_KEY_UNLINKED = "author-unlinked-"
private const val ISSUE_KEY_BLANK_NEW = "author-blank-new-"
// 「不明」と別名義の問題。画面側で、作者欄ではなく別名義欄を目立たせるために共有する
const val ISSUE_KEY_UNKNOWN_ALIAS = "author-unknown-alias-"
private const val ISSUE_KEY_MULTI = "author-multi-"
private const val ISSUE_KEY_MERGE = "author-merge-"
private const val ISSUE_KEY_DUP = "author-dup-"

// 入力値から、いま出ている問題を全部返す
fun checkSong(
    form: SongForm,
    index: ArtistNameIndex,
    contentIndex: ContentIndex,
    lyricsRef: LyricsRefInfo?,     // いま参照している曲の情報(参照していなければ null)
    sameSongs: List<Song> = emptyList()   // 重複の疑いがある、ほかの曲(DuplicateCheck.kt)
): List<Issue> {
    val list = mutableListOf<Issue>()

    if (form.title.isBlank()) {
        list += Issue("title-empty", IssueField.Title, Severity.Notice, "曲名が空欄です")
    }
    if (sameSongs.isNotEmpty()) {
        val ids = sameSongs.joinToString("、") { "ID ${it.id}" }
        list += Issue(
            "same-song", IssueField.Title, Severity.Notice,
            "作者が同じで、曲名か別名が一致する曲がほかにあります($ids)。同じ曲ではありませんか?"
        )
    }
    if (form.displayAuthor.isBlank()) {
        list += Issue("display-author-empty", IssueField.DisplayAuthor, Severity.Notice, "表示作者が空欄です")
    }

    // ---- 作者 ----
    val activeRows = form.authors.filter { !it.isBlankRow() }
    if (activeRows.isEmpty()) {
        list += Issue("authors-none", IssueField.AuthorTop, Severity.Warning, "作者が1人もいません")
    }
    for (row in activeRows) list += authorRowIssues(row, index)

    // ---- コンテンツ(0行でも保存できる) ----
    for (row in form.contents) list += contentRowIssues(row, contentIndex)

    // ---- カバー ----
    // 「カバー」の欄と、作者の役割が合わないときの注意(役割名は「含む」で見る)。
    //  ・カバーがオフなのに、「歌唱」と「原作」の両方を含む役割がある → カバーの形なので注意
    //  ・カバーがオンなのに、「原作」か「カバー」を含む役割が1つも無い → 原曲の作者がいないので注意
    //    (「カバー」は、以前の取り込みで入っていた役割名)
    // 自動で入る役割は、カバーなら「原作」と「歌唱」、それ以外は「作曲」(ChoiceStore.kt)
    val roles = activeRows.flatMap { it.roles.filterNotNull() }
    val coverShaped = roles.any { it.contains(ROLE_VOCAL) } && roles.any { it.contains(ROLE_ORIGINAL) }
    val hasOriginal = roles.any { it.contains(ROLE_ORIGINAL) || it.contains("カバー") }
    val coverMismatch = if (form.isCover) !hasOriginal else coverShaped
    if (coverMismatch) {
        list += Issue("cover-mismatch", IssueField.Cover, Severity.Notice, "作者設定と合いません")
    }

    // ---- 歌詞・BPM(SongEditExtra.kt) ----
    list += extraIssues(form, lyricsRef?.takeIf { it.songId == form.lyricsFromSongId })
    return list
}

// コンテンツの1行ぶんの問題(AuthorRow を流用: roles = 関連性、artistId = コンテンツID)
private fun contentRowIssues(row: AuthorRow, index: ContentIndex): List<Issue> {
    val list = mutableListOf<Issue>()
    val field = IssueField.ContentLine(row.key)
    val aliasNames = row.aliases.filter { !isBlankName(it) }
    val linked = row.artistId != null || row.createNew
    val hasRelation = row.roles.any { it != null }

    // コンテンツの入力が無い行
    if (!row.hasContentInput()) {
        // 関連性も無ければ無視。関連性だけ選んでいる場合は、注意(無視すると、その行は登録しない)
        if (hasRelation) {
            list += Issue("content-empty-" + row.key, field, Severity.Notice, "コンテンツ名が入力されていません")
        }
        return list
    }

    if (!linked) {
        list += Issue("content-unlinked-" + row.key, field, Severity.Warning, "コンテンツが紐づいていません")
    }
    if (!hasRelation) {
        list += Issue(ISSUE_KEY_NO_RELATION + row.key, field, Severity.Warning, "関連性を選んでください")
    }
    if (!linked) return list

    // 🔍で複数のコンテンツを選んでいる(統合するか選び直すまで保存できない)
    if (row.mergeIds.isNotEmpty()) {
        list += Issue(
            "content-merge-" + row.key, field, Severity.Warning,
            "複数のコンテンツが選ばれています。同じものなら統合してください",
            mergeIds = row.mergeIds
        )
    }
    // 空欄のコンテンツ名は許容しない(新しく作るコンテンツに、名前が1つも無い)
    if (row.createNew && isBlankName(row.name) && aliasNames.isEmpty()) {
        list += Issue("content-blank-" + row.key, field, Severity.Warning, "コンテンツ名を入力してください")
    }
    // 入力した名前が、別のコンテンツにも登録されている
    val checked = HashSet<String>()
    for (n in (listOf(row.name) + aliasNames).filter { !isBlankName(it) }) {
        val norm = normalizeName(n)
        if (norm in row.registeredNorms || !checked.add(norm)) continue
        val others = index.holdersOf(norm).filter { it != row.artistId && it !in row.mergeIds }
        if (others.isEmpty()) continue
        val y = others.first()
        list += Issue(
            "content-dup-" + row.key + "-" + norm, field, Severity.Notice,
            "「$n」はコンテンツ${index.labelOf(y)}(${index.songCountOf(y)}曲)にも登録されています。同じものなら統合できます",
            mergeIds = listOf(y)
        )
    }
    return list
}

// 作者の1行ぶんの問題(空の行は呼ばれない)
private fun authorRowIssues(row: AuthorRow, index: ArtistNameIndex): List<Issue> {
    val list = mutableListOf<Issue>()
    val field = IssueField.AuthorLine(row.key)

    val linked = row.artistId != null || row.createNew
    if (!linked) {
        list += Issue(ISSUE_KEY_UNLINKED + row.key, field, Severity.Warning, "作者が紐づいていません")
    }
    if (row.roles.all { it == null }) {
        list += Issue(ISSUE_KEY_NO_ROLE + row.key, field, Severity.Warning, "役割を選んでください")
    }
    if (!linked) return list // 紐づけ前は、名義についての判定はしない

    val aliasNames = row.aliases.filter { !isBlankName(it) }

    // 🔍で複数の作者を選んでいる(1行 = 1人なので、統合するか選び直すまで保存できない)
    if (row.mergeIds.isNotEmpty()) {
        list += Issue(
            ISSUE_KEY_MERGE + row.key, field, Severity.Warning,
            "複数の作者が選ばれています。同じ人なら統合してください",
            mergeIds = row.mergeIds
        )
    }

    // 入力した名義が、別の作者にも登録されている(新しく登録しようとしている名義だけ調べる)
    if (!row.resolvesToUnknown()) {
        val typed = (listOf(row.name) + aliasNames).filter { !isBlankName(it) }
        val checked = HashSet<String>()
        for (n in typed) {
            val norm = normalizeName(n)
            if (norm in row.registeredNorms || !checked.add(norm)) continue
            val others = index.holdersOf(norm)
                .filter { it != row.artistId && it !in row.mergeIds && it != UNKNOWN_ARTIST_ID }
            if (others.isEmpty()) continue
            val y = others.first()
            list += Issue(
                ISSUE_KEY_DUP + row.key + "-" + norm, field, Severity.Notice,
                "「$n」は作者${index.labelOf(y)}(${index.songCountOf(y)}曲)にも登録されています。同じ人なら統合できます",
                mergeIds = listOf(y)
            )
        }
    }

    // 空欄の作者(無名)を新規追加するのに、別名義が無い
    if (row.createNew && isBlankName(row.name) && aliasNames.isEmpty()) {
        list += Issue(
            ISSUE_KEY_BLANK_NEW + row.key, field, Severity.Warning,
            "空欄の作者を新規追加する場合は別名義を登録する必要があります"
        )
    }

    // 「不明」は ID 0 専用の名前。ID 0 には別名義を付けられず、他の作者の名義にも使えない
    val unknownNorm = normalizeName(UNKNOWN_ARTIST_NAME)
    if (row.resolvesToUnknown()) {
        if (aliasNames.isNotEmpty()) {
            list += Issue(
                ISSUE_KEY_UNKNOWN_ALIAS + row.key, field, Severity.Warning,
                "「不明」には別名義を登録できません"
            )
        }
    } else if (aliasNames.any { normalizeName(it) == unknownNorm }) {
        list += Issue(
            ISSUE_KEY_UNKNOWN_ALIAS + row.key, field, Severity.Warning,
            "「不明」は別名義に使えません"
        )
    }

    // 複数人の名義かもしれない名義を、新しく登録しようとしている
    if (!row.resolvesToUnknown()) {
        val newNames = mutableListOf<String>()
        if (!isBlankName(row.name) &&
            (row.createNew || normalizeName(row.name) !in row.registeredNorms)
        ) newNames += row.name
        aliasNames.filter { normalizeName(it) !in row.registeredNorms }.forEach { newNames += it }
        if (newNames.any { looksLikeMultiple(it) }) {
            list += Issue(ISSUE_KEY_MULTI + row.key, field, Severity.Notice, "複数人の名義ではありませんか?")
        }
    }
    return list
}

// 複数人の名義らしいか(&、feat、×、、、,、 vs を含む)。NFKC 済みの文字で調べる
fun looksLikeMultiple(name: String): Boolean {
    val n = normalizeName(name)
    return n.contains("&") || n.contains("feat") || n.contains("×") ||
        n.contains("、") || n.contains(",") || n.contains(" vs ")
}

// 指定した欄の問題だけを取り出す
fun List<Issue>.forField(field: IssueField): List<Issue> = filter { it.field == field }

// その欄の見た目に使う深刻度。警告があれば警告、注意だけなら注意、なければ null
fun List<Issue>.severityOf(field: IssueField): Severity? {
    val mine = forField(field)
    return when {
        mine.any { it.severity == Severity.Warning } -> Severity.Warning
        mine.isNotEmpty() -> Severity.Notice
        else -> null
    }
}

// 確度の手入力を数値にする。0〜1でなければ null。
// 全角数字(例: ０．５)も通るように、先に NFKC 正規化する
fun parseConfidence(text: String): Double? {
    val v = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().toDoubleOrNull() ?: return null
    return if (v in 0.0..1.0) v else null
}
