package com.example.aleatorolmusic
/*
再生バッグ語の「評価」(docs/検索言語仕様.txt 第10.1節の⑤⑥、第10.2節)。
検査に通った式の設計図(BagPlan の BagSet)から、曲IDの集合を作る。

使い方:
    val checked = bagCheck(式)                       // まず検査(X1)
    val result = BagEvaluator(source).evaluate(checked.plan!!)
    result.ids    // 当たった曲ID
    result.songs  // 当たった曲(曲IDの小さい順)

決めごと:
  ・判定は全部 Kotlin で行う。データは BagSource から、式が使う項目の分だけ読む(by lazy)。
  ・集合の中身は Double で持つ。集合は「曲ID」にも「作者ID・コンテンツIDなどの数の置き場」にも使うため
    (仕様書 第4.4節(d))。最後に、全曲との共通部分を取って曲IDにする。
  ・RAND と、SMALLEST / BIGGEST の境界の同値は、評価のたびに結果が変わる(仕様書 第10.5節)。

このファイルは Android に依存しない(テストで使うため)。
*/
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeSet
import kotlin.random.Random

/** 評価の結果 */
class BagEvalResult(
    /** 当たった曲ID(存在する曲だけ) */
    val ids: Set<Long>,
    /** 当たった曲(曲IDの小さい順) */
    val songs: List<BagSong>
)

/**
 * 評価する人。1回の評価ごとに作る(読んだデータを、その評価の中だけで使い回す)。
 * @param degrees       作曲度・関連度の対応表(X4 まで全部 null)
 * @param random        乱数(テストでは種を固定したものを渡す)
 * @param zone          日付をミリ秒に直すときの時刻帯(端末の時刻帯)
 * @param lyricsPageSize 歌詞を一度に読む曲数
 */
