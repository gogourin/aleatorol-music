package com.example.aleatorolmusic
/*
検索モードの「普通の検索」(docs/検索モード仕様.txt 第3節)。画面(SearchScreen.kt)から切り離した、計算だけの部品。
DB は使わず、再生バッグ語と同じ読み口(BagSource。BagData.kt)からデータをもらうので、PC の自動テストで確かめられる
(TextSearchTest.kt)。

やること:
  入力 x を、曲名・別名・表示作者・作者(全部の名義)・コンテンツ(全部の名前)と比べ、
  どれかに部分一致(完全一致を含む)した曲を、決まった優先順位(下の compareHits)で並べて返す。
  あわせて、画面で光らせる場所(元の文字の何文字目から何文字目か)も返す。

比べ方(開発者の決定 D1・D2・D3):
  ・大文字小文字・全角半角を区別しない。normalizeName と同じ規則(NFKC → 小文字化)で揃えてから比べる。
    光らせる場所は、揃える前の元の文字の上で求める(1文字ずつ揃えて、どの元の文字から来たかを覚えておく)。
  ・完全一致 = 揃えて前後の空白を除いたものが、x を揃えたものと同じ。
  ・前方一致 = 揃えて前の空白を除いたものが、x を揃えたもので始まる(完全一致も前方一致に含める)。
  ・部分一致 = 揃えたものの中に、x を揃えたものが含まれる(完全一致・前方一致も部分一致に含める)。
  ・どの項目も「完全一致 → 前方一致 → 部分一致」の順に前に来る(前方一致は 開発者の決定 2026-12-14)。
  ・光らせるのは、1つの名前の中で最初に当たった所だけ(開発者の決定 2026-12-14)。
  ・表示作者に当たった曲は、カードに作者の行を出さない(同じ名前が二重に出るだけなので。並べ順には使う)。
  ・コンテンツは、曲が直接属するコンテンツだけでなく、その親・親の親…(祖先)も見る。
    祖先で当たったら、その世代数を「距離」とする(直接なら 0、親なら 1)。

空欄の検索(開発者の依頼 2026-12-15。docs/検索モード仕様.txt 第3節の 3.0):
  ・検索欄が "" か '' だけ(前後の空白は無視。全角の ＂＂ ＇＇ と、日本語入力の “” ‘’ も同じ)なら、
    「名前が空欄のもの」を探す。空の文字で部分一致すると全部に当たってしまうので、部分一致・前方一致はせず、
    「空欄であること」だけを完全一致として扱う。
  ・空欄 = isBlankName(NameNormalize.kt。揃えると何も残らない。空白や見えない文字だけのものも空欄)。
  ・見る名前は普通の検索と同じ: 曲名(無題)・別名・表示作者・作者の名義(空欄名義の作者)・コンテンツの名前(祖先も)。
    「不明」(ID 0)の作者は、名前が「不明」なので当たらない(空欄ではなく「分からない」という別のもの)。
  ・当たった名前は、画面で「(無題)」「(作者なし)」「(空欄)」を光らせて出す(BLANK_HIT。中身の無い範囲を1つ入れて印にする)。
*/
import java.text.Normalizer

// ============================================================
// 文字の揃え方と、光らせる場所
// ============================================================

/**
 * 揃えた文字列と、揃えた文字1つ1つが元の文字のどこから来たか。
 * origStart[i] = 揃えた i 文字目の元になった、元の文字列での開始位置(char の位置)
 * origEnd[i]   = その終わり(この位置の手前まで)
 */
internal class NormText(val norm: String, val origStart: IntArray, val origEnd: IntArray)

/**
 * 1文字(コードポイント)ずつ NFKC → 小文字化して並べる。
 * 文字列全体をまとめて揃える normalizeName と、結合文字などのごく一部で結果が違うことがあるが、
 * 検索語も同じこの関数で揃えるので、比べるときは食い違わない。
 */
internal fun normWithMap(s: String): NormText {
    val sb = StringBuilder()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val len = Character.charCount(cp)
        val piece = Normalizer.normalize(s.substring(i, i + len), Normalizer.Form.NFKC).lowercase()
        for (ch in piece) {
            sb.append(ch)
            starts += i
            ends += i + len
        }
        i += len
    }
    return NormText(sb.toString(), starts.toIntArray(), ends.toIntArray())
}

/**
 * 空欄の検索か: 検索欄が "" か '' だけ(前後の空白は無視)。
 * NFKC で揃えるので全角の ＂＂ ＇＇ も同じ。日本語入力で出やすい “” ‘’ も認める
 */
internal fun isBlankQuery(x: String): Boolean {
    val t = Normalizer.normalize(x.trim(), Normalizer.Form.NFKC)
    return t == "\"\"" || t == "''" || t == "\u201C\u201D" || t == "\u2018\u2019"
}

