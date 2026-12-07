package com.example.aleatorolmusic
/*
作者行の「DBを読む部分」と「🔍の候補の並べ方」。
・loadAuthorRows         : 1曲の既存のクレジットを、画面用の作者行に直す
・searchArtistCandidates : 🔍を押したときの候補探し(DBを読む)
・rankArtistCandidates   : 候補の並べ方(DBを使わない計算だけ)
*/

// 🔍の候補1人分
data class ArtistCandidate(
    val artistId: Long,
    val names: List<String>,   // 全名義(表示用。並びは固定)
    val norms: Set<String>,    // 全名義の normName(DBに入っている値)
    val songCount: Int
)

// 候補の表示数の上限(部分一致は数が多くなりやすいので)
const val CANDIDATE_LIMIT = 50

// ---------- 既存のクレジット → 作者行 ----------
// 同じ作者のクレジットは1行にまとめる(役割は横に並ぶ)。
// 名義は、並び順で先頭のものを作者欄に、残りを別名義欄に入れる。
// 行の順番は作者IDの小さい順。クレジットが1つも無い曲は、空の行を1つだけ返す
suspend fun loadAuthorRows(db: AppDatabase, songId: Long): List<AuthorRow> {
    val dao = db.artistDao()
    val credits = dao.creditsOfSong(songId)
    if (credits.isEmpty()) return listOf(emptyAuthorRow(1L))

    val ids = credits.map { it.artistId }.distinct().sorted()
    val namesById = dao.namesOfArtists(ids).groupBy { it.artistId }
    return ids.mapIndexed { index, id ->
        val roles: List<String?> = credits.filter { it.artistId == id }.map { it.role }.distinct().sorted()
        val names = (namesById[id] ?: emptyList()).sortedBy { it.name }
        val isUnknown = id == UNKNOWN_ARTIST_ID
        AuthorRow(
            key = index + 1L,
            roles = roles,
            // 「不明」(ID 0)は別名義を付けられないので、別名義欄は作らない
            name = if (isUnknown) UNKNOWN_ARTIST_NAME else (names.firstOrNull()?.name ?: ""),
            aliases = if (isUnknown) emptyList() else names.drop(1).map { it.name } + "",
            artistId = id,
            createNew = false,
            registeredNorms = names.map { it.normName }.toSet()
        )
    }
}

// ---------- 🔍 ----------
suspend fun searchArtistCandidates(
    db: AppDatabase,
    authorName: String,
    aliasNames: List<String>
): List<ArtistCandidate> {
    val dao = db.artistDao()
    val counts = dao.songCountsByArtist().associate { it.id to it.cnt }
    return rankArtistCandidates(authorName, aliasNames, dao.allNames(), counts)
}

// 並べ替えの途中結果を持つだけの入れ物
private class Scored(
    val candidate: ArtistCandidate,
    val exact: Int,
    val authorExact: Boolean,
    val partial: Int
)

// 候補を並べる(DBを使わない)。新規作成さんは画面側で別に先頭へ置く。
//
// 【作者欄も別名義欄も空】
//   「不明」(ID 0) → 空欄の名義(normName が "")を持つ作者(曲数の多い順)
// 【それ以外】入力した名義(作者欄 + 別名義欄)をそれぞれ「入力」とみなして、
//   各作者がどれだけ当てはまるかで並べる。
//     完全一致 = 入力と同じ normName の名義を持つ
//     部分一致 = 完全一致は無いが、入力を含む名義を持つ(空の入力は部分一致の対象外)
//   並び順:
//     ①完全一致した入力の数が多い順
//     ②作者欄の名義に完全一致している作者が先
//     ③部分一致した入力の数が多い順
//     ④曲数が多い順(最後はID順)
//   どちらも1つも当てはまらない作者は出さない
fun rankArtistCandidates(
    authorName: String,
    aliasNames: List<String>,
    allNames: List<ArtistName>,
    songCounts: Map<Long, Int>
): List<ArtistCandidate> {
    val authorNorm = normalizeName(authorName)
    val aliasNorms = aliasNames
        .map { normalizeName(it) }
        .filter { it.isNotEmpty() && it != authorNorm }
        .distinct()
    val byArtist = allNames.groupBy { it.artistId }

    fun candidateOf(id: Long): ArtistCandidate {
        val list = byArtist[id] ?: emptyList()
        return ArtistCandidate(
            artistId = id,
            names = list.map { it.name }.distinct().sorted(),
            norms = list.map { it.normName }.toSet(),
            songCount = songCounts[id] ?: 0
        )
    }

    // 空欄の探索
    if (authorNorm.isEmpty() && aliasNorms.isEmpty()) {
        val unknown = ArtistCandidate(
            artistId = UNKNOWN_ARTIST_ID,
            names = listOf(UNKNOWN_ARTIST_NAME),
            norms = setOf(normalizeName(UNKNOWN_ARTIST_NAME)),
            songCount = songCounts[UNKNOWN_ARTIST_ID] ?: 0
        )
        val blanks = byArtist
            .filter { (id, list) -> id != UNKNOWN_ARTIST_ID && list.any { it.normName.isEmpty() } }
            .keys
            .map { candidateOf(it) }
            .sortedWith(compareByDescending<ArtistCandidate> { it.songCount }.thenBy { it.artistId })
        return (listOf(unknown) + blanks).take(CANDIDATE_LIMIT)
    }

    // 作者欄が空でも、別名義欄に入力があれば、空欄の名義も「入力」の1つとして数える
    val inputs = listOf(authorNorm) + aliasNorms
    val scored = mutableListOf<Scored>()
    for ((id, names) in byArtist) {
        val norms = names.map { it.normName }.toSet()
        val exact = inputs.count { it in norms }
        val partial = inputs.count { i ->
            i.isNotEmpty() && i !in norms && norms.any { n -> n.contains(i) }
        }
        if (exact == 0 && partial == 0) continue
        scored += Scored(candidateOf(id), exact, authorNorm in norms, partial)
    }
    return scored
        .sortedWith(
            compareByDescending<Scored> { it.exact }
                .thenByDescending { it.authorExact }
                .thenByDescending { it.partial }
                .thenByDescending { it.candidate.songCount }
                .thenBy { it.candidate.artistId }
        )
        .map { it.candidate }
        .take(CANDIDATE_LIMIT)
}