class BagEvaluator(
    private val source: BagSource,
    private val degrees: BagDegrees = BagNoDegrees,
    private val random: Random = Random.Default,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val lyricsPageSize: Int = 500
) {
    // ============================================================
    // データ(必要になったときに初めて読む)
    // ============================================================

    private val songs: List<BagSong> by lazy { source.songs() }
    private val songById: Map<Long, BagSong> by lazy { songs.associateBy { it.id } }
    private val allIds: Set<Double> by lazy { songs.mapTo(HashSet(songs.size * 2)) { it.id.toDouble() } }
    private val aliasesBySong: Map<Long, List<String>> by lazy { source.aliases().groupBy({ it.id }, { it.text }) }
    private val credits: List<BagCredit> by lazy { source.credits() }
    private val namesByArtist: Map<Long, List<String>> by lazy { source.artistNames().groupBy({ it.id }, { it.text }) }
    private val songContents: List<BagSongContent> by lazy { source.songContents() }
    private val parentOf: Map<Long, Long?> by lazy { source.contents().associate { it.id to it.parentId } }
    private val namesByContent: Map<Long, List<String>> by lazy { source.contentNames().groupBy({ it.id }, { it.text }) }
    private val memosBySong: Map<Long, List<String>> by lazy { source.memos().groupBy({ it.id }, { it.text }) }

    /** コンテンツID → 自分と、親・祖父母…の全部(循環しても止まる) */
    private val ancestorsCache = HashMap<Long, List<Long>>()

    /** 正規化の結果の使い回し('...' の比較で、同じ文字を何度も正規化しないため) */
    private val normCache = HashMap<String, String>()

    // ============================================================
    // 入口
    // ============================================================

    fun evaluate(plan: BagSet): BagEvalResult {
        val set = evalSet(plan)
        // 最終結果だけ、存在する曲に絞る(仕様書 第1節)
        val ids = HashSet<Long>()
        for (d in set) {
            val id = toSongId(d) ?: continue
            if (id in songById) ids.add(id)
        }
        val list = ids.sorted().map { songById.getValue(it) }
        return BagEvalResult(ids, list)
    }

    /** 数が整数なら曲IDとして読む。小数などは曲IDになりえないので null */
    private fun toSongId(d: Double): Long? {
        if (d.isNaN() || d.isInfinite() || d != Math.floor(d)) return null
        if (d < Long.MIN_VALUE.toDouble() || d > Long.MAX_VALUE.toDouble()) return null
        return d.toLong()
    }

    /** -0.0 を 0.0 にそろえる(集合の中で別物にならないように) */
    private fun clean(v: Double): Double = if (v == 0.0) 0.0 else v

    // ============================================================
    // 集合
    // ============================================================

    private fun evalSet(s: BagSet): Set<Double> = when (s) {
        BagSet.All -> allIds
        is BagSet.Lit -> s.nums.mapTo(HashSet()) { clean(evalNum(it)) }
        is BagSet.And -> {
            val r = HashSet(evalSet(s.parts[0]))
            for (p in s.parts.drop(1)) r.retainAll(evalSet(p))
            r
        }
        is BagSet.Or -> {
            val r = HashSet<Double>()
            for (p in s.parts) r.addAll(evalSet(p))
            r
        }
        is BagSet.Not -> {
            val r = HashSet(allIds)
            r.removeAll(evalSet(s.of))
            r
        }
        is BagSet.Sub -> {
            val r = HashSet(evalSet(s.parts[0]))
            for (p in s.parts.drop(1)) r.removeAll(evalSet(p))
            r
        }
        is BagSet.Srch -> evalSrch(s)
        is BagSet.Top -> evalTop(s)
        is BagSet.Rand -> {
            val items = evalSet(s.of).toList()
            pick(items, countOf(s.n, items.size)).toHashSet()
        }
    }

    // ---------- 数値と個数 ----------

    private fun evalNum(n: BagNum): Double = when (n) {
        is BagNum.Lit -> n.value
        is BagNum.Len -> when (val of = n.of) {
            is BagSet -> evalSet(of).size
            is BagRangeSet -> evalRangeSet(of).size
            is BagPatternSet -> evalPatternSet(of).size
        }.toDouble()
    }

    /**
     * N を、実際に取る個数にする(仕様書 第6.3節)。
     *   0 以下 → 0個 / 要素の数以上・100% 以上 → 全部 / 小数 → 切り捨て / 割合 → 「個数×割合」を切り上げ
     * 割合は、Double の誤差(30% × 10 が 3.0000000000000004 → 4 になる)を避けるため BigDecimal で計算する
     */
    private fun countOf(n: BagCount, size: Int): Int {
        val v = evalNum(n.num)
        if (v.isNaN()) return 0
        if (v.isInfinite()) return if (v > 0) size else 0
        val k: BigDecimal = if (n.percent) {
            BigDecimal(v.toString()).multiply(BigDecimal(size)).divide(BigDecimal(100))
                .setScale(0, RoundingMode.CEILING)
        } else {
            BigDecimal(v.toString()).setScale(0, RoundingMode.FLOOR)
        }
        return when {
            k.signum() <= 0 -> 0
            k >= BigDecimal(size) -> size
            else -> k.toInt()
        }
    }

    /** 重なりなしで k 個をランダムに選ぶ */
    private fun <T> pick(items: List<T>, k: Int): List<T> =
        if (k >= items.size) items else items.shuffled(random).take(k)

    // ---------- 範囲集合・パターン集合 ----------

    private fun evalRangeSet(s: BagRangeSet): List<BagRange> = when (s) {
        is BagRangeSet.Lit -> s.ranges
        is BagRangeSet.Rand -> {
            val items = evalRangeSet(s.of)
            pick(items, countOf(s.n, items.size))
        }
    }

    private fun evalPatternSet(s: BagPatternSet): List<BagPattern> = when (s) {
        is BagPatternSet.Lit -> s.patterns
        is BagPatternSet.Rand -> {
            val items = evalPatternSet(s.of)
            pick(items, countOf(s.n, items.size))
        }
    }

    // ============================================================
    // 上位N曲(SMALLEST / BIGGEST)
    // ============================================================

    private fun evalTop(s: BagSet.Top): Set<Double> {
        val items = evalSet(s.of).toList()
        val k = countOf(s.n, items.size)
        if (k >= items.size) return items.toHashSet()
        // 先に混ぜてから「安定な」並べ替えをすると、同じ値どうしの順番がランダムになる
        val withValue = items.shuffled(random).map { it to sortValue(s.field, it) }
        val sorted = withValue.sortedWith { x, y ->
            val a = x.second
            val b = y.second
            when {
                a == null && b == null -> 0
                a == null -> if (s.nullFirst) -1 else 1
                b == null -> if (s.nullFirst) 1 else -1
                s.biggest -> b.compareTo(a)
                else -> a.compareTo(b)
            }
        }
        return sorted.take(k).mapTo(HashSet()) { it.first }
    }

    /** 並べる値。存在しない曲IDなら、sgid はその数自身、それ以外は NULL(仕様書 第4.4節(d)) */
    private fun sortValue(field: BagField, d: Double): Double? {
        if (field == BagField.SGID) return d
        val song = toSongId(d)?.let { songById[it] } ?: return null
        return numericValue(field, song)
    }

    // ============================================================
    // SRCH
    // ============================================================

    /** 1曲に値が1つの数値の項目の値。NULL なら null(仕様書 第3.1節、第3.2節) */
    private fun numericValue(field: BagField, s: BagSong): Double? = when (field) {
        BagField.SGID -> s.id.toDouble()
        BagField.T -> s.durationSec?.toDouble()
        BagField.SN -> s.songness?.toDouble()
        BagField.LYST -> s.lyricsStatus?.toDouble()
        BagField.COUNT -> s.playCount / 2.0          // 再生開始と完走の合計の半分
        BagField.HOT -> s.affinity
        BagField.CHK -> s.lastCheckedAt.toDouble()
        BagField.COVER -> if (s.isCover) 1.0 else 0.0
        BagField.BPMS -> s.bpm
        BagField.BPMMIN -> s.minBpm
        BagField.BPMMAX -> s.maxBpm
        BagField.BPMLO -> bpmLo(s)
        BagField.BPMHI -> bpmHi(s)
        else -> error("${field.canonical} は1曲に値が1つの数値の項目ではない")
    }

    /** 実効の下限: bpm と minBpm のうち NULL でないものの最小値 */
    private fun bpmLo(s: BagSong): Double? = listOfNotNull(s.bpm, s.minBpm).minOrNull()

    /** 実効の上限: bpm と maxBpm のうち NULL でないものの最大値 */
    private fun bpmHi(s: BagSong): Double? = listOfNotNull(s.bpm, s.maxBpm).maxOrNull()

    private fun songIds(list: Iterable<BagSong>): Set<Double> = list.mapTo(HashSet()) { it.id.toDouble() }

    private fun evalSrch(s: BagSet.Srch): Set<Double> {
        val f = s.field
        return when (f) {
            BagField.SGID, BagField.T, BagField.SN, BagField.LYST, BagField.COUNT, BagField.HOT,
            BagField.CHK, BagField.COVER, BagField.BPMS, BagField.BPMMIN, BagField.BPMMAX,
            BagField.BPMLO, BagField.BPMHI -> {
                val m = rangeMatcher(s.range!!)
                if (m.isEmpty) emptySet() else songIds(songs.filter { m.matches(numericValue(f, it)) })
            }
            BagField.BPM -> evalBpm(rangeMatcher(s.range!!))

            // ---- 作者 ----
            BagField.CPID -> {
                val m = rangeMatcher(s.range!!)
                if (m.isEmpty) emptySet()
                else creditsMatching(s) { c -> m.matches(c.artistId.toDouble()) }
            }
            BagField.CPNM -> {
                val pat = patternMatcher(s.pattern!!)
                // 名義が当たる作者を先に選んでおく
                val artists = namesByArtist.filterValues { names -> names.any { pat(it) } }.keys
                if (artists.isEmpty()) emptySet() else creditsMatching(s) { c -> c.artistId in artists }
            }
            BagField.ROLE -> {
                if (s.pattern != null) {
                    val pat = patternMatcher(s.pattern)
                    credits.filter { pat(it.role) }.mapTo(HashSet()) { it.songId.toDouble() }
                } else {
                    val m = rangeMatcher(s.range!!)
                    credits.filter { m.matches(degrees.roleDegree(it.role)) }.mapTo(HashSet()) { it.songId.toDouble() }
                }
            }

            // ---- コンテンツ(指定したコンテンツと、その子孫に属する曲) ----
            BagField.CTID -> {
                val m = rangeMatcher(s.range!!)
                if (m.isEmpty) emptySet()
                else contentRowsMatching(s) { contentId -> m.matches(contentId.toDouble()) }
            }
            BagField.CONTENT -> {
                val pat = patternMatcher(s.pattern!!)
                val hit = namesByContent.filterValues { names -> names.any { pat(it) } }.keys
                if (hit.isEmpty()) emptySet() else contentRowsMatching(s) { it in hit }
            }
            BagField.REL -> {
                if (s.pattern != null) {
                    val pat = patternMatcher(s.pattern)
                    songContents.filter { pat(it.relation) }.mapTo(HashSet()) { it.songId.toDouble() }
                } else {
                    val m = rangeMatcher(s.range!!)
                    songContents.filter { m.matches(degrees.relationDegree(it.relation)) }
                        .mapTo(HashSet()) { it.songId.toDouble() }
                }
            }

            // ---- 文字列 ----
            BagField.SGNM -> {
                val pat = patternMatcher(s.pattern!!)
                songIds(songs.filter { song -> pat(song.title) || aliasesBySong[song.id]?.any { pat(it) } == true })
            }
            BagField.DPCP -> {
                val pat = patternMatcher(s.pattern!!)
                songIds(songs.filter { pat(it.displayAuthor) })
            }
            BagField.MEMO -> {
                val pat = patternMatcher(s.pattern!!)
                memosBySong.filterValues { memos -> memos.any { pat(it) } }.keys.mapTo(HashSet()) { it.toDouble() }
            }
            BagField.LYRICS -> evalLyrics(patternMatcher(s.pattern!!, cache = false))
        }
    }

    /**
     * 作者の関連の行のうち、rowMatch に当たり、さらに役割名のパターンと作曲度の範囲(あれば)にも
     * 「同じ1行で」当たるものの曲ID(仕様書 第4.7節)
     */
    private fun creditsMatching(s: BagSet.Srch, rowMatch: (BagCredit) -> Boolean): Set<Double> {
        val rolePat = s.extraPattern?.let { patternMatcher(it) }
        val degree = s.extraRange?.let { rangeMatcher(it) }
        return credits.filter { c ->
            rowMatch(c) &&
                (rolePat == null || rolePat(c.role)) &&
                (degree == null || degree.matches(degrees.roleDegree(c.role)))
        }.mapTo(HashSet()) { it.songId.toDouble() }
    }

    /**
     * コンテンツの関連の行のうち、行のコンテンツ「か、その親・祖父母…」が contentMatch に当たるもの。
     * 関わり方名のパターンと関連度の範囲(あれば)は、その行の関わり方で見る
     */
    private fun contentRowsMatching(s: BagSet.Srch, contentMatch: (Long) -> Boolean): Set<Double> {
        val relPat = s.extraPattern?.let { patternMatcher(it) }
        val degree = s.extraRange?.let { rangeMatcher(it) }
        val hitCache = HashMap<Long, Boolean>()
        return songContents.filter { r ->
            hitCache.getOrPut(r.contentId) { ancestorsOrSelf(r.contentId).any(contentMatch) } &&
                (relPat == null || relPat(r.relation)) &&
                (degree == null || degree.matches(degrees.relationDegree(r.relation)))
        }.mapTo(HashSet()) { it.songId.toDouble() }
    }

    /** そのコンテンツ自身と、親・祖父母…の全部。親子が循環していても止まる */
    private fun ancestorsOrSelf(contentId: Long): List<Long> = ancestorsCache.getOrPut(contentId) {
        val seen = LinkedHashSet<Long>()
        var cur: Long? = contentId
        while (cur != null && seen.add(cur)) cur = parentOf[cur]
        seen.toList()
    }

    /**
     * bpm(仕様書 第3.2節): 曲の区間 [bpmlo, bpmhi] が、範囲と1点でも重なれば該当。
     * 片側だけ値があるときは、その値だけの点。両側とも NULL の曲は、範囲の比較には該当しない。
     * 「?」は特別: bpm / minBpm / maxBpm のどれか1つでも NULL なら該当
     */
    private fun evalBpm(m: RangeMatcher): Set<Double> {
        if (m.isEmpty) return emptySet()
        return songIds(songs.filter { s ->
            val lo = bpmLo(s)
            val hi = bpmHi(s)
            val l = lo ?: hi
            val h = hi ?: lo
            val inRange = l != null && h != null && m.overlaps(l, h)
            val anyNull = s.bpm == null || s.minBpm == null || s.maxBpm == null
            inRange || (m.matchesNull && anyNull)
        })
    }

    /**
     * 歌詞(仕様書 第3.3節)。量が多いので、ページに分けて読みながら判定し、当たった曲IDだけを残す。
     * 自分の歌詞が無く lyricsFromSongId があれば、その曲の(自分の)歌詞を使う(1段だけ)
     */
    private fun evalLyrics(pat: (String) -> Boolean): Set<Double> {
        val hasOwn = HashSet<Long>()
        val hit = HashSet<Long>()
        var after = Long.MIN_VALUE
        while (true) {
            val page = source.lyricsPage(after, lyricsPageSize)
            if (page.isEmpty()) break
            for (r in page) {
                hasOwn.add(r.id)
                if (pat(r.text)) hit.add(r.id)
            }
            after = page.last().id
            if (page.size < lyricsPageSize) break
        }
        val result = hit.mapTo(HashSet()) { it.toDouble() }
        for (s in songs) {
            val from = s.lyricsFromSongId ?: continue
            if (s.id !in hasOwn && from in hit) result.add(s.id.toDouble())
        }
        return result
    }

    // ============================================================
    // パターンの判定
    // ============================================================

    /**
     * パターン集合を「文字が当たるか」の関数にする。どれか1つに当たれば当たり。空なら何にも当たらない。
     * @param cache 正規化の結果を覚えておくか(歌詞のような長い文字は覚えない)
     */
    private fun patternMatcher(ps: BagPatternSet, cache: Boolean = true): (String) -> Boolean {
        val pats = evalPatternSet(ps)
        if (pats.isEmpty()) return { false }
        val needNorm = pats.any { it.quote == BagQuote.Single }
        return { value ->
            val norm = if (!needNorm) value
            else if (cache) normCache.getOrPut(value) { normalizeName(value) }
            else normalizeName(value)
            pats.any { p -> matchOne(p, value, norm) }
        }
    }

    /** パターン1つ。'...' は正規化した文字で、"..." と正規表現は元の文字で比べる */
    private fun matchOne(p: BagPattern, raw: String, norm: String): Boolean {
        if (p.match == BagMatch.Regex) return p.regex!!.containsMatchIn(raw)
        val v = if (p.quote == BagQuote.Single) norm else raw
        return when (p.match) {
            BagMatch.Has -> v.contains(p.text)
            BagMatch.Exact -> v == p.text
            BagMatch.Starts -> v.startsWith(p.text)
            BagMatch.Ends -> v.endsWith(p.text)
            BagMatch.Regex -> false   // 上で済んでいる
        }
    }

    // ============================================================
    // 範囲の判定
    // ============================================================

    /** 区間1つ。lo / hi は無限大もありうる。loInc / hiInc は端を含むか */
    private class Interval(val lo: Double, val loInc: Boolean, val hi: Double, val hiInc: Boolean) {
        fun contains(v: Double): Boolean =
            (v > lo || (loInc && v == lo)) && (v < hi || (hiInc && v == hi))

        /** 閉区間 [a, b] と1点でも重なるか */
        fun overlapsClosed(a: Double, b: Double): Boolean {
            val s = maxOf(lo, a)
            val e = minOf(hi, b)
            return when {
                s < e -> true
                s > e -> false
                else -> contains(s)   // 1点だけ共有。その点がこの区間に入っているか
            }
        }
    }

    /**
     * 「範囲の場所」に置かれたものを、判定できる形にしたもの。
     * points は「その数ちょうど」の集まり(集合を範囲の場所に置いたときは、要素が数千個になりうるので
     * 区間のリストではなく、探しやすい形で持つ)
     */
    private class RangeMatcher(
        val points: TreeSet<Double>,
        val intervals: List<Interval>,
        val matchesNull: Boolean
    ) {
        /** 何にも当たらない範囲か({} など) */
        val isEmpty: Boolean get() = points.isEmpty() && intervals.isEmpty() && !matchesNull

        fun matches(v: Double?): Boolean {
            if (v == null) return matchesNull
            // TreeSet は -0.0 と 0.0 を別物として扱うので、0 はそろえてから探す
            return points.contains(if (v == 0.0) 0.0 else v) || intervals.any { it.contains(v) }
        }

        /** 閉区間 [a, b] と1点でも重なるか(bpm 用) */
        fun overlaps(a: Double, b: Double): Boolean {
            val p = points.ceiling(a)
            if (p != null && p <= b) return true
            return intervals.any { it.overlapsClosed(a, b) }
        }
    }

    private fun rangeMatcher(spec: BagRangeSpec): RangeMatcher = when (spec) {
        is BagRangeSpec.One -> fromRanges(listOf(spec.range))
        is BagRangeSpec.OfSet -> RangeMatcher(TreeSet(evalSet(spec.set).map { clean(it) }), emptyList(), false)
        is BagRangeSpec.OfRangeSet -> fromRanges(evalRangeSet(spec.set))
    }

    private fun fromRanges(ranges: List<BagRange>): RangeMatcher {
        val points = TreeSet<Double>()
        val intervals = mutableListOf<Interval>()
        var nul = false
        for (r in ranges) {
            if (r.orNull || r.op == BagRangeOp.NullOnly) nul = true
            if (r.op == BagRangeOp.NullOnly) continue
            val iv = toInterval(r)
            if (iv.lo == iv.hi && iv.loInc && iv.hiInc) points.add(clean(iv.lo)) else intervals.add(iv)
        }
        return RangeMatcher(points, intervals, nul)
    }

    /**
     * 範囲1つを区間にする(仕様書 第4.1節、第4.5節)。
     * 日付は「その日の 0:00 から翌日の 0:00 未満」として扱う
     */
    private fun toInterval(r: BagRange): Interval {
        val inf = Double.POSITIVE_INFINITY
        val a = r.a!!
        return when (r.op) {
            BagRangeOp.Eq -> when (a) {
                is BagEnd.Num -> evalNum(a.num).let { Interval(it, true, it, true) }
                is BagEnd.Day -> Interval(dayStart(a.date), true, dayStart(a.date.plusDays(1)), false)
            }
            BagRangeOp.Ge -> Interval(lowerValue(a), true, inf, false)
            BagRangeOp.Gt -> when (a) {
                is BagEnd.Num -> Interval(evalNum(a.num), false, inf, false)
                is BagEnd.Day -> Interval(dayStart(a.date.plusDays(1)), true, inf, false)   // 翌日 0:00 以降
            }
            BagRangeOp.Le -> when (a) {
                is BagEnd.Num -> Interval(-inf, false, evalNum(a.num), true)
                is BagEnd.Day -> Interval(-inf, false, dayStart(a.date.plusDays(1)), false) // 当日の終わりまで
            }
            BagRangeOp.Lt -> Interval(-inf, false, lowerValue(a), false)
            BagRangeOp.Between -> {
                // 逆順でもよい。小さいほうを左端にする(日付は 0:00 の値で比べる)
                var lo = a
                var hi = r.b!!
                if (lowerValue(lo) > lowerValue(hi)) { val t = lo; lo = hi; hi = t }
                val hiValue = when (hi) {
                    is BagEnd.Num -> evalNum(hi.num)
                    is BagEnd.Day -> dayStart(hi.date.plusDays(1))
                }
                Interval(lowerValue(lo), true, hiValue, hi is BagEnd.Num)
            }
            BagRangeOp.NullOnly -> error("NullOnly は区間にしない")
        }
    }

    /** 端の値(日付なら、その日の 0:00) */
    private fun lowerValue(e: BagEnd): Double = when (e) {
        is BagEnd.Num -> evalNum(e.num)
        is BagEnd.Day -> dayStart(e.date)
    }

    /** その日の 0:00 のミリ秒(端末の時刻帯) */
    private fun dayStart(d: LocalDate): Double = d.atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
}