/** 空欄の検索で当たった印(光らせる場所の代わりに、中身の無い範囲を1つ入れる。画面は「(空欄)」などを光らせる) */
val BLANK_HIT: List<IntRange> = listOf(0 until 0)

/** 1つの名前の当たり方。exact = 完全一致 / prefix = 前方一致 / ranges = 光らせる場所(空欄の検索なら BLANK_HIT) */
internal class NameHit(val exact: Boolean, val prefix: Boolean, val ranges: List<IntRange>)

/**
 * 1つの名前 text が検索語に当たるか。当たらなければ null。
 * blank = 空欄の検索(isBlankQuery)なら、空欄の名前だけが当たる(完全一致として扱う)
 */
internal fun hitOf(text: String, q: String, blank: Boolean): NameHit? {
    if (blank) return if (isBlankName(text)) NameHit(exact = true, prefix = true, ranges = BLANK_HIT) else null
    val nt = normWithMap(text)
    val r = matchRanges(nt, q)
    if (r.isEmpty()) return null
    return NameHit(isExact(nt, q), isPrefix(nt, q), r)
}

/** 検索語を揃える(前後の空白も除く)。比べる側も normWithMap で揃える */
internal fun normQuery(x: String): String = normWithMap(x).norm.trim()

/** 完全一致か(揃えて前後の空白を除いたものが、揃えた検索語と同じ) */
internal fun isExact(text: NormText, q: String): Boolean = q.isNotEmpty() && text.norm.trim() == q

/** 前方一致か(揃えて前の空白を除いたものが、揃えた検索語で始まる。完全一致も含む) */
internal fun isPrefix(text: NormText, q: String): Boolean = q.isNotEmpty() && text.norm.trimStart().startsWith(q)

/**
 * 部分一致した場所を、元の文字の範囲(start 以上 end 未満)の一覧で返す。当たらなければ空。
 * 光らせるのは最初に当たった所だけなので、一覧の中身は多くても1つ(開発者の決定 2026-12-14。
 * 以前は当たった所を全部光らせていたが、「9393」で「9393939393」を探すと、どこで区切ったか分かりにくかった)
 */
internal fun matchRanges(text: NormText, q: String): List<IntRange> {
    if (q.isEmpty()) return emptyList()
    val at = text.norm.indexOf(q)
    if (at < 0) return emptyList()
    val start = text.origStart[at]
    val end = text.origEnd[at + q.length - 1]   // この位置の手前まで
    return listOf(start until end)
}

// ============================================================
// 結果の形
// ============================================================

/** 光らせる場所つきの文字(画面でそのまま描く) */
class MarkedText(val text: String, val marks: List<IntRange>)

/**
 * 普通の検索で当たった1曲。
 * title・displayAuthor は、当たっていなくても表示用に入れる(marks が空)。
 * aliases・authors・contents は、当たった名前だけ(カードの3行目に出す。開発者の決定 D5)。
 * ただし表示作者に当たった曲は、authors を空にする(カードに出さない。並べ順の key には入っている)
 */
class TextHit(
    val songId: Long,
    val title: MarkedText,
    val displayAuthor: MarkedText,
    val aliases: List<MarkedText>,
    val authors: List<MarkedText>,
    val contents: List<MarkedText>,
    val key: HitKey
)

/** 並べるための値(docs/検索モード仕様.txt 第3節の 3.1〜3.21 に対応) */
class HitKey(
    val titleExact: Boolean,          // 3.1
    val aliasExact: Boolean,          // 3.2
    val titlePrefix: Boolean,         // 3.3
    val aliasPrefix: Boolean,         // 3.4
    val titlePartial: Boolean,        // 3.5
    val aliasPartial: Boolean,        // 3.6
    val dispExact: Boolean,           // 3.7
    val authorExact: Boolean,         // 3.8
    val contentExact: Boolean,        // 3.9
    val exactRoleCount: Int,          // 3.10 完全一致した作者が、この曲で持つ役割の数
    val exactRelationCount: Int,      // 3.11 完全一致したコンテンツ(祖先を含む)への属し方の数
    val dispPrefix: Boolean,          // 3.12
    val authorPrefix: Boolean,        // 3.13
    val contentPrefix: Boolean,       // 3.14
    val dispPartial: Boolean,         // 3.15
    val authorPartial: Boolean,       // 3.16
    val contentPartial: Boolean,      // 3.17
    val partialAuthorCount: Int,      // 3.18 部分一致した作者の人数
    val partialContentCount: Int,     // 3.19 部分一致したコンテンツの数(祖先を含む)
    val minDistance: Int,             // 3.20 部分一致したコンテンツまでの距離の最小(当たらなければ大きな値)
    val songId: Long                  // 3.21
)

