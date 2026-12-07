package com.example.aleatorolmusic
/*
全コンテンツの名前・曲数・親子関係を、メモリに持っておく索引(作者側の ArtistNameIndex のコンテンツ版)。
・「入力した名前が、別のコンテンツにも登録されていないか」の判定
・🔍の候補の並べ方(AuthorSearch.kt の rankArtistCandidates を流用)
・親コンテンツの設定のときの、循環の防止(自分と、自分の子孫は親にできない)
画面を開くとき、と、統合や設定の変更のあとに作り直す(loadContentIndex)。
候補は ArtistCandidate を流用している(artistId の欄に、コンテンツのIDが入る)
*/
class ContentIndex(
    allNames: List<ContentName>,
    val songCounts: Map<Long, Int>,
    parentRows: List<ContentParent>
) {
    // normName → その名前を持つコンテンツIDたち
    private val holdersByNorm = HashMap<String, MutableList<Long>>()
    // コンテンツID → 名前たち(標準表記が先頭、残りは名前順)
    private val namesById = HashMap<Long, List<ContentName>>()
    private val parents = HashMap<Long, Long?>()
    private val children = HashMap<Long, MutableList<Long>>()

    init {
        for (n in allNames) {
            val holders = holdersByNorm.getOrPut(n.normName) { mutableListOf() }
            if (n.contentId !in holders) holders.add(n.contentId)
        }
        for ((id, list) in allNames.groupBy { it.contentId }) {
            namesById[id] = list.sortedWith(compareByDescending<ContentName> { it.isPrimary }.thenBy { it.name })
        }
        for (p in parentRows) {
            parents[p.id] = p.parentId
            if (p.parentId != null) children.getOrPut(p.parentId) { mutableListOf() }.add(p.id)
        }
    }

    fun holdersOf(norm: String): List<Long> = holdersByNorm[norm] ?: emptyList()
    fun songCountOf(id: Long): Int = songCounts[id] ?: 0

    // 名前の一覧(標準表記が先頭)
    fun namesOf(id: Long): List<String> = namesById[id]?.map { it.name } ?: emptyList()

    // 標準表記(無ければ null)
    fun primaryOf(id: Long): String? = namesById[id]?.firstOrNull { it.isPrimary }?.name

    // 表示用の名前(標準表記、無ければ名前順で最初のもの)
    fun labelOf(id: Long): String {
        val first = namesById[id]?.firstOrNull()?.name
        return if (first.isNullOrEmpty()) "(名前なし)" else first
    }

    fun parentOf(id: Long): Long? = parents[id]

    // 子孫(子、孫、…)のIDたち。親の設定で、循環を防ぐのに使う
    fun descendantsOf(id: Long): Set<Long> {
        val result = HashSet<Long>()
        val queue = ArrayDeque<Long>()
        queue.add(id)
        while (queue.isNotEmpty()) {
            for (c in children[queue.removeFirst()] ?: emptyList<Long>()) {
                if (result.add(c)) queue.add(c)
            }
        }
        return result
    }

    // 祖先(親、祖父母、…)のIDたち
    fun ancestorsOf(id: Long): Set<Long> {
        val result = LinkedHashSet<Long>()
        var cur = parents[id]
        while (cur != null && result.add(cur)) cur = parents[cur]
        return result
    }

    // 🔍の候補と同じ形(名前は標準表記が先頭)
    fun candidateOf(id: Long): ArtistCandidate {
        val list = namesById[id] ?: emptyList()
        return ArtistCandidate(
            artistId = id,
            names = list.map { it.name },
            norms = list.map { it.normName }.toSet(),
            songCount = songCountOf(id)
        )
    }

    // 名前に text を含むコンテンツ(曲数の多い順)。親コンテンツを探すときに使う
    fun search(text: String, limit: Int): List<Long> {
        val n = normalizeName(text)
        if (n.isEmpty()) return emptyList()
        return namesById
            .filter { (_, list) -> list.any { it.normName.contains(n) } }
            .keys
            .sortedWith(compareByDescending<Long> { songCountOf(it) }.thenBy { it })
            .take(limit)
    }

    // rankArtistCandidates に渡すために、名前を作者の名義の形に直す
    internal fun asArtistNames(): List<ArtistName> =
        namesById.values.flatten().map { ArtistName(it.contentId, it.name, it.normName) }
}

suspend fun loadContentIndex(db: AppDatabase): ContentIndex {
    val dao = db.contentDao()
    return ContentIndex(
        dao.allContentNames(),
        dao.songCountsByContent().associate { it.id to it.cnt },
        dao.allParents()
    )
}

// 🔍の候補を探す(DBは読まない)。作者欄も別名義(表記揺れ)欄も空なら、候補なし
// (空欄のコンテンツ名は許容しないため。候補0人 → 新規作成さんを選んだ状態になる)
fun rankContentCandidates(name: String, aliases: List<String>, index: ContentIndex): List<ArtistCandidate> {
    if (isBlankName(name) && aliases.all { isBlankName(it) }) return emptyList()
    return rankArtistCandidates(name, aliases, index.asArtistNames(), index.songCounts)
        .map { index.candidateOf(it.artistId) }   // 名前を「標準表記が先頭」の並びにする
}

// 1曲の既存の所属を、画面用の行にする。同じコンテンツは1行にまとめ、関連性は横に並べる。
// 行の順番はコンテンツIDの小さい順。所属が0個なら、行は無い(コンテンツ0個でも保存できる)。
// AuthorRow を流用している: roles = 関連性、artistId = コンテンツID
suspend fun loadContentRows(db: AppDatabase, songId: Long, index: ContentIndex): List<AuthorRow> {
    val links = db.contentDao().linksOfSong(songId)
    val ids = links.map { it.contentId }.distinct().sorted()
    return ids.mapIndexed { i, id ->
        val names = index.namesOf(id)
        AuthorRow(
            key = i + 1L,
            roles = links.filter { it.contentId == id }.map { it.relation }.distinct().sorted(),
            name = names.firstOrNull() ?: "",
            aliases = names.drop(1) + "",
            artistId = id,
            createNew = false,
            registeredNorms = index.candidateOf(id).norms
        )
    }
}
