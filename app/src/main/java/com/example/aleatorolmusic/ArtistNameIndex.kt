package com.example.aleatorolmusic
/*
全作者の名義と曲数を、メモリに持っておく索引。
「入力した名義が、別の作者にも登録されていないか」(仕様5章の注意)を、
画面の中で素早く調べるために使う(判定は SongEditCheck.kt)。
画面を開くとき、と、統合などでDBの名義が変わったときに作り直す(loadNameIndex)
*/
class ArtistNameIndex(
    allNames: List<ArtistName>,
    private val songCounts: Map<Long, Int>
) {
    // normName → その名義を持つ作者IDたち
    private val holdersByNorm = HashMap<String, MutableList<Long>>()
    // 作者ID → その作者の名義たち
    private val namesById = HashMap<Long, MutableList<ArtistName>>()

    init {
        for (n in allNames) {
            val holders = holdersByNorm.getOrPut(n.normName) { mutableListOf() }
            if (n.artistId !in holders) holders.add(n.artistId)
            namesById.getOrPut(n.artistId) { mutableListOf() }.add(n)
        }
    }

    // その normName を名義に持つ作者IDたち
    fun holdersOf(norm: String): List<Long> = holdersByNorm[norm] ?: emptyList()

    fun songCountOf(id: Long): Int = songCounts[id] ?: 0

    // 作者の表示名(名義を並べて先頭のもの。空欄名義なら「(空欄)」)
    fun labelOf(id: Long): String {
        val first = namesById[id]?.map { it.name }?.sorted()?.firstOrNull()
        return if (first.isNullOrEmpty()) "(空欄)" else first
    }

    // 🔍の候補と同じ形にして返す(統合後に行を更新するときなどに使う)
    fun candidateOf(id: Long): ArtistCandidate {
        val list = namesById[id] ?: emptyList<ArtistName>()
        return ArtistCandidate(
            artistId = id,
            names = list.map { it.name }.distinct().sorted(),
            norms = list.map { it.normName }.toSet(),
            songCount = songCountOf(id)
        )
    }
}

suspend fun loadNameIndex(db: AppDatabase): ArtistNameIndex {
    val dao = db.artistDao()
    return ArtistNameIndex(dao.allNames(), dao.songCountsByArtist().associate { it.id to it.cnt })
}