/** 3.1〜3.21 の順に比べる。前に来るべきものが小さい(sortedWith にそのまま渡せる) */
internal val compareHits: Comparator<HitKey> = compareBy<HitKey>(
    { !it.titleExact },
    { !it.aliasExact },
    { !it.titlePrefix },
    { !it.aliasPrefix },
    { !it.titlePartial },
    { !it.aliasPartial },
    { !it.dispExact },
    { !it.authorExact },
    { !it.contentExact },
    { -it.exactRoleCount },
    { -it.exactRelationCount },
    { !it.dispPrefix },
    { !it.authorPrefix },
    { !it.contentPrefix },
    { !it.dispPartial },
    { !it.authorPartial },
    { !it.contentPartial },
    { -it.partialAuthorCount },
    { -it.partialContentCount },
    { it.minDistance },
    { it.songId }
)

// コンテンツの祖先をたどる深さの上限(親子が循環していても止まるように。訪れたものも覚えて二重には見ない)
private const val MAX_CONTENT_DEPTH = 64
private const val NO_DISTANCE = Int.MAX_VALUE

// ============================================================
// 検索の本体
// ============================================================

/**
 * 普通の検索。x に当たった曲を、優先順位どおりに並べて返す(当たらなければ空)。
 * DB を読む(source が DB のとき)ので、裏のスレッドで呼ぶこと。
 */
fun textSearch(source: BagSource, x: String): List<TextHit> {
    val blank = isBlankQuery(x)   // "" か '' なら、空欄の名前を探す(上の説明)
    val q = normQuery(x)
    if (q.isEmpty()) return emptyList()

    // ---- 作者: 名義ごとに当たりを調べ、作者ごとにまとめる ----
    class NameMatch(val exact: Boolean, val prefix: Boolean, val marked: MarkedText)
    val artistMatches = HashMap<Long, MutableList<NameMatch>>()
    for (n in source.artistNames()) {
        val h = hitOf(n.text, q, blank) ?: continue
        artistMatches.getOrPut(n.id) { mutableListOf() } += NameMatch(h.exact, h.prefix, MarkedText(n.text, h.ranges))
    }

    // ---- コンテンツ: 名前ごとに当たりを調べ、コンテンツごとにまとめる ----
    val contentMatches = HashMap<Long, MutableList<NameMatch>>()
    for (n in source.contentNames()) {
        val h = hitOf(n.text, q, blank) ?: continue
        contentMatches.getOrPut(n.id) { mutableListOf() } += NameMatch(h.exact, h.prefix, MarkedText(n.text, h.ranges))
    }
    val parentOf = HashMap<Long, Long?>()
    for (c in source.contents()) parentOf[c.id] = c.parentId

    // コンテンツ c から祖先へたどって、当たったコンテンツと距離の組を返す(自分は距離 0)
    fun matchedAncestors(c: Long): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        val seen = HashSet<Long>()
        var cur: Long? = c
        var d = 0
        while (cur != null && d <= MAX_CONTENT_DEPTH && seen.add(cur)) {
            if (contentMatches.containsKey(cur)) out += cur to d
            cur = parentOf[cur]
            d++
        }
        return out
    }

    // ---- 曲ごとの材料をまとめる ----
    val aliasesBySong = source.aliases().groupBy({ it.id }, { it.text })
    val creditsBySong = source.credits().groupBy { it.songId }
    val contentsBySong = source.songContents().groupBy { it.songId }

    val hits = ArrayList<TextHit>()
    for (song in source.songs()) {
        // 曲名
        val th = hitOf(song.title, q, blank)
        val titleRanges = th?.ranges.orEmpty()
        val titleExact = th?.exact == true
        val titlePrefix = th?.prefix == true

        // 別名(当たったものだけ)
        var aliasExact = false
        var aliasPrefix = false
        val aliasHits = ArrayList<MarkedText>()
        for (a in aliasesBySong[song.id].orEmpty()) {
            val h = hitOf(a, q, blank) ?: continue
            if (h.exact) aliasExact = true
            if (h.prefix) aliasPrefix = true
            aliasHits += MarkedText(a, h.ranges)
        }

        // 表示作者
        val dh = hitOf(song.displayAuthor, q, blank)
        val dispRanges = dh?.ranges.orEmpty()
        val dispExact = dh?.exact == true
        val dispPrefix = dh?.prefix == true

        // 作者: 役割ごとに1行(同じ作者が作曲・歌唱なら2行)
        var exactRoleCount = 0
        val partialArtists = LinkedHashSet<Long>()
        var authorExact = false
        var authorPrefix = false
        for (cr in creditsBySong[song.id].orEmpty()) {
            val m = artistMatches[cr.artistId] ?: continue
            partialArtists += cr.artistId
            if (m.any { it.prefix }) authorPrefix = true
            if (m.any { it.exact }) {
                authorExact = true
                exactRoleCount++
            }
        }
        val authorHits = partialArtists.flatMap { id -> artistMatches[id].orEmpty().map { it.marked } }
            .distinctBy { it.text }

        // コンテンツ: 属し方ごとに1行。祖先まで見る
        var exactRelationCount = 0
        var contentExact = false
        var contentPrefix = false
        val partialContents = LinkedHashSet<Long>()
        var minDistance = NO_DISTANCE
        for (sc in contentsBySong[song.id].orEmpty()) {
            val found = matchedAncestors(sc.contentId)
            if (found.isEmpty()) continue
            var rowExact = false
            for ((cid, d) in found) {
                partialContents += cid
                if (d < minDistance) minDistance = d
                if (contentMatches[cid].orEmpty().any { it.exact }) rowExact = true
                if (contentMatches[cid].orEmpty().any { it.prefix }) contentPrefix = true
            }
            if (rowExact) {
                contentExact = true
                exactRelationCount++
            }
        }
        val contentHits = partialContents.flatMap { id -> contentMatches[id].orEmpty().map { it.marked } }
            .distinctBy { it.text }

        val any = titleRanges.isNotEmpty() || aliasHits.isNotEmpty() || dispRanges.isNotEmpty() ||
            partialArtists.isNotEmpty() || partialContents.isNotEmpty()
        if (!any) continue

        hits += TextHit(
            songId = song.id,
            title = MarkedText(song.title, titleRanges),
            displayAuthor = MarkedText(song.displayAuthor, dispRanges),
            aliases = aliasHits,
            // 表示作者に当たったなら、作者の行は出さない(開発者の決定 2026-12-14)
            authors = if (dispRanges.isNotEmpty()) emptyList() else authorHits,
            contents = contentHits,
            key = HitKey(
                titleExact = titleExact,
                aliasExact = aliasExact,
                titlePrefix = titlePrefix,
                aliasPrefix = aliasPrefix,
                titlePartial = titleRanges.isNotEmpty(),
                aliasPartial = aliasHits.isNotEmpty(),
                dispExact = dispExact,
                authorExact = authorExact,
                contentExact = contentExact,
                exactRoleCount = exactRoleCount,
                exactRelationCount = exactRelationCount,
                dispPrefix = dispPrefix,
                authorPrefix = authorPrefix,
                contentPrefix = contentPrefix,
                dispPartial = dispRanges.isNotEmpty(),
                authorPartial = partialArtists.isNotEmpty(),
                contentPartial = partialContents.isNotEmpty(),
                partialAuthorCount = partialArtists.size,
                partialContentCount = partialContents.size,
                minDistance = minDistance,
                songId = song.id
            )
        )
    }
    return hits.sortedWith { a, b -> compareHits.compare(a.key, b.key) }
}

