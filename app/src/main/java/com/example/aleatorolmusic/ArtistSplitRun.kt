package com.example.aleatorolmusic
/*
作者の「分割」を実行する部分。画面は SongEditSplit.kt(AuthorSplitDialog)。
1人の作者(分割元)を、2人以上の作者(分割先)に分ける。名義単位の分割だけで、
その作者に紐づく「すべての曲」が一度に直る(1曲だけ直したいときは、作者行の追加・削除を使う)。

ルール:
・分割元が「不明」(ID 0)なら分割できない。分割先に分割元自身は選べない。分割先に「不明」は選べる
・分割先は、「新規作成」か「既存の作者」。新規作成は、先に作者と名義を登録する
・分割元のクレジットを持つ全曲で、分割先それぞれに、その曲での分割元と同じ役割のクレジットを付ける
  (役割が複数なら役割ごとに複製。分割先にすでに同じクレジットがあれば、重複せず1つにまとまる)
・分割元の作者・名義・クレジットは消える(名義は全部捨てる。CASCADE で一緒に消える)
・実行前に自動バックアップを書く。失敗したら何も変えない。取り消せない
*/
import android.content.Context
import androidx.room.withTransaction

// 分割先1つ分の、実行に必要な情報。
// existingId: 既存の作者のID(null なら新規作成)
// names: 新規作成のときは登録する名義(空欄の名前は "" として入る)。
//        既存のときは、その作者にまだ無いので足したい名義(なくてよい)
data class SplitTarget(val existingId: Long?, val names: List<String>)

// 画面の欄(AuthorRow)を、分割先にする。紐づけていない欄(新規作成でも既存でもない)は null = 無視する
fun AuthorRow.toSplitTarget(): SplitTarget? = when {
    artistId != null ->
        SplitTarget(artistId, if (artistId == UNKNOWN_ARTIST_ID) emptyList() else pendingNames())
    createNew ->
        SplitTarget(
            null,
            listOf(if (isBlankName(name)) "" else name.trim()) +
                aliases.filter { !isBlankName(it) }.map { it.trim() }
        )
    else -> null
}

// 入力(名前か別名義)があるのに、紐づけ(新規作成でも既存でも)が無い欄か。
// 紐づけ忘れのまま分割すると、その欄が無視されてしまうので、警告に使う
fun AuthorRow.hasUnlinkedInput(): Boolean =
    artistId == null && !createNew &&
        (!isBlankName(name) || aliases.any { !isBlankName(it) })

// 実行できない理由を調べる(なければ空)。紐づけていない欄は無視する。DBは使わない
fun splitProblems(sourceId: Long, fields: List<AuthorRow>): List<String> {
    val problems = mutableListOf<String>()
    if (sourceId == UNKNOWN_ARTIST_ID) problems += "「不明」は分割できません"
    val linked = fields.filter { it.artistId != null || it.createNew }
    // 入力があるのに紐づけていない欄(紐づけ忘れ)は、止める。完全に空の欄は無視してよい
    fields.forEachIndexed { i, r ->
        if (r.hasUnlinkedInput()) problems += "分割先${i + 1}に入力がありますが、紐づけがありません(🔍で選んでください)"
    }
    if (linked.size < 2) problems += "紐づけ済みの分割先が2つ以上必要です(🔍で選んでください)"

    val existingIds = linked.mapNotNull { it.artistId }
    if (existingIds.size != existingIds.distinct().size) {
        problems += "同じ既存の作者が、2つ以上の欄に選ばれています"
    }
    if (sourceId in existingIds) problems += "分割元自身は、分割先に選べません"

    val unknownNorm = normalizeName(UNKNOWN_ARTIST_NAME)
    linked.filter { it.createNew }.forEach { r ->
        val names = (listOf(r.name) + r.aliases).filter { !isBlankName(it) }
        if (names.isEmpty()) {
            problems += "新規作成の欄には、名前か別名義の入力が必要です"
        } else if (names.any { normalizeName(it) == unknownNorm }) {
            problems += "「不明」は新規作成できません(🔍で「不明」を選んでください)"
        }
    }
    return problems.distinct()
}

// 分割する。IOスレッドから呼ぶこと。分割先の作者IDを、targets と同じ順で返す。
// 失敗したら例外を投げる(その場合、DBは変わっていない)
suspend fun runArtistSplit(
    context: Context,
    db: AppDatabase,
    sourceId: Long,
    targets: List<SplitTarget>
): List<Long> {
    require(sourceId != UNKNOWN_ARTIST_ID) { "「不明」は分割できません" }
    require(targets.size >= 2) { "分割先が2つ以上必要です" }
    val existing = targets.mapNotNull { it.existingId }
    require(existing.size == existing.distinct().size) { "同じ作者が、複数の分割先に選ばれています" }
    require(sourceId !in existing) { "分割元自身は、分割先に選べません" }
    val unknownNorm = normalizeName(UNKNOWN_ARTIST_NAME)
    for (t in targets) {
        if (t.existingId == null) {
            require(t.names.any { !isBlankName(it) }) { "新規作成の分割先に、名義がありません" }
        }
        require(t.names.none { normalizeName(it) == unknownNorm }) { "「不明」は名義に使えません" }
    }

    // ① バックアップ(トランザクションの外で。失敗したら例外のままここで終わる = 分割しない)
    autoBackupDatabase(context)

    // ② 1回のトランザクションで分割(途中で失敗したら、全部なかったことになる)
    return db.withTransaction {
        val dao = db.artistDao()
        // 分割先の作者IDを決める(新規作成は、作者と名義を登録する)
        val targetIds = targets.map { t ->
            val id = t.existingId
            when {
                id == null -> {
                    val newId = dao.insertArtist(Artist())
                    registerNames(dao, newId, t.names)
                    newId
                }
                id == UNKNOWN_ARTIST_ID -> {
                    dao.ensureUnknownArtist()
                    id
                }
                else -> {
                    // 既存の作者: まだ無い名義だけ足す(空欄の名義は足さない)
                    val have = dao.namesOfArtists(listOf(id)).map { it.normName }.toMutableSet()
                    have.add("")
                    registerNames(dao, id, t.names, have)
                    id
                }
            }
        }
        // 分割元のクレジット(曲・役割)を、分割先ぜんぶに複製する(重複は insertCredit が無視する)
        for (c in dao.creditsOfArtist(sourceId)) {
            for (tid in targetIds) dao.insertCredit(SongCredit(c.songId, tid, c.role))
        }
        // 分割元を消す(名義・残りのクレジットは CASCADE で一緒に消える)
        dao.deleteArtist(sourceId)
        targetIds
    }
}