// ============================================================
// 再生バッグ語で足す曲の並べ順(右上の並べ順。開発者の決定 D6)
// ============================================================

/** 並べる項目 */
enum class SearchSortKey(val label: String) {
    ID("曲ID"),
    TITLE("曲名"),
    PLAY_COUNT("再生回数"),
    HOT("アツさ"),
    DURATION("長さ"),
    RANDOM("ランダム")
}

/**
 * 再生バッグ語で当たった曲を並べる。ascending = 小さい順。
 * 同じ値どうしの順はランダム(先に混ぜてから、崩れない並べ方で並べる)。
 * 長さが分からない曲は、向きに関係なく最後
 */
fun sortBagSongs(
    songs: List<BagSong>,
    key: SearchSortKey,
    ascending: Boolean,
    random: kotlin.random.Random = kotlin.random.Random.Default
): List<BagSong> {
    val mixed = songs.shuffled(random)
    if (key == SearchSortKey.RANDOM) return mixed
    val cmp: Comparator<BagSong> = when (key) {
        SearchSortKey.ID -> compareBy { it.id }
        SearchSortKey.TITLE -> compareBy { it.title }
        SearchSortKey.PLAY_COUNT -> compareBy { it.playCount }
        SearchSortKey.HOT -> compareBy { it.affinity }
        SearchSortKey.DURATION -> compareBy { it.durationSec ?: 0 }
        SearchSortKey.RANDOM -> compareBy { 0 }
    }
    val dir = if (ascending) cmp else cmp.reversed()
    return if (key == SearchSortKey.DURATION) {
        mixed.sortedWith(compareBy<BagSong> { it.durationSec == null }.then(dir))
    } else {
        mixed.sortedWith(dir)
    }
}